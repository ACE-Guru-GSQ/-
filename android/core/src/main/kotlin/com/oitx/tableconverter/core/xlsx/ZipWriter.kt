package com.oitx.tableconverter.core.xlsx

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.min

/** ZIP 条目（名称 + 未压缩数据）。与 HarmonyOS core/xlsx/ZipTypes.ets 的 ZipEntry 对应。 */
class ZipEntry(val name: String, val data: ByteArray)

/**
 * 最小 ZIP 容器实现（纯 Kotlin，无第三方依赖）。与 HarmonyOS core/xlsx/ZipWriter.ets 逐段对应，
 * 产物容器布局与 TS 版完全一致（仅时间戳不同）。
 *
 * 采用 STORE（无压缩）方式写入，完全符合 PKWARE APPNOTE 规范：
 *  - 本地文件头 + 文件名 + 数据
 *  - 中央目录
 *  - EOCD
 * STORE 方式是 OOXML 规范允许的合法方式（Excel/WPS/Python zipfile 均可打开）。
 * 不使用 java.util.zip.ZipOutputStream 的原因：它会写入"版本 10"与 UTF-8 名称标志位，
 * 与 TS 产物不一致；自行写入可保证两端容器字节一致且行为不随 JVM/Android 实现变化。
 */
object ZipWriter {
  private const val LOCAL_SIG = 0x04034B50
  private const val CENTRAL_SIG = 0x02014B50
  private const val EOCD_SIG = 0x06054B50

  /** CRC-32（IEEE 802.3，与 PKWARE / TS 实现结果一致），返回无符号 32 位值 */
  fun crc32(data: ByteArray): Long {
    val crc = CRC32()
    crc.update(data)
    return crc.value
  }

  /** 写入 16 位小端无符号整数 */
  private fun ByteBuffer.u16(v: Int): ByteBuffer = putShort(v.toShort())

  /** 生成 ZIP 文件字节（所有文件名必须为 ASCII）*/
  fun zipStore(entries: List<ZipEntry>): ByteArray {
    val dt = dosDateTime()
    val body = ByteArrayOutputStream()
    val central = ByteArrayOutputStream()
    var offset = 0L

    for (entry in entries) {
      val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
      val data = entry.data
      val crc = crc32(data)

      // 本地文件头（30 字节）
      val lfh = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
      lfh.putInt(LOCAL_SIG)
      lfh.u16(20) // version needed: 2.0
      lfh.u16(0) // flags
      lfh.u16(0) // method: STORE
      lfh.u16(dt.first) // time
      lfh.u16(dt.second) // date
      lfh.putInt(crc.toInt())
      lfh.putInt(data.size) // compressed size
      lfh.putInt(data.size) // uncompressed size
      lfh.u16(nameBytes.size)
      lfh.u16(0) // extra len
      body.write(lfh.array())
      body.write(nameBytes)
      body.write(data)

      // 中央目录项（46 字节）
      val cdh = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
      cdh.putInt(CENTRAL_SIG)
      cdh.u16(20) // version made by
      cdh.u16(20) // version needed
      cdh.u16(0)
      cdh.u16(0) // method
      cdh.u16(dt.first)
      cdh.u16(dt.second)
      cdh.putInt(crc.toInt())
      cdh.putInt(data.size)
      cdh.putInt(data.size)
      cdh.u16(nameBytes.size)
      cdh.u16(0) // extra
      cdh.u16(0) // comment
      cdh.u16(0) // disk start
      cdh.u16(0) // internal attrs
      cdh.putInt(0) // external attrs
      cdh.putInt(offset.toInt()) // local header offset
      central.write(cdh.array())
      central.write(nameBytes)

      offset += 30 + nameBytes.size + data.size
    }

    val centralBytes = central.toByteArray()
    val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
    eocd.putInt(EOCD_SIG)
    eocd.u16(0) // disk
    eocd.u16(0) // start disk
    eocd.u16(entries.size)
    eocd.u16(entries.size)
    eocd.putInt(centralBytes.size)
    eocd.putInt(offset.toInt())
    eocd.u16(0) // comment len

    val out = ByteArrayOutputStream(body.size() + centralBytes.size + 22)
    out.write(body.toByteArray())
    out.write(centralBytes)
    out.write(eocd.array())
    return out.toByteArray()
  }

  /** 当前本地时间 → (DOS 时间, DOS 日期)，钳位规则与 TS 相同 */
  private fun dosDateTime(): Pair<Int, Int> {
    val cal = Calendar.getInstance()
    val year = max(1980, cal.get(Calendar.YEAR))
    val month = min(12, max(1, cal.get(Calendar.MONTH) + 1))
    val day = min(31, max(1, cal.get(Calendar.DAY_OF_MONTH)))
    val hours = min(23, cal.get(Calendar.HOUR_OF_DAY))
    val minutes = min(59, cal.get(Calendar.MINUTE))
    val seconds = min(59, cal.get(Calendar.SECOND))
    val dosDate = ((year - 1980) shl 9) or (month shl 5) or day
    val dosTime = (hours shl 11) or (minutes shl 5) or (seconds shr 1)
    return Pair(dosTime, dosDate)
  }
}
