package com.melqui.leitordepdf

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.melqui.leitordepdf.databinding.ItemPdfFileBinding

class PdfListAdapter(
    private val onItemClicked: (PdfListItem) -> Unit
) : RecyclerView.Adapter<PdfListAdapter.PdfListViewHolder>() {

    private val items = mutableListOf<PdfListItem>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PdfListViewHolder {
        val binding = ItemPdfFileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PdfListViewHolder(binding, onItemClicked)
    }

    override fun onBindViewHolder(holder: PdfListViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun submitList(newItems: List<PdfListItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    class PdfListViewHolder(
        private val binding: ItemPdfFileBinding,
        private val onItemClicked: (PdfListItem) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: PdfListItem) {
            binding.fileNameText.text = item.displayName
            binding.fileMetaText.text = item.secondaryText
            binding.root.setOnClickListener { onItemClicked(item) }
        }
    }
}
