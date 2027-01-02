package com.oitx.tableconverter.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.oitx.tableconverter.App
import com.oitx.tableconverter.R
import com.oitx.tableconverter.pipeline.PipelineController
import com.oitx.tableconverter.pipeline.PipelineProgress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 识别页：分阶段进度（读取/预处理/OCR/还原）、可取消；完成后进入编辑页 */
class RecognizeActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)
    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    private var left = false

    private lateinit var rows: Array<TextView>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_recognize)
        val photos = app.pendingPhotos
        val container = findViewById<LinearLayout>(R.id.states)
        rows = Array(photos.size) { i ->
            TextView(this).apply {
                text = "等待中  ·  " + photos[i].name
                setPadding(4, 12, 4, 12)
                container.addView(this)
                this
            }
        }
        findViewById<Button>(R.id.btn_cancel).setOnClickListener { cancelRun() }
        run(photos)
    }

    private fun run(photos: List<com.oitx.tableconverter.pipeline.ImportedPhoto>) {
        executor.execute {
            try {
                val output = app.pipeline().run(photos, { p: PipelineProgress -> onProgress(p); !cancelled.get() }, { cancelled.get() })
                runOnUiThread {
                    if (!left) EditActivity.start(this@RecognizeActivity, output.taskId)
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!left) {
                        if (e is PipelineController.CancelledException) {
                            Toast.makeText(this, "已取消识别", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "识别失败：" + e.message, Toast.LENGTH_LONG).show()
                        }
                        finish()
                    }
                }
            }
        }
    }

    private fun onProgress(p: PipelineProgress) {
        runOnUiThread {
            val idx = p.current - 1
            val phaseIdx = PipelineController.PHASES.indexOf(p.phase)
            val inImage = if (phaseIdx >= 0) (phaseIdx + 1) / PipelineController.PHASES.size.toDouble() else if (p.current >= p.total) 1.0 else 0.0
            val pct = (Math.min(99.0, ((p.current - 1) + inImage) / Math.max(1, p.total) * 100)).toInt()
            findViewById<ProgressBar>(R.id.progress).progress = pct
            findViewById<TextView>(R.id.title).text = getString(R.string.recognizing) + "  $pct%"
            findViewById<TextView>(R.id.current).text = p.name
            findViewById<TextView>(R.id.phase).text = p.phase
            if (idx in rows.indices && p.phase != PipelineController.PHASE_SAVE) rows[idx].text = p.phase + "  ·  " + p.name
        }
    }

    private fun cancelRun() {
        cancelled.set(true)
        findViewById<Button>(R.id.btn_cancel).isEnabled = false
        findViewById<TextView>(R.id.phase).text = "正在取消…"
    }

    override fun onDestroy() {
        left = true
        cancelled.set(true) // 离开页面即停止识别，避免后台继续占用引擎
        super.onDestroy()
    }
}
