package com.oitx.tableconverter.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.oitx.tableconverter.App
import com.oitx.tableconverter.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 历史记录：任务列表、打开、删除 */
class HistoryActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<TextView>(R.id.title).text = getString(R.string.nav_history)
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        render()
    }

    private fun render() {
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        for (m in app.history.listTasks()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(8, 8, 8, 8)
            }
            val tv = TextView(this).apply {
                text = "${m.name}\n${m.imageCount} 张图 · ${fmt.format(Date(m.createdAt))}"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { EditActivity.start(this@HistoryActivity, m.id) }
            }
            row.addView(tv)
            row.addView(Button(this).apply {
                text = "删除"
                setOnClickListener {
                    AlertDialog.Builder(this@HistoryActivity).setMessage("删除该任务及其全部本地数据？")
                        .setPositiveButton(R.string.ok) { _, _ -> app.history.deleteTask(m.id); render() }
                        .setNegativeButton(R.string.cancel, null).show()
                }
            })
            list.addView(row)
        }
        if (list.childCount == 0) list.addView(TextView(this).apply { text = "暂无记录" })
    }
}
