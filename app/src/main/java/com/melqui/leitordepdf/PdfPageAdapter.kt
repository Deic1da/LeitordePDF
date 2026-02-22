package com.melqui.leitordepdf

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.melqui.leitordepdf.databinding.ItemPdfPageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfPageAdapter(
    private val scope: CoroutineScope
) : RecyclerView.Adapter<PdfPageAdapter.PdfPageViewHolder>() {

    private var document: PdfDocumentController? = null
    private var totalPages = 0

    init {
        setHasStableIds(true)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PdfPageViewHolder {
        val binding = ItemPdfPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PdfPageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PdfPageViewHolder, position: Int) {
        val documentRef = document ?: return
        holder.renderJob?.cancel()
        holder.showLoading()

        val pageWidth = holder.binding.root.resources.displayMetrics.widthPixels
        holder.renderJob = scope.launch {
            val bitmapResult = runCatching {
                withContext(Dispatchers.IO) {
                    documentRef.renderPage(position, pageWidth)
                }
            }

            if (!isActive) return@launch

            bitmapResult.onSuccess { bitmap ->
                holder.showPage(bitmap)
            }.onFailure {
                holder.showPageError()
            }
        }
    }

    override fun onViewRecycled(holder: PdfPageViewHolder) {
        holder.renderJob?.cancel()
        holder.binding.pageImageView.setImageDrawable(null)
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = totalPages

    override fun getItemId(position: Int): Long = position.toLong()

    fun setDocument(document: PdfDocumentController) {
        this.document = document
        totalPages = document.pageCount
        notifyDataSetChanged()
    }

    fun clearDocument() {
        document = null
        totalPages = 0
        notifyDataSetChanged()
    }

    class PdfPageViewHolder(val binding: ItemPdfPageBinding) : RecyclerView.ViewHolder(binding.root) {
        var renderJob: Job? = null

        fun showLoading() {
            binding.pageImageView.setImageDrawable(null)
            binding.pageProgress.isVisible = true
            binding.pageErrorText.isVisible = false
        }

        fun showPage(bitmap: Bitmap) {
            binding.pageImageView.setImageBitmap(bitmap)
            binding.pageProgress.isVisible = false
            binding.pageErrorText.isVisible = false
        }

        fun showPageError() {
            binding.pageImageView.setImageDrawable(null)
            binding.pageProgress.isVisible = false
            binding.pageErrorText.isVisible = true
        }
    }
}
