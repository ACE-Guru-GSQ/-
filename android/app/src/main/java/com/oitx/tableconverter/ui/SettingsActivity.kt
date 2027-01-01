package com.oitx.tableconverter.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.oitx.tableconverter.App
import com.oitx.tableconverter.BuildConfig
import com.oitx.tableconverter.R

/** 设置：清空历史、释放原图副本、离线说明 */
class SettingsActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<TextView>(R.id.title).text = getString(R.string.nav_settings)
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        val list = findViewById<LinearLayout>(R.id.list)
        list.addView(TextView(this).apply {
            text = "版本 ${BuildConfig.VERSION_NAME}\n\n" +
                "完全离线：本应用不申请任何权限（包括网络），文字识别在本机完成（模型随安装包打包），\n" +
                "所有历史数据仅保存在应用私有目录，卸载即清除。"
            setPadding(16, 16, 16, 16)
        })
        list.addView(Button(this).apply {
            text = "删除全部原图副本（保留表格）"
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity).setMessage("将删除所有任务的原图副本，之后无法“重新识别”。继续？")
                    .setPositiveButton(R.string.ok) { _, _ ->
                        val n = app.history.clearSources()
                        Toast.makeText(this@SettingsActivity, "已清理 $n 个任务", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton(R.string.cancel, null).show()
            }
        })
        list.addView(Button(this).apply {
            text = "清空全部历史记录与导出文件"
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity).setMessage("将删除全部历史任务、缩略图、原图副本与导出副本，且不可恢复。继续？")
                    .setPositiveButton(R.string.ok) { _, _ ->
                        app.history.clearAll()
                        app.history.exportDir.deleteRecursively()
                        Toast.makeText(this@SettingsActivity, "已清空", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton(R.string.cancel, null).show()
            }
        })
    }
}
