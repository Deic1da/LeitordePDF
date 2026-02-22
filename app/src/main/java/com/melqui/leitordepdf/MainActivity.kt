package com.melqui.leitordepdf

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.GestureDetectorCompat
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.melqui.leitordepdf.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var recentAdapter: PdfListAdapter
    private lateinit var allPdfAdapter: PdfListAdapter
    private lateinit var recentStore: RecentPdfStore

    private var currentTab: LibraryTab = LibraryTab.RECENTS
    private var recentItems: List<PdfListItem> = emptyList()
    private var allPdfItems: List<PdfListItem> = emptyList()
    private var loadJob: Job? = null
    private var permissionDialogShown = false
    private lateinit var tabSwipeDetector: GestureDetectorCompat

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                refreshLibrary(showLoadingBar = true)
            } else {
                renderCurrentTab()
            }
        }

    private val manageAllFilesLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshLibrary(showLoadingBar = true)
            if (!hasStorageAccessForPdfListing()) {
                maybePromptForStorageAccess()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false

        setSupportActionBar(binding.toolbar)
        recentStore = RecentPdfStore(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))

        setupLists()
        setupTabs()
        setupRefreshActions()
        setupTabSwipeGesture()
    }

    override fun onResume() {
        super.onResume()
        permissionDialogShown = false
        refreshLibrary(showLoadingBar = false)
        maybePromptForStorageAccess()
    }

    private fun setupLists() {
        recentAdapter = PdfListAdapter { item ->
            openReader(item)
        }
        allPdfAdapter = PdfListAdapter { item ->
            openReader(item)
        }
        binding.recentRecyclerView.adapter = recentAdapter
        binding.allPdfRecyclerView.adapter = allPdfAdapter
    }

    private fun setupTabs() {
        binding.libraryTabLayout.removeAllTabs()
        binding.libraryTabLayout.addTab(
            binding.libraryTabLayout.newTab().setText(R.string.recent_files),
            true
        )
        binding.libraryTabLayout.addTab(
            binding.libraryTabLayout.newTab().setText(R.string.all_pdfs),
            false
        )
        binding.libraryTabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = when (tab.position) {
                    TAB_RECENTS -> LibraryTab.RECENTS
                    TAB_ALL_PDFS -> LibraryTab.ALL_PDFS
                    else -> currentTab
                }
                renderCurrentTab()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) {
                binding.swipeRefreshLayout.isRefreshing = true
                refreshLibrary(showLoadingBar = false)
            }
        })
        binding.libraryTabLayout.getTabAt(TAB_RECENTS)?.select()
    }

    private fun setupTabSwipeGesture() {
        tabSwipeDetector = GestureDetectorCompat(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (e1 == null) return false
                val diffX = e2.x - e1.x
                val diffY = e2.y - e1.y
                if (kotlin.math.abs(diffX) <= kotlin.math.abs(diffY)) return false
                if (kotlin.math.abs(diffX) < TAB_SWIPE_THRESHOLD_PX) return false

                if (diffX < 0) {
                    selectTab(TAB_ALL_PDFS)
                } else {
                    selectTab(TAB_RECENTS)
                }
                return true
            }
        })

        val swipeTouchListener = android.view.View.OnTouchListener { _, event ->
            tabSwipeDetector.onTouchEvent(event)
            false
        }
        binding.swipeRefreshLayout.setOnTouchListener(swipeTouchListener)
        binding.recentRecyclerView.setOnTouchListener(swipeTouchListener)
        binding.allPdfRecyclerView.setOnTouchListener(swipeTouchListener)
    }

    private fun selectTab(position: Int) {
        val currentPosition = binding.libraryTabLayout.selectedTabPosition
        if (currentPosition == position) return
        binding.libraryTabLayout.getTabAt(position)?.select()
    }

    private fun setupRefreshActions() {
        binding.swipeRefreshLayout.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.accent_blue),
            ContextCompat.getColor(this, R.color.text_primary)
        )
        binding.swipeRefreshLayout.setOnRefreshListener {
            refreshLibrary(showLoadingBar = false)
            maybePromptForStorageAccess()
        }
        binding.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_refresh -> {
                    refreshLibrary(showLoadingBar = true)
                    maybePromptForStorageAccess()
                    true
                }
                else -> false
            }
        }
    }

    private fun refreshLibrary(showLoadingBar: Boolean) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            if (showLoadingBar) {
                binding.loadingBar.isVisible = true
            }

            val hasAccess = hasStorageAccessForPdfListing()
            val newRecentItems = withContext(Dispatchers.IO) { loadRecentItems() }
            val newAllPdfItems = if (hasAccess) {
                withContext(Dispatchers.IO) { queryAllPdfs() }
            } else {
                emptyList()
            }

            recentItems = newRecentItems
            allPdfItems = newAllPdfItems
            recentAdapter.submitList(recentItems)
            allPdfAdapter.submitList(allPdfItems)

            binding.loadingBar.isVisible = false
            binding.swipeRefreshLayout.isRefreshing = false
            renderCurrentTab()
        }
    }

    private fun renderCurrentTab() {
        val showingRecents = currentTab == LibraryTab.RECENTS
        val activeItems = if (showingRecents) recentItems else allPdfItems

        binding.recentRecyclerView.isVisible = showingRecents
        binding.allPdfRecyclerView.isVisible = !showingRecents

        if (activeItems.isEmpty()) {
            binding.emptyStateText.isVisible = true
            binding.emptyStateText.text = if (showingRecents) {
                getString(R.string.no_recent_files)
            } else {
                if (hasStorageAccessForPdfListing()) {
                    getString(R.string.no_pdfs_found)
                } else {
                    getString(R.string.all_files_permission_needed)
                }
            }
            if (showingRecents) {
                binding.recentRecyclerView.isVisible = false
            } else {
                binding.allPdfRecyclerView.isVisible = false
            }
        } else {
            binding.emptyStateText.isVisible = false
        }
    }

    private fun maybePromptForStorageAccess() {
        if (hasStorageAccessForPdfListing()) {
            permissionDialogShown = false
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (permissionDialogShown) return
            permissionDialogShown = true
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.storage_access_title)
                .setMessage(R.string.storage_access_message)
                .setCancelable(false)
                .setPositiveButton(R.string.go_to_settings) { _, _ ->
                    openManageAllFilesSettings()
                }
                .setNegativeButton(R.string.not_now, null)
                .show()
        } else {
            storagePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun openManageAllFilesSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        val safeIntent = if (intent.resolveActivity(packageManager) != null) {
            intent
        } else {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
        manageAllFilesLauncher.launch(safeIntent)
    }

    private fun hasStorageAccessForPdfListing(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun loadRecentItems(): List<PdfListItem> {
        val formatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        return recentStore.getAll()
            .sortedByDescending { it.lastOpenedAt }
            .map {
                PdfListItem(
                    uri = it.uri,
                    displayName = it.displayName,
                    secondaryText = getString(
                        R.string.recent_opened_at,
                        formatter.format(Date(it.lastOpenedAt))
                    )
                )
            }
    }

    private fun queryAllPdfs(): List<PdfListItem> {
        return runCatching {
            val candidates = linkedMapOf<String, PdfCandidate>()
            collectFromMediaStore().forEach { candidate ->
                candidates[candidate.uniqueKey] = candidate
            }
            collectFromFileSystem().forEach { candidate ->
                candidates[candidate.uniqueKey] = candidate
            }

            val sortedCandidates = candidates.values.sortedByDescending { it.modifiedAtMillis }
            val formatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            sortedCandidates.map { candidate ->
                PdfListItem(
                    uri = candidate.uri,
                    displayName = candidate.displayName,
                    secondaryText = getString(
                        R.string.file_modified_at,
                        formatter.format(Date(candidate.modifiedAtMillis))
                    )
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun collectFromMediaStore(): List<PdfCandidate> {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        val selection =
            "(${MediaStore.Files.FileColumns.MIME_TYPE}=? OR LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE ?)"
        val selectionArgs = arrayOf("application/pdf", "%.pdf")
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        val result = mutableListOf<PdfCandidate>()

        contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val displayName = cursor.getString(nameColumn).orEmpty().ifBlank {
                    getString(R.string.unknown_pdf_name)
                }
                val modifiedSeconds = cursor.getLong(dateColumn)
                val modifiedAtMillis = modifiedSeconds * 1000L
                val fileUri = ContentUris.withAppendedId(collection, id)

                result.add(
                    PdfCandidate(
                        uri = fileUri.toString(),
                        displayName = displayName,
                        modifiedAtMillis = modifiedAtMillis
                    )
                )
            }
        }

        return result
    }

    private fun collectFromFileSystem(): List<PdfCandidate> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            return emptyList()
        }

        val rootDir = Environment.getExternalStorageDirectory() ?: return emptyList()
        if (!rootDir.exists()) return emptyList()

        val result = mutableListOf<PdfCandidate>()
        val maxFilesToScan = 40_000
        var scannedCount = 0

        for (file in rootDir.walkTopDown().onEnter { dir ->
            val relative = dir.relativeToOrNull(rootDir)?.path?.replace('\\', '/') ?: ""
            val isRestricted = relative.startsWith("Android/data") || relative.startsWith("Android/obb")
            !isRestricted
        }) {
            if (scannedCount >= maxFilesToScan) break
            scannedCount++
            if (file.isFile && file.extension.equals("pdf", ignoreCase = true)) {
                result.add(
                    PdfCandidate(
                        uri = Uri.fromFile(file).toString(),
                        displayName = file.name.ifBlank { getString(R.string.unknown_pdf_name) },
                        modifiedAtMillis = file.lastModified()
                    )
                )
            }
        }

        return result
    }

    private fun openReader(item: PdfListItem) {
        val intent = Intent(this, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_PDF_URI, item.uri)
            .putExtra(ReaderActivity.EXTRA_PDF_NAME, item.displayName)
        startActivity(intent)
    }

    companion object {
        private const val PREFS_NAME = "pdf_reader_prefs"
        private const val TAB_RECENTS = 0
        private const val TAB_ALL_PDFS = 1
        private const val TAB_SWIPE_THRESHOLD_PX = 90
    }

    private enum class LibraryTab {
        RECENTS,
        ALL_PDFS
    }

    private data class PdfCandidate(
        val uri: String,
        val displayName: String,
        val modifiedAtMillis: Long
    ) {
        val uniqueKey: String
            get() = "$displayName|$modifiedAtMillis"
    }
}
