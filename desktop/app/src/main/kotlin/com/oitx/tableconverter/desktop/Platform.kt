package com.oitx.tableconverter.desktop

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.awt.dnd.DropTargetListener
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.filechooser.FileNameExtensionFilter

/** 应用数据目录：%LOCALAPPDATA%\OfflineTableConverter\（历史 / 设置）；非 Windows 回退到用户目录 */
fun dataDir(): File {
    val local = System.getenv("LOCALAPPDATA")
    val base = if (local.isNullOrBlank()) File(System.getProperty("user.home"), ".offline-table-converter") else File(local, "OfflineTableConverter")
    base.mkdirs()
    return base
}

/** 拖拽接收：把系统拖入的文件交给回调（主线程切换由调用方负责） */
class FileDropListener(private val onFiles: (List<File>) -> Unit) : DropTargetListener {
    override fun dragEnter(e: DropTargetDragEvent) {
        if (e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) e.acceptDrag(DnDConstants.ACTION_COPY) else e.rejectDrag()
    }

    override fun dragOver(e: DropTargetDragEvent) {}

    override fun dropActionChanged(e: DropTargetDragEvent) {}

    override fun dragExit(e: DropTargetEvent) {}

    override fun drop(e: DropTargetDropEvent) {
        var ok = false
        try {
            e.acceptDrop(DnDConstants.ACTION_COPY)
            val tr = e.transferable
            if (tr.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                @Suppress("UNCHECKED_CAST")
                val files = tr.getTransferData(DataFlavor.javaFileListFlavor) as? List<File> ?: emptyList()
                onFiles(files)
                ok = true
            }
        } catch (ex: Exception) {
            ok = false
        } finally {
            e.dropComplete(ok)
        }
    }
}

/** 读取系统剪贴板中的位图（无位图或读取失败返回 null） */
fun readClipboardImage(): BufferedImage? {
    return try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        if (cb.availableDataFlavors.none { it == DataFlavor.imageFlavor }) return null
        val img = cb.getData(DataFlavor.imageFlavor) as? java.awt.Image ?: return null
        val w = img.getWidth(null)
        val h = img.getHeight(null)
        if (w <= 0 || h <= 0) return null
        val bi = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = bi.createGraphics()
        try {
            g.drawImage(img, 0, 0, null)
        } finally {
            g.dispose()
        }
        bi
    } catch (e: Exception) {
        null
    }
}

fun pngBytes(image: BufferedImage): ByteArray? {
    val out = ByteArrayOutputStream()
    return if (try {
            ImageIO.write(image, "png", out)
        } catch (e: Exception) {
            false
        }
    ) out.toByteArray() else null
}

/** 剪贴板位图导入（主线程调用） */
fun pasteFromClipboard(state: AppState) {
    val image = readClipboardImage()
    if (image == null) {
        state.statusText = "剪贴板中没有图片（请先截图或复制图片）"
        return
    }
    val bytes = pngBytes(image)
    if (bytes == null) {
        state.statusText = "剪贴板图片编码失败"
        return
    }
    val name = "剪贴板-" + SimpleDateFormat("yyyyMMdd-HHmmss").format(Date()) + ".png"
    state.addImage(bytes, name)
}

/** 图片文件选择（多选）；取消返回空列表 */
fun pickImages(owner: JFrame?): List<File> {
    val chooser = JFileChooser().apply {
        fileFilter = FileNameExtensionFilter("图片 (PNG / JPEG / GIF / BMP)", "png", "jpg", "jpeg", "gif", "bmp")
        isMultiSelectionEnabled = true
        fileSelectionMode = JFileChooser.FILES_ONLY
    }
    return if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFiles.toList() else emptyList()
}

/** 目录选择；取消返回 null */
fun pickDirectory(owner: JFrame?, initial: File?): File? {
    val chooser = JFileChooser(initial ?: File(System.getProperty("user.home"))).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    return if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}
