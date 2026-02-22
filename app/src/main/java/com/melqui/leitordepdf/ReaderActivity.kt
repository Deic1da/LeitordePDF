package com.melqui.leitordepdf

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melqui.leitordepdf.databinding.ActivityReaderBinding
import com.melqui.leitordepdf.databinding.DialogGoToPageBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private lateinit var pageAdapter: PdfPageAdapter
    private lateinit var recentStore: RecentPdfStore
    private lateinit var pageLayoutManager: LinearLayoutManager

    private var documentController: PdfDocumentController? = null
    private var currentPdfUri: Uri? = null
    private var currentPage = 1
    private var totalPages = 0
    private var currentPdfName = ""
    private val bubbleTopOffsetDp = 12f
    private val bubbleBottomOffsetDp = 12f
    private val bubbleInterpolator = DecelerateInterpolator()
    private var isDraggingPageBubble = false
    private var bubbleLongPressTriggered = false
    private var bubbleTouchOffsetY = 0f
    private var bubbleDownRawY = 0f
    private var bubbleLongPressRunnable: Runnable? = null
    private var isShareActionEnabled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayShowTitleEnabled(false)
        binding.toolbar.setNavigationOnClickListener { finish() }

        recentStore = RecentPdfStore(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))
        setupPdfList()
        binding.currentPageBubble.setOnClickListener { showGoToPageDialog() }
        binding.currentPageBubble.setOnTouchListener(::handlePageBubbleTouch)
        binding.readerContentFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePageBubblePosition(animate = false)
        }
        showEmptyState()

        val incomingUri = extractIncomingPdfUri(intent)
        if (incomingUri == null) {
            showError(getString(R.string.error_open_pdf_with_reason, getString(R.string.error_unknown)))
            return
        }
        val extraName = intent.getStringExtra(EXTRA_PDF_NAME).orEmpty()
        val fileName = extraName.ifBlank { resolveDisplayName(incomingUri) }
        loadPdf(incomingUri, fileName)
    }

    override fun onDestroy() {
        pageAdapter.clearDocument()
        documentController?.close()
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_reader, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_share_pdf)?.let { item ->
            item.isEnabled = isShareActionEnabled
            item.icon?.alpha = if (isShareActionEnabled) 255 else 110
        }
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_share_pdf -> {
                shareCurrentPdf()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun setupPdfList() {
        pageAdapter = PdfPageAdapter(lifecycleScope)
        pageLayoutManager = LinearLayoutManager(this)
        binding.pdfRecyclerView.layoutManager = pageLayoutManager
        binding.pdfRecyclerView.adapter = pageAdapter
        binding.pdfRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                updateCurrentPageFromScroll()
            }
        })
    }

    private fun loadPdf(uri: Uri, fallbackName: String) {
        lifecycleScope.launch {
            showLoading()
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val result = runCatching {
                withContext(Dispatchers.IO) {
                    PdfDocumentController.open(contentResolver, cacheDir, uri)
                }
            }

            result.onSuccess { controller ->
                documentController?.close()
                documentController = controller
                currentPdfUri = uri
                totalPages = controller.pageCount
                currentPage = 1
                currentPdfName = fallbackName.ifBlank { getString(R.string.unknown_pdf_name) }

                pageAdapter.setDocument(controller)
                binding.pdfRecyclerView.scrollToPosition(0)
                recentStore.addOrUpdate(uri.toString(), currentPdfName)
                showDocument()
            }.onFailure { error ->
                showError(
                    getString(
                        R.string.error_open_pdf_with_reason,
                        error.message ?: getString(R.string.error_unknown)
                    )
                )
            }
        }
    }

    private fun showLoading() {
        binding.loadingBar.isVisible = true
        binding.pdfRecyclerView.isVisible = false
        binding.emptyStateContainer.isVisible = false
        binding.errorText.isVisible = false
        binding.currentPageBubble.isVisible = false
        setShareEnabled(false)
    }

    private fun showDocument() {
        binding.loadingBar.isVisible = false
        binding.pdfRecyclerView.isVisible = true
        binding.emptyStateContainer.isVisible = false
        binding.errorText.isVisible = false
        binding.currentPageBubble.isVisible = true
        updateCurrentPageLabel(currentPage, animateBubble = false)
        binding.currentPageBubble.post { updatePageBubblePosition(animate = false) }
        setShareEnabled(true)
        binding.toolbar.title = currentPdfName
    }

    private fun showError(message: String) {
        binding.loadingBar.isVisible = false
        binding.pdfRecyclerView.isVisible = false
        binding.emptyStateContainer.isVisible = false
        binding.errorText.isVisible = true
        binding.currentPageBubble.isVisible = false
        binding.errorText.text = message
        setShareEnabled(false)
        binding.toolbar.title = getString(R.string.app_name)
    }

    private fun showEmptyState() {
        binding.loadingBar.isVisible = false
        binding.pdfRecyclerView.isVisible = false
        binding.emptyStateContainer.isVisible = true
        binding.errorText.isVisible = false
        binding.currentPageBubble.isVisible = false
        setShareEnabled(false)
        binding.toolbar.title = getString(R.string.app_name)
    }

    private fun setShareEnabled(enabled: Boolean) {
        isShareActionEnabled = enabled
        invalidateOptionsMenu()
    }

    private fun updateCurrentPageFromScroll() {
        if (isDraggingPageBubble) return
        if (totalPages == 0) return
        val position = pageLayoutManager.findFirstVisibleItemPosition()
        if (position != RecyclerView.NO_POSITION) {
            val page = position + 1
            if (page != currentPage) {
                updateCurrentPageLabel(page, animateBubble = false)
            } else {
                updatePageBubblePosition(animate = false)
            }
        }
    }

    private fun updateCurrentPageLabel(page: Int, animateBubble: Boolean = true) {
        currentPage = page.coerceIn(1, totalPages.coerceAtLeast(1))
        binding.currentPageBubble.text = getString(R.string.current_page_fraction, currentPage, totalPages)
        updatePageBubblePosition(animate = animateBubble)
    }

    private fun updatePageBubblePosition(animate: Boolean) {
        if (!binding.currentPageBubble.isVisible) return
        if (totalPages <= 0) return
        if (isDraggingPageBubble) return
        val containerHeight = binding.readerContentFrame.height
        val bubbleHeight = binding.currentPageBubble.height
        if (containerHeight <= 0 || bubbleHeight <= 0) return

        val minY = dpToPx(bubbleTopOffsetDp)
        val maxY = (containerHeight - bubbleHeight - dpToPx(bubbleBottomOffsetDp)).coerceAtLeast(minY)
        val progress = calculateScrollProgress()
        val targetY = minY + (maxY - minY) * progress

        if (animate) {
            binding.currentPageBubble.animate()
                .translationY(targetY)
                .setDuration(140L)
                .setInterpolator(bubbleInterpolator)
                .start()
        } else {
            binding.currentPageBubble.animate().cancel()
            binding.currentPageBubble.translationY = targetY
        }
    }

    private fun calculateScrollProgress(): Float {
        val range = binding.pdfRecyclerView.computeVerticalScrollRange()
        val extent = binding.pdfRecyclerView.computeVerticalScrollExtent()
        val offset = binding.pdfRecyclerView.computeVerticalScrollOffset()
        val maxOffset = (range - extent).coerceAtLeast(0)
        if (maxOffset > 0) {
            return (offset.toFloat() / maxOffset.toFloat()).coerceIn(0f, 1f)
        }

        if (totalPages <= 1) return 0f
        return ((currentPage - 1).toFloat() / (totalPages - 1).toFloat()).coerceIn(0f, 1f)
    }

    private fun dpToPx(dp: Float): Float {
        return dp * resources.displayMetrics.density
    }

    private fun showGoToPageDialog() {
        if (totalPages == 0) {
            Toast.makeText(this, getString(R.string.error_no_document_for_navigation), Toast.LENGTH_SHORT)
                .show()
            return
        }

        val dialogBinding = DialogGoToPageBinding.inflate(layoutInflater)
        dialogBinding.pageInputLayout.hint = getString(R.string.choose_page_hint, totalPages)
        dialogBinding.pageInputEditText.setText(currentPage.toString())
        dialogBinding.pageInputEditText.setSelection(dialogBinding.pageInputEditText.text?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_page_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.go_to_page, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            val actionColor = ContextCompat.getColor(this, R.color.accent_blue)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(actionColor)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(actionColor)

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val chosenPage = dialogBinding.pageInputEditText.text?.toString()?.trim()?.toIntOrNull()
                if (chosenPage == null || chosenPage !in 1..totalPages) {
                    dialogBinding.pageInputLayout.error =
                        getString(R.string.invalid_page_number, totalPages)
                } else {
                    dialogBinding.pageInputLayout.error = null
                    scrollToPage(chosenPage)
                    dialog.dismiss()
                }
            }
        }

        dialog.show()
    }

    private fun scrollToPage(page: Int) {
        val targetPosition = (page - 1).coerceIn(0, totalPages.coerceAtLeast(1) - 1)
        binding.pdfRecyclerView.stopScroll()
        pageLayoutManager.scrollToPositionWithOffset(targetPosition, 0)
        binding.pdfRecyclerView.post {
            pageLayoutManager.scrollToPositionWithOffset(targetPosition, 0)
            updateCurrentPageLabel(targetPosition + 1, animateBubble = true)
            binding.currentPageBubble.post { updatePageBubblePosition(animate = true) }
            binding.pdfRecyclerView.postDelayed({
                pageLayoutManager.scrollToPositionWithOffset(targetPosition, 0)
                updateCurrentPageLabel(targetPosition + 1, animateBubble = false)
            }, 120L)
        }
    }

    private fun handlePageBubbleTouch(view: android.view.View, event: MotionEvent): Boolean {
        if (totalPages <= 0) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                bubbleDownRawY = event.rawY
                bubbleLongPressTriggered = false
                bubbleLongPressRunnable?.let { view.removeCallbacks(it) }
                bubbleLongPressRunnable = Runnable {
                    bubbleLongPressTriggered = true
                    isDraggingPageBubble = true
                    bubbleTouchOffsetY = calculateBubbleTouchOffset(bubbleDownRawY)
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }.also { runnable ->
                    view.postDelayed(runnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!bubbleLongPressTriggered) return true
                handleBubbleDrag(event.rawY)
                return true
            }
            MotionEvent.ACTION_UP -> {
                bubbleLongPressRunnable?.let { view.removeCallbacks(it) }
                if (bubbleLongPressTriggered) {
                    isDraggingPageBubble = false
                    updatePageBubblePosition(animate = true)
                } else {
                    view.performClick()
                }
                bubbleLongPressTriggered = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                bubbleLongPressRunnable?.let { view.removeCallbacks(it) }
                if (bubbleLongPressTriggered) {
                    isDraggingPageBubble = false
                    updatePageBubblePosition(animate = true)
                }
                bubbleLongPressTriggered = false
                return true
            }
            else -> return false
        }
    }

    private fun calculateBubbleTouchOffset(rawY: Float): Float {
        val bubbleLocation = IntArray(2)
        binding.currentPageBubble.getLocationOnScreen(bubbleLocation)
        return rawY - bubbleLocation[1].toFloat()
    }

    private fun handleBubbleDrag(rawY: Float) {
        val containerHeight = binding.readerContentFrame.height
        val bubbleHeight = binding.currentPageBubble.height
        if (containerHeight <= 0 || bubbleHeight <= 0) return

        val containerLocation = IntArray(2)
        binding.readerContentFrame.getLocationOnScreen(containerLocation)

        val minY = dpToPx(bubbleTopOffsetDp)
        val maxY = (containerHeight - bubbleHeight - dpToPx(bubbleBottomOffsetDp)).coerceAtLeast(minY)
        val desiredTop = rawY - containerLocation[1].toFloat() - bubbleTouchOffsetY
        val clampedTop = desiredTop.coerceIn(minY, maxY)
        binding.currentPageBubble.translationY = clampedTop

        val progress = if (maxY > minY) {
            ((clampedTop - minY) / (maxY - minY)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val targetPage = (progress * (totalPages - 1)).roundToInt() + 1
        val safePage = targetPage.coerceIn(1, totalPages)
        if (safePage != currentPage) {
            scrollToPageDuringDrag(safePage)
        }
    }

    private fun scrollToPageDuringDrag(page: Int) {
        val targetPosition = (page - 1).coerceIn(0, totalPages.coerceAtLeast(1) - 1)
        binding.pdfRecyclerView.stopScroll()
        pageLayoutManager.scrollToPositionWithOffset(targetPosition, 0)
        updateCurrentPageLabel(targetPosition + 1, animateBubble = false)
    }

    private fun shareCurrentPdf() {
        val uri = currentPdfUri
        if (uri == null) {
            Toast.makeText(this, getString(R.string.error_no_document_for_share), Toast.LENGTH_SHORT).show()
            return
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, "PDF", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_pdf_chooser)))
    }

    private fun extractIncomingPdfUri(sourceIntent: Intent): Uri? {
        sourceIntent.getStringExtra(EXTRA_PDF_URI)?.takeIf { it.isNotBlank() }?.let {
            return Uri.parse(it)
        }
        sourceIntent.data?.let { return it }
        sourceIntent.clipData?.let { clipData ->
            if (clipData.itemCount > 0) {
                clipData.getItemAt(0).uri?.let { return it }
            }
        }
        return null
    }

    private fun resolveDisplayName(uri: Uri): String {
        val fromQuery = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (columnIndex >= 0) cursor.getString(columnIndex) else null
                } else {
                    null
                }
            }

        return fromQuery
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown_pdf_name)
    }

    companion object {
        const val EXTRA_PDF_URI = "extra_pdf_uri"
        const val EXTRA_PDF_NAME = "extra_pdf_name"
        private const val PREFS_NAME = "pdf_reader_prefs"
    }
}
