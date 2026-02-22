package com.melqui.leitordepdf

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.roundToInt

class PdfDocumentController private constructor(
    private val renderer: PdfRenderer,
    private val descriptor: ParcelFileDescriptor,
    private val fallbackFile: File?
) : Closeable {

    val pageCount: Int
        get() = renderer.pageCount

    private val renderLock = Any()
    private var closed = false
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun renderPage(pageIndex: Int, targetWidth: Int): Bitmap {
        check(!closed) { "O documento PDF já foi fechado." }
        require(pageIndex in 0 until pageCount) { "Índice de página inválido: $pageIndex" }

        val width = targetWidth.coerceAtLeast(1)
        val key = "$pageIndex:$width"

        bitmapCache.get(key)?.let { return it }

        synchronized(renderLock) {
            bitmapCache.get(key)?.let { return it }
            renderer.openPage(pageIndex).use { page ->
                val scale = width.toFloat() / page.width.coerceAtLeast(1).toFloat()
                val height = (page.height * scale).roundToInt().coerceAtLeast(1)

                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmapCache.put(key, bitmap)
                return bitmap
            }
        }
    }

    override fun close() {
        synchronized(renderLock) {
            if (closed) return
            closed = true
            bitmapCache.evictAll()
            renderer.close()
            descriptor.close()
            fallbackFile?.delete()
        }
    }

    companion object {
        fun open(contentResolver: ContentResolver, cacheDir: File, uri: Uri): PdfDocumentController {
            var tempFile: File? = null
            var descriptor = try {
                contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IOException("Não foi possível abrir o arquivo PDF.")
            } catch (_: Exception) {
                tempFile = copyPdfToCache(contentResolver, cacheDir, uri)
                ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }

            val renderer = try {
                PdfRenderer(descriptor)
            } catch (firstError: Exception) {
                descriptor.close()
                if (tempFile == null) {
                    tempFile = copyPdfToCache(contentResolver, cacheDir, uri)
                    descriptor = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    try {
                        PdfRenderer(descriptor)
                    } catch (secondError: Exception) {
                        descriptor.close()
                        tempFile?.delete()
                        throw IOException("Não foi possível renderizar esse PDF.", secondError)
                    }
                } else {
                    tempFile?.delete()
                    throw IOException("Não foi possível renderizar esse PDF.", firstError)
                }
            }

            return PdfDocumentController(renderer, descriptor, tempFile)
        }

        private fun copyPdfToCache(contentResolver: ContentResolver, cacheDir: File, uri: Uri): File {
            val cacheFile = File.createTempFile("pdf_fallback_", ".pdf", cacheDir)
            val inputStream = contentResolver.openInputStream(uri)
                ?: throw IOException("Não foi possível ler o arquivo selecionado.")

            inputStream.use { input ->
                FileOutputStream(cacheFile).use { output ->
                    input.copyTo(output, DEFAULT_BUFFER_SIZE)
                }
            }
            return cacheFile
        }

        private fun cacheSizeKb(): Int {
            val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
            return (maxMemoryKb / 8).coerceAtLeast(8 * 1024)
        }
    }
}
