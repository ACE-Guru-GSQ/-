package com.oitx.tableconverter.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.oitx.tableconverter.App
import com.oitx.tableconverter.R

/** 本地文件：导出副本列表、分享、删除 */
class FilesActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<TextView>(R.id.title).text = getString(R.string.nav_files)
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        render()
    }

    private fun render() {
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        for (name in app.history.listExportFiles()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 8, 8, 8) }
            row.addView(TextView(this).apply {
                text = name
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { share(name) }
            })
            row.addView(Button(this).apply { text = "分享"; setOnClickListener { share(name) } })
            row.addView(Button(this).apply { text = "删除"; setOnClickListener { app.history.deleteExportFile(name); render() } })
            list.addView(row)
        }
        if (list.childCount == 0) list.addView(TextView(this).apply { text = "暂无导出文件（导出时自动保留副本）" })
    }

    private fun share(name: String) {
        val file = app.history.exportFile(name)
        if (!file.isFile) return
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(intent, "分享 " + name))
    }
}
