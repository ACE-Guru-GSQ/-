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
        // v2.0 券商成交模板设置（本机保存；预设未经真实券商截图验证）
        list.addView(TextView(this).apply {
            text = "券商成交模板\n" +
                "券商 App「历史成交」截图按模板还原为六列（成交日期 / 证券名称 / 证券编码 / 价格 / 数量 / 成交额）。" +
                "表头预设（同花顺 / 东方财富 / 通达信）仅作匹配候选，未经真实券商截图逐一验证，请核对复核队列。"
            setPadding(16, 24, 16, 8)
        })
        val def = com.oitx.tableconverter.core.template.ListTemplate.builtin()
        val current = app.templateSettings() ?: com.oitx.tableconverter.core.template.TemplateRegistry.defaultOptions(java.util.Date(), def)
        list.addView(Button(this).apply {
            text = "证券编码口径：" + current.codeLength + " 位（点击修改）"
            isAllCaps = false
            setOnClickListener {
                val lengths = intArrayOf(3, 4, 5, 6)
                val labels = lengths.map { if (it == 6) "6 位（A 股，默认）" else "$it 位（港股 / 其他市场）" }.toTypedArray()
                AlertDialog.Builder(this@SettingsActivity).setTitle("证券编码口径")
                    .setSingleChoiceItems(labels, lengths.indexOf(current.codeLength).let { if (it < 0) 3 else it }) { _, which ->
                        app.saveTemplateSettings(lengths[which], current.directionColumn, current.chosen)
                        Toast.makeText(this@SettingsActivity, "已保存，重新识别后生效", Toast.LENGTH_SHORT).show()
                        recreate()
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            }
        })
        list.addView(Button(this).apply {
            text = "输出方向列：" + (if (current.directionColumn) "开" else "关（卖出数量以负数表达）")
            isAllCaps = false
            setOnClickListener {
                app.saveTemplateSettings(current.codeLength, !current.directionColumn, current.chosen)
                Toast.makeText(this@SettingsActivity, "已保存，重新识别后生效", Toast.LENGTH_SHORT).show()
                recreate()
            }
        })
        list.addView(Button(this).apply {
            text = "清除列冲突的记忆选择"
            isAllCaps = false
            setOnClickListener {
                app.saveTemplateSettings(current.codeLength, current.directionColumn, emptyList())
                Toast.makeText(this@SettingsActivity, "已清除", Toast.LENGTH_SHORT).show()
            }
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
