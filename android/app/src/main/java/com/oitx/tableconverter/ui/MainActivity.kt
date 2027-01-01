package com.oitx.tableconverter.ui

import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.oitx.tableconverter.App
import com.oitx.tableconverter.R
import com.oitx.tableconverter.pipeline.ImportedPhoto
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 首页：相册选择 / 拍照 / 最近转换 / 导航（历史、本地文件、设置） */
class MainActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)
    private var cameraUri: Uri? = null

    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { uris ->
        if (uris.isNotEmpty()) startRecognize(uris)
    }

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) startRecognize(listOf(uri))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<Button>(R.id.btn_pick).setOnClickListener {
            pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btn_camera).setOnClickListener { takePhoto() }
        findViewById<Button>(R.id.btn_history).setOnClickListener { startActivity(android.content.Intent(this, HistoryActivity::class.java)) }
        findViewById<Button>(R.id.btn_files).setOnClickListener { startActivity(android.content.Intent(this, FilesActivity::class.java)) }
        findViewById<Button>(R.id.btn_settings).setOnClickListener { startActivity(android.content.Intent(this, SettingsActivity::class.java)) }
    }

    override fun onResume() {
        super.onResume()
        // 启动时整理历史目录（索引重建 / 残留清理），并刷新最近记录
        Thread { app.history.sweepOrphans() }.start()
        renderRecent()
    }

    private fun renderRecent() {
        val container = findViewById<LinearLayout>(R.id.recent_list)
        container.removeAllViews()
        val list = app.history.listTasks().take(3)
        if (list.isEmpty()) {
            container.addView(TextView(this).apply { text = "暂无记录" })
            return
        }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        for (m in list) {
            val tv = TextView(this).apply {
                text = "${m.name}  ·  ${m.imageCount} 张图  ·  ${fmt.format(Date(m.createdAt))}"
                setPadding(8, 24, 8, 24)
                setOnClickListener { EditActivity.start(this@MainActivity, m.id) }
            }
            container.addView(tv)
        }
    }

    private fun takePhoto() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        cameraUri = uri
        takePicture.launch(uri)
    }

    private fun startRecognize(uris: List<Uri>) {
        val photos = mutableListOf<ImportedPhoto>()
        for (u in uris) {
            val bytes = try {
                contentResolver.openInputStream(u)?.use { it.readBytes() } ?: continue
            } catch (e: Exception) {
                continue
            }
            val name = queryName(u)
            photos.add(ImportedPhoto(bytes, name))
        }
        if (photos.isEmpty()) {
            Toast.makeText(this, "无法读取所选图片", Toast.LENGTH_SHORT).show()
            return
        }
        app.pendingPhotos = photos
        startActivity(android.content.Intent(this, RecognizeActivity::class.java))
    }

    private fun queryName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx)
                }
            }
        } catch (e: Exception) {
            // 忽略：使用 URI 末段
        }
        return name ?: uri.lastPathSegment ?: "图片"
    }
}
