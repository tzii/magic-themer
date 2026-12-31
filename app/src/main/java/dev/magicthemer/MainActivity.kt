package dev.magicthemer

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDialog
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.magicthemer.icons.AiIconPromptFormatter
import dev.magicthemer.icons.AppCategory
import dev.magicthemer.icons.BatchIconMatcher
import dev.magicthemer.icons.IconMapping
import dev.magicthemer.icons.IconPack
import dev.magicthemer.icons.IconPackRepository
import dev.magicthemer.icons.IconRequestFormatter
import dev.magicthemer.icons.IconSuggestion
import dev.magicthemer.icons.IconSuggestions
import dev.magicthemer.icons.PackData
import dev.magicthemer.icons.PackWallpaper
import dev.magicthemer.icons.SuggestionReason
import dev.magicthemer.theme.IconImageProcessor
import dev.magicthemer.theme.IconShapeStyle
import dev.magicthemer.theme.IconShaper
import dev.magicthemer.theme.PackUpdate
import dev.magicthemer.theme.ThemeArchive
import dev.magicthemer.theme.ThemeDocument
import dev.magicthemer.theme.ThemeDynamicAssets
import dev.magicthemer.theme.ThemeDynamicCalendar
import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportHistory
import dev.magicthemer.theme.ThemeExportRecord
import dev.magicthemer.theme.ThemeFallbackStyle
import dev.magicthemer.theme.ThemeFileInfo
import dev.magicthemer.theme.ThemeIdentity
import dev.magicthemer.theme.ThemeIcon
import dev.magicthemer.theme.ThemeMetadata
import dev.magicthemer.theme.ThemePreview
import dev.magicthemer.theme.SavedChoice
import dev.magicthemer.theme.SavedRecipe
import dev.magicthemer.theme.SavedTheme
import dev.magicthemer.theme.SavedThemeLibrary
import dev.magicthemer.theme.SpooledIcons
import dev.magicthemer.theme.SystemIconRecolor
import dev.magicthemer.theme.SystemIconStyle
import dev.magicthemer.ui.AiStyleSheetRenderer
import dev.magicthemer.ui.PackReviewDialog
import dev.magicthemer.ui.ReviewAction
import dev.magicthemer.ui.CustomIconImage
import dev.magicthemer.ui.WallpaperImage
import androidx.core.content.pm.PackageInfoCompat
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import dev.magicthemer.ui.SearchQuery
import dev.magicthemer.ui.SearchText
import dev.magicthemer.ui.ThemePreviewRenderer
import dev.magicthemer.ui.ThumbnailLoader
import dev.magicthemer.ui.VisualAdapter
import dev.magicthemer.ui.VisualItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** Offline icon-pack conversion and copy-based editing of ordinary local themes. */
class MainActivity : AppCompatActivity() {
    private sealed interface RenderCandidate {
        val packageName: String
        val artworkKey: String

        data class PackIcon(val data: PackData, val mapping: IconMapping) : RenderCandidate {
            override val packageName: String get() = mapping.packageName
            override val artworkKey: String get() = "${data.pack.packageName}:${mapping.drawableName}"
        }

        data class CustomImage(override val packageName: String, val fileName: String) : RenderCandidate {
            override val artworkKey: String get() = "custom:$fileName"
        }

        /** The phone's own icon in a light or dark version; [pack] stands in when it can't be read. */
        data class SystemIcon(override val packageName: String, val style: SystemIconStyle, val pack: PackIcon?) : RenderCandidate {
            override val artworkKey: String get() = "system:$packageName"
        }

        /** A previous choice with no new pack match. */
        data class SavedIcon(override val packageName: String) : RenderCandidate {
            override val artworkKey: String get() = "saved:$packageName"
        }

        /** An opened theme's own icon, which a new shape has to redraw. */
        data class KeptIcon(override val packageName: String) : RenderCandidate {
            override val artworkKey: String get() = "theme:$packageName"
        }
    }
    private data class AppIconState(
        val imageKey: String, val status: String, val needsIcon: Boolean = false, val customized: Boolean = false,
        val unthemeable: Boolean = false,
    )
    private val vm by lazy { ViewModelProvider(this)[MainViewModel::class.java] }
    private val worker get() = vm.worker
    private var taskMarked: Boolean
        get() = vm.state.taskMarked
        set(value) { vm.updateState { it.copy(taskMarked = value) } }
    private val handler get() = vm.mainHandler
    private val repository get() = vm.repository
    private val preferences get() = vm.preferences
    // Active sessions must survive Android's cache eviction under disk pressure.
    private val themeWorkDir get() = vm.themeWorkDir
    private val exportHistory get() = vm.exportHistory
    private val savedThemes get() = vm.savedThemes
    private val saveFolder get() = vm.saveFolder
    private val themeCopies get() = vm.themeCopies
    private val recovery get() = vm.recovery
    private val wallpaperDir get() = vm.wallpaperDir
    private val savedPreviewDir get() = vm.savedPreviewDir
    private val customIconsDir get() = vm.customIconsDir
    private val loadedPacks get() = vm.loadedPacks
    private val suggestionIndexes get() = vm.suggestionIndexes
    private val iconSearchIndexes get() = vm.iconSearchIndexes
    /** Main thread only: normalized labels and package names reused across keystrokes. */
    private val searchTexts = HashMap<String, SearchText>()
    private val failedIcons get() = vm.failedIcons
    private val thumbnails by lazy { ThumbnailLoader(::renderThumbnail) }
    private var packs: List<IconPack>
        get() = vm.packs
        set(value) { vm.packs = value }
    private var apps: List<ApplicationTarget>
        get() = vm.apps
        set(value) { vm.apps = value }
    private var installedPackages: Set<String>
        get() = vm.installedPackages
        set(value) { vm.installedPackages = value }
    private var selectedPackPackages: Set<String>
        get() = vm.selectedPackPackages
        set(value) { vm.selectedPackPackages = value }
    private var document: ThemeDocument?
        get() = vm.document
        set(value) { vm.document = value }
    private var packData: PackData?
        get() = vm.packData
        set(value) { vm.packData = value }
    private var appliedPack: PackData?
        get() = vm.appliedPack
        set(value) { vm.appliedPack = value }
    private val choices get() = vm.choices
    private val removedPackages get() = vm.removedPackages
    private val importedCustomizations get() = vm.importedCustomizations
    private var importedHistoryMatched: Boolean
        get() = vm.importedHistoryMatched
        set(value) { vm.importedHistoryMatched = value }
    private var busy: Boolean
        get() = vm.state.busy
        set(value) { vm.updateState { it.copy(busy = value) } }
    private var ready = false
    private var initialized: Boolean
        get() = vm.state.initialized
        set(value) { vm.updateState { it.copy(initialized = value) } }
    private var deferredDocumentResult: MainViewModel.DocumentResult?
        get() = vm.deferredDocumentResult
        set(value) { vm.deferredDocumentResult = value }
    private var revision: Long
        get() = vm.state.revision
        set(value) { vm.updateState { it.copy(revision = value) } }
    private var extension: String
        get() = vm.extension
        set(value) { vm.extension = value }
    private var pendingExport: String?
        get() = vm.pendingExport
        set(value) { vm.pendingExport = value }
    private var pendingReport: String
        get() = vm.pendingReport
        set(value) { vm.pendingReport = value }
    /** Suggested filename of an export whose save picker waits for the app to return to the foreground. */
    private var pendingPickerName: String?
        get() = vm.pendingPickerName
        set(value) { vm.pendingPickerName = value }
    /** The chosen wallpaper's JPEG in [wallpaperDir], or null to leave the phone's wallpaper alone. */
    private var wallpaperFile: String?
        get() = vm.wallpaperFile
        set(value) { vm.wallpaperFile = value }
    private var iconShape: IconShapeStyle
        get() = vm.iconShape
        set(value) { vm.iconShape = value }
    private var systemIcons: SystemIconStyle
        get() = vm.systemIcons
        set(value) { vm.systemIcons = value }
    private var wallpaperLabel: String
        get() = vm.wallpaperLabel
        set(value) { vm.wallpaperLabel = value }
    private var selectedTab: Int
        get() = vm.selectedTab
        set(value) { vm.selectedTab = value }
    private var appFilter: Int
        get() = vm.appFilter
        set(value) { vm.appFilter = value }
    /** Show each app's own artwork rather than the icon of the theme applied on this phone. */
    private var originalIcons: Boolean
        get() = vm.originalIcons
        set(value) { vm.originalIcons = value }
    private var typing = false
    private var activeCustomDialog: androidx.appcompat.app.AlertDialog? = null
    private lateinit var toolbar: MaterialToolbar
    private lateinit var appBar: AppBarLayout
    private lateinit var sourceArea: LinearLayout
    private lateinit var sourceButtons: LinearLayout
    private lateinit var changeSourceButton: MaterialButton
    private lateinit var footer: LinearLayout
    private lateinit var choosePackButton: MaterialButton
    private lateinit var importButton: MaterialButton
    private lateinit var saveButton: MaterialButton
    private lateinit var applyPackButton: MaterialButton
    private lateinit var needsIconActionsScroll: HorizontalScrollView
    private lateinit var batchAiButton: MaterialButton
    private lateinit var importImagesButton: MaterialButton
    private lateinit var importAiGridButton: MaterialButton
    private lateinit var shareRequestButton: MaterialButton
    private lateinit var sourceIcon: ImageView
    private lateinit var sourceTitle: TextView
    private lateinit var sourceSubtitle: TextView
    private lateinit var status: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var tabs: TabLayout
    private lateinit var pages: List<View>
    private lateinit var appSearch: TextInputEditText
    private lateinit var iconSearch: TextInputEditText
    private lateinit var appSummary: TextView
    private lateinit var originalIconsSwitch: MaterialSwitch
    private lateinit var appFilters: ChipGroup
    private lateinit var allAppsChip: Chip
    private lateinit var missingAppsChip: Chip
    private lateinit var customizedAppsChip: Chip
    private lateinit var unthemeableAppsChip: Chip
    private lateinit var iconSummary: TextView
    private lateinit var appAdapter: VisualAdapter
    private lateinit var appList: RecyclerView
    private lateinit var iconList: RecyclerView
    private lateinit var iconAdapter: VisualAdapter
    private lateinit var titleInput: TextInputEditText
    private lateinit var designerInput: TextInputEditText
    private lateinit var briefInput: TextInputEditText
    private lateinit var wholePack: MaterialSwitch
    private lateinit var shapePreview: LinearLayout
    private lateinit var shapeChips: ChipGroup
    private lateinit var shapeControls: LinearLayout
    private lateinit var roundnessLabel: TextView
    private lateinit var roundnessSlider: Slider
    private lateinit var honorSlider: MaterialSwitch
    private lateinit var systemIconsLabel: TextView
    private lateinit var systemIconsChips: ChipGroup
    private lateinit var systemIconsNote: TextView
    private lateinit var styleUnmatched: MaterialSwitch
    private lateinit var styleUnmatchedNote: TextView
    private lateinit var liveCalendar: MaterialSwitch
    private lateinit var liveCalendarNote: TextView
    private lateinit var replaceIcons: MaterialSwitch
    private lateinit var replaceNote: TextView
    private lateinit var repairCompatibility: MaterialSwitch
    private lateinit var repairNote: TextView
    private lateinit var refreshPreview: MaterialSwitch
    private lateinit var refreshPreviewNote: TextView
    private lateinit var formatInput: MaterialAutoCompleteTextView
    private lateinit var wallpaperImage: ImageView
    private lateinit var wallpaperSummary: TextView
    private var reviewDialog: AppCompatDialog? = null
    private lateinit var wallpaperChoose: MaterialButton
    private lateinit var wallpaperRemove: MaterialButton

    private fun formatLabels(): List<String> = listOf(getString(R.string.format_hnt), getString(R.string.format_hwt))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val retainedSession = vm.state.initialized || vm.state.busy
        if (!retainedSession) {
            pendingExport = savedInstanceState?.getString("pendingExport") ?: preferences.getString("pendingExport", null)
            pendingReport = savedInstanceState?.getString("pendingReport") ?: preferences.getString("pendingReport", "").orEmpty()
            // Survives process death too, so a picker blocked in the background still opens on return.
            pendingPickerName = savedInstanceState?.getString("pendingPickerName") ?: preferences.getString("pendingPickerName", null)
            vm.pendingReplacements = readReplacements(preferences.getString("pendingReplacements", null))
            vm.sourceUri = preferences.getString("sourceUri", null)
            vm.recipeId = preferences.getString("recipeId", null)
            vm.copyOnly = preferences.getBoolean("copyOnly", false)
            selectedTab = savedInstanceState?.getInt("tab") ?: preferences.getInt("tab", 0)
            appFilter = savedInstanceState?.getInt("appFilter") ?: preferences.getInt("appFilter", FILTER_ALL)
            originalIcons = savedInstanceState?.getBoolean("originalIcons") ?: preferences.getBoolean("originalIcons", false)
            extension = savedInstanceState?.getString("extension") ?: preferences.getString("extension", "hnt") ?: "hnt"
            iconShape = IconShapeStyle.parse(preferences.getString("iconShape", null))
            systemIcons = SystemIconStyle.parse(preferences.getString("systemIcons", null))
            wallpaperFile = preferences.getString("wallpaperFile", null)?.takeIf(::isPrivateName)
            wallpaperLabel = preferences.getString("wallpaperLabel", "").orEmpty()
            vm.pendingCustomIconPackage = savedInstanceState?.getString("pendingCustomIconPackage") ?: preferences.getString("pendingCustomIconPackage", null)
            // A share that was still waiting for an export when Android closed the app.
            vm.pendingSharedImageUri = savedInstanceState?.getString("pendingSharedImageUri")
            vm.pendingSharedImageUris = savedInstanceState?.getStringArrayList("pendingSharedImageUris").orEmpty()
            vm.lastAiTargetPackage = savedInstanceState?.getString("lastAiTargetPackage") ?: preferences.getString("lastAiTargetPackage", null)
            vm.lastAiShareMode = savedInstanceState?.getString("lastAiShareMode") ?: preferences.getString("lastAiShareMode", "").orEmpty()
            vm.lastAiBatch = readAiBatch(savedInstanceState?.getString("lastAiBatch") ?: preferences.getString("lastAiBatch", null))
        }
        captureSharedImageIntent(intent, fromCreate = true, restored = savedInstanceState != null)
        if (savedInstanceState?.containsKey("documentRequest") == true) {
            val savedUris = savedInstanceState.getStringArrayList("documentUris")?.toList().orEmpty()
            val savedUri = savedInstanceState.getString("documentUri")
            deferredDocumentResult = MainViewModel.DocumentResult(
                savedInstanceState.getInt("documentRequest"),
                savedInstanceState.getInt("documentResult"),
                savedUri,
                if (savedUris.isNotEmpty()) savedUris else listOfNotNull(savedUri),
            )
        }
        buildUi(savedInstanceState)
        ready = true
        vm.attach(this)
        if (retainedSession) {
            // Recreated after a configuration change (dark mode, fold/unfold, font scale, locale):
            // keep the retained state and any running export uninterrupted.
            val currentState = vm.state
            progress.visibility = if (currentState.busy) View.VISIBLE else View.GONE
            if (currentState.statusMessage.isNotBlank()) status.text = currentState.statusMessage
            refreshUi()
            updateControls()
            if (initialized && !busy) {
                deferredDocumentResult?.let { result -> deferredDocumentResult = null; handleDocumentResult(result) }
                val replacePrompt = vm.pendingReplacePrompt
                val namePrompt = vm.pendingNamePrompt
                if (vm.pendingReview != null) showPackReview(checkNotNull(vm.pendingReview))
                else if (replacePrompt != null) showReplacePrompt(replacePrompt)
                else if (namePrompt != null) showNamePrompt(namePrompt)
                else if (pendingPickerName != null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) launchSavePicker()
                else if (vm.pendingCustomDialog != null) restorePendingCustomDialog()
                else consumePendingSharedImageIfReady()
            }
        } else {
            val source = savedInstanceState?.getString("source") ?: preferences.getString("source", null)
            val pack = savedInstanceState?.getString("pack") ?: preferences.getString("pack", null)
            val applied = savedInstanceState?.getString("applied") ?: preferences.getString("applied", null)
            initialize(source, pack, applied)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureSharedImageIntent(intent, fromCreate = false)
        if (initialized && !busy) consumePendingSharedImageIfReady()
    }

    internal fun applyRetainedStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun buildUi(saved: Bundle?) {
        val frame = FrameLayout(this).apply { setBackgroundColor(color(com.google.android.material.R.attr.colorSurface)) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        frame.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        frame.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val wanted = minOf(right - left - frame.paddingLeft - frame.paddingRight, dp(1000))
                if (column.layoutParams.width != wanted && wanted > 0) column.layoutParams = (column.layoutParams as FrameLayout.LayoutParams).apply { width = wanted }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            setTyping(insets.isVisible(WindowInsetsCompat.Type.ime()))
            insets
        }
        toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.app_name)
            menu.add(0, MENU_NEW, 0, R.string.menu_new_theme)
            menu.add(0, MENU_OPEN, 1, R.string.menu_open_theme)
            menu.add(0, MENU_SAVED, 1, R.string.menu_saved_themes)
            menu.add(0, MENU_REFRESH, 2, R.string.menu_refresh_packs)
            menu.add(0, MENU_DETAILS, 3, R.string.menu_pack_details)
            menu.add(0, MENU_BATCH_AI, 4, R.string.menu_batch_ai)
            menu.add(0, MENU_IMPORT_AI_GRID, 5, R.string.menu_import_ai_grid).apply { isVisible = false }
            menu.add(0, MENU_IMPORT_IMAGES, 6, R.string.menu_import_images)
            menu.add(0, MENU_SHARE_REQUEST, 7, R.string.menu_share_request)
            menu.add(0, MENU_THEMES, 8, R.string.menu_open_themes)
            menu.add(0, MENU_HELP, 9, R.string.menu_how_to_apply)
            menu.add(0, MENU_REPORT, 10, R.string.menu_report_result)
            menu.add(0, MENU_SETTINGS, 11, R.string.menu_settings)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_NEW -> if (!busy) confirmDiscard(R.string.dialog_discard_new_message, ::newTheme)
                    MENU_OPEN -> if (!busy) confirmDiscard(R.string.dialog_discard_open_message, ::openThemePicker)
                    MENU_SAVED -> if (!busy) showSavedThemes()
                    MENU_REFRESH -> if (!busy) refreshPacks()
                    MENU_DETAILS -> showPackDetails()
                    MENU_BATCH_AI -> if (!busy) openBatchAiPicker()
                    MENU_IMPORT_AI_GRID -> if (!busy && vm.lastAiBatch != null) pickAiGridImage()
                    MENU_IMPORT_IMAGES -> if (!busy) pickMultipleCustomIcons()
                    MENU_SHARE_REQUEST -> if (!busy) shareIconRequest()
                    MENU_THEMES -> openThemes()
                    MENU_HELP -> showGuide()
                    MENU_REPORT -> if (!busy) showReportResultDialog()
                    MENU_SETTINGS -> showSettings()
                }
                true
            }
        }
        // The toolbar and source card scroll away with the lists; the tabs stay pinned.
        appBar = AppBarLayout(this).apply {
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface)); isLiftOnScroll = false; stateListAnimator = null; elevation = 0f
        }
        fun scrollsAway() = AppBarLayout.LayoutParams(-1, -2).apply {
            scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
        }
        appBar.addView(toolbar, scrollsAway().apply { height = dp(56) })
        sourceArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(4)) }
        // Shown until a source is chosen; afterwards the card changes the pack and the menu opens themes.
        sourceButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        choosePackButton = button(getString(R.string.action_choose_pack), tonal = true) { choosePack() }
        importButton = button(getString(R.string.action_open_hnt), outlined = true) { confirmDiscard(R.string.dialog_discard_open_message, ::openThemePicker) }
        sourceButtons.addView(choosePackButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        sourceButtons.addView(importButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        sourceArea.addView(sourceButtons, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        val card = MaterialCardView(this).apply {
            cardElevation = 0f; radius = dp(16).toFloat(); strokeWidth = 0
            setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
            setOnClickListener { if (!busy) choosePack() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(8), dp(8)) }
        sourceIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        row.addView(sourceIcon, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(14) })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sourceTitle = label(getString(R.string.source_choose_title), 16f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        sourceSubtitle = label(getString(R.string.source_choose_subtitle), 12f, muted = true).apply { maxLines = 2 }
        labels.addView(sourceTitle); labels.addView(sourceSubtitle)
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        changeSourceButton = button(getString(R.string.action_change), borderless = true) { choosePack() }
        row.addView(changeSourceButton, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(4) })
        card.addView(row)
        sourceArea.addView(card, LinearLayout.LayoutParams(-1, -2))
        appBar.addView(sourceArea, scrollsAway())
        tabs = TabLayout(this).apply {
            tabMode = TabLayout.MODE_FIXED
            addTab(newTab().setText(R.string.tab_apps))
            addTab(newTab().setText(R.string.tab_pack_icons))
            addTab(newTab().setText(R.string.tab_theme))
        }
        appBar.addView(tabs, AppBarLayout.LayoutParams(-1, dp(48)).apply { scrollFlags = 0 })
        val coordinator = CoordinatorLayout(this)
        coordinator.addView(appBar, CoordinatorLayout.LayoutParams(-1, -2))
        val body = FrameLayout(this)
        // Pages take focus when a search field clears it, so focus never jumps to another field.
        val appPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), 0); isFocusableInTouchMode = true }
        appSearch = searchField(appPage, getString(R.string.search_apps_hint))
        val filterScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        appFilters = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; isSingleLine = true; chipSpacingHorizontal = dp(8) }
        fun filterChip(value: String, filter: Int): Chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId(); text = value; isCheckable = true; isChecked = appFilter == filter
            setOnClickListener { appFilter = filter; updateAppList(); persist() }
        }
        allAppsChip = filterChip(getString(R.string.filter_all), FILTER_ALL)
        missingAppsChip = filterChip(getString(R.string.filter_needs_icon), FILTER_MISSING)
        customizedAppsChip = filterChip(getString(R.string.filter_customized), FILTER_CUSTOMIZED)
        unthemeableAppsChip = filterChip(getString(R.string.filter_unthemeable), FILTER_UNTHEMEABLE).apply { visibility = View.GONE }
        appFilters.addView(allAppsChip); appFilters.addView(missingAppsChip); appFilters.addView(customizedAppsChip)
        appFilters.addView(unthemeableAppsChip)
        filterScroll.addView(appFilters)
        appPage.addView(filterScroll, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        val summaryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        appSummary = label(getString(R.string.summary_finding_apps), 12f, muted = true)
        summaryRow.addView(appSummary, LinearLayout.LayoutParams(0, -2, 1f))
        // HONOR hands out the applied theme's icons, which hides which apps a custom theme already covers.
        originalIconsSwitch = MaterialSwitch(this).apply {
            setText(R.string.switch_original_icons); textSize = 12f; isChecked = originalIcons
            setOnCheckedChangeListener { _, checked -> originalIcons = checked; updateAppList(); if (ready) persist() }
        }
        summaryRow.addView(originalIconsSwitch, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
        appPage.addView(summaryRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        needsIconActionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
        }
        val needsIconActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        batchAiButton = button(getString(R.string.action_ask_ai_batch), tonal = true) { openBatchAiPicker() }
        importImagesButton = button(getString(R.string.action_import_images), tonal = true) { pickMultipleCustomIcons() }
        importAiGridButton = button(getString(R.string.action_import_ai_grid), outlined = true) { pickAiGridImage() }.apply {
            visibility = View.GONE
        }
        shareRequestButton = button(getString(R.string.action_share_icon_request), outlined = true) { shareIconRequest() }
        needsIconActionsRow.addView(batchAiButton, LinearLayout.LayoutParams(-2, -2))
        needsIconActionsRow.addView(importImagesButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        needsIconActionsRow.addView(importAiGridButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        needsIconActionsRow.addView(shareRequestButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        needsIconActionsScroll.addView(needsIconActionsRow)
        appPage.addView(needsIconActionsScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
        appAdapter = VisualAdapter(this, thumbnails, false) { item ->
            if (typing) hideKeyboard(appSearch)
            if (!busy) targets().firstOrNull { it.packageName == item.key }?.let { chooseIcon(it) }
        }
        appList = recycler(appAdapter, false)
        appPage.addView(appList, LinearLayout.LayoutParams(-1, 0, 1f))
        val iconPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), 0); isFocusableInTouchMode = true }
        iconSearch = searchField(iconPage, getString(R.string.search_pack_icons_hint))
        iconSummary = label(getString(R.string.icon_summary_empty), 12f, muted = true)
        iconPage.addView(iconSummary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(4); marginStart = dp(4) })
        iconAdapter = VisualAdapter(this, thumbnails, true) { item ->
            if (typing) hideKeyboard(iconSearch)
            if (!busy) packData?.let { previewIcon(it, item.key) }
        }
        iconList = recycler(iconAdapter, true)
        iconPage.addView(iconList, LinearLayout.LayoutParams(-1, 0, 1f))
        val themeScroll = NestedScrollView(this).apply { isFillViewport = true }
        val themePage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(16)) }
        themeScroll.addView(themePage)
        sectionHeading(themePage, getString(R.string.section_details))
        titleInput = editorField(themePage, getString(R.string.field_theme_name), 64, false).apply { setText(saved?.getString("title") ?: preferences.getString("title", DEFAULT_TITLE)) }
        designerInput = editorField(themePage, getString(R.string.field_designer), 128, false).apply { setText(saved?.getString("designer") ?: preferences.getString("designer", null) ?: defaultDesigner()) }
        briefInput = editorField(themePage, getString(R.string.field_description), 4096, true).apply { setText(saved?.getString("brief") ?: preferences.getString("brief", "")) }
        sectionHeading(themePage, getString(R.string.section_icons))
        wholePack = MaterialSwitch(this).apply {
            setText(R.string.switch_whole_pack)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("whole") ?: preferences.getBoolean("whole", true)
            setOnCheckedChangeListener { _, _ -> if (ready) { persist(); refreshUi() } }
        }
        themePage.addView(wholePack, LinearLayout.LayoutParams(-1, -2))
        themePage.addView(label(getString(R.string.note_whole_pack), 12f, muted = true))
        addShapeControls(themePage)
        addSystemIconControls(themePage)
        styleUnmatched = MaterialSwitch(this).apply {
            setText(R.string.switch_style_unmatched)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("styleUnmatched") ?: preferences.getBoolean("styleUnmatched", false)
            setOnCheckedChangeListener { _, _ -> if (ready) persist() }
        }
        themePage.addView(styleUnmatched, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        styleUnmatchedNote = label(getString(R.string.note_style_unmatched), 12f, muted = true)
        themePage.addView(styleUnmatchedNote)
        liveCalendar = MaterialSwitch(this).apply {
            setText(R.string.switch_live_calendar)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("liveCalendar") ?: preferences.getBoolean("liveCalendar", false)
            setOnCheckedChangeListener { _, _ -> if (ready) persist() }
        }
        themePage.addView(liveCalendar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        liveCalendarNote = label(getString(R.string.note_live_calendar), 12f, muted = true)
        themePage.addView(liveCalendarNote)
        applyPackButton = button(getString(R.string.action_apply_whole_pack), tonal = true) { applyWholePack() }
        themePage.addView(applyPackButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        replaceIcons = MaterialSwitch(this).apply {
            setText(R.string.switch_replace_icons)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("replace") ?: preferences.getBoolean("replace", false)
            setOnCheckedChangeListener { _, _ -> if (ready) { persist(); refreshUi() } }
        }
        themePage.addView(replaceIcons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        replaceNote = label(getString(R.string.note_replace_icons), 12f, muted = true)
        themePage.addView(replaceNote)
        sectionHeading(themePage, getString(R.string.section_wallpaper))
        val wallpaperRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        wallpaperImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat(); setColor(color(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        wallpaperRow.addView(wallpaperImage, LinearLayout.LayoutParams(dp(64), dp(112)))
        val wallpaperText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wallpaperSummary = label("", 14f)
        wallpaperText.addView(wallpaperSummary, LinearLayout.LayoutParams(-1, -2))
        val wallpaperButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wallpaperChoose = button(getString(R.string.action_choose_wallpaper), tonal = true) { if (!busy) chooseWallpaper() }
        wallpaperButtons.addView(wallpaperChoose, LinearLayout.LayoutParams(-2, -2))
        wallpaperRemove = button(getString(R.string.action_remove_wallpaper), borderless = true) { if (!busy) setWallpaper(null, "") }
        wallpaperButtons.addView(wallpaperRemove, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        wallpaperText.addView(wallpaperButtons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        wallpaperRow.addView(wallpaperText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        themePage.addView(wallpaperRow, LinearLayout.LayoutParams(-1, -2))
        themePage.addView(label(getString(R.string.note_wallpaper), 12f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        sectionHeading(themePage, getString(R.string.section_file))
        val formatLayout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = getString(R.string.field_theme_format); endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }
        val formats = formatLabels()
        formatInput = MaterialAutoCompleteTextView(formatLayout.context).apply {
            inputType = 0; textSize = 15f; setPadding(dp(16), dp(14), dp(16), dp(14))
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, formats))
            setText(formats[if (extension == "hwt") 1 else 0], false)
            setOnItemClickListener { _, _, index, _ -> extension = if (index == 1) "hwt" else "hnt"; if (ready) persist() }
        }
        formatLayout.addView(formatInput)
        themePage.addView(formatLayout, LinearLayout.LayoutParams(-1, -2))
        themePage.addView(label(getString(R.string.note_file_spec), 12f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        repairCompatibility = MaterialSwitch(this).apply {
            setText(R.string.switch_repair_compatibility)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("repair") ?: preferences.getBoolean("repair", true)
            // A repair always redraws the preview, so the refresh switch steps aside.
            setOnCheckedChangeListener { _, _ -> if (ready) { persist(); updateRefreshPreviewVisibility() } }
        }
        themePage.addView(repairCompatibility, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        repairNote = label(getString(R.string.note_repair_compatibility), 12f, muted = true)
        themePage.addView(repairNote)
        refreshPreview = MaterialSwitch(this).apply {
            setText(R.string.switch_refresh_preview)
            minimumHeight = dp(48)
            isChecked = saved?.getBoolean("refreshPreview") ?: preferences.getBoolean("refreshPreview", false)
            setOnCheckedChangeListener { _, _ -> if (ready) persist() }
        }
        themePage.addView(refreshPreview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        refreshPreviewNote = label(getString(R.string.note_refresh_preview), 12f, muted = true)
        themePage.addView(refreshPreviewNote)
        pages = listOf(appPage, iconPage, themeScroll)
        pages.forEach { body.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        coordinator.addView(body, CoordinatorLayout.LayoutParams(-1, -1).apply { behavior = AppBarLayout.ScrollingViewBehavior() })
        column.addView(coordinator, LinearLayout.LayoutParams(-1, 0, 1f))
        footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
        }
        progress = LinearProgressIndicator(this).apply { isIndeterminate = true; visibility = View.GONE }
        footer.addView(progress, LinearLayout.LayoutParams(-1, dp(4)))
        status = label(getString(R.string.status_initial), 12f, muted = true).apply {
            maxLines = 2; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        footer.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
        saveButton = button(getString(R.string.action_save_theme)) { exportTheme() }
        footer.addView(saveButton, LinearLayout.LayoutParams(-1, dp(52)))
        column.addView(footer)
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                selectedTab = tab.position; showPage()
                if (ready) appBar.setExpanded(true, true)
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(tabs.windowToken, 0)
                if (ready) persist()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        tabs.getTabAt(selectedTab.coerceIn(0, 2))?.select(); showPage()
        watchSearch(appSearch) { updateAppList(scrollToTop = true) }; watchSearch(iconSearch) { updateIconList(scrollToTop = true) }
        listOf(titleInput, designerInput, briefInput).forEach { input -> watchText(input) { if (ready) persist() } }
        setContentView(frame)
        ViewCompat.requestApplyInsets(frame)
        updateControls()
    }

    /** Icon shape: a live row of the theme's icons, the shapes, and roundness for rounded squares. */
    private fun addShapeControls(page: LinearLayout) {
        page.addView(label(getString(R.string.shape_label), 14f, bold = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        shapePreview = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            contentDescription = getString(R.string.shape_preview_description)
            visibility = View.GONE
        }
        repeat(SHAPE_PREVIEW_ICONS) {
            shapePreview.addView(ImageView(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        }
        page.addView(shapePreview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        shapeChips = choiceChips(page, listOf(
            IconShapeStyle.Shape.PACK to R.string.shape_pack, IconShapeStyle.Shape.SQUIRCLE to R.string.shape_squircle,
            IconShapeStyle.Shape.ROUNDED to R.string.shape_rounded, IconShapeStyle.Shape.CIRCLE to R.string.shape_circle,
            IconShapeStyle.Shape.TEARDROP to R.string.shape_teardrop,
        )) { shape -> if (shape != iconShape.shape) changeShape(iconShape.copy(shape = shape)) }
        shapeControls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        roundnessLabel = label("", 13f, muted = true)
        shapeControls.addView(roundnessLabel)
        var dragging = false
        roundnessSlider = Slider(this).apply {
            valueFrom = 0f; valueTo = IconShapeStyle.MAX_ROUNDNESS.toFloat(); stepSize = 1f; isTickVisible = false
            value = iconShape.roundness.toFloat()
            contentDescription = getString(R.string.shape_roundness_description)
            addOnChangeListener { _, value, fromUser ->
                roundnessLabel.text = getString(R.string.shape_roundness, value.toInt())
                // Icons are redrawn when the thumb is let go; keyboard and TalkBack steps redraw at once.
                if (fromUser && !dragging) changeShape(iconShape.copy(roundness = value.toInt()))
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) { dragging = true }
                override fun onStopTrackingTouch(slider: Slider) { dragging = false; changeShape(iconShape.copy(roundness = slider.value.toInt())) }
            })
        }
        shapeControls.addView(roundnessSlider, LinearLayout.LayoutParams(-1, -2))
        honorSlider = MaterialSwitch(this).apply {
            setText(R.string.switch_honor_slider); minimumHeight = dp(48); isChecked = iconShape.adjustable
            setOnCheckedChangeListener { _, checked -> if (checked != iconShape.adjustable) changeShape(iconShape.copy(adjustable = checked)) }
        }
        shapeControls.addView(honorSlider, LinearLayout.LayoutParams(-1, -2))
        shapeControls.addView(label(getString(R.string.note_honor_slider), 12f, muted = true))
        page.addView(shapeControls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        page.addView(label(getString(R.string.note_shape), 12f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun addSystemIconControls(page: LinearLayout) {
        systemIconsLabel = label(getString(R.string.system_icons_label), 14f, bold = true)
        page.addView(systemIconsLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        systemIconsChips = choiceChips(page, listOf(
            SystemIconStyle.PACK to R.string.system_icons_pack, SystemIconStyle.LIGHT to R.string.system_icons_light, SystemIconStyle.DARK to R.string.system_icons_dark,
        )) { style ->
            if (style != systemIcons) {
                // HONOR Themes lists one theme per name, so the light and dark versions need their own.
                val base = titleInput.text.toString().trim().removeSuffix(systemIconsSuffix(systemIcons))
                val suffix = systemIconsSuffix(style)
                systemIcons = style
                titleInput.setText(getString(R.string.system_icons_title, base.take(64 - suffix.length), suffix).trim())
                persist(); refreshUi()
            }
        }
        systemIconsNote = label(getString(R.string.note_system_icons), 12f, muted = true)
        page.addView(systemIconsNote)
    }

    private fun systemIconsSuffix(style: SystemIconStyle): String = when (style) {
        SystemIconStyle.PACK -> ""
        SystemIconStyle.LIGHT -> " " + getString(R.string.system_icons_light)
        SystemIconStyle.DARK -> " " + getString(R.string.system_icons_dark)
    }

    /** A scrolling row of single-choice chips; each chip's tag is its value. */
    private fun <T : Any> choiceChips(page: LinearLayout, options: List<Pair<T, Int>>, chosen: (T) -> Unit): ChipGroup {
        val group = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; isSingleLine = true; chipSpacingHorizontal = dp(8) }
        options.forEach { (value, name) ->
            group.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); setText(name); isCheckable = true; tag = value
                setOnClickListener { if (!busy) chosen(value) }
            })
        }
        page.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(group) },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4) })
        return group
    }

    private fun changeShape(style: IconShapeStyle) {
        if (style == iconShape) return
        iconShape = style
        persist(); refreshUi()
    }

    /** Shows [iconShape] and [systemIcons] in their controls, e.g. after loading a saved theme. */
    private fun updateIconStyleControls() {
        if (!::systemIconsNote.isInitialized) return
        fun check(group: ChipGroup, value: Any) { for (i in 0 until group.childCount) group.getChildAt(i).let { if (it.tag == value) group.check(it.id) } }
        check(shapeChips, iconShape.shape); check(systemIconsChips, systemIcons)
        shapeControls.visibility = if (iconShape.shape == IconShapeStyle.Shape.ROUNDED) View.VISIBLE else View.GONE
        roundnessSlider.value = iconShape.roundness.toFloat()
        roundnessLabel.text = getString(R.string.shape_roundness, iconShape.roundness)
        honorSlider.isChecked = iconShape.adjustable
        val offered = systemIcons != SystemIconStyle.PACK || apps.any { SystemIconStyle.covers(it.packageName, it.systemApp) }
        listOf(systemIconsLabel, systemIconsChips.parent as View, systemIconsNote).forEach { it.visibility = if (offered) View.VISIBLE else View.GONE }
    }

    /** [key]'s thumbnail with the theme's icon shape. */
    private fun shapedKey(key: String): String = when {
        iconShape.isActive -> "shape:${iconShape.serialize()}:$key"
        document?.hasLevelMasks == true -> "slider:${document?.sourceFile?.name}:$key"
        else -> key
    }

    private fun initialize(sourceName: String?, selectedPackage: String?, appliedPackage: String?) {
        val interrupted = when (preferences.getString(RUNNING_TASK, null)) {
            null -> null
            TASK_OPEN -> getString(R.string.status_open_interrupted)
            else -> getString(R.string.status_export_interrupted)
        }
        taskMarked = interrupted != null
        setBusy(true, getString(R.string.status_loading_local))
        val pendingName = pendingExport
        val currentWallpaper = wallpaperFile
        val currentCustomIcons = choices.values.filter { it.isCustomImage }.mapTo(hashSetOf()) { it.drawable }
        background {
            recovery.cleanIncomplete()
            val hasRecovery = recovery.pending().isNotEmpty()
            runCatching { cleanupLibraryFiles(currentWallpaper, currentCustomIcons) }
            val restoredSource = cachedImport(sourceName)
            val restoredExport = workingExport(pendingName)
            cleanupWorkingFiles(setOfNotNull(restoredSource, restoredExport))
            val found = repository.discover()
            val installed = discoverApps()
            var warning = if (sourceName != null && restoredSource == null) getString(R.string.status_working_theme_unavailable) else ""
            val restored = restoredSource?.let { file ->
                runCatching { ThemeEditor.open(file) }.getOrElse { warning = describe(it, R.string.error_open_theme_failed); null }
            }
            val selected = found.firstOrNull { it.packageName == selectedPackage }?.let {
                runCatching { repository.load(it) }.getOrElse { warning = describe(it, R.string.error_read_pack_failed); null }
            }
            selected?.let(::cachePack)
            val applied = if (restored == null || appliedPackage == null) null else {
                selected?.takeIf { it.pack.packageName == appliedPackage }
                    ?: found.firstOrNull { it.packageName == appliedPackage }?.let { runCatching { repository.load(it) }.getOrNull() }
            }
            applied?.let(::cachePack)
            val restoredHistory = restored?.let { exportHistory.find(it.sourceSha256, it.iconsSha256) }
            ui(onDiscard = { restored?.let(ThemeEditor::close) }) {
                packs = found; apps = installed; installedPackages = installed.mapTo(hashSetOf()) { it.packageName }
                document = restored; packData = selected; appliedPack = applied
                selectedPackPackages = selected?.mappings?.mapTo(hashSetOf()) { it.packageName }.orEmpty()
                importedCustomizations.clear()
                importedHistoryMatched = restoredHistory != null
                restoredHistory?.customizedPackages?.let(importedCustomizations::addAll)
                pendingExport = restoredExport?.absolutePath
                if (sourceName != null && restored != null && sourceName != restored.sourceFile.name) migrateSession(sourceName, restored.sourceFile.name)
                initialized = true
                restoreSession()
                fillDefaultCredits()
                persist()
                setBusy(false, if (hasRecovery) getString(R.string.status_recovery_available) else warning.ifBlank {
                    when {
                        interrupted != null -> interrupted
                        restored != null -> getString(R.string.status_theme_opened_ready)
                        selected != null -> getString(R.string.status_pack_ready)
                        else -> getString(R.string.status_choose_source)
                    }
                })
                refreshUi()
                deferredDocumentResult?.let { result -> deferredDocumentResult = null; handleDocumentResult(result) }
                if (pendingPickerName != null && !busy && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) launchSavePicker()
                else if (!busy) consumePendingSharedImageIfReady()
            }
        }
    }

    private fun refreshPacks() {
        val previous = packData?.pack?.packageName
        val previousApplied = appliedPack?.pack?.packageName
        val referenced = choices.values.filterNot { it.isCustomImage }.mapTo(hashSetOf()) { it.pack }.apply {
            previous?.let(::add); previousApplied?.let(::add)
        }
        setBusy(true, getString(R.string.status_refreshing_packs))
        background(R.string.error_read_pack_failed) {
            repository.clearResourceCache()
            val found = repository.discover(); val installed = discoverApps()
            val refreshed = found.filter { it.packageName in referenced }.associate { pack ->
                val data = repository.load(pack)
                cachePack(data)
                pack.packageName to data
            }
            ui {
                failedIcons.clear()
                loadedPacks.keys.removeIf { it !in refreshed }
                suggestionIndexes.keys.removeIf { it !in refreshed }
                iconSearchIndexes.keys.removeIf { it !in refreshed }
                vm.packStyleCache.clear()
                packs = found; apps = installed; installedPackages = installed.mapTo(hashSetOf()) { it.packageName }
                packData = previous?.let(refreshed::get)
                selectedPackPackages = packData?.mappings?.mapTo(hashSetOf()) { it.packageName }.orEmpty()
                appliedPack = previousApplied?.let(refreshed::get)
                choices.entries.removeAll { (_, choice) -> !choice.isCustomImage && found.none { it.packageName == choice.pack } }
                thumbnails.clear(); ++revision
                persist(); saveSession(); refreshUi(forceRebind = true)
                setBusy(false, resources.getQuantityString(R.plurals.status_packs_found, found.size, found.size))
            }
        }
    }

    private fun choosePack() {
        if (packs.isEmpty()) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_install_pack_title)
                .setMessage(R.string.dialog_install_pack_message)
                .setPositiveButton(R.string.action_refresh) { _, _ -> refreshPacks() }
                .setNegativeButton(R.string.action_close, null).show()
            return
        }
        visualSheet(getString(R.string.sheet_choose_pack_title), getString(R.string.sheet_choose_pack_subtitle), false,
            items = { query -> query.rank(packs) { listOf(searchText(it.label), searchText(it.packageName)) }.map { VisualItem(it.packageName, it.label, it.packageName, "app:${it.packageName}") } },
            onSelect = { item -> packs.firstOrNull { it.packageName == item.key }?.let(::loadPack) })
    }

    private fun loadPack(pack: IconPack, then: ((MainActivity) -> Unit)? = null) {
        saveSession()
        setBusy(true, getString(R.string.status_reading_pack, pack.label))
        vm.runBackground(R.string.error_read_pack_failed) { vmRef, _ ->
            val data = vmRef.repository.load(pack)
            vmRef.cachePack(data)
            vmRef.dispatchUi { host ->
                host.failedIcons.removeIf { it.startsWith("pack:${pack.packageName}:") }
                host.packData = data
                host.selectedPackPackages = data.mappings.mapTo(hashSetOf()) { it.packageName }
                if (host.document == null) {
                    vmRef.lastExportedIconCount = 0; vmRef.lastExportedPackLabel = ""
                    vmRef.recipeId = null
                    host.restoreSession()
                }
                host.fillDefaultCredits()
                host.persist(); host.refreshUi()
                host.setBusy(false, if (host.document == null) host.getString(R.string.status_pack_loaded_new, data.drawables.size)
                else host.getString(R.string.status_pack_loaded_imported))
                then?.invoke(host)
            }
        }
    }

    private fun packTitle(): String = packData?.pack?.label?.trim()?.take(64)?.ifBlank { null } ?: DEFAULT_TITLE

    /**
     * A new theme is named after its pack and credits this phone until the user
     * types their own. A title matching any installed pack was filled in here,
     * so switching packs renames it too.
     */
    private fun fillDefaultCredits() {
        if (document != null) return
        val title = titleInput.text.toString().trim()
        if (title.isEmpty() || title == DEFAULT_TITLE || packs.any { it.label.trim().take(64) == title }) titleInput.setText(packTitle())
        if (designerInput.text.toString().trim() == LEGACY_DESIGNER) designerInput.setText(defaultDesigner())
    }

    /** The credit chosen in Settings, else this phone's name. */
    private fun defaultDesigner(): String = preferences.getString("defaultDesigner", null)?.trim()?.ifEmpty { null } ?: deviceDesigner()

    /** The name set in Settings → About phone, else the model. */
    private fun deviceDesigner(): String {
        val named = listOf(Settings.Global.DEVICE_NAME, "unified_device_name").firstNotNullOfOrNull { key ->
            runCatching { Settings.Global.getString(contentResolver, key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }
        val model = Build.MODEL.orEmpty().trim()
        val maker = Build.MANUFACTURER.orEmpty().trim()
        val fallback = if (maker.isEmpty() || model.startsWith(maker, ignoreCase = true)) model else "${maker.uppercase(Locale.ROOT)} $model"
        return (named ?: fallback).take(128).ifBlank { LEGACY_DESIGNER }
    }

    private fun applyWholePack() {
        val data = packData ?: return
        if (document == null) return
        appliedPack = data
        saveSession(); persist(); refreshUi()
        status.text = getString(if (replaceIcons.isChecked) R.string.status_pack_will_replace else R.string.status_pack_will_merge, data.pack.label)
    }

    private fun targets(): List<ApplicationTarget> {
        val installed = apps.associateBy { it.packageName }
        val extra = document?.iconEntries.orEmpty().keys.filter { it !in installed }
            .map { ApplicationTarget(it, it.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() }, emptyList()) }
        return (apps + extra).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun defaultMappings(): Map<String, IconMapping> {
        val data = if (document == null) packData else appliedPack
        return data?.let { ThemeMappingSelector.select(it.mappings, apps, wholePack.isChecked).associateBy { mapping -> mapping.packageName } }.orEmpty()
    }

    private fun appIconState(target: ApplicationTarget, defaults: Map<String, IconMapping>): AppIconState {
        val state = themedIconState(target.packageName, defaults, SystemIconStyle.covers(target.packageName, target.systemApp))
        if (target.honorThemeable) return state
        // Whatever the theme contains, HONOR shows this build's own icon.
        return AppIconState("app:${target.packageName}",
            getString(if (state.customized) R.string.status_customized_unthemeable else R.string.status_unthemeable),
            customized = state.customized, unthemeable = true)
    }

    private fun themedIconState(packageName: String, defaults: Map<String, IconMapping>, systemApp: Boolean): AppIconState {
        val original = "app:$packageName"
        if (packageName in removedPackages) return AppIconState(original, getString(R.string.status_needs_icon_original), needsIcon = true)
        choices[packageName]?.let { choice ->
            if (choice.isCustomImage) {
                val key = "custom:${choice.drawable}"
                return if (isPrivateName(choice.drawable) && File(customIconsDir, choice.drawable).isFile && key !in failedIcons)
                    AppIconState(key, getString(R.string.status_customized_image), customized = true)
                else unavailablePackIconState(packageName)
            }
            val data = loadedPacks[choice.pack]
            val key = "pack:${choice.pack}:${choice.drawable}"
            return if (data?.isDrawableAvailable(choice.drawable) == true && key !in failedIcons)
                AppIconState(key, getString(R.string.status_customized), customized = true)
            else unavailablePackIconState(packageName)
        }
        val keepsEarlierChoice = packageName in importedCustomizations && packageName !in defaults && !(replaceIcons.isChecked && appliedPack != null)
        if (systemApp && systemIcons != SystemIconStyle.PACK && !keepsEarlierChoice) {
            val key = "system:${systemIcons.name}:$packageName"
            if (key !in failedIcons) return AppIconState(key, "")
        }
        val defaultData = if (document == null) packData else appliedPack
        defaults[packageName]?.let { mapping ->
            val key = "pack:${defaultData!!.pack.packageName}:${mapping.drawableName}"
            if (defaultData.isDrawableAvailable(mapping.drawableName) && key !in failedIcons)
                return AppIconState(key, "")
            return unavailablePackIconState(packageName)
        }
        return preservedImportedIconState(packageName) ?: AppIconState(original, getString(R.string.status_needs_icon), needsIcon = true)
    }

    private fun unavailablePackIconState(packageName: String): AppIconState =
        preservedImportedIconState(packageName, replacementUnavailable = true)
            ?: AppIconState("app:$packageName", getString(R.string.status_needs_icon_unavailable), needsIcon = true)

    private fun preservedImportedIconState(packageName: String, replacementUnavailable: Boolean = false): AppIconState? {
        val source = document
        if (source != null && packageName in source.iconEntries && !(replaceIcons.isChecked && appliedPack != null)) {
            val key = "theme:${source.sourceFile.name}:$packageName"
            if (key in failedIcons) return AppIconState("app:$packageName", getString(R.string.status_needs_icon_unreadable), needsIcon = true)
            val previouslyCustomized = packageName in importedCustomizations ||
                (!importedHistoryMatched && selectedPackPackages.isNotEmpty() && packageName in installedPackages && packageName !in selectedPackPackages)
            return when {
                replacementUnavailable -> AppIconState(key, getString(R.string.status_themed_imported_unavailable), customized = previouslyCustomized)
                previouslyCustomized -> AppIconState(key, getString(R.string.status_customized_in_theme), customized = true)
                else -> AppIconState(key, "")
            }
        }
        return null
    }

    private fun shareIconRequest() {
        val defaults = defaultMappings()
        val missingApps = apps.filter { appIconState(it, defaults).needsIcon }
        if (missingApps.isEmpty()) {
            status.text = getString(R.string.status_no_missing_to_share)
            return
        }
        val packLabel = (if (document == null) packData else appliedPack)?.pack?.label ?: document?.title?.ifBlank { null }
        val text = IconRequestFormatter.format(packLabel, missingApps)
        val subject = if (packLabel.isNullOrBlank()) getString(R.string.share_request_subject_generic)
        else getString(R.string.share_request_subject, packLabel)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { startActivity(Intent.createChooser(intent, getString(R.string.share_request_chooser))) }
            .onFailure { status.text = getString(R.string.status_share_unavailable) }
    }

    private fun updateAppList(scrollToTop: Boolean = false) {
        if (!::appAdapter.isInitialized) return
        val query = SearchQuery(appSearch.text.toString())
        val defaults = defaultMappings()
        val all = targets()
        val states = all.associate { it.packageName to appIconState(it, defaults) }
        val missing = states.values.count { it.needsIcon }
        val customized = states.values.count { it.customized }
        val unthemeable = states.values.count { it.unthemeable }
        allAppsChip.text = getString(R.string.filter_all_count, all.size)
        missingAppsChip.text = getString(R.string.filter_needs_icon_count, missing)
        customizedAppsChip.text = getString(R.string.filter_customized_count, customized)
        unthemeableAppsChip.text = getString(R.string.filter_unthemeable_count, unthemeable)
        unthemeableAppsChip.visibility = if (unthemeable > 0 || appFilter == FILTER_UNTHEMEABLE) View.VISIBLE else View.GONE
        val showMissingActions = appFilter == FILTER_MISSING && missing > 0 && apps.any { states[it.packageName]?.needsIcon == true }
        needsIconActionsScroll.visibility = if (showMissingActions) View.VISIBLE else View.GONE
        importAiGridButton.visibility = if (vm.lastAiBatch != null) View.VISIBLE else View.GONE
        toolbar.menu.findItem(MENU_IMPORT_AI_GRID)?.isVisible = vm.lastAiBatch != null
        appFilters.check(when (appFilter) {
            FILTER_MISSING -> missingAppsChip.id; FILTER_CUSTOMIZED -> customizedAppsChip.id
            FILTER_UNTHEMEABLE -> unthemeableAppsChip.id; else -> allAppsChip.id
        })
        val filtered = all.filter {
            val state = states.getValue(it.packageName)
            when (appFilter) {
                FILTER_MISSING -> state.needsIcon
                FILTER_CUSTOMIZED -> state.customized
                FILTER_UNTHEMEABLE -> state.unthemeable
                else -> true
            }
        }
        val visible = query.rank(filtered) { listOf(searchText(it.label), searchText(it.packageName)) }
        appAdapter.submit(visible.map { target ->
            val state = states.getValue(target.packageName)
            VisualItem(target.packageName, target.label, target.packageName, appIconKey(target.packageName),
                state.imageKey.takeUnless { it == "app:${target.packageName}" }?.let(::shapedKey), state.status, state.needsIcon || state.unthemeable)
        }) { if (scrollToTop) appList.scrollToPosition(0) }
        val shown = states.filterValues { !it.imageKey.startsWith("app:") }
        val previews = ThemePreview.pickPackages(shown.keys, apps.map { it.packageName }, { shown[it]?.imageKey }, SHAPE_PREVIEW_ICONS)
        shapePreview.visibility = if (previews.isEmpty()) View.GONE else View.VISIBLE
        for (i in 0 until SHAPE_PREVIEW_ICONS) (shapePreview.getChildAt(i) as ImageView).let { view ->
            val key = previews.getOrNull(i)?.let { shown.getValue(it).imageKey }
            view.visibility = if (key == null) View.INVISIBLE else View.VISIBLE
            if (key == null) thumbnails.unbind(view) else thumbnails.bind(view, shapedKey(key), 144)
        }
        val themed = apps.count { states[it.packageName]?.let { state -> !state.needsIcon && !state.unthemeable } == true }
        appSummary.text = when {
            visible.isEmpty() && query.isBlank && appFilter == FILTER_MISSING ->
                if (unthemeable > 0) getString(R.string.summary_all_themed_with_unthemeable, unthemeable)
                else getString(R.string.summary_all_themed)
            visible.isEmpty() -> getString(R.string.summary_no_apps_match)
            appFilter == FILTER_UNTHEMEABLE -> getString(R.string.summary_unthemeable_detail)
            !query.isBlank -> resources.getQuantityString(R.plurals.summary_matches, visible.size, visible.size)
            unthemeable > 0 -> getString(R.string.summary_themed_of_total_with_unthemeable, themed, apps.size, unthemeable)
            else -> getString(R.string.summary_themed_of_total, themed, apps.size)
        }
    }

    private fun updateIconList(scrollToTop: Boolean = false) {
        if (!::iconAdapter.isInitialized) return
        val data = packData
        val names = data?.let { searchIcons(it, SearchQuery(iconSearch.text.toString())) }.orEmpty()
        iconAdapter.submit(names.map { VisualItem(it, friendlyName(it), "", "pack:${data!!.pack.packageName}:$it") }) { if (scrollToTop) iconList.scrollToPosition(0) }
        iconSummary.text = if (data == null) getString(R.string.icon_summary_empty)
        else getString(R.string.icon_summary_count, names.size, data.drawables.size)
    }

    /** Ranked artwork; names also match the apps a pack maps to them, so "WhatsApp" finds "wa". */
    private fun searchIcons(data: PackData, query: SearchQuery): List<String> {
        val available = availableIconNames(data)
        if (query.isBlank) return available
        val index = iconSearchIndexes[data.pack.packageName]
        return query.rank(available) { name -> index?.get(name) ?: listOf(searchText(name)) }
    }

    /** An installed app's icon as the launcher shows it now, or its own artwork. */
    private fun appIconKey(packageName: String): String = if (originalIcons) "original:$packageName" else "app:$packageName"

    private fun searchText(value: String): SearchText {
        if (searchTexts.size > MAX_SEARCH_TEXTS) searchTexts.clear()
        return searchTexts.getOrPut(value) { SearchText.of(value) }
    }

    private fun refreshUi(forceRebind: Boolean = false) {
        updateWallpaperUi()
        updateIconStyleControls()
        val source = document
        val data = packData
        val activePack = if (source == null) data else appliedPack
        val empty = source == null && data == null
        sourceButtons.visibility = if (empty) View.VISIBLE else View.GONE
        changeSourceButton.visibility = if (empty) View.GONE else View.VISIBLE
        changeSourceButton.setText(if (data == null) R.string.action_choose_pack else R.string.action_change)
        sourceTitle.text = source?.title?.ifBlank { getString(R.string.source_imported_fallback) }
            ?: data?.pack?.label ?: getString(R.string.source_choose_title)
        sourceSubtitle.text = when {
            source != null && data != null -> getString(R.string.source_editing_copy_with_pack, source.iconEntries.size, data.pack.label)
            source != null -> getString(R.string.source_editing_copy, source.iconEntries.size)
            data != null -> getString(R.string.source_pack_counts, data.drawables.size, data.mappings.map { it.packageName }.distinct().size)
            else -> getString(R.string.source_choose_subtitle)
        }
        if (data != null) thumbnails.bind(sourceIcon, "app:${data.pack.packageName}", 128)
        else if (source?.iconEntries?.isNotEmpty() == true) thumbnails.bind(sourceIcon, "theme:${source.sourceFile.name}:${source.iconEntries.keys.first()}", 128)
        else { thumbnails.unbind(sourceIcon); sourceIcon.setImageResource(android.R.drawable.ic_menu_gallery) }
        val hasFallback = activePack?.fallbackStyle?.hasAssets == true
        styleUnmatched.visibility = if (hasFallback) View.VISIBLE else View.GONE
        styleUnmatchedNote.visibility = styleUnmatched.visibility
        val hasCalendar = activePack?.calendarMappings?.isNotEmpty() == true
        liveCalendar.visibility = if (hasCalendar) View.VISIBLE else View.GONE
        liveCalendarNote.visibility = liveCalendar.visibility
        applyPackButton.visibility = if (source == null) View.GONE else View.VISIBLE
        replaceIcons.visibility = if (source == null) View.GONE else View.VISIBLE
        replaceNote.visibility = if (source == null) View.GONE else View.VISIBLE
        val repairable = source?.compatibilityRepairAvailable == true
        repairCompatibility.visibility = if (repairable) View.VISIBLE else View.GONE
        repairNote.visibility = if (repairable) View.VISIBLE else View.GONE
        updateRefreshPreviewVisibility()
        applyPackButton.setText(if (data != null && appliedPack?.pack?.packageName == data.pack.packageName) R.string.action_pack_applied_again else R.string.action_apply_whole_pack)
        saveButton.setText(if (source == null) R.string.action_save_theme else R.string.action_save_theme_copy)
        updateAppList(); updateIconList()
        if (forceRebind) { appAdapter.notifyDataSetChanged(); iconAdapter.notifyDataSetChanged() }
        updateControls()
    }

    private fun updateRefreshPreviewVisibility() {
        if (!::refreshPreview.isInitialized) return
        val source = document
        val repairing = source?.compatibilityRepairAvailable == true && repairCompatibility.isChecked
        refreshPreview.visibility = if (source == null || repairing || source.iconEntries.isEmpty()) View.GONE else View.VISIBLE
        refreshPreviewNote.visibility = refreshPreview.visibility
    }

    private fun chooseIcon(target: ApplicationTarget, explained: Boolean = false) {
        if (!target.honorThemeable && !explained) {
            val detail = if (target.isShortcutOrCtsExcluded) {
                getString(R.string.dialog_unthemeable_shortcut_message, target.packageName)
            } else {
                getString(R.string.dialog_unthemeable_message, target.packageName, target.resourcePackage.orEmpty())
            }
            MaterialAlertDialogBuilder(this).setTitle(getString(R.string.dialog_unthemeable_title, target.label))
                .setMessage(detail)
                .setPositiveButton(R.string.action_choose_anyway) { _, _ -> chooseIcon(target, explained = true) }
                .setNegativeButton(R.string.action_close, null).show()
            return
        }
        val data = packData
        if (data == null) {
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(8), dp(24), dp(8))
            }
            panel.addView(label(getString(R.string.dialog_no_pack_for_app_message), 14f, muted = true),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            val dialog = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.sheet_icon_for_title, target.label))
                .setView(NestedScrollView(this).apply { addView(panel) })
                .setNegativeButton(R.string.action_close, null)
                .create()
            fun addOption(textRes: Int, tonal: Boolean = false, outlined: Boolean = false, action: () -> Unit) {
                panel.addView(button(getString(textRes), tonal = tonal, outlined = outlined) {
                    dialog.dismiss()
                    if (!busy) action()
                }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
            }
            addOption(R.string.action_pick_image, tonal = true) { pickCustomIconImage(target) }
            addOption(R.string.action_ask_ai, tonal = true) { openAiIconAssistant(target) }
            addOption(R.string.action_choose_pack, outlined = true) { choosePack() }
            addOption(R.string.action_use_original, outlined = true) { useOriginal(target.packageName) }
            if (target.packageName in choices || target.packageName in removedPackages) {
                addOption(R.string.action_reset, outlined = true) {
                    resetChoice(target.packageName)
                    status.text = getString(R.string.status_icon_reset, target.label)
                }
            }
            dialog.show()
            return
        }
        visualSheet(getString(R.string.sheet_icon_for_title, target.label), target.packageName, true,
            items = { query -> searchIcons(data, query).map { VisualItem(it, friendlyName(it), "", "pack:${data.pack.packageName}:$it") } },
            suggested = { query ->
                suggestionIndexes[data.pack.packageName]?.suggest(target, 12).orEmpty()
                    .filter { it.drawableName !in failedPackNames(data) && query.score(listOf(searchText(it.drawableName), searchText(it.label))) != null }
                    .map { VisualItem(it.drawableName, it.label, localizedReason(it), "pack:${data.pack.packageName}:${it.drawableName}") }
            },
            quickActions = listOf(
                getString(R.string.action_pick_image) to { pickCustomIconImage(target) },
                getString(R.string.action_ask_ai) to { openAiIconAssistant(target) },
            ),
            actions = listOf(getString(R.string.action_use_original) to { useOriginal(target.packageName) }, getString(R.string.action_reset) to {
                resetChoice(target.packageName)
                status.text = getString(R.string.status_icon_reset, target.label)
            }),
            onSelect = { item -> assign(target, data, item.key) })
    }

    private fun localizedReason(suggestion: IconSuggestion): String = when (suggestion.reasonKind) {
        SuggestionReason.LAUNCHER_ACTIVITY -> getString(R.string.reason_launcher_activity)
        SuggestionReason.MAPPED_TO_APP -> getString(R.string.reason_mapped_to_app)
        SuggestionReason.APP_NAME -> getString(R.string.reason_app_name)
        SuggestionReason.APP_NAME_WORDS -> getString(R.string.reason_app_name_words)
        SuggestionReason.KNOWN_APP_NAME -> getString(R.string.reason_known_app_name)
        SuggestionReason.PACKAGE_NAME -> getString(R.string.reason_package_name)
        SuggestionReason.CATEGORY_ICON -> getString(R.string.reason_category_icon, localizedCategory(suggestion.category))
        SuggestionReason.SIMILAR_CATEGORY_APP -> getString(R.string.reason_similar_category_app, localizedCategory(suggestion.category).lowercase(Locale.getDefault()))
    }

    private fun localizedCategory(category: AppCategory?): String = when (category) {
        AppCategory.MUSIC -> getString(R.string.category_music)
        AppCategory.VIDEO -> getString(R.string.category_video)
        AppCategory.GAMES -> getString(R.string.category_games)
        AppCategory.TRANSPORT -> getString(R.string.category_transport)
        AppCategory.MAPS -> getString(R.string.category_maps)
        AppCategory.PHOTO -> getString(R.string.category_photo)
        AppCategory.CHAT -> getString(R.string.category_chat)
        AppCategory.BROWSER -> getString(R.string.category_browser)
        AppCategory.MAIL -> getString(R.string.category_mail)
        AppCategory.MONEY -> getString(R.string.category_money)
        AppCategory.SHOPPING -> getString(R.string.category_shopping)
        AppCategory.FOOD -> getString(R.string.category_food)
        AppCategory.NEWS -> getString(R.string.category_news)
        AppCategory.NOTES -> getString(R.string.category_notes)
        AppCategory.FILES -> getString(R.string.category_files)
        AppCategory.HEALTH -> getString(R.string.category_health)
        AppCategory.WEATHER -> getString(R.string.category_weather)
        AppCategory.TRAVEL -> getString(R.string.category_travel)
        AppCategory.TOOLS -> getString(R.string.category_tools)
        null -> ""
    }

    private fun resetChoice(packageName: String) {
        choices.remove(packageName)
        removedPackages.remove(packageName)
        vm.resetPackages.add(packageName)
        saveSession(); refreshUi()
    }

    private fun useOriginal(packageName: String) {
        choices.remove(packageName); removedPackages.add(packageName)
        saveSession(); refreshUi(); status.setText(R.string.status_using_original)
    }

    private fun assign(target: ApplicationTarget, data: PackData, drawable: String) {
        choices[target.packageName] = MainViewModel.Choice(data.pack.packageName, drawable)
        removedPackages.remove(target.packageName)
        saveSession(); refreshUi(); status.text = getString(R.string.status_icon_selected, target.label)
    }

    private fun previewIcon(data: PackData, drawable: String) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(24), dp(16), dp(24), dp(12)) }
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = friendlyName(drawable) }
        panel.addView(image, LinearLayout.LayoutParams(dp(144), dp(144)))
        panel.addView(label(drawable, 13f, muted = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        thumbnails.bind(image, "pack:${data.pack.packageName}:$drawable", 256)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(friendlyName(drawable)).setView(panel)
            .setPositiveButton(R.string.action_use_for_app) { _, _ -> chooseTarget(data, drawable) }
            .setNegativeButton(R.string.action_close, null).create()
        dialog.setOnDismissListener { thumbnails.unbind(image) }
        dialog.show()
    }

    private fun chooseTarget(data: PackData, drawable: String) {
        val defaults = defaultMappings()
        visualSheet(getString(R.string.sheet_choose_app_title), getString(R.string.sheet_choose_app_subtitle, friendlyName(drawable)), false,
            items = { query ->
                val states = HashMap<String, AppIconState>()
                fun state(target: ApplicationTarget) = states.getOrPut(target.packageName) { appIconState(target, defaults) }
                val ranked = query.rank(targets()) { listOf(searchText(it.label), searchText(it.packageName)) }
                // Without a query, apps that still need artwork come first.
                (if (query.isBlank) ranked.sortedWith(compareBy<ApplicationTarget> { !state(it).needsIcon }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }) else ranked)
                    .map { target -> VisualItem(target.packageName, target.label, target.packageName, appIconKey(target.packageName), "pack:${data.pack.packageName}:$drawable",
                        state(target).status, state(target).needsIcon || state(target).unthemeable) }
            },
            onSelect = { item -> targets().firstOrNull { it.packageName == item.key }?.let { assign(it, data, drawable) } })
    }

    private fun failedPackNames(data: PackData): Set<String> {
        val prefix = "pack:${data.pack.packageName}:"
        return failedIcons.filter { it.startsWith(prefix) }.mapTo(hashSetOf()) { it.removePrefix(prefix) }
    }

    private fun availableIconNames(data: PackData): List<String> {
        val failed = failedPackNames(data)
        return data.drawables.filter { data.isDrawableAvailable(it) && it !in failed }
    }

    /**
     * A full-screen picker. The keyboard only shortens the result list instead of
     * covering a fixed-height sheet, wide and unfolded screens get more columns,
     * and the subtitle and actions step aside while typing.
     */
    private fun visualSheet(
        title: String,
        subtitle: String,
        grid: Boolean,
        items: (SearchQuery) -> List<VisualItem>,
        suggested: ((SearchQuery) -> List<VisualItem>)? = null,
        quickActions: List<Pair<String, () -> Unit>> = emptyList(),
        actions: List<Pair<String, () -> Unit>> = emptyList(),
        searchHint: String = getString(if (grid) R.string.search_icons_or_apps_hint else R.string.search_names_or_packages_hint),
        onDismiss: (() -> Unit)? = null,
        onSelect: (VisualItem) -> Unit,
    ) {
        val dialog = AppCompatDialog(this, R.style.Theme_MagicThemer_Picker)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val headings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headings.addView(label(title, 20f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val subtitleView = label(subtitle, 12f, muted = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        headings.addView(subtitleView)
        header.addView(headings, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button(getString(R.string.action_close), borderless = true) { dialog.dismiss() }, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
        panel.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val search = searchField(panel, searchHint)
        val quickRow = if (quickActions.isEmpty()) null else LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            quickActions.forEachIndexed { index, (text, action) ->
                addView(button(text, tonal = true) { dialog.dismiss(); if (!busy) action() },
                    LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (index > 0) marginStart = dp(8) })
            }
        }
        quickRow?.let { panel.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }) }
        val adapter = VisualAdapter(this, thumbnails, grid) { item ->
            if (!busy) { dialog.dismiss(); onSelect(item) }
        }
        val suggestedAdapter = suggested?.let { VisualAdapter(this, thumbnails, grid) { item -> if (!busy) { dialog.dismiss(); onSelect(item) } } }
        val suggestedHeader = suggested?.let { SheetSectionHeader(getString(R.string.sheet_suggested_header)) }
        val catalogueHeader = suggested?.let { SheetSectionHeader(getString(R.string.sheet_all_pack_icons)) }
        val contentAdapter = if (suggestedAdapter == null) adapter else ConcatAdapter(suggestedHeader!!, suggestedAdapter, catalogueHeader!!, adapter)
        val list = recycler(contentAdapter, grid)
        if (suggestedAdapter != null) {
            val columns = list.layoutManager as GridLayoutManager
            columns.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    val catalogueStart = suggestedHeader!!.itemCount + suggestedAdapter.itemCount
                    val header = (suggestedHeader.itemCount == 1 && position == 0) || position == catalogueStart
                    return if (header) columns.spanCount else 1
                }
            }
        }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        val controls = if (actions.isEmpty()) null else LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        controls?.let { row ->
            actions.forEachIndexed { index, (text, action) ->
                row.addView(button(text, outlined = true) { dialog.dismiss(); if (!busy) action() },
                    LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (index > 0) marginStart = dp(8) })
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        fun updateResults(text: String, scrollToTop: Boolean) {
            val query = SearchQuery(text)
            val matches = items(query)
            val recommendations = suggested?.invoke(query).orEmpty()
            // While searching, a separate suggestion section would push matches
            // behind the keyboard, so suggestions lead one ranked result grid.
            val separate = query.isBlank
            suggestedAdapter?.submit(if (separate) recommendations else emptyList())
            suggestedHeader?.update(
                if (recommendations.isEmpty()) getString(R.string.sheet_suggested_none)
                else getString(R.string.sheet_suggested_count, recommendations.size),
                visible = separate,
            )
            val results = if (separate || recommendations.isEmpty()) matches else {
                val byKey = matches.associateBy { it.key }
                recommendations.map { byKey[it.key] ?: it.copy(subtitle = "") } + matches.filter { item -> recommendations.none { it.key == item.key } }
            }
            catalogueHeader?.update(
                if (separate) getString(R.string.sheet_all_pack_icons_count, matches.size)
                else getString(R.string.sheet_matching_icons_count, results.size),
            )
            adapter.submit(results) { if (scrollToTop) list.scrollToPosition(0) }
        }
        updateResults("", false)
        watchSearch(search) { updateResults(search.text.toString(), true) }
        ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left + dp(16), bars.top + dp(8), bars.right + dp(16), maxOf(bars.bottom, ime.bottom) + dp(8))
            val keyboard = insets.isVisible(WindowInsetsCompat.Type.ime())
            subtitleView.visibility = if (keyboard) View.GONE else View.VISIBLE
            quickRow?.visibility = if (keyboard) View.GONE else View.VISIBLE
            controls?.visibility = if (keyboard) View.GONE else View.VISIBLE
            WindowInsetsCompat.CONSUMED
        }
        dialog.setContentView(panel)
        dialog.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnDismissListener { list.adapter = null; onDismiss?.invoke() }
        dialog.show()
    }

    private inner class SheetSectionHeader(private var value: String) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var shown = true
        override fun getItemCount(): Int = if (shown) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            object : RecyclerView.ViewHolder(label("", 14f, muted = true, bold = true).apply {
                setPadding(dp(4), dp(14), dp(4), dp(10)); layoutParams = RecyclerView.LayoutParams(-1, -2)
                ViewCompat.setAccessibilityHeading(this, true)
            }) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) { (holder.itemView as TextView).text = value }
        fun update(text: String, visible: Boolean = true) {
            value = text
            when {
                visible && !shown -> { shown = true; notifyItemInserted(0) }
                !visible && shown -> { shown = false; notifyItemRemoved(0) }
                visible -> notifyItemChanged(0)
            }
        }
    }

    private fun openThemePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, OPEN_THEME)
    }

    private fun importTheme(uri: Uri) {
        beginTask(TASK_OPEN, getString(R.string.status_opening_theme))
        background(R.string.error_open_theme_failed) {
            val copy = File.createTempFile("imported-", ".hnt", themeWorkDir)
            var opened: ThemeDocument? = null
            try {
                // A saved theme's grant can lapse, or its file can move.
                val input = try { contentResolver.openInputStream(uri) } catch (_: SecurityException) {
                    throw failure(R.string.error_file_unavailable)
                } catch (_: java.io.FileNotFoundException) {
                    throw failure(R.string.error_file_unavailable)
                } ?: throw failure(R.string.error_file_unreadable)
                input.use { source -> copy.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024); var total = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val count = source.read(buffer); if (count < 0) break
                        total += count; ensure(total <= ThemeEditor.MAX_ARCHIVE_BYTES, R.string.error_theme_too_large)
                        output.write(buffer, 0, count)
                    }
                } }
                val imported = ThemeEditor.open(copy)
                opened = imported
                // Previews this app drew are refreshed by default; an author's artwork is kept.
                val generatedPreview = imported.hasTaggedGeneratedPreview || runCatching { ThemePreviewRenderer.isLegacyGenerated(imported.iconsPreview) }.getOrDefault(false)
                val history = exportHistory.find(imported.sourceSha256, imported.iconsSha256)
                val name = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "" } }.getOrNull().orEmpty()
                ui(onDiscard = { ThemeEditor.close(imported); copy.delete() }) {
                    saveSession()
                    val old = document
                    vm.recipeId = null
                    vm.sourceUri = uri.toString()
                    document = imported; appliedPack = null; choices.clear(); removedPackages.clear(); vm.resetPackages.clear()
                    vm.lastExportedIconCount = 0; vm.lastExportedPackLabel = ""
                    wallpaperFile = null; wallpaperLabel = ""
                    // An opened theme keeps its look until the user asks for another.
                    iconShape = IconShapeStyle(); systemIcons = SystemIconStyle.PACK
                    importedCustomizations.clear()
                    importedHistoryMatched = history != null
                    history?.customizedPackages?.let(importedCustomizations::addAll)
                    ready = false
                    titleInput.setText(imported.title.ifBlank { DEFAULT_IMPORTED_TITLE }); designerInput.setText(imported.designer); briefInput.setText(imported.briefInfo)
                    replaceIcons.isChecked = false
                    repairCompatibility.isChecked = true
                    refreshPreview.isChecked = generatedPreview
                    extension = if (name.endsWith(".hwt", true)) "hwt" else "hnt"
                    formatInput.setText(formatLabels()[if (extension == "hwt") 1 else 0], false)
                    ready = true
                    old?.let { ThemeEditor.close(it); if (it.sourceFile != copy) it.sourceFile.delete() }
                    saveSession(); persist(); refreshUi()
                    setBusy(false, getString(R.string.status_theme_opened_copy))
                    if (imported.warnings.isNotEmpty()) showThemeDetails()
                }
            } catch (failure: Throwable) {
                opened?.let(ThemeEditor::close); copy.delete(); throw failure
            }
        }
    }

    /** Choices and details that a save would capture, so an unchanged session needs no confirmation. */
    private fun workFingerprint(title: String = titleInput.text.toString().trim()): String {
        val text = buildString {
            append("source ").append(document?.sourceSha256).append("\npack ").append(packData?.pack?.packageName)
            append("\napplied ").append(appliedPack?.pack?.packageName).append("\nwallpaper ").append(wallpaperFile)
            choices.entries.sortedBy { it.key }.forEach { (pkg, choice) -> append("\nchoice ").append(pkg).append(' ').append(choice.pack).append(' ').append(choice.drawable) }
            removedPackages.sorted().forEach { append("\nremoved ").append(it) }
            listOf(wholePack, replaceIcons, styleUnmatched, liveCalendar, repairCompatibility, refreshPreview)
                .forEach { append("\nswitch ").append(it.isChecked) }
            // Only when set, so work saved before these options existed still counts as saved.
            if (iconShape.isActive) append("\nshape ").append(iconShape.serialize())
            if (systemIcons != SystemIconStyle.PACK) append("\nsystem ").append(systemIcons.name)
            append("\ntext ").append(title)
            listOf(designerInput, briefInput).forEach { append("\ntext ").append(it.text.toString().trim()) }
        }
        return ThemeExportHistory.hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
    }

    /** True when New theme or Open theme would lose edits made since the last verified save. */
    private fun hasUnsavedWork(): Boolean {
        val source = document
        val title = titleInput.text.toString().trim(); val designer = designerInput.text.toString().trim(); val brief = briefInput.text.toString().trim()
        // New theme resets these switches, so turning them away from their defaults is work too.
        val switches = !wholePack.isChecked || replaceIcons.isChecked || !repairCompatibility.isChecked || iconShape.isActive || systemIcons != SystemIconStyle.PACK
        val edited = choices.isNotEmpty() || removedPackages.isNotEmpty() || (source != null && appliedPack != null) || wallpaperFile != null || switches || if (source != null) {
            title != source.title.trim().ifBlank { DEFAULT_IMPORTED_TITLE } || designer != source.designer.trim() || brief != source.briefInfo.trim()
        } else {
            (title.isNotEmpty() && title != packTitle() && title != DEFAULT_TITLE) || designer != defaultDesigner() || brief.isNotEmpty()
        }
        return vm.resetPackages.isNotEmpty() || (edited && workFingerprint() != preferences.getString(SAVED_FINGERPRINT, null))
    }

    private fun confirmDiscard(message: Int, action: () -> Unit) {
        if (!hasUnsavedWork()) { action(); return }
        MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_discard_title).setMessage(message)
            .setPositiveButton(R.string.action_discard) { _, _ -> if (!busy) action() }
            .setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun newTheme() {
        vm.recipeId = null
        val old = document
        document = null; vm.sourceUri = null; appliedPack = null; choices.clear(); removedPackages.clear(); vm.resetPackages.clear()
        importedCustomizations.clear(); importedHistoryMatched = false
        vm.lastExportedIconCount = 0; vm.lastExportedPackLabel = ""
        wallpaperFile = null; wallpaperLabel = ""
        iconShape = IconShapeStyle(); systemIcons = SystemIconStyle.PACK
        old?.let { ThemeEditor.close(it); it.sourceFile.delete() }
        ready = false
        titleInput.setText(packTitle()); designerInput.setText(defaultDesigner()); briefInput.setText("")
        wholePack.isChecked = true; replaceIcons.isChecked = false
        repairCompatibility.isChecked = true
        ready = true
        saveSession(); persist(); refreshUi()
        status.setText(R.string.status_new_theme)
    }

    /**
     * Save the theme. HONOR Themes shows one theme per name and designer, so first look for
     * files already holding this one and ask whether to update it or save a separate theme.
     * [renaming] is the file just saved, which should take the new name instead of staying behind.
     */
    private fun exportTheme(
        renaming: ThemeCopies.Copy? = null, copyFrom: ReviewSource? = null, keepPicks: Boolean = true,
        unavailable: Boolean = false, title: String = titleInput.text.toString().trim(),
    ) {
        if (title.isBlank()) { titleInput.error = getString(R.string.error_enter_theme_name); tabs.getTabAt(2)?.select(); return }
        val designer = designerInput.text.toString()
        val source = document
        // An unedited copy of an opened theme stays byte-identical, name included.
        if (copyFrom == null && source != null && title == source.title.trim() && !hasThemeEdits(source)) { buildTheme(title, replacing = listOfNotNull(renaming)); return }
        val openedUri = vm.sourceUri.takeIf { source != null }
        val hasPack = (if (source == null) packData else appliedPack) != null
        val recipeId = vm.recipeId
        val renamingCopy = renaming?.takeIf { vm.copyOnly }
        setBusy(true, getString(R.string.status_checking_name))
        vm.runBackground(R.string.error_build_failed) { vmRef, appCtx ->
            val found = vmRef.themeCopies.find(title, designer, openedUri).let { all ->
                // The opened file may be unreachable by now, but the copy still has its name.
                if (source == null || !ThemeIdentity(source.title, source.designer, "").isSameTheme(title, designer) || all.own.isNotEmpty() || all.others.isNotEmpty()) all
                else all.copy(others = listOf(appCtx.getString(R.string.name_prompt_opened_theme)))
            }.let { all -> all.copy(own = all.own.filterNot { it.uri == renaming?.uri }) }
            val prompt = MainViewModel.NamePrompt(title, found, renaming)
            val saved = vmRef.savedThemes.all()
            val baseline = when {
                copyFrom != null -> copyFrom
                renamingCopy != null -> ReviewSource(renamingCopy, saved.firstOrNull { it.sha256 == renamingCopy.sha256 })
                else -> ReviewSource.find(found.own, saved, recipeId, title, designer, source?.sourceSha256, hasPack)
            }
            vmRef.dispatchUi { host ->
                host.setBusy(false, "")
                when {
                    // A copy must have an unused identity, even if the user retypes the original title.
                    copyFrom != null && (found.own.isNotEmpty() || found.others.isNotEmpty() || title in found.titles) ->
                        host.askForCopy(prompt, copyFrom, keepPicks, unavailable)
                    unavailable -> host.buildTheme(title, copyOnly = true)
                    baseline != null -> host.stageReview(ReviewRequest(prompt, baseline, keepPicks))
                    found.own.isEmpty() && found.others.isEmpty() ->
                        host.buildTheme(title, found.newestVersion, listOfNotNull(renaming), found.unreachable)
                    else -> { vmRef.pendingNamePrompt = prompt; host.showNamePrompt(prompt) }
                }
            }
        }
    }

    /** Edits to an opened theme besides its name. */
    private fun hasThemeEdits(source: ThemeDocument): Boolean {
        val repair = source.compatibilityRepairAvailable && repairCompatibility.isChecked
        // An older or author's preview replaced on request is itself an edit.
        val previewOutdated = !repair && refreshPreview.isChecked && source.iconEntries.isNotEmpty() && !source.hasCurrentGeneratedPreview
        return choices.isNotEmpty() || removedPackages.isNotEmpty() || vm.resetPackages.isNotEmpty() || appliedPack != null || repair || previewOutdated ||
            iconShape.isActive || systemIcons != SystemIconStyle.PACK ||
            wallpaperFile?.takeIf(::isPrivateName) != null || designerInput.text.toString() != source.designer || briefInput.text.toString() != source.briefInfo
    }

    private fun stageReview(request: ReviewRequest) {
        val prompt = request.prompt
        buildTheme(prompt.title, prompt.found.newestVersion, request.replacing,
            prompt.found.unreachable, request)
    }

    private fun buildTheme(
        title: String, versionFloor: String? = null, replacing: List<ThemeCopies.Copy> = emptyList(),
        unreachable: List<String> = emptyList(), review: ReviewRequest? = null, copyOnly: Boolean = false,
    ) {
        val source = document
        val designer = designerInput.text.toString()
        val brief = briefInput.text.toString()
        val format = extension
        val removed = if (source != null && removedPackages.isNotEmpty())
            ThemeEditor.removalTargets(removedPackages, apps.associate { it.packageName to it.activities })
        else removedPackages.toSet()
        val replaceAll = source != null && appliedPack != null && replaceIcons.isChecked
        val repair = source?.compatibilityRepairAvailable == true && repairCompatibility.isChecked
        val refresh = source != null && !repair && refreshPreview.isChecked && source.iconEntries.isNotEmpty()
        val currentPack = if (source == null) packData else appliedPack
        val includeStyle = styleUnmatched.isChecked
        val includeLiveCalendar = liveCalendar.isChecked
        val shape = iconShape
        val systemStyle = systemIcons
        val keptCustomIcons = if (source == null || replaceAll) emptySet() else importedCustomizations.toSet()
        val assignments = choices.toMap()
        val reset = vm.resetPackages.toSet()
        val wallpaperSource = wallpaperFile?.takeIf(::isPrivateName)?.let { File(wallpaperDir, it) }
        val hasEdits = source != null && hasThemeEdits(source)
        // Keep an imported theme's preview unless it is being repaired or refreshed after edits.
        val regeneratePreview = source == null || repair || (refresh && (hasEdits || title != source.title.trim()))
        val priorCustomizations = when {
            source == null || replaceAll -> emptySet()
            importedHistoryMatched -> importedCustomizations.toSet()
            selectedPackPackages.isNotEmpty() -> source.iconEntries.keys.filterTo(hashSetOf()) { it in installedPackages && it !in selectedPackPackages }
            else -> emptySet()
        }
        val currentApps = apps.toList()
        val currentPacks = packs.toList()
        val includeAll = wholePack.isChecked
        val sourceLabel = packData?.pack?.label ?: "Selected icons"
        val fingerprint = workFingerprint(title)
        // New themes keep the recipe that rebuilds them; an edited copy reopens from its file.
        val currentChoices = assignments.map { (pkg, choice) -> SavedChoice(pkg, choice.pack, choice.drawable) }
        val recipe = if (source != null) null else SavedRecipe(designer, brief, includeAll, styleUnmatched.isChecked, liveCalendar.isChecked,
            currentChoices, removed, wallpaperFile, wallpaperLabel, shape, systemStyle)
        // HONOR Themes only refreshes a theme it knows when the version rises.
        val knownVersion = ThemeMetadata.newestVersion(listOfNotNull(versionFloor, preferences.getString("exportVersion:$title", null)))
        val nextVersion = if (knownVersion == null) ThemeArchive.SCHEMA_VERSION
            else ThemeMetadata.newestVersion(listOf(ThemeArchive.SCHEMA_VERSION, ThemeMetadata.bumpVersion(knownVersion))) ?: ThemeArchive.SCHEMA_VERSION
        beginTask(TASK_EXPORT, getString(R.string.status_preparing_theme))
        // Capture zero MainActivity references inside this worker closure so a destroyed Activity
        // undergoing config change can be GC'd immediately during large exports.
        vm.runExport(review, source) { vmRef, appCtx, before ->
            val workDir = vmRef.themeWorkDir
            val exportApps = if (review == null) currentApps else appCtx.discoverApps()
            val exportPacks = if (review == null) currentPacks else vmRef.repository.discover()
            val base = if (review == null || currentPack == null) currentPack else {
                // The pack may have updated while the editor was open.
                vmRef.repository.clearResourceCache()
                val pack = exportPacks.firstOrNull { it.packageName == currentPack.pack.packageName }
                    ?: throw userFailure(appCtx, R.string.status_saved_pack_missing)
                vmRef.repository.load(pack)
            }
            val basePack = base?.pack
            val previous = review?.source?.saved?.recipe
            val picks = before?.let {
                val history = vmRef.exportHistory.find(it.sourceSha256, it.iconsSha256)
                PackUpdate.Picks(history?.customizedPackages.orEmpty(), previous?.choices.orEmpty(),
                    currentChoices, removed, it.iconEntries.keys, reset)
            }
            val wallpaper = wallpaperSource?.let { file -> if (file.isFile) file.readBytes() else throw userFailure(appCtx, R.string.error_wallpaper_missing) }
            val selected = buildExportCandidates(vmRef, appCtx, base, assignments, exportApps, exportPacks, includeAll,
                source != null, removed, systemStyle, keptCustomIcons, picks)
            val eligible = picks?.protectedPackages().orEmpty()
            val protected = if (review?.keepPicks == true) eligible else emptySet()
            val chosenIcons = if (protected.isEmpty()) selected else {
                val byPackage = selected.associateBy { it.packageName }
                protected.map { byPackage[it] ?: RenderCandidate.SavedIcon(it) } + selected.filterNot { it.packageName in protected }
            }
            checkCondition(appCtx, source != null || chosenIcons.isNotEmpty(), R.string.error_no_icons_selected)
            val replacements = if (source != null) SpooledIcons(workDir) else null
            val keptEntries = if (source != null && !replaceAll) source.iconEntries.keys - removed else emptySet()
            // A new shape covers the opened theme's own icons too, not just the ones being replaced.
            val candidates = if (!shape.isActive) chosenIcons else {
                val replaced = chosenIcons.mapTo(hashSetOf()) { it.packageName }
                chosenIcons + keptEntries.filter { it !in replaced }.map { RenderCandidate.KeptIcon(it) }
            }
            val baseInnerEntries = if (source == null) 0 else {
                val dropped = if (replaceAll) source.iconEntries.size else removed.count { it in source.iconEntries }
                (source.innerEntryCount - dropped).coerceAtLeast(0)
            }
            val streamedIcons = if (source == null) ThemeArchive.StreamingIcons(workDir) else null
            val previewPackages = if (!regeneratePreview) emptyList() else {
                val artwork = candidates.associate { it.packageName to it.artworkKey }
                ThemePreview.pickPackages(candidates.map { it.packageName } + keptEntries, exportApps.map { it.packageName }, artwork::get)
            }
            val previewWanted = previewPackages.toHashSet()
            val previewIcons = HashMap<String, Bitmap>()
            // Bounded LRU cache of encoded PNGs keyed by artworkKey avoids re-rendering and
            // re-compressing the same drawable when dozens of OEM packages share one icon.
            val pngBuffer = ByteArrayOutputStream(16 * 1024)
            val pngCache = object : LinkedHashMap<String, ByteArray>(128, 0.75f, true) {
                var cachedBytes = 0L
                fun putBounded(key: String, value: ByteArray) {
                    if (value.size > EXPORT_PNG_CACHE_MAX_BYTES) return
                    remove(key)?.let { cachedBytes -= it.size }
                    put(key, value)
                    cachedBytes += value.size
                    val iter = entries.iterator()
                    while (cachedBytes > EXPORT_PNG_CACHE_MAX_BYTES && iter.hasNext()) {
                        cachedBytes -= iter.next().value.size
                        iter.remove()
                    }
                }
            }
            val missingArtwork = HashSet<String>()
            // Which packages really got a new icon, for the export history.
            val stored = HashSet<String>()
            var missing = 0; var omittedForBudget = 0; var bytes = 0L; var addedNew = 0
            val reserveEntries = ThemeDynamicAssets.RESERVED_ENTRIES
            val editReserveBytes = ThemeDynamicAssets.RESERVED_IMAGES.toLong() * ThemeArchive.MAX_ICON_BYTES
            // HONOR clips every flat icon in an opened theme that has slider masks, so new icons must fill the square.
            val fillsSliderMasks = source?.hasLevelMasks == true && !shape.isActive
            val sliderMask = if (fillsSliderMasks) levelMask(source!!, ThemePreviewRenderer.SOURCE_ICON_SIZE) else null
            fun clippedLikePhone(small: Bitmap): Bitmap = if (sliderMask == null) small else editPixels(small) { pixels, _ -> IconShaper.clip(pixels, sliderMask) }
            // With HONOR's slider the exported art is square, so previews get the cut the phone will add.
            fun previewBitmap(png: ByteArray, rendered: Bitmap?): Bitmap? {
                val small = if (rendered != null) Bitmap.createScaledBitmap(rendered, ThemePreviewRenderer.SOURCE_ICON_SIZE, ThemePreviewRenderer.SOURCE_ICON_SIZE, true)
                    else decodeThemePngBytes(png, ThemePreviewRenderer.SOURCE_ICON_SIZE)
                if (small == null || !shape.usesHonorSlider) return small?.let(::clippedLikePhone)
                return editPixels(small) { pixels, size -> IconShaper.cut(pixels, size, shape) }
            }
            fun acceptEncodedIcon(pkg: String, png: ByteArray, renderedBitmap: Bitmap? = null) {
                if (streamedIcons != null) {
                    if (streamedIcons.canAccept(png.size)) {
                        streamedIcons.addIcon(pkg, png)
                        stored += pkg
                        bytes += png.size
                        if (pkg in previewWanted) {
                            previewBitmap(png, renderedBitmap)?.let { previewIcons[pkg] = it }
                        }
                    } else {
                        omittedForBudget++
                    }
                } else {
                    val isNew = pkg !in keptEntries && !replacements!!.containsKey(pkg)
                    val projectedEntries = baseInnerEntries + addedNew + (if (isNew) 1 else 0) + reserveEntries
                    // Redrawing an icon the theme already has adds no entry.
                    if (bytes + png.size + editReserveBytes <= ThemeArchive.MAX_TOTAL_ICON_BYTES && (!isNew || projectedEntries <= ThemeArchive.MAX_ICON_COUNT)) {
                        replacements!!.add(pkg, png)
                        stored += pkg
                        if (isNew) addedNew++
                        bytes += png.size
                        if (pkg in previewWanted) {
                            previewBitmap(png, renderedBitmap)?.let { previewIcons[pkg] = it }
                        }
                    } else {
                        // Some icons in the new shape and some in the old would look broken on the phone.
                        if (shape.isActive && !isNew) throw NoticeException(Notice(Notice.Kind.THEME_ICON_LIMIT))
                        omittedForBudget++
                    }
                }
            }
            /** Encodes [rendered] in the theme's shape and adds it; false when it can't be stored. Recycles [rendered]. */
            fun addRendered(pkg: String, rendered: Bitmap, cacheKey: String? = null): Boolean {
                val bitmap = when {
                    shape.isActive -> editPixels(rendered) { pixels, size -> shapeForExport(pixels, size, shape) }
                    fillsSliderMasks -> editPixels(rendered) { pixels, size -> IconShaper.fill(pixels, size) }
                    else -> rendered
                }
                return try {
                    val png = encodePngBitmap(appCtx, bitmap, pngBuffer)
                    if (png.size > ThemeArchive.MAX_ICON_BYTES) false else {
                        cacheKey?.let { pngCache.putBounded(it, png) }
                        acceptEncodedIcon(pkg, png, bitmap)
                        true
                    }
                } finally { bitmap.recycle() }
            }
            fun addPackIcon(candidate: RenderCandidate.PackIcon): Boolean {
                pngCache[candidate.artworkKey]?.let { acceptEncodedIcon(candidate.packageName, it); return true }
                if (candidate.artworkKey in missingArtwork) return false
                val bitmap = vmRef.repository.render(candidate.data, candidate.mapping, ICON_SIZE)
                return (bitmap != null && addRendered(candidate.packageName, bitmap, candidate.artworkKey)).also { if (!it) missingArtwork += candidate.artworkKey }
            }
            /** Redraws an icon the opened theme already has in the new shape. */
            fun addKeptIcon(pkg: String): Boolean {
                val bitmap = ThemeEditor.readIcon(source!!, pkg)?.let { decodeThemePngBytes(it, ICON_SIZE) }
                return (bitmap != null && addRendered(pkg, bitmap)).also { stored -= pkg }
            }
            val output = File.createTempFile("export-", ".$format", workDir)
            try {
                candidates.forEachIndexed { index, candidate ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val pkg = candidate.packageName
                    if (pkg in protected) {
                        // Read one verified PNG at a time. Never feed an already shaped pick through the same mask twice.
                        val original = checkNotNull(ThemeEditor.readIcon(checkNotNull(before), pkg))
                        if (shape.isActive && (source != null || previous?.iconShape != shape)) {
                            val bitmap = decodeThemePngBytes(original, ICON_SIZE)
                            checkCondition(appCtx, bitmap != null && addRendered(pkg, bitmap), R.string.error_no_icons_readable)
                        } else acceptEncodedIcon(pkg, original)
                        if (pkg !in stored) throw NoticeException(Notice(Notice.Kind.THEME_ICON_LIMIT))
                        picks!!.kept += pkg
                    } else when (candidate) {
                        is RenderCandidate.SavedIcon -> error("Unprotected saved icon")
                        is RenderCandidate.PackIcon -> if (!addPackIcon(candidate)) missing++
                        is RenderCandidate.SystemIcon -> {
                            val bitmap = renderSystemIcon(appCtx.packageManager, candidate.packageName, candidate.style, ICON_SIZE)
                            val added = bitmap != null && addRendered(candidate.packageName, bitmap)
                            if (!added && (candidate.pack == null || !addPackIcon(candidate.pack))) missing++
                        }
                        is RenderCandidate.KeptIcon -> if (!addKeptIcon(candidate.packageName)) missing++
                        is RenderCandidate.CustomImage -> {
                            val png = readCustomPng(vmRef, candidate.fileName)
                            if (png == null) {
                                missing++
                            } else if (shape.isActive || fillsSliderMasks) {
                                val bitmap = decodeThemePngBytes(png, ICON_SIZE)
                                if (bitmap == null || !addRendered(candidate.packageName, bitmap)) missing++
                            } else {
                                acceptEncodedIcon(candidate.packageName, png)
                            }
                        }
                    }
                    if (pkg in assignments && pkg !in stored) picks?.missing?.add(pkg)
                    // When the new artwork can't be used, the old icon stays and needs the new shape as well.
                    if (shape.isActive && candidate !is RenderCandidate.KeptIcon && candidate.packageName in keptEntries && candidate.packageName !in stored) addKeptIcon(candidate.packageName)
                    if (index % 20 == 0) vmRef.postStatus(appCtx.getString(R.string.status_rendering_icons, index + 1, candidates.size))
                }
                val writtenIcons = streamedIcons?.count ?: replacements!!.size
                if (candidates.isNotEmpty() && (source == null || replaceAll)) checkCondition(appCtx, writtenIcons > 0, R.string.error_no_icons_readable)
                vmRef.postStatus(appCtx.getString(R.string.status_packaging_theme))
                val packStyle = if (includeStyle) buildFallbackStyleAsset(vmRef.repository, appCtx, base) else null
                val fallbackStyle = if (shape.isActive) buildShapedFallback(appCtx, shape, packStyle, base?.fallbackStyle?.scale ?: 1f) else packStyle
                val protectsCalendar = protected.any { it in setOf("com.hihonor.calendar", "com.android.calendar", "com.huawei.calendar") }
                val dynamicCalendar = (if (includeLiveCalendar && !protectsCalendar) buildDynamicCalendarAsset(vmRef.repository, appCtx, base, exportApps.mapTo(hashSetOf()) { it.packageName }, removed, assignments, shape) else null)
                val redrawnCalendar = if (shape.isActive && source != null && dynamicCalendar == null) reshapedCalendar(appCtx, source, shape) else emptyMap()
                if (source != null && !replaceAll) previewPackages.filter { it !in previewIcons && it !in removed }.forEach { pkg ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    ThemeEditor.readIcon(source, pkg)?.let { png -> decodeThemePngBytes(png, ThemePreviewRenderer.SOURCE_ICON_SIZE)?.let { previewIcons[pkg] = clippedLikePhone(it) } }
                }
                val shownIcons = previewPackages.mapNotNull(previewIcons::get)
                // A theme without static icons keeps its previews rather than getting a blank one.
                val preview = if (regeneratePreview && (source == null || repair || shownIcons.isNotEmpty())) {
                    val backdrop = wallpaper?.let { bytes -> WallpaperImage.decode({ bytes.inputStream() }, ThemePreview.HEIGHT) }
                    try { ThemePreviewRenderer.render(title, shownIcons, backdrop) } finally { backdrop?.recycle() }
                } else null
                val iconsPreview = preview
                // Older themes exported before blank-placeholder rejection may carry 100%-transparent
                // fallback PNGs; surgically remove only blank entries (and replace a blank border
                // with a minimal invisible non-blank border if valid backgrounds remain).
                var effectiveFallback = fallbackStyle
                var blankFallbackNames: Set<String> = emptySet()
                if (source != null && fallbackStyle == null) {
                    val allFallbacks = ThemeEditor.listFallbackEntries(source)
                    val entryBytes = allFallbacks.associateWith { ThemeEditor.readInnerEntry(source, it) }
                    blankFallbackNames = entryBytes.filterValues { it != null && isBlankPngBytes(it) }.keys
                    val nonBlankBgs = allFallbacks.filter { it.startsWith("icon_background") && it !in blankFallbackNames }
                    if ("icon_border.png" in blankFallbackNames && nonBlankBgs.isNotEmpty()) {
                        val borderPixels = ThemeDynamicAssets.minimalInvisibleBorderPixels(ICON_SIZE)
                        val invisible = Bitmap.createBitmap(borderPixels, ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                        val borderPng = try { encodePngBitmap(appCtx, invisible) } finally { invisible.recycle() }
                        effectiveFallback = ThemeFallbackStyle(
                            maskPng = entryBytes["icon_mask.png"]?.takeIf { "icon_mask.png" !in blankFallbackNames },
                            borderPng = borderPng,
                            backgroundPngs = nonBlankBgs.mapNotNull { entryBytes[it] }.take(ThemeDynamicAssets.MAX_BACKGROUNDS),
                        )
                        blankFallbackNames = emptySet()
                    }
                }
                output.outputStream().use { stream ->
                    if (source == null) ThemeArchive.writeStreamed(
                        stream, title, sourceLabel, streamedIcons!!, format,
                        preview = preview, iconsPreview = iconsPreview, tempDirectory = workDir, designer = designer, briefInfo = brief,
                        wallpaper = wallpaper, fallbackStyle = effectiveFallback, dynamicCalendar = dynamicCalendar, version = nextVersion,
                    ) else ThemeEditor.write(source, stream, title, designer, brief, replacements!!, removed, replaceAll, preview, iconsPreview,
                        upgradeMinimalProfile = repair, fallbackStyle = effectiveFallback, dynamicCalendar = dynamicCalendar, wallpaper = wallpaper,
                        bumpVersion = title == source.title.trim() || knownVersion != null, removedFallbackEntries = blankFallbackNames, versionFloor = knownVersion,
                        redrawnEntries = redrawnCalendar, supersedeAdaptive = stored)
                }
                val finalCustomized = (priorCustomizations - removed - stored) +
                    (assignments.keys - picks?.missing.orEmpty()).filter(stored::contains) + picks?.kept.orEmpty()
                val (archiveSha, iconsSha) = ThemeExportHistory.hashExport(output)
                // A byte-identical copy of someone else's theme doesn't make the original ours to replace.
                val history = if (source != null && archiveSha == source.sourceSha256 && !vmRef.exportHistory.hasArchive(archiveSha)) null
                    else ThemeExportRecord(archiveSha, iconsSha, title, basePack?.packageName, finalCustomized)
                val count = if (source == null || replaceAll) writtenIcons else (source.iconEntries.keys - removed + replacements!!.keys).size
                // Read back what was written: an edited copy's version depends on the opened theme's.
                val writtenVersion = ThemeFileInfo.read(output)?.version.orEmpty()
                val sameName = source != null && title == source.title.trim()
                val isNewerVersion = if (sameName) writtenVersion != ThemeFileInfo.read(source!!.sourceFile)?.version.orEmpty() else knownVersion != null
                val filenameStem = when {
                    isNewerVersion -> ThemeDynamicAssets.updateFilenameStem(title, writtenVersion)
                    sameName -> ThemeDynamicAssets.sanitizeHonorFilenameStem(title) + " edited"
                    else -> ThemeDynamicAssets.sanitizeHonorFilenameStem(title)
                }
                val calendarSuppressedByUser = protectsCalendar || setOf("com.hihonor.calendar", "com.android.calendar", "com.huawei.calendar").any { it in removed || it in assignments }
                val reportParts = buildList {
                    add(appCtx.resources.getQuantityString(R.plurals.report_icons_saved, count, count))
                    when {
                        // A shape replaces the pack's mask, and the slider its tiles too.
                        packStyle != null && shape.isActive && fallbackStyle?.backgroundPngs.isNullOrEmpty() -> Unit
                        packStyle != null -> add(appCtx.getString(R.string.report_fallback_included))
                        includeStyle && base?.fallbackStyle?.hasAssets == true -> add(appCtx.getString(R.string.report_fallback_skipped))
                    }
                    when {
                        dynamicCalendar != null && dynamicCalendar.needsLauncherModule && source?.hasLauncherModule == true -> add(appCtx.getString(R.string.report_live_calendar_existing_launcher))
                        dynamicCalendar != null -> add(appCtx.getString(R.string.report_live_calendar_included))
                        includeLiveCalendar && base?.calendarMappings?.isNotEmpty() == true && !calendarSuppressedByUser -> add(appCtx.getString(R.string.report_live_calendar_skipped))
                    }
                    if (shape.isActive) add(appCtx.getString(if (shape.usesHonorSlider) R.string.report_shape_adjustable else R.string.report_shape))
                    if (missing > 0) add(appCtx.resources.getQuantityString(R.plurals.report_missing_skipped, missing, missing))
                    if (omittedForBudget > 0) add(appCtx.getString(R.string.report_budget_omitted, omittedForBudget))
                    if (source != null && !repair && preview != null) add(appCtx.getString(R.string.report_preview_refreshed))
                    if (wallpaper != null) add(appCtx.getString(R.string.report_wallpaper_included))
                }
                val savedRecipe = if (picks != null) recipe?.copy(choices = picks.choicesForSave()) else recipe
                val pendingRecord = SavedTheme(UUID.randomUUID().toString(), 0L, title, "", "", 0L, count, format,
                    basePack?.packageName, basePack?.label, basePack?.let { vmRef.packVersion(it.packageName) }, savedRecipe,
                    designer = designer, sha256 = history?.archiveSha256.orEmpty())
                val staged = StagedExport(output, pendingRecord, history, writtenVersion, "$filenameStem.$format",
                    fingerprint, reportParts.joinToString("; ") + ".", (preview ?: source?.iconsPreview)?.let(::encodeSavedThumbnail),
                    sourceLabel, replacing, unreachable)
                if (review == null) {
                    vmRef.dispatchUi(onClearedDiscard = { output.delete() }) { it.acceptExport(staged, copyOnly) }
                } else {
                    val after = ThemeEditor.open(output)
                    try {
                        val installed = exportApps.mapTo(hashSetOf()) { it.packageName }
                        val recent = appCtx.installedSince(exportApps, review.source.saved?.savedAtMillis ?: 0L)
                        val rows = PackUpdate.compare(installed, picks!!.custom, picks.missing, picks.kept, recent,
                            { ThemeEditor.readIcon(before, it) }, { ThemeEditor.readIcon(after, it) })
                        val result = PackReview(review, staged, before, after, rows, eligible.isNotEmpty())
                        vmRef.dispatchUi(onClearedDiscard = { result.close() }) { host ->
                            vmRef.pendingReview = result
                            host.apps = exportApps
                            host.installedPackages = installed
                            host.setBusy(false, host.getString(R.string.review_title))
                            host.showPackReview(result)
                        }
                    } catch (failure: Throwable) { ThemeEditor.close(after); throw failure }
                }
            } catch (failure: Throwable) { output.delete(); throw failure }
            finally { pngCache.clear(); streamedIcons?.close(); replacements?.close(); previewIcons.values.forEach { it.recycle() } }
        }
    }

    /** History, version counters and the picker belong to a confirmed export, never a cancelled review. */
    private fun acceptExport(staged: StagedExport, copyOnly: Boolean) {
        setBusy(true, getString(R.string.status_preparing_theme))
        vm.runBackground(R.string.error_build_failed) { vmRef, _ ->
            val record = staged.record
            if (staged.version.isNotBlank()) vmRef.preferences.edit().putString("exportVersion:${record.title}", staged.version).apply()
            staged.history?.let { runCatching { vmRef.exportHistory.record(it) } }
            runCatching {
                val preview = File(vmRef.savedPreviewDir, PENDING_PREVIEW)
                if (staged.thumbnail != null) preview.writeBytes(staged.thumbnail) else preview.delete()
            }
            vmRef.dispatchUi(onClearedDiscard = { staged.output.delete() }) { host ->
                host.pendingExport?.let(::File)?.takeIf(host::isWorkingExport)?.delete()
                host.pendingExport = staged.output.absolutePath
                host.pendingReport = staged.report
                vmRef.lastExportedIconCount = record.iconCount
                vmRef.lastExportedPackLabel = staged.packLabel
                vmRef.preferences.edit().putString(PENDING_FINGERPRINT, staged.fingerprint)
                    .putString(PENDING_SAVED, SavedThemeLibrary.format(record)).apply()
                host.pendingPickerName = staged.filename
                vmRef.pendingReplacements = staged.replacing
                vmRef.unreachableCopies = staged.unreachable
                vmRef.copyOnly = copyOnly
                host.persist()
                host.setBusy(false, host.getString(R.string.status_export_choose_location, staged.report))
                if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.launchSavePicker()
            }
        }
    }

    private fun askForCopy(prompt: MainViewModel.NamePrompt, from: ReviewSource, keep: Boolean, unavailable: Boolean = false) {
        val message = getString(if (unavailable) R.string.review_unavailable else R.string.name_prompt_separate_message)
        showCopyTitlePrompt(prompt, message, { status.setText(R.string.status_save_cancelled) }, null) { name ->
            exportTheme(copyFrom = from, keepPicks = keep, unavailable = unavailable, title = name)
        }
    }

    private fun showPackReview(review: PackReview) {
        if (reviewDialog?.isShowing == true) return
        val request = review.request
        val prompt = request.prompt
        val found = prompt.found
        val updating = request.replacing.isNotEmpty()
        val conflict = request.divergent || !updating && (found.others.isNotEmpty() || request.source.saved?.let {
            it.title.trim() == prompt.title && it.designer.trim() == designerInput.text.toString().trim()
        } == true)
        val warning = buildList {
            if (request.divergent) add(getString(R.string.review_different_copies))
            if (updating) add(resources.getQuantityString(R.plurals.name_prompt_update_message, request.replacing.size,
                request.replacing.joinToString("\n") { "• ${it.label}" }))
            if (found.others.isNotEmpty()) add(getString(R.string.name_prompt_update_others, found.others.joinToString(", ")))
            if (conflict) add(getString(R.string.review_copy_hint))
        }.joinToString("\n\n")
        reviewDialog = PackReviewDialog(this, review, apps, warning, conflict, ::decodeThemePngBytes) { action ->
            if (vm.pendingReview !== review) return@PackReviewDialog
            vm.pendingReview = null
            reviewDialog = null
            ReviewCleanup { review.close(accepted = action == ReviewAction.SAVE) }.enqueue(vm.worker)
            when (action) {
                ReviewAction.CANCEL -> status.setText(R.string.status_save_cancelled)
                ReviewAction.TOGGLE -> stageReview(request.copy(keepPicks = !request.keepPicks))
                ReviewAction.COPY -> askForCopy(prompt, request.source, request.keepPicks)
                ReviewAction.SAVE -> acceptExport(review.export, copyOnly = !updating)
            }
        }.show()
    }

    private fun launchSavePicker() {
        val name = pendingPickerName ?: return
        pendingPickerName = null; persist()
        if (pendingExport?.let(::File)?.takeIf(::isWorkingExport)?.isFile != true) {
            status.setText(R.string.status_working_export_unavailable); return
        }
        val folder = saveFolder.tree
        val format = name.substringAfterLast('.')
        fun hasFormat(copy: ThemeCopies.Copy) = copy.label.endsWith(".$format", ignoreCase = true)
        if (folder == null) {
            // Write over the earlier file where it is, under a new name, instead of asking for a place again.
            // Of several, the one in HONOR/Themes stays, so the theme doesn't leave the folder HONOR Themes reads.
            val sameFormat = vm.pendingReplacements.filter(::hasFormat)
            val earlier = sameFormat.firstOrNull { it.isInThemesFolder } ?: sameFormat.firstOrNull()
            if (earlier != null) saveExport(Uri.parse(earlier.uri), null, pickerName = name) else launchPicker(name)
            return
        }
        val earlier = vm.pendingReplacements.firstOrNull { ThemeCopies.isInFolder(it.uri, folder) }
        if (earlier == null) saveToFolder(folder, name) else saveExport(null, FolderSave(folder, name, Uri.parse(earlier.uri)))
    }

    private fun launchPicker(name: String, requestCode: Int = SAVE_THEME) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(intent, requestCode) }.onFailure { status.setText(R.string.status_picker_unavailable) }
    }

    override fun onResume() {
        super.onResume()
        adoptChosenAiShare()
        if (pendingPickerName != null && !busy) launchSavePicker()
        else if (initialized && !busy) consumePendingSharedImageIfReady()
    }

    /** Ask whether to update the theme HONOR Themes already knows by this name or to save a separate one. */
    private fun showNamePrompt(prompt: MainViewModel.NamePrompt) {
        val found = prompt.found
        fun cancelled() { vm.pendingNamePrompt = null; status.setText(R.string.status_save_cancelled) }
        fun build(replacing: List<ThemeCopies.Copy>) {
            vm.pendingNamePrompt = null
            buildTheme(prompt.title, found.newestVersion, listOfNotNull(prompt.renaming) + replacing, found.unreachable)
        }
        if (found.own.isEmpty()) {
            showCopyTitlePrompt(prompt, getString(R.string.name_prompt_used_message, prompt.title, found.others.joinToString(", ")), ::cancelled, keepName = { build(emptyList()) })
            return
        }
        val othersWarning = if (found.others.isEmpty()) "" else "\n\n" + getString(R.string.name_prompt_update_others, found.others.joinToString(", "))
        MaterialAlertDialogBuilder(this).setTitle(getString(R.string.name_prompt_update_title, prompt.title))
            .setMessage(resources.getQuantityString(R.plurals.name_prompt_update_message, found.own.size, found.own.joinToString("\n") { "• ${it.label}" }) + othersWarning)
            .setPositiveButton(R.string.action_update_theme) { _, _ -> build(found.own) }
            // Stacked buttons put the neutral one last, where a long message can push it out of view.
            .setNegativeButton(R.string.action_save_separately) { _, _ ->
                showCopyTitlePrompt(prompt, getString(R.string.name_prompt_separate_message), ::cancelled, null)
            }
            .setNeutralButton(R.string.action_cancel) { _, _ -> cancelled() }
            .setOnCancelListener { cancelled() }
            .show()
    }

    private fun showCopyTitlePrompt(
        prompt: MainViewModel.NamePrompt, message: String, cancelled: () -> Unit, keepName: (() -> Unit)?,
        save: (String) -> Unit = { titleInput.setText(it); exportTheme(prompt.renaming) },
    ) {
        val suggested = ThemeExportHistory.suggestUnusedTitle(prompt.title, prompt.found.titles)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        panel.addView(label(message, 14f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val nameInput = editorField(panel, getString(R.string.field_theme_name), 64, false).apply {
            setText(suggested)
            setSelection(suggested.length)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (keepName == null) R.string.name_prompt_separate_title else R.string.name_prompt_used_title)
            .setView(NestedScrollView(this).apply { addView(panel) })
            .setPositiveButton(R.string.action_save_new_name) { _, _ ->
                vm.pendingNamePrompt = null
                // The chosen name may be taken too, so it is checked like any other.
                save(nameInput.text.toString().trim().ifBlank { suggested })
            }
            .apply { if (keepName != null) setNeutralButton(R.string.action_keep_same_name) { _, _ -> keepName() } }
            .setNegativeButton(R.string.action_cancel) { _, _ -> cancelled() }
            .setOnCancelListener { cancelled() }
            .show()
    }

    @Deprecated("Platform document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val clipUris = data?.clipData?.let { clip ->
            buildList {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.toString()?.let(::add)
                }
            }
        }.orEmpty()
        val singleUri = data?.data?.toString()
        val allUris = (clipUris + listOfNotNull(singleUri)).distinct()
        val result = MainViewModel.DocumentResult(requestCode, resultCode, singleUri ?: clipUris.firstOrNull(), allUris)
        if (!initialized && requestCode in setOf(OPEN_THEME, SAVE_THEME, RECOVER_DOCUMENT, PICK_WALLPAPER, CHOOSE_FOLDER, PICK_CUSTOM_ICON, PICK_MULTIPLE_CUSTOM_ICONS, PICK_AI_GRID)) {
            deferredDocumentResult = result
            return
        }
        handleDocumentResult(result)
    }

    private fun handleDocumentResult(result: MainViewModel.DocumentResult) {
        val requestCode = result.requestCode
        val resultCode = result.resultCode
        val uri = result.uri?.let(Uri::parse)
        if (requestCode == OPEN_THEME) {
            if (resultCode == Activity.RESULT_OK && uri != null) importTheme(uri)
            return
        }
        if (requestCode == PICK_WALLPAPER) {
            if (resultCode == Activity.RESULT_OK && uri != null) importWallpaper(uri)
            return
        }
        if (requestCode == PICK_CUSTOM_ICON) {
            val targetPkg = vm.pendingCustomIconPackage
            vm.pendingCustomIconPackage = null
            persist()
            if (resultCode == Activity.RESULT_OK && uri != null) {
                val target = targetPkg?.let { pkg -> targets().firstOrNull { it.packageName == pkg } }
                importCustomIcon(uri, target, allowChangeTarget = target == null)
            }
            return
        }
        if (requestCode == PICK_MULTIPLE_CUSTOM_ICONS) {
            if (resultCode == Activity.RESULT_OK) {
                val picked = result.uris.take(ShareIconActivity.MAX_SHARED_IMAGES).map(Uri::parse)
                if (picked.isNotEmpty()) importMultipleCustomIcons(picked)
            }
            return
        }
        if (requestCode == PICK_AI_GRID) {
            val batch = vm.lastAiBatch
            if (resultCode == Activity.RESULT_OK && uri != null && batch != null) {
                importAiGridImage(uri, batch)
            }
            return
        }
        if (requestCode == CHOOSE_FOLDER) {
            if (resultCode == Activity.RESULT_OK && uri != null) useSaveFolder(uri)
            return
        }
        if (requestCode == RECOVER_DOCUMENT) {
            val key = preferences.getString(RECOVERY_SELECTION, null)
            preferences.edit().remove(RECOVERY_SELECTION).apply()
            if (resultCode == Activity.RESULT_OK && uri != null) recoverDocument(key, uri)
            else status.setText(R.string.status_recovery_available)
            return
        }
        if (requestCode != SAVE_THEME) return
        if (resultCode != Activity.RESULT_OK || uri == null) { status.setText(R.string.status_save_cancelled); return }
        saveExport(uri, null)
    }

    /** Where a folder save goes: a new document named [name], replacing [replacing] when the user chose to. */
    private data class FolderSave(val tree: Uri, val name: String, val replacing: Uri?, val confirmedHash: String? = null)

    /** Save straight into the chosen folder, asking first before replacing a file with the same name. */
    private fun saveToFolder(tree: Uri, name: String) {
        val export = pendingExport?.let(::File)
        setBusy(true, getString(R.string.status_saving_file))
        vm.runBackground(R.string.error_save_failed) { vmRef, _ ->
            runCatching { vmRef.saveFolder.removeStalePartials(tree) }
            val existing = vmRef.saveFolder.find(tree, name)
            val confirmedHash = existing?.let(vmRef.themeCopies::replacementHash)
            val folderName = vmRef.saveFolder.displayName(tree).orEmpty()
            // Another version of this theme can't be replaced under its own file name: HONOR Themes
            // would delete the new file. The folder gives the new one a free name instead.
            val keepBoth = existing != null && vmRef.themeCopies.identity(existing)
                ?.needsNewFileFor(export?.let { runCatching { ThemeFileInfo.read(it) }.getOrNull() }) == true
            vmRef.dispatchUi { host ->
                if (existing == null || keepBoth || vmRef.copyOnly) { host.saveExport(null, FolderSave(tree, name, null)); return@dispatchUi }
                val prompt = MainViewModel.ReplacePrompt(tree.toString(), name, existing.toString(), folderName, checkNotNull(confirmedHash))
                vmRef.pendingReplacePrompt = prompt
                host.setBusy(false, host.getString(R.string.status_save_name_taken, name))
                host.showReplacePrompt(prompt)
            }
        }
    }

    private fun showReplacePrompt(prompt: MainViewModel.ReplacePrompt) {
        val tree = Uri.parse(prompt.treeUri)
        val existing = Uri.parse(prompt.existingUri)
        MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_replace_title)
            .setMessage(getString(R.string.dialog_replace_message, prompt.name, prompt.folderName))
            .setPositiveButton(R.string.action_replace) { _, _ ->
                vm.pendingReplacePrompt = null
                saveExport(null, FolderSave(tree, prompt.name, existing, prompt.sha256))
            }
            .setNeutralButton(R.string.action_keep_both) { _, _ ->
                vm.pendingReplacePrompt = null
                saveExport(null, FolderSave(tree, prompt.name, null))
            }
            .setNegativeButton(R.string.action_choose_location) { _, _ ->
                vm.pendingReplacePrompt = null
                launchPicker(prompt.name)
            }
            .setOnCancelListener {
                vm.pendingReplacePrompt = null
                status.setText(R.string.status_save_cancelled)
            }
            .show()
    }

    /**
     * Copy the working export to [picked] or a new document in [folder], verify it, then list it in Saved themes.
     * With [pickerName], [picked] is an earlier file to update; when it can't be renamed, the picker asks for a new one.
     */
    private fun saveExport(picked: Uri?, folder: FolderSave?, pickerName: String? = null) {
        val file = pendingExport?.let(::File)
        if (file == null || !isWorkingExport(file) || !file.isFile) {
            pendingExport = null; persist()
            status.setText(R.string.status_working_export_unavailable)
            return
        }
        val replacements = vm.pendingReplacements
        val unreachable = vm.unreachableCopies
        val editorTitle = titleInput.text.toString().trim()
        val editorDesigner = designerInput.text.toString()
        val resetKey = "reset:${sessionKey()}"
        beginTask(TASK_SAVE, getString(R.string.status_saving_file))
        background(R.string.error_save_failed) {
            val pending = preferences.getString(PENDING_SAVED, null)?.let(SavedThemeLibrary::parse)
            val themeTitle = pending?.title ?: editorTitle
            val themeDesigner = pending?.designer ?: editorDesigner
            // The file this save writes over or takes the place of, when the user chose to update it.
            val updatingKey = (picked ?: folder?.replacing)?.let { ThemeCopies.documentKey(it.toString()) }
            val updating = replacements.firstOrNull { ThemeCopies.documentKey(it.uri) == updatingKey }
            // A different folder or extension can make the reviewed file a cleanup
            // target rather than the direct destination. Check both before writing.
            replacements.forEach { ensure(themeCopies.isUnchanged(it), R.string.error_update_changed, it.label) }
            val expectedBytes = file.length()
            ensure(expectedBytes > 0, R.string.error_export_empty)
            ThemeEditor.checkExportLimits(file)
            val expectedHash = file.inputStream().use { verifiedHash(it, expectedBytes) }
            if (pending != null && pending.sha256.isNotEmpty()) {
                ensure(ThemeExportHistory.hex(expectedHash) == pending.sha256, R.string.error_update_changed, themeTitle)
            }
            var verifiedName: String? = null
            // Only a reviewed target can be backed up and replaced. Every other picker
            // destination must be empty, including after a rename or format change.
            if (vm.copyOnly) {
                ensure(replacements.isEmpty() && folder?.replacing == null, R.string.review_need_new_file)
            }
            val overwriteBackup = picked?.let { backupOverwrittenDocument(it, updating?.sha256) }
            var destination = picked ?: runCatching { saveFolder.create(folder!!.tree, folder.name) }.getOrNull()
                ?: throw failure(R.string.error_folder_unwritable)
            if (picked == null) {
                // A provider returning the original document instead of a new sibling must not
                // enter the cleanup path that deletes a failed, newly created destination.
                ensure(ThemeCopies.documentKey(destination.toString()) != updatingKey && emptyDocument(destination),
                    R.string.error_folder_unwritable)
            }
            // HONOR Themes deletes a file whose theme got a higher version under the same name, so an
            // overwritten file with an older version of this theme moves to a new name before it changes.
            val exported = ThemeFileInfo.read(file)
            val overwritten = overwriteBackup?.let { runCatching { ThemeFileInfo.read(it.file) }.getOrNull() }
            var previousName: String? = null
            if (picked != null && exported != null && overwritten?.needsNewFileFor(exported) == true) {
                val oldName = savedDocumentInfo(picked).first
                val newName = "${ThemeDynamicAssets.updateFilenameStem(exported.title, exported.version)}.${file.extension}"
                val renamed = runCatching { DocumentsContract.renameDocument(contentResolver, picked, newName) }.getOrNull()
                if (renamed != null) destination = renamed
                // A provider that can't tell the new name still hands back another document after a rename.
                val moved = renamed != null && (savedDocumentInfo(renamed).first?.let { !it.equals(oldName, ignoreCase = true) } ?: (renamed != picked))
                if (moved) previousName = oldName
                else {
                    // Nothing has been written yet, so the earlier file is still intact.
                    overwriteBackup.file.delete()
                    if (pickerName == null) throw failure(R.string.error_overwrite_same_theme, oldName ?: exported.title)
                    ui {
                        setBusy(false, getString(R.string.status_choose_new_file))
                        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) launchPicker(pickerName)
                        else { pendingPickerName = pickerName; persist() }
                    }
                    return@background
                }
            }
            var folderBackup: OverwriteRecovery.Copy? = null
            var replaced = false
            var keptBoth = false
            try {
                // ACTION_CREATE_DOCUMENT initially exposes an empty .hnt. Drop that
                // extension while writing, then publish the verified file by rename,
                // like moving a completed export into the Themes folder. An overwritten
                // file keeps its name, so a failed save can restore it in place.
                val (requestedName, flags) = savedDocumentInfo(destination)
                val canRename = flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0
                val stagedName = requestedName?.takeIf {
                    it.endsWith(".${file.extension}", ignoreCase = true) && canRename && overwriteBackup == null
                }?.let { "$it.${file.nameWithoutExtension}.partial" }
                // Replacing needs a rename after the new file is verified, and a provider that
                // created a separate document; otherwise both are kept and the user is told.
                val stagedUri = stagedName?.let { name ->
                    runCatching { DocumentsContract.renameDocument(contentResolver, destination, name) }.getOrNull()
                }
                val replacing = folder?.replacing?.takeIf { stagedUri != null }
                keptBoth = folder?.replacing != null && replacing == null
                if (stagedUri != null) destination = stagedUri
                // "wt": plain "w" does not truncate on some providers, leaving an overwritten file's old tail.
                val stream = contentResolver.openOutputStream(destination, "wt") ?: throw failure(R.string.error_location_unwritable)
                val writtenBytes = stream.use { output -> file.inputStream().use { it.copyTo(output, 32 * 1024) } }
                ensure(writtenBytes == expectedBytes, R.string.error_saved_length)
                verifySavedDocument(destination, expectedBytes, expectedHash)
                if (stagedUri != null) {
                    // Reclaiming the exact name requires removing the old document before the
                    // final rename. Keep a recoverable original until that rename verifies too.
                    if (replacing != null && updating == null) {
                        val target = checkNotNull(folder)
                        val hash = checkNotNull(target.confirmedHash)
                        ensure(saveFolder.find(target.tree, target.name) == replacing, R.string.error_update_changed, target.name)
                        folderBackup = backupOverwrittenDocument(replacing, hash)
                        replaced = themeCopies.delete(ThemeCopies.Copy(replacing.toString(), hash, target.name))
                        keptBoth = !replaced
                    }
                    // An update keeps the free name the folder gave it: taking over the old file's name
                    // would put a higher version at a path HONOR Themes already knows.
                    val finalName = if (replaced && updating == null) folder!!.name else checkNotNull(requestedName)
                    destination = DocumentsContract.renameDocument(contentResolver, destination, finalName)
                        ?: throw failure(R.string.error_filename_not_finalized)
                    // A rename may return a different document URI and invalidate the old one.
                    verifySavedDocument(destination, expectedBytes, expectedHash)
                }
                verifiedName = savedDocumentInfo(destination).first
                if (stagedUri != null) ensure(verifiedName?.endsWith(".${file.extension}", ignoreCase = true) == true, R.string.error_filename_not_restored)
                // Version updates use a different name, so the original can stay until publication.
                if (replacing != null && updating != null) keptBoth = !themeCopies.delete(updating)
            } catch (failure: Throwable) {
                // Only newly created destinations are disposable. A picker overwrite can
                // roll back in place. A folder replacement may have lost its original URI.
                val cleanup = when {
                    folderBackup != null -> getString(R.string.error_overwrite_not_restored)
                    replaced -> getString(R.string.error_replace_incomplete, folder?.name.orEmpty())
                    overwriteBackup != null -> {
                        val target = previousName?.let { name ->
                            runCatching { DocumentsContract.renameDocument(contentResolver, destination, name) }.getOrNull()
                        } ?: destination
                        val restored = restoreOverwritten(target, overwriteBackup)
                        getString(if (restored) R.string.error_overwrite_restored else R.string.error_overwrite_not_restored)
                    }
                    runCatching { DocumentsContract.deleteDocument(contentResolver, destination) }.getOrDefault(false) -> getString(R.string.error_destination_removed)
                    else -> getString(R.string.error_destination_kept)
                }
                // Out of memory and similar errors keep their own message once the file is dealt with.
                if (failure is Error) throw failure
                val detail = when (failure) {
                    is UserFailure, is NoticeException -> describe(failure)
                    else -> failure.message?.let { "$it." } ?: getString(R.string.error_saved_unreadable)
                }
                throw UserFailure(getString(R.string.error_save_verification, detail, cleanup), failure)
            }
            overwriteBackup?.file?.delete()
            folderBackup?.file?.delete()
            val filename = verifiedName?.takeIf { it.isNotBlank() }
            val suffix = ".${file.extension}"
            val filenameWarning = when {
                filename == null -> getString(R.string.warning_provider_no_filename, suffix)
                !filename.endsWith(suffix, ignoreCase = true) -> getString(R.string.warning_provider_bad_extension, filename, suffix)
                else -> ""
            }
            val hashLabel = expectedHash.joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff) }
            val verifiedReport = getString(
                R.string.report_verified_details,
                pendingReport,
                filename ?: getString(R.string.report_name_unavailable),
                expectedBytes,
                hashLabel,
            ) + if (filenameWarning.isBlank()) "" else "\n\n$filenameWarning"
            if (picked != null) runCatching { contentResolver.takePersistableUriPermission(destination, SaveFolder.FLAGS) }
            // Only now that the new file is verified do other files of the same theme go.
            val destinationKey = ThemeCopies.documentKey(destination.toString())
            val (removed, remaining) = replacements
                .filterNot { copy -> copy.sha256 == hashLabel || ThemeCopies.documentKey(copy.uri).let { it == destinationKey || it == updatingKey } }
                .partition(themeCopies::delete)
            val replacedKeys = removed.mapTo(hashSetOf(destinationKey)) { ThemeCopies.documentKey(it.uri) }
            if (updating != null && !keptBoth) replacedKeys += ThemeCopies.documentKey(updating.uri)
            runCatching { recordSavedTheme(destination, filename, expectedBytes, replacedKeys) }
            val sameTheme = runCatching { themeCopies.find(themeTitle, themeDesigner, null) }.getOrNull()
            val leftovers = (remaining.filter { themeCopies.isLeftover(it, hashLabel) }.map { it.label } + sameTheme?.let { found ->
                found.others + found.own.filterNot { ThemeCopies.documentKey(it.uri) == destinationKey || it.sha256 == hashLabel }.map { it.label }
            }.orEmpty()).distinct()
            // Settle the saved state here, not only in ui {}, which is dropped if the activity is gone by now.
            file.delete()
            preferences.edit().putString(SAVED_FINGERPRINT, preferences.getString(PENDING_FINGERPRINT, null))
                .remove(PENDING_SAVED).remove("pendingExport").remove(RUNNING_TASK).remove(resetKey).apply()
            val updated = (updating != null && !keptBoth) || removed.isNotEmpty()
            val newName = if (picked != null && updating == null) fileTitleMismatch(filename, themeTitle) else null
            val notes = buildList {
                if (keptBoth) add(getString(R.string.notice_kept_both))
                if (updated) add(getString(R.string.notice_theme_updated, themeTitle))
                if (removed.isNotEmpty()) add(getString(R.string.notice_copies_removed, removed.joinToString(", ") { it.label }))
                if (leftovers.isNotEmpty()) add(getString(R.string.notice_copies_left, leftovers.joinToString(", ")))
                if (unreachable.isNotEmpty()) add(getString(R.string.notice_copies_unreachable, unreachable.joinToString(", ")))
                if (newName != null) add(getString(R.string.notice_file_name_only, themeTitle))
            }.joinToString("") { "\n\n$it" }
            val saved = ThemeCopies.Copy(destination.toString(), hashLabel, filename.orEmpty())
            ui {
                // Further edits in this session start from the version we just verified.
                if (document != null || vm.recipeId != null) vm.recipeId = pending?.id
                vm.resetPackages.clear()
                if (vm.copyOnly) titleInput.setText(themeTitle)
                pendingExport = null; vm.pendingReplacements = emptyList(); vm.unreachableCopies = emptyList(); persist()
                setBusy(false, getString(R.string.status_verified_save, pendingReport, filename ?: getString(R.string.status_saved_file_fallback), expectedBytes))
                MaterialAlertDialogBuilder(this).setTitle(if (updated) R.string.dialog_theme_updated_title else R.string.dialog_theme_saved_title)
                    .setMessage(getString(R.string.dialog_theme_saved_body, verifiedReport) + notes + saveFolderTip(picked != null && updating == null))
                    .setPositiveButton(R.string.action_open_themes) { _, _ -> openThemes() }
                    .apply {
                        // With a save folder the new file would land there instead of replacing this one.
                        if (newName != null && saveFolder.tree == null) setNeutralButton(R.string.action_use_file_name) { _, _ ->
                            if (!busy) { titleInput.setText(newName); exportTheme(renaming = saved) }
                        } else setNeutralButton(R.string.action_app_info) { _, _ -> openThemesAppInfo() }
                    }
                    .setNegativeButton(R.string.action_done, null).show()
            }
        }
    }

    /** The name the user gave the file when it differs from [title], which is all HONOR Themes shows. */
    private fun fileTitleMismatch(filename: String?, title: String): String? {
        val stem = filename?.substringBeforeLast('.')?.replace(COPY_NUMBER, "")?.trim()?.take(64)?.trim().orEmpty()
        return stem.takeUnless { it.isEmpty() || ThemeDynamicAssets.isFilenameStemFor(it, title) }
    }

    private fun readReplacements(json: String?): List<ThemeCopies.Copy> = runCatching {
        val array = JSONArray(json ?: "[]")
        List(array.length()) { index -> array.getJSONObject(index).let { ThemeCopies.Copy(it.getString("uri"), it.getString("sha256"), it.getString("label")) } }
    }.getOrDefault(emptyList())

    private fun formatReplacements(copies: List<ThemeCopies.Copy>): String = JSONArray().apply {
        copies.forEach { put(JSONObject().put("uri", it.uri).put("sha256", it.sha256).put("label", it.label)) }
    }.toString()

    private fun documentSize(uri: Uri): Long? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it >= 0 } else null
        }
    }.getOrNull()

    private fun emptyDocument(uri: Uri): Boolean = runCatching {
        recovery.requireEmpty(documentSize(uri)) { contentResolver.openInputStream(uri) }
        true
    }.getOrDefault(false)

    private fun backupOverwrittenDocument(uri: Uri, knownHash: String?): OverwriteRecovery.Copy? = try {
        recovery.prepareDestination(savedDocumentInfo(uri).first, documentSize(uri), knownHash) { contentResolver.openInputStream(uri) }
    } catch (_: Exception) {
        throw failure(if (knownHash == null) R.string.review_need_new_file else R.string.error_overwrite_backup)
    }

    private fun restoreOverwritten(target: Uri, backup: OverwriteRecovery.Copy): Boolean =
        recovery.restore(backup, { contentResolver.openOutputStream(target, "wt") }, { contentResolver.openInputStream(target) })

    private fun showRecovery(copies: List<OverwriteRecovery.Copy>) {
        val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
        val labels = copies.map { "${it.name}\n${dates.format(Date(it.file.lastModified()))}" }
        MaterialAlertDialogBuilder(this).setTitle(R.string.action_recover_original)
            .setItems(labels.toTypedArray()) { _, index ->
                val copy = copies[index]
                preferences.edit().putString(RECOVERY_SELECTION, copy.file.name).apply()
                launchPicker(copy.name, RECOVER_DOCUMENT)
            }
            .setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun recoverDocument(key: String?, uri: Uri) {
        setBusy(true, getString(R.string.status_saving_file))
        background(R.string.error_save_failed) {
            val copy = recovery.pending().firstOrNull { it.file.name == key }
            val result = when {
                copy == null -> R.string.error_recovery_unavailable
                !emptyDocument(uri) -> R.string.error_recovery_new_file
                restoreOverwritten(uri, copy) -> R.string.status_recovered_original
                else -> R.string.error_overwrite_not_restored
            }
            ui { setBusy(false, getString(result)) }
        }
    }

    private fun savedDocumentInfo(uri: Uri): Pair<String?, Int> = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
            val flags = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS).takeIf { it >= 0 }?.let(cursor::getInt) ?: 0
            name to flags
        }
    }.getOrNull() ?: (null to 0)

    private fun verifySavedDocument(uri: Uri, expectedBytes: Long, expectedHash: ByteArray) {
        val input = contentResolver.openInputStream(uri) ?: throw failure(R.string.error_no_verification)
        val savedHash = input.use { verifiedHash(it, expectedBytes) }
        ensure(MessageDigest.isEqual(expectedHash, savedHash), R.string.error_saved_differs)
    }

    /** Read at most the known working export's size, rejecting extra/missing bytes. */
    private fun verifiedHash(input: InputStream, expectedBytes: Long): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val count = input.read(buffer); if (count < 0) break
            total += count
            ensure(total <= expectedBytes, R.string.error_saved_longer)
            digest.update(buffer, 0, count)
        }
        ensure(total == expectedBytes, R.string.error_saved_shorter, total, expectedBytes)
        return digest.digest()
    }

    private fun renderThumbnail(key: String, size: Int): Bitmap? {
        val parts = key.split(':', limit = 3)
        val image = when (parts.firstOrNull()) {
            "pack" -> if (parts.size == 3) loadedPacks[parts[1]]?.let { repository.renderDrawable(it, parts[2], size) } else null
            "custom" -> if (parts.size == 2 && isPrivateName(parts[1])) {
                val file = File(customIconsDir, parts[1])
                if (file.isFile) runCatching { file.readBytes() }.getOrNull()?.let { decodeThemePng(it, size) } else null
            } else null
            "theme" -> {
                val source = document
                if (parts.size == 3 && source?.sourceFile?.name == parts[1]) ThemeEditor.readIcon(source, parts[2])?.let { decodeThemePng(it, size) } else null
            }
            "app" -> if (parts.size >= 2) runCatching { drawIcon(packageManager.getApplicationIcon(parts[1]), size) }.getOrNull() else null
            "wallpaper" -> PackWallpaper.fromKey(key)?.let { wallpaper ->
                repository.renderWallpaper(wallpaper, size * 2)?.let { full -> try { WallpaperImage.centerCrop(full, size, size) } finally { full.recycle() } }
            }
            "wallfile" -> if (parts.size == 2 && isPrivateName(parts[1])) croppedFile(File(wallpaperDir, parts[1]), size * 9 / 16, size) else null
            "saved" -> if (parts.size == 2 && isPrivateName(parts[1])) croppedFile(File(savedPreviewDir, "${parts[1]}.jpg"), size, size) else null
            "original" -> if (parts.size >= 2) originalAppIcon(parts[1], size)
                ?: runCatching { drawIcon(packageManager.getApplicationIcon(parts[1]), size) }.getOrNull() else null
            "system" -> if (parts.size == 3) renderSystemIcon(packageManager, parts[2], SystemIconStyle.parse(parts[1]), size) else null
            // HONOR clips this opened theme's square icons itself; show them the way the phone will.
            "slider" -> if (parts.size == 3) renderThumbnail(parts[2], size)?.let { plain ->
                val mask = document?.takeIf { it.sourceFile.name == parts[1] }?.let { source -> levelMask(source, size) }
                if (mask == null) plain else editPixels(plain) { pixels, side ->
                    IconShaper.clip(if (parts[2].startsWith("theme:")) pixels else IconShaper.fill(pixels, side), mask)
                }
            } else null
            "shape" -> if (parts.size == 3) IconShapeStyle.parse(parts[1]).let { style ->
                renderThumbnail(parts[2], size)?.let { plain -> editPixels(plain) { pixels, side -> IconShaper.shape(pixels, side, style) } }
            } else null
            else -> null
        }
        // Resource lookup is cheap and used for all rows. Actual decode failures
        // are learned only as images become visible, without decoding the pack.
        if (image == null && (key.startsWith("pack:") || key.startsWith("theme:") || key.startsWith("custom:") || key.startsWith("system:")) && failedIcons.add(key)) {
            ui { if (ready) { updateAppList(); updateIconList() } }
        }
        return image
    }

    private fun originalAppIcon(packageName: String, size: Int): Bitmap? = originalAppIcon(packageManager, packageName, size)

    private fun decodeThemePng(bytes: ByteArray, size: Int): Bitmap? = decodeThemePngBytes(bytes, size)

    private fun updateWallpaperUi() {
        if (!::wallpaperSummary.isInitialized) return
        val chosen = wallpaperFile
        wallpaperSummary.text = when {
            chosen != null -> wallpaperLabel.ifBlank { getString(R.string.wallpaper_chosen) }
            document?.hasWallpaper == true -> getString(R.string.wallpaper_keeps_theme)
            else -> getString(R.string.wallpaper_none)
        }
        wallpaperRemove.visibility = if (chosen != null) View.VISIBLE else View.GONE
        if (chosen != null) thumbnails.bind(wallpaperImage, "wallfile:$chosen", dp(128))
        else { thumbnails.unbind(wallpaperImage); wallpaperImage.setImageDrawable(null) }
    }

    /** Wallpapers bundled in installed icon packs, the theme's own pack first, or a photo. */
    private fun chooseWallpaper() {
        val searched = (listOfNotNull(packData?.pack, appliedPack?.pack) + packs).distinctBy { it.packageName }.take(MAX_WALLPAPER_PACKS)
        val catalogues = searched.associate { it.packageName to loadedPacks[it.packageName]?.drawables.orEmpty() }
        setBusy(true, getString(R.string.status_finding_wallpapers))
        background(R.string.error_wallpaper_failed) {
            val found = searched.flatMap { pack -> repository.wallpapers(pack, catalogues[pack.packageName].orEmpty()).map { it to pack.label } }
            ui {
                val summary = if (found.isEmpty()) getString(R.string.sheet_wallpaper_none)
                    else resources.getQuantityString(R.plurals.status_pack_wallpapers, found.size, found.size)
                setBusy(false, summary)
                visualSheet(getString(R.string.sheet_wallpaper_title), summary, grid = true, searchHint = getString(R.string.search_wallpapers_hint),
                    items = { query ->
                        query.rank(found) { (wallpaper, label) -> listOf(searchText(wallpaper.label), searchText(label)) }
                            .map { (wallpaper, label) -> VisualItem(wallpaper.key, wallpaper.label, label) }
                    },
                    actions = listOf(getString(R.string.action_pick_photo) to ::pickWallpaperPhoto),
                ) { item ->
                    val match = found.firstOrNull { it.first.key == item.key }
                    if (match != null) useWallpaper(match.first, match.second)
                }
            }
        }
    }

    private fun useWallpaper(wallpaper: PackWallpaper, packLabel: String) {
        setBusy(true, getString(R.string.status_preparing_wallpaper))
        background(R.string.error_wallpaper_failed) {
            val bitmap = repository.renderWallpaper(wallpaper, WallpaperImage.MAX_SIDE) ?: throw failure(R.string.error_wallpaper_unreadable)
            storeWallpaper(bitmap, getString(R.string.wallpaper_label_pack, packLabel, wallpaper.label))
        }
    }

    private fun pickWallpaperPhoto() {
        val picker = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
            else Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(picker, PICK_WALLPAPER) }.onFailure { status.setText(R.string.status_picker_unavailable) }
    }

    private fun importWallpaper(uri: Uri) {
        setBusy(true, getString(R.string.status_preparing_wallpaper))
        background(R.string.error_wallpaper_failed) {
            val bitmap = WallpaperImage.decode({ contentResolver.openInputStream(uri) ?: throw failure(R.string.error_file_unreadable) })
                ?: throw failure(R.string.error_wallpaper_unreadable)
            val name = runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            storeWallpaper(bitmap, if (name == null) getString(R.string.wallpaper_label_photo) else getString(R.string.wallpaper_label_photo_named, name))
        }
    }

    /** Encode on the worker and keep the JPEG privately, so exports need no picker grant later. */
    private fun storeWallpaper(bitmap: Bitmap, label: String) {
        val bytes = try { WallpaperImage.encode(bitmap) } finally { bitmap.recycle() }
        val name = ThemeExportHistory.hex(MessageDigest.getInstance("SHA-256").digest(bytes)).take(24) + ".jpg"
        val target = File(wallpaperDir, name)
        if (!target.isFile || target.length() != bytes.size.toLong()) {
            val temporary = File(wallpaperDir, "$name.tmp")
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(target)) { temporary.delete(); ensure(target.isFile, R.string.error_storage_unavailable) }
        }
        ui { setWallpaper(name, label) }
    }

    private fun setWallpaper(file: String?, label: String) {
        wallpaperFile = file; wallpaperLabel = if (file == null) "" else label
        persist(); updateWallpaperUi()
        setBusy(false, getString(if (file == null) R.string.status_wallpaper_removed else R.string.status_wallpaper_chosen))
    }

    private fun useSaveFolder(tree: Uri) {
        runCatching { saveFolder.set(tree) }
            .onSuccess { status.text = getString(R.string.status_save_folder_set, saveFolder.displayName(tree) ?: tree.lastPathSegment.orEmpty()) }
            .onFailure { status.setText(R.string.status_save_folder_failed) }
    }

    /** Once, after a picker save, point out that a save folder skips the picker. */
    private fun saveFolderTip(usedPicker: Boolean): String {
        if (!usedPicker || saveFolder.tree != null || preferences.getBoolean("saveFolderTip", false)) return ""
        preferences.edit().putBoolean("saveFolderTip", true).apply()
        return "\n\n" + getString(R.string.tip_save_folder)
    }

    private fun packVersion(packageName: String): Long? = vm.packVersion(packageName)

    /** Runs on the save worker once a save is verified. */
    private fun recordSavedTheme(destination: Uri, filename: String?, bytes: Long, replacedKeys: Set<String>) {
        val pending = preferences.getString(PENDING_SAVED, null)?.let(SavedThemeLibrary::parse) ?: return
        val record = pending.copy(savedAtMillis = System.currentTimeMillis(), fileName = filename.orEmpty(), documentUri = destination.toString(), bytes = bytes)
        File(savedPreviewDir, PENDING_PREVIEW).takeIf(File::isFile)?.renameTo(File(savedPreviewDir, "${record.id}.jpg"))
        savedThemes.add(record) { ThemeCopies.documentKey(it.documentUri) in replacedKeys }.forEach(::releaseDocumentGrant)
    }

    /** Release a picker save's grant once no Saved themes entry needs it; Android caps persisted grants per app. */
    private fun releaseDocumentGrant(uri: String) {
        runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(uri), SaveFolder.FLAGS) }
    }

    private fun showSavedThemes() {
        background {
            val saved = savedThemes.all()
            val versions = saved.mapNotNull { it.packPackage }.distinct().associateWith(::packVersion)
            ui {
                val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                fun packUpdated(theme: SavedTheme) = theme.packVersion != null && versions[theme.packPackage].let { it != null && it != theme.packVersion }
                val summary = if (saved.isEmpty()) getString(R.string.sheet_saved_empty)
                    else resources.getQuantityString(R.plurals.sheet_saved_count, saved.size, saved.size)
                visualSheet(getString(R.string.sheet_saved_title), summary, grid = false,
                    items = { query ->
                        query.rank(saved) { listOf(searchText(it.title), searchText(it.fileName), searchText(it.packLabel.orEmpty())) }.map { theme ->
                            val details = listOf(dates.format(Date(theme.savedAtMillis)), theme.fileName,
                                resources.getQuantityString(R.plurals.saved_theme_icons, theme.iconCount, theme.iconCount)).filter { it.isNotBlank() }
                            VisualItem(theme.id, theme.title, details.joinToString(" · "), "saved:${theme.id}",
                                status = if (packUpdated(theme)) getString(R.string.saved_pack_updated) else "")
                        }
                    },
                ) { item -> saved.firstOrNull { it.id == item.key }?.let { showSavedTheme(it, packUpdated(it), dates) } }
            }
        }
    }

    private fun showSavedTheme(theme: SavedTheme, packUpdated: Boolean, dates: DateFormat) {
        setBusy(true, getString(R.string.review_checking_apps))
        vm.runBackground { vmRef, app ->
            val launchers = app.discoverApps()
            val recent = app.installedSince(launchers, theme.savedAtMillis)
            vmRef.dispatchUi { host ->
                host.apps = launchers
                host.installedPackages = launchers.mapTo(hashSetOf()) { it.packageName }
                host.setBusy(false, "")
                host.showSavedDetails(theme, packUpdated, dates, launchers.filter { it.packageName in recent })
            }
        }
    }

    private fun showSavedDetails(theme: SavedTheme, packUpdated: Boolean, dates: DateFormat, recent: List<ApplicationTarget>) {
        val packInstalled = theme.packPackage != null && packs.any { it.packageName == theme.packPackage }
        val canEdit = theme.recipe != null && (theme.packPackage == null || packInstalled)
        val lines = buildList {
            add(getString(R.string.saved_detail_file, theme.fileName.ifBlank { "?" }))
            add(getString(R.string.saved_detail_date, dates.format(Date(theme.savedAtMillis))))
            theme.packLabel?.let { add(getString(R.string.saved_detail_pack, it)) }
            if (packUpdated) add(getString(R.string.saved_detail_pack_updated))
            if (recent.isNotEmpty()) {
                val names = recent.take(5).joinToString(", ") { it.label }
                val more = if (recent.size > 5) getString(R.string.review_more_apps, recent.size - 5) else ""
                add(getString(R.string.review_since_saved, recent.size, names + more))
            }
            if (theme.recipe != null && theme.packPackage != null && !packInstalled) add(getString(R.string.saved_detail_pack_missing))
            add(getString(if (canEdit) R.string.saved_detail_edit_hint else R.string.saved_detail_open_hint))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(label(lines.joinToString("\n\n"), 15f))
            if (recent.isNotEmpty()) addView(button(getString(R.string.action_open_themes), tonal = true) { openThemes() })
        }
        MaterialAlertDialogBuilder(this).setTitle(theme.title).setView(NestedScrollView(this).apply { addView(panel) })
            .setPositiveButton(if (canEdit) R.string.action_edit_again else R.string.action_open_file) { _, _ ->
                if (!busy) confirmDiscard(R.string.dialog_discard_open_message) {
                    if (canEdit) loadRecipe(theme) else importTheme(Uri.parse(theme.documentUri))
                }
            }
            .setNeutralButton(R.string.action_remove_from_list) { _, _ ->
                savedThemes.remove(theme.id).forEach(::releaseDocumentGrant)
                if (isPrivateName(theme.id)) File(savedPreviewDir, "${theme.id}.jpg").delete()
                status.setText(R.string.status_saved_removed)
            }
            .setNegativeButton(R.string.action_close, null).show()
    }

    /** Rebuild a saved new theme from its recipe, so saving exports it with the pack's current icons. */
    private fun loadRecipe(theme: SavedTheme) {
        val recipe = theme.recipe ?: return
        fun applyRecipe(host: MainActivity) {
            host.vm.recipeId = theme.id
            host.choices.clear(); host.removedPackages.clear(); host.vm.resetPackages.clear()
            recipe.choices.forEach { choice ->
                if (choice.isCustomImage) {
                    if (isPrivateName(choice.drawable) && File(host.customIconsDir, choice.drawable).isFile) {
                        host.choices[choice.packageName] = MainViewModel.Choice.customImage(choice.drawable)
                    }
                } else if (host.packs.any { it.packageName == choice.pack }) {
                    host.choices[choice.packageName] = MainViewModel.Choice(choice.pack, choice.drawable)
                }
            }
            host.removedPackages += recipe.removed
            host.ready = false
            host.titleInput.setText(theme.title); host.designerInput.setText(recipe.designer); host.briefInput.setText(recipe.briefInfo)
            host.wholePack.isChecked = recipe.wholePack; host.styleUnmatched.isChecked = recipe.styleUnmatched; host.liveCalendar.isChecked = recipe.liveCalendar
            host.iconShape = recipe.iconShape; host.systemIcons = recipe.systemIcons
            host.extension = if (theme.format == "hwt") "hwt" else "hnt"
            host.formatInput.setText(host.formatLabels()[if (host.extension == "hwt") 1 else 0], false)
            host.wallpaperFile = recipe.wallpaperFile?.takeIf { isPrivateName(it) && File(host.wallpaperDir, it).isFile }
            host.wallpaperLabel = if (host.wallpaperFile != null) recipe.wallpaperLabel else ""
            host.ready = true
            host.saveSession(); host.persist(); host.loadChoicePacks(); host.refreshUi(forceRebind = true)
            // The loaded state matches a verified save.
            host.preferences.edit().putString(SAVED_FINGERPRINT, host.workFingerprint()).apply()
            host.status.text = host.getString(R.string.status_saved_loaded, theme.title)
        }
        val packPackage = theme.packPackage
        if (packPackage == null) {
            newTheme()
            packData = null
            selectedPackPackages = emptySet()
            applyRecipe(this)
            return
        }
        val pack = packs.firstOrNull { it.packageName == packPackage } ?: run { status.setText(R.string.status_saved_pack_missing); return }
        newTheme()
        loadPack(pack, ::applyRecipe)
    }

    private fun croppedFile(file: File, width: Int, height: Int): Bitmap? {
        if (!file.isFile) return null
        val full = WallpaperImage.decode({ file.inputStream() }, maxOf(width, height) * 2) ?: return null
        return try { WallpaperImage.centerCrop(full, width, height) } finally { full.recycle() }
    }

    /** Remove wallpapers, custom icons and list previews that neither the editor, any session nor a saved theme uses. */
    private fun cleanupLibraryFiles(currentWallpaper: String?, currentCustomIcons: Set<String> = emptySet()) {
        val saved = savedThemes.all()
        val pending = preferences.getString(PENDING_SAVED, null)?.let(SavedThemeLibrary::parse)
        val wallpapers = (saved + listOfNotNull(pending)).mapNotNullTo(hashSetOf()) { it.recipe?.wallpaperFile } + setOfNotNull(currentWallpaper)
        wallpaperDir.listFiles()?.filter { it.isFile && it.name !in wallpapers }?.forEach { it.delete() }
        val customIcons = savedThemes.referencedCustomIcons() +
            pending?.recipe?.choices.orEmpty().filter { it.isCustomImage }.map { it.drawable } +
            sessionReferencedCustomIcons() +
            currentCustomIcons
        customIconsDir.listFiles()?.filter { it.isFile && it.name !in customIcons }?.forEach { it.delete() }
        val previews = saved.mapTo(hashSetOf()) { "${it.id}.jpg" } + PENDING_PREVIEW
        savedPreviewDir.listFiles()?.filter { it.isFile && it.name !in previews }?.forEach { it.delete() }
    }

    private fun sessionReferencedCustomIcons(): Set<String> {
        val found = hashSetOf<String>()
        preferences.all.forEach { (key, value) ->
            if (!key.startsWith("choices:") || value !is String) return@forEach
            val json = runCatching { JSONObject(value) }.getOrNull() ?: return@forEach
            json.keys().forEach { pkg ->
                val choice = json.optJSONObject(pkg) ?: return@forEach
                if (choice.optString("pack") == SavedChoice.CUSTOM_IMAGE_PACK) {
                    val fileName = choice.optString("drawable")
                    if (isPrivateName(fileName)) found += fileName
                }
            }
        }
        return found
    }

    private fun pickCustomIconImage(target: ApplicationTarget) {
        vm.pendingCustomIconPackage = target.packageName
        clearPendingBatchAiShare(clearArmedMode = true)
        persist()
        val picker = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
        }
        val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(picker, PICK_CUSTOM_ICON) }
            .recoverCatching { startActivityForResult(fallback, PICK_CUSTOM_ICON) }
            .onFailure {
                vm.pendingCustomIconPackage = null
                persist()
                status.setText(R.string.status_picker_unavailable)
            }
    }

    private fun importCustomIcon(uri: Uri, target: ApplicationTarget?, allowChangeTarget: Boolean = false) {
        setBusy(true, getString(R.string.status_loading_custom_icon))
        val activePack = if (document == null) packData else appliedPack
        val sourceDoc = document
        val installedList = apps.map { it.packageName }
        vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
            val decoded = try {
                CustomIconImage.decodeSource(open = {
                    appCtx.contentResolver.openInputStream(uri) ?: throw userFailure(appCtx, R.string.error_file_unreadable)
                })
            } catch (_: SecurityException) {
                throw userFailure(appCtx, R.string.error_file_unavailable)
            } catch (_: java.io.FileNotFoundException) {
                throw userFailure(appCtx, R.string.error_file_unavailable)
            } ?: throw userFailure(appCtx, R.string.error_custom_icon_unreadable)
            val prepared = CustomIconImage.PreparedSource.fromBitmap(decoded)
            val packStyle = resolvePackStyle(vmRef, activePack, sourceDoc, installedList, setOfNotNull(target?.packageName))
            val sampleIcons = loadReferenceBitmaps(
                vmRef = vmRef,
                activePack = activePack,
                sourceDoc = sourceDoc,
                installedPackages = installedList,
                excludePackage = target?.packageName.orEmpty(),
                count = 2,
                size = 96,
            )
            vmRef.dispatchUi(onClearedDiscard = { sampleIcons.forEach { if (!it.isRecycled) it.recycle() } }) { host ->
                host.setBusy(false, "")
                if (target != null) {
                    host.showCustomIconEditor(target, prepared, sampleIcons, allowChangeTarget, packStyle)
                } else {
                    host.chooseTargetForCustomImage(prepared, sampleIcons, packStyle)
                }
            }
        }
    }

    private fun resolvePackStyle(
        vmRef: MainViewModel,
        activePack: PackData?,
        sourceDoc: ThemeDocument?,
        installedPackages: List<String>,
        excludePackages: Set<String> = emptySet(),
    ): AiIconPromptFormatter.PackStyleProfile {
        val cacheKey = activePack?.pack?.packageName ?: sourceDoc?.sourceSha256
            ?: return AiIconPromptFormatter.analyzeStyle(emptyList())
        vmRef.packStyleCache[cacheKey]?.let { return it }
        val samples = loadReferenceBitmaps(
            vmRef = vmRef,
            activePack = activePack,
            sourceDoc = sourceDoc,
            installedPackages = installedPackages,
            excludePackage = "",
            count = 9,
            size = 96,
            excludePackages = excludePackages,
        )
        val pixelSamples = try {
            samples.map { bmp ->
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                AiIconPromptFormatter.PixelBitmap(pixels, bmp.width, bmp.height)
            }
        } finally {
            samples.forEach { if (!it.isRecycled) it.recycle() }
        }
        return AiIconPromptFormatter.analyzeStyle(pixelSamples).also { profile ->
            if (profile.hasSamples) vmRef.packStyleCache[cacheKey] = profile
        }
    }

    private fun chooseTargetForCustomImage(
        prepared: CustomIconImage.PreparedSource,
        sampleIcons: List<Bitmap>,
        packStyle: AiIconPromptFormatter.PackStyleProfile = AiIconPromptFormatter.analyzeStyle(emptyList()),
    ) {
        val defaults = defaultMappings()
        var handedOff = false
        visualSheet(
            title = getString(R.string.sheet_choose_app_for_image_title),
            subtitle = getString(R.string.sheet_choose_app_for_image_subtitle),
            grid = false,
            items = { query ->
                val states = HashMap<String, AppIconState>()
                fun state(target: ApplicationTarget) = states.getOrPut(target.packageName) { appIconState(target, defaults) }
                val ranked = query.rank(targets()) { listOf(searchText(it.label), searchText(it.packageName)) }
                (if (query.isBlank) ranked.sortedWith(compareBy<ApplicationTarget> { !state(it).needsIcon }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }) else ranked)
                    .map { target ->
                        VisualItem(
                            key = target.packageName,
                            title = target.label,
                            subtitle = target.packageName,
                            imageKey = appIconKey(target.packageName),
                            comparisonKey = null,
                            status = state(target).status,
                            needsIcon = state(target).needsIcon || state(target).unthemeable,
                        )
                    }
            },
            onDismiss = {
                if (!handedOff) sampleIcons.forEach { if (!it.isRecycled) it.recycle() }
            },
            onSelect = { item ->
                val selectedTarget = targets().firstOrNull { it.packageName == item.key }
                if (selectedTarget != null) {
                    handedOff = true
                    showCustomIconEditor(selectedTarget, prepared, sampleIcons, allowChangeTarget = true, packStyle = packStyle)
                }
            },
        )
    }

    private enum class StyleOrigin { SAVED_PRESET, AUTO_MATCHED, DEFAULT }

    private fun currentIconPresetKey(): String =
        packData?.pack?.packageName ?: appliedPack?.pack?.packageName ?: document?.sourceSha256 ?: "default"

    private fun loadIconPreset(
        analysis: IconImageProcessor.SourceAnalysis,
        packStyle: AiIconPromptFormatter.PackStyleProfile,
    ): Pair<IconImageProcessor.Options, StyleOrigin> {
        val saved = IconImageProcessor.Options.parse(preferences.getString("iconPreset:${currentIconPresetKey()}", null))
        if (saved != null) {
            val adapted = if (analysis.hasTransparency) {
                saved.copy(fit = IconImageProcessor.FitMode.FIT, removeBackground = false)
            } else {
                saved
            }
            return adapted to StyleOrigin.SAVED_PRESET
        }
        if (packStyle.hasSamples) {
            return AiIconPromptFormatter.autoMatchOptions(analysis, packStyle) to StyleOrigin.AUTO_MATCHED
        }
        return IconImageProcessor.Options(
            shape = IconImageProcessor.IconShape.ORIGINAL,
            fit = if (analysis.hasTransparency) IconImageProcessor.FitMode.FIT else IconImageProcessor.FitMode.FILL,
            scalePercent = 100,
            removeBackground = false,
            trimTransparent = false,
        ) to StyleOrigin.DEFAULT
    }

    private fun saveIconPreset(options: IconImageProcessor.Options) {
        preferences.edit().putString("iconPreset:${currentIconPresetKey()}", options.serialize()).apply()
    }

    private fun clearIconPreset() {
        preferences.edit().remove("iconPreset:${currentIconPresetKey()}").apply()
    }

    private fun nextMissingTarget(afterPackage: String): ApplicationTarget? {
        val defaults = defaultMappings()
        val missing = apps.filter { appIconState(it, defaults).needsIcon }
        if (missing.isEmpty()) return null
        val ordered = missing.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        val idx = ordered.indexOfFirst { it.packageName == afterPackage }
        if (idx < 0) return ordered.firstOrNull { it.packageName != afterPackage }
        for (offset in 1 until ordered.size) {
            val candidate = ordered[(idx + offset) % ordered.size]
            if (candidate.packageName != afterPackage) return candidate
        }
        return null
    }

    private fun saveCustomIconSelection(
        target: ApplicationTarget,
        prepared: CustomIconImage.PreparedSource,
        chosenOptions: IconImageProcessor.Options,
        nextTarget: ApplicationTarget? = null,
    ) {
        saveIconPreset(chosenOptions)
        setBusy(true, getString(R.string.status_saving_custom_icon))
        vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
            val png = prepared.renderPng(chosenOptions) ?: throw userFailure(appCtx, R.string.error_custom_icon_blank)
            val fileName = writeCustomIconPng(vmRef, appCtx, png)
            vmRef.dispatchUi { host ->
                host.failedIcons.remove("custom:$fileName")
                host.choices[target.packageName] = MainViewModel.Choice.customImage(fileName)
                host.removedPackages.remove(target.packageName)
                vmRef.lastAiTargetPackage = null
                vmRef.lastAiShareMode = ""
                host.saveSession(); host.persist(); host.refreshUi()
                host.setBusy(false, host.getString(R.string.status_custom_icon_selected, target.label))
                if (nextTarget != null) host.chooseIcon(nextTarget)
            }
        }
    }

    private fun restorePendingCustomDialog() {
        val state = vm.pendingCustomDialog ?: return
        val byPkg = targets().associateBy { it.packageName }
        when (state) {
            is MainViewModel.PendingCustomDialog.SingleEditor -> {
                val target = byPkg[state.targetPackage] ?: run { vm.pendingCustomDialog = null; return }
                showCustomIconEditor(
                    target = target,
                    prepared = state.prepared,
                    sampleIcons = emptyList(),
                    allowChangeTarget = state.allowChangeTarget,
                    packStyle = state.packStyle,
                    initialOverrideOptions = state.options,
                )
            }
            is MainViewModel.PendingCustomDialog.BatchGrid -> {
                showBatchGridImporter(
                    gridPrepared = state.gridPrepared,
                    slotTargets = state.packages.map { pkg -> pkg?.let { byPkg[it] } },
                    cols = state.cols,
                    rows = state.rows,
                    packStyle = state.packStyle,
                    initialOverrideOptions = state.options,
                    initialAutoAlign = state.autoAlignCells,
                    initialChecked = state.checked.copyOf(),
                )
            }
            is MainViewModel.PendingCustomDialog.BatchQueue -> {
                val items = state.items.map { entry ->
                    BatchQueueItem(entry.displayName, entry.source, entry.targetPackage?.let { byPkg[it] })
                }
                showBatchImageQueueDialog(items, state.packStyle, state.options)
            }
        }
    }

    private fun writeCustomIconPng(vmRef: MainViewModel, appCtx: android.content.Context, png: ByteArray): String {
        val fileName = ThemeExportHistory.hex(MessageDigest.getInstance("SHA-256").digest(png)).take(24) + ".png"
        val outFile = File(vmRef.customIconsDir, fileName)
        if (!outFile.isFile || outFile.length() != png.size.toLong()) {
            val tmp = File(vmRef.customIconsDir, "$fileName.tmp")
            tmp.writeBytes(png)
            if (!tmp.renameTo(outFile)) {
                tmp.delete()
                checkCondition(appCtx, outFile.isFile, R.string.error_storage_unavailable)
            }
        }
        return fileName
    }

    private fun showCustomIconEditor(
        target: ApplicationTarget,
        prepared: CustomIconImage.PreparedSource,
        sampleIcons: List<Bitmap>,
        allowChangeTarget: Boolean,
        packStyle: AiIconPromptFormatter.PackStyleProfile = AiIconPromptFormatter.analyzeStyle(emptyList()),
        initialOverrideOptions: IconImageProcessor.Options? = null,
    ) {
        val (loadedOptions, origin) = loadIconPreset(prepared.analysis, packStyle)
        var options = initialOverrideOptions ?: loadedOptions
        val retainedState = MainViewModel.PendingCustomDialog.SingleEditor(
            targetPackage = target.packageName,
            prepared = prepared,
            options = options,
            allowChangeTarget = allowChangeTarget,
            packStyle = packStyle,
        )
        vm.pendingCustomDialog = retainedState
        var handedOff = false
        var syncingUi = false
        var currentPreview: Bitmap? = null
        val nextMissing = if (allowChangeTarget) null else nextMissingTarget(target.packageName)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }

        val previewWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val previewImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = CustomIconImage.checkerboardDrawable(this@MainActivity, tileDp = 8, cornerDp = 18)
            contentDescription = target.label
        }
        previewWrap.addView(previewImage, LinearLayout.LayoutParams(dp(112), dp(112)))

        var homeLiveView: ImageView? = null
        if (sampleIcons.isNotEmpty()) {
            previewWrap.addView(
                label(getString(R.string.custom_icon_preview_strip_label), 12f, muted = true),
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); bottomMargin = dp(4) },
            )
            val tone = ThemePreview.chooseTone(sampleIcons.mapNotNull(::bitmapEdgeLuminance))
            val pillColor = if (tone == ThemePreview.Tone.DARK) ThemePreview.DARK_TOP else ThemePreview.LIGHT_TOP
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(pillColor)
                }
            }
            fun stripIcon(bitmap: Bitmap?): ImageView = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                if (bitmap != null) setImageBitmap(bitmap)
            }
            strip.addView(stripIcon(sampleIcons.getOrNull(0)), LinearLayout.LayoutParams(dp(48), dp(48)))
            homeLiveView = stripIcon(null)
            strip.addView(homeLiveView, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(14) })
            if (sampleIcons.size > 1) {
                strip.addView(stripIcon(sampleIcons[1]), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(14) })
            }
            previewWrap.addView(strip, LinearLayout.LayoutParams(-2, -2))
        }
        panel.addView(previewWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        fun updatePreview(size: Int = CustomIconImage.LIVE_PREVIEW_SIZE) {
            retainedState.options = options
            val previous = currentPreview
            val next = prepared.renderBitmap(size, options)
            currentPreview = next
            previewImage.setImageBitmap(next)
            homeLiveView?.setImageBitmap(next)
            if (previous != null && previous !== next && !previous.isRecycled) previous.recycle()
        }
        val previewRunnable = Runnable { if (!isDestroyed && !isFinishing) updatePreview() }
        fun schedulePreview() {
            handler.removeCallbacks(previewRunnable)
            handler.postDelayed(previewRunnable, 60L)
        }

        panel.addView(label(getString(R.string.custom_icon_shape_label), 13f, muted = true, bold = true))
        val shapeGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val shapeChips = linkedMapOf<IconImageProcessor.IconShape, Chip>()
        fun shapeChip(textRes: Int, shape: IconImageProcessor.IconShape): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                setText(textRes)
                isCheckable = true
                isChecked = options.shape == shape
                setOnClickListener { if (!syncingUi) { options = options.copy(shape = shape); updatePreview() } }
            }.also { shapeChips[shape] = it }
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_original, IconImageProcessor.IconShape.ORIGINAL))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_rounded, IconImageProcessor.IconShape.ROUNDED))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_circle, IconImageProcessor.IconShape.CIRCLE))
        panel.addView(shapeGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(10) })

        panel.addView(label(getString(R.string.custom_icon_fit_label), 13f, muted = true, bold = true))
        val fitGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val fitChips = linkedMapOf<IconImageProcessor.FitMode, Chip>()
        fun fitChip(textRes: Int, fit: IconImageProcessor.FitMode): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                setText(textRes)
                isCheckable = true
                isChecked = options.fit == fit
                setOnClickListener { if (!syncingUi) { options = options.copy(fit = fit); updatePreview() } }
            }.also { fitChips[fit] = it }
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fill, IconImageProcessor.FitMode.FILL))
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fit, IconImageProcessor.FitMode.FIT))
        panel.addView(fitGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })

        var removeBgSwitch: MaterialSwitch? = null
        if (!prepared.analysis.hasTransparency) {
            removeBgSwitch = MaterialSwitch(this).apply {
                setText(R.string.custom_icon_remove_background)
                isChecked = options.removeBackground
                setOnCheckedChangeListener { _, checked ->
                    if (!syncingUi) { options = options.copy(removeBackground = checked); updatePreview() }
                }
            }
            panel.addView(removeBgSwitch, LinearLayout.LayoutParams(-1, dp(48)))
        }

        val trimSwitch = MaterialSwitch(this).apply {
            setText(R.string.custom_icon_trim_padding)
            isChecked = options.trimTransparent
            setOnCheckedChangeListener { _, checked ->
                if (!syncingUi) { options = options.copy(trimTransparent = checked); updatePreview() }
            }
        }
        panel.addView(trimSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        val sizeLabel = label(getString(R.string.custom_icon_size_label, options.scalePercent), 13f, muted = true, bold = true)
        panel.addView(sizeLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val sizeSlider = Slider(this).apply {
            valueFrom = 60f
            valueTo = 120f
            stepSize = 1f
            value = options.scalePercent.toFloat().coerceIn(60f, 120f)
            addOnChangeListener { _, value, _ ->
                if (!syncingUi) {
                    val percent = value.toInt()
                    sizeLabel.text = getString(R.string.custom_icon_size_label, percent)
                    options = options.copy(scalePercent = percent)
                    schedulePreview()
                }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) = Unit
                override fun onStopTrackingTouch(slider: Slider) {
                    handler.removeCallbacks(previewRunnable)
                    updatePreview(CustomIconImage.EXPORT_ICON_SIZE)
                }
            })
        }
        panel.addView(sizeSlider, LinearLayout.LayoutParams(-1, -2))

        val packName = packData?.pack?.label ?: appliedPack?.pack?.label ?: document?.title?.ifBlank { null }
            ?: getString(R.string.custom_icon_preset_default_name)
        val styleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val styleText = label(
            when (origin) {
                StyleOrigin.SAVED_PRESET -> getString(R.string.custom_icon_preset_active, packName)
                StyleOrigin.AUTO_MATCHED -> getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                StyleOrigin.DEFAULT -> ""
            },
            12f,
            muted = true,
        )
        styleRow.addView(styleText, LinearLayout.LayoutParams(0, -2, 1f))
        if (origin != StyleOrigin.DEFAULT || packStyle.hasSamples) {
            val actionRes = if (packStyle.hasSamples) R.string.action_match_pack else R.string.action_reset_style
            styleRow.addView(button(getString(actionRes), borderless = true) {
                clearIconPreset()
                val nextOpts = if (packStyle.hasSamples) {
                    AiIconPromptFormatter.autoMatchOptions(prepared.analysis, packStyle)
                } else {
                    IconImageProcessor.Options(
                        shape = IconImageProcessor.IconShape.ORIGINAL,
                        fit = if (prepared.analysis.hasTransparency) IconImageProcessor.FitMode.FIT else IconImageProcessor.FitMode.FILL,
                        scalePercent = 100,
                        removeBackground = false,
                        trimTransparent = false,
                    )
                }
                syncingUi = true
                try {
                    options = nextOpts
                    shapeChips[nextOpts.shape]?.isChecked = true
                    fitChips[nextOpts.fit]?.isChecked = true
                    removeBgSwitch?.isChecked = nextOpts.removeBackground
                    trimSwitch.isChecked = nextOpts.trimTransparent
                    sizeSlider.value = nextOpts.scalePercent.toFloat().coerceIn(60f, 120f)
                    sizeLabel.text = getString(R.string.custom_icon_size_label, nextOpts.scalePercent)
                    if (packStyle.hasSamples) {
                        styleText.text = getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                    } else {
                        styleRow.visibility = View.GONE
                    }
                } finally {
                    syncingUi = false
                }
                handler.removeCallbacks(previewRunnable)
                updatePreview(CustomIconImage.EXPORT_ICON_SIZE)
            }, LinearLayout.LayoutParams(-2, dp(48)))
            panel.addView(styleRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            if (nextMissing != null) {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(button(getString(R.string.action_use_and_next), tonal = true) {
                        dialogRef?.dismiss()
                        saveCustomIconSelection(target, prepared, options, nextTarget = nextMissing)
                    }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
                    addView(button(getString(R.string.action_use_icon)) {
                        dialogRef?.dismiss()
                        saveCustomIconSelection(target, prepared, options, nextTarget = null)
                    }, LinearLayout.LayoutParams(0, -1, 1f))
                }, LinearLayout.LayoutParams(-1, -2))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    addView(button(getString(R.string.action_cancel), borderless = true, allowWhileBusy = true) {
                        dialogRef?.dismiss()
                    }, LinearLayout.LayoutParams(-2, -2))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            } else {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    addView(button(getString(R.string.action_cancel), borderless = true, allowWhileBusy = true) {
                        dialogRef?.dismiss()
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                    addView(button(getString(R.string.action_use_icon)) {
                        dialogRef?.dismiss()
                        saveCustomIconSelection(target, prepared, options, nextTarget = null)
                    }, LinearLayout.LayoutParams(-2, -2))
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.sheet_icon_for_title, target.label))
            .setView(scrollableDialogBody(panel, footer))
            .create()
        dialogRef = dialog

        val headerActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerItemParams = {
            if (allowChangeTarget) LinearLayout.LayoutParams(0, -1, 1f)
            else LinearLayout.LayoutParams(-2, -2)
        }
        if (allowChangeTarget) {
            headerActions.addView(button(getString(R.string.action_change_app), borderless = true) {
                handedOff = true
                dialog.dismiss()
                chooseTargetForCustomImage(prepared, sampleIcons, packStyle)
            }, headerItemParams().apply { marginEnd = dp(4) })
        }
        headerActions.addView(button(getString(R.string.action_pick_another), borderless = true) {
            dialog.dismiss()
            pickCustomIconImage(target)
        }, headerItemParams())
        if (headerActions.childCount > 0) {
            panel.addView(headerActions, 0, LinearLayout.LayoutParams(-1, -2))
        }

        activeCustomDialog = dialog
        dialog.setOnDismissListener {
            handler.removeCallbacks(previewRunnable)
            if (activeCustomDialog === dialog) activeCustomDialog = null
            if (!isChangingConfigurations && !handedOff && vm.pendingCustomDialog === retainedState) {
                vm.pendingCustomDialog = null
            }
            previewImage.setImageDrawable(null)
            homeLiveView?.setImageDrawable(null)
            currentPreview?.let { if (!it.isRecycled) it.recycle() }
            currentPreview = null
            if (!handedOff) sampleIcons.forEach { if (!it.isRecycled) it.recycle() }
        }
        updatePreview(CustomIconImage.EXPORT_ICON_SIZE)
        dialog.show()
    }

    private fun openBatchAiPicker() {
        val defaults = defaultMappings()
        val missing = apps.filter { appIconState(it, defaults).needsIcon }
        val candidates = if (missing.isNotEmpty()) missing else apps
        if (candidates.isEmpty()) {
            status.setText(R.string.summary_no_apps_match)
            return
        }
        var gridCols = 2
        var gridRows = 2
        val maxApps = { gridCols * gridRows }
        val selected = linkedSetOf<String>()
        candidates.take(4).forEach { selected += it.packageName }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        panel.addView(label(getString(R.string.batch_ai_picker_intro), 13f, muted = true),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val sizeGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val counterLabel = label("", 13f, muted = true, bold = true)
        val checkBoxes = LinkedHashMap<String, CheckBox>()
        fun syncUi() {
            val limit = maxApps()
            while (selected.size > limit) selected.remove(selected.last())
            counterLabel.text = getString(R.string.batch_ai_selected_count, selected.size, limit)
            checkBoxes.forEach { (pkg, box) ->
                val checked = pkg in selected
                if (box.isChecked != checked) box.isChecked = checked
                box.isEnabled = checked || selected.size < limit
            }
        }
        fun sizeChip(textRes: Int, side: Int): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                setText(textRes)
                isCheckable = true
                isChecked = gridCols == side
                setOnClickListener {
                    gridCols = side
                    gridRows = side
                    if (selected.isEmpty()) candidates.take(maxApps()).forEach { selected += it.packageName }
                    else if (selected.size < maxApps()) {
                        for (app in candidates) {
                            if (selected.size >= maxApps()) break
                            selected += app.packageName
                        }
                    }
                    syncUi()
                }
            }
        sizeGroup.addView(sizeChip(R.string.batch_ai_grid_2x2, 2))
        sizeGroup.addView(sizeChip(R.string.batch_ai_grid_3x3, 3))
        panel.addView(sizeGroup, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val countRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        countRow.addView(counterLabel, LinearLayout.LayoutParams(0, -2, 1f))
        countRow.addView(button(getString(R.string.batch_ai_select_first), borderless = true) {
            selected.clear()
            candidates.take(maxApps()).forEach { selected += it.packageName }
            syncUi()
        }, LinearLayout.LayoutParams(-2, dp(48)))
        panel.addView(countRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        candidates.forEach { app ->
            val box = CheckBox(this).apply {
                text = "${app.label}\n${app.packageName}"
                textSize = 13f
                isChecked = app.packageName in selected
                setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        if (selected.size < maxApps()) selected += app.packageName
                        else isChecked = false
                    } else {
                        selected -= app.packageName
                    }
                    syncUi()
                }
            }
            checkBoxes[app.packageName] = box
            panel.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        syncUi()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_batch_ai_picker_title)
            .setView(NestedScrollView(this).apply { addView(panel) })
            .setPositiveButton(R.string.action_build_prompt) { _, _ ->
                val chosenApps = candidates.filter { it.packageName in selected }
                if (chosenApps.size == 1) {
                    openAiIconAssistant(chosenApps.first())
                } else if (chosenApps.size >= 2) {
                    prepareBatchAiPrompt(chosenApps, gridCols, gridRows)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun prepareBatchAiPrompt(selectedApps: List<ApplicationTarget>, cols: Int, rows: Int) {
        val activePack = if (document == null) packData else appliedPack
        val sourceDoc = document
        val styleSourceLabel = activePack?.pack?.label ?: sourceDoc?.title?.ifBlank { null }
        val installedList = apps.map { it.packageName }
        setBusy(true, getString(R.string.status_preparing_ai_prompt))
        vm.runBackground(R.string.error_ai_prompt_failed) { vmRef, appCtx ->
            val appEntries = selectedApps.map { app ->
                val icon = originalAppIcon(app.packageName, 160)
                    ?: runCatching { drawIcon(appCtx.packageManager.getApplicationIcon(app.packageName), 160) }.getOrNull()
                app.label to icon
            }
            val excludedPkgs = selectedApps.mapTo(hashSetOf()) { it.packageName }
            val sampleIcons = loadReferenceBitmaps(
                vmRef = vmRef,
                activePack = activePack,
                sourceDoc = sourceDoc,
                installedPackages = installedList.filter { it !in excludedPkgs },
                excludePackage = "",
                count = 9,
                size = 192,
                excludePackages = excludedPkgs,
            )
            val pixelSamples = sampleIcons.map { bmp ->
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                AiIconPromptFormatter.PixelBitmap(pixels, bmp.width, bmp.height)
            }
            val styleProfile = AiIconPromptFormatter.analyzeStyle(pixelSamples)
            val sheet = AiStyleSheetRenderer.renderBatch(appEntries, styleSourceLabel, sampleIcons, cols, rows)
            val sheetBytes = AiStyleSheetRenderer.encodePng(sheet)
            val shareDir = File(appCtx.cacheDir, "ai-share").apply {
                if (!isDirectory && !mkdirs()) throw userFailure(appCtx, R.string.error_storage_unavailable)
                val cutoff = System.currentTimeMillis() - AI_SHARE_RETENTION_MS
                listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
            }
            val sheetFile = File(shareDir, "icon-batch-reference-${System.currentTimeMillis()}.png")
            sheetFile.writeBytes(sheetBytes)

            val scale = (520f / maxOf(sheet.width, sheet.height)).coerceAtMost(1f)
            val preview = if (scale >= 1f) sheet else Bitmap.createScaledBitmap(
                sheet,
                (sheet.width * scale).toInt().coerceAtLeast(1),
                (sheet.height * scale).toInt().coerceAtLeast(1),
                true,
            ).also { sheet.recycle() }
            appEntries.forEach { (_, bmp) -> bmp?.let { if (!it.isRecycled) it.recycle() } }
            sampleIcons.forEach { if (!it.isRecycled) it.recycle() }

            val defaultPrompt = AiIconPromptFormatter.buildBatchPrompt(
                apps = selectedApps.map { AiIconPromptFormatter.BatchAppItem(it.packageName, it.label, it.categories) },
                gridCols = cols,
                gridRows = rows,
                packLabel = styleSourceLabel,
                style = styleProfile,
                hasReferenceImage = true,
            )
            vmRef.dispatchUi(onClearedDiscard = { if (!preview.isRecycled) preview.recycle() }) { host ->
                host.setBusy(false, "")
                host.showBatchAiPromptDialog(selectedApps, cols, rows, sheetFile, preview, defaultPrompt, styleSourceLabel)
            }
        }
    }

    private fun showBatchAiPromptDialog(
        selectedApps: List<ApplicationTarget>,
        cols: Int,
        rows: Int,
        sheetFile: File,
        previewBitmap: Bitmap,
        defaultPrompt: String,
        styleSourceLabel: String?,
    ) {
        val batch = MainViewModel.PendingAiBatch(selectedApps.map { it.packageName }, cols, rows)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        panel.addView(
            label(
                if (styleSourceLabel.isNullOrBlank()) getString(R.string.batch_ai_prompt_intro_generic, selectedApps.size, cols, rows)
                else getString(R.string.batch_ai_prompt_intro, selectedApps.size, cols, rows, styleSourceLabel),
                13f,
                muted = true,
            ),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) },
        )
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            setImageBitmap(previewBitmap)
            contentDescription = getString(R.string.ai_prompt_preview_description)
        }
        val imageCard = MaterialCardView(this).apply {
            cardElevation = 0f
            radius = dp(16).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            addView(image, FrameLayout.LayoutParams(-1, -2))
        }
        panel.addView(imageCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val promptLayout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = getString(R.string.ai_prompt_field_hint)
        }
        val promptInput = TextInputEditText(promptLayout.context).apply {
            textSize = 13f
            minLines = 6
            maxLines = 12
            gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(defaultPrompt)
        }
        promptLayout.addView(promptInput)
        panel.addView(promptLayout, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        panel.addView(label(getString(R.string.batch_ai_prompt_tip), 12f, muted = true))

        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        fun rememberBatch(armAutoSlice: Boolean) {
            vm.lastAiBatch = batch
            vm.lastAiShareMode = if (armAutoSlice) AI_SHARE_MODE_BATCH else ""
            clearPendingBatchAiShare(clearArmedMode = false)
            persist()
            updateAppList()
        }
        fun copyPrompt(text: String) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_prompt_clipboard_label), text))
        }

        panel.addView(button(getString(R.string.action_import_ai_grid), tonal = true) {
            // The picker hands its image straight to this batch; cancelling it must not affect a later share.
            rememberBatch(armAutoSlice = false)
            dialogRef?.dismiss()
            pickAiGridImage()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.action_copy_prompt), tonal = true) {
                    val promptText = promptInput.text.toString().trim().ifEmpty { defaultPrompt }
                    rememberBatch(armAutoSlice = true)
                    copyPrompt(promptText)
                    status.setText(R.string.status_ai_prompt_copied)
                    dialogRef?.dismiss()
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
                addView(button(getString(R.string.action_share_to_ai)) {
                    val promptText = promptInput.text.toString().trim().ifEmpty { defaultPrompt }
                    // Only arm automatic grid slicing after the user actually picks an external app in the chooser.
                    rememberBatch(armAutoSlice = false)
                    preferences.edit().putBoolean(AiShareChooserReceiver.KEY_PENDING_AI_BATCH_SHARE, true).apply()
                    copyPrompt(promptText)
                    val subject = getString(R.string.batch_ai_share_subject, selectedApps.size)
                    val shareIntent = if (sheetFile.isFile) {
                        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", sheetFile)
                        Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, promptText)
                            clipData = ClipData.newUri(contentResolver, subject, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    } else {
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, promptText)
                        }
                    }
                    dialogRef?.dismiss()
                    val chooserTitle = getString(R.string.action_share_to_ai)
                    val chooser = runCatching {
                        val chosenIntent = Intent(this@MainActivity, AiShareChooserReceiver::class.java)
                        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        val chooserSender = PendingIntent.getBroadcast(
                            this@MainActivity,
                            AI_BATCH_SHARE_CHOSEN_REQUEST,
                            chosenIntent,
                            pendingFlags,
                        ).intentSender
                        Intent.createChooser(shareIntent, chooserTitle, chooserSender).withoutOwnShareTarget()
                    }.getOrElse {
                        clearPendingBatchAiShare(clearArmedMode = false)
                        Intent.createChooser(shareIntent, chooserTitle).withoutOwnShareTarget()
                    }
                    runCatching { startActivity(chooser) }
                        .onFailure {
                            clearPendingBatchAiShare(clearArmedMode = false)
                            status.setText(R.string.status_share_unavailable)
                        }
                        .onSuccess { status.setText(R.string.status_ai_prompt_copied_and_shared) }
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                addView(button(getString(R.string.action_close), borderless = true, allowWhileBusy = true) {
                    dialogRef?.dismiss()
                }, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_batch_ai_prompt_title, selectedApps.size))
            .setView(scrollableDialogBody(panel, footer))
            .create()
        dialogRef = dialog
        dialog.setOnDismissListener {
            image.setImageDrawable(null)
            if (!previewBitmap.isRecycled) previewBitmap.recycle()
        }
        dialog.show()
    }

    private fun pickAiGridImage() {
        val picker = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
        }
        val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(picker, PICK_AI_GRID) }
            .recoverCatching { startActivityForResult(fallback, PICK_AI_GRID) }
            .onFailure { status.setText(R.string.status_picker_unavailable) }
    }

    private fun importAiGridImage(uri: Uri, batch: MainViewModel.PendingAiBatch) {
        val byPkg = targets().associateBy { it.packageName }
        val slotTargets: List<ApplicationTarget?> = batch.packages.map { byPkg[it] }
        if (slotTargets.all { it == null }) {
            importCustomIcon(uri, null, allowChangeTarget = true)
            return
        }
        val activePack = if (document == null) packData else appliedPack
        val sourceDoc = document
        val installedList = apps.map { it.packageName }
        val excludedPkgs = batch.packages.toSet()
        setBusy(true, getString(R.string.status_slicing_ai_grid))
        vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
            val decoded = try {
                CustomIconImage.decodeSource(open = {
                    appCtx.contentResolver.openInputStream(uri) ?: throw userFailure(appCtx, R.string.error_file_unreadable)
                }, maxSide = CustomIconImage.BATCH_GRID_MAX_SIDE)
            } catch (_: SecurityException) {
                throw userFailure(appCtx, R.string.error_file_unavailable)
            } catch (_: java.io.FileNotFoundException) {
                throw userFailure(appCtx, R.string.error_file_unavailable)
            } ?: throw userFailure(appCtx, R.string.error_custom_icon_unreadable)
            val prepared = CustomIconImage.PreparedSource.fromBitmap(decoded)
            val packStyle = resolvePackStyle(vmRef, activePack, sourceDoc, installedList, excludedPkgs)
            vmRef.dispatchUi { host ->
                host.setBusy(false, "")
                host.showBatchGridImporter(prepared, slotTargets, batch.cols, batch.rows, packStyle)
            }
        }
    }

    private fun showBatchGridImporter(
        gridPrepared: CustomIconImage.PreparedSource,
        slotTargets: List<ApplicationTarget?>,
        cols: Int,
        rows: Int,
        packStyle: AiIconPromptFormatter.PackStyleProfile = AiIconPromptFormatter.analyzeStyle(emptyList()),
        initialOverrideOptions: IconImageProcessor.Options? = null,
        initialAutoAlign: Boolean = true,
        initialChecked: BooleanArray? = null,
    ) {
        var autoAlignCells = initialAutoAlign
        var cellSources = gridPrepared.sliceGrid(cols, rows, slotTargets.size, autoAlignCells)
        val (loadedOptions, origin) = loadIconPreset(gridPrepared.analysis, packStyle)
        var options = initialOverrideOptions ?: loadedOptions
        val checked = if (initialChecked != null && initialChecked.size == slotTargets.size) {
            BooleanArray(slotTargets.size) { i -> initialChecked[i] && slotTargets[i] != null }
        } else {
            BooleanArray(slotTargets.size) { i -> slotTargets[i] != null }
        }
        val assignedTargets = slotTargets.toMutableList()
        val retainedState = MainViewModel.PendingCustomDialog.BatchGrid(
            gridPrepared = gridPrepared,
            packages = assignedTargets.map { it?.packageName }.toMutableList(),
            cols = cols,
            rows = rows,
            autoAlignCells = autoAlignCells,
            checked = checked,
            options = options,
            packStyle = packStyle,
        )
        vm.pendingCustomDialog = retainedState
        var handedOff = false
        var applied = false
        var syncingUi = false
        var currentPreviews: List<Bitmap> = emptyList()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(label(getString(R.string.batch_grid_intro, slotTargets.size, cols, rows), 13f, muted = true),
            LinearLayout.LayoutParams(0, -2, 1f))
        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        topRow.addView(button(getString(R.string.action_use_as_single_icon), borderless = true) {
            handedOff = true
            vm.lastAiShareMode = ""
            persist()
            dialogRef?.dismiss()
            chooseTargetForCustomImage(gridPrepared, emptyList(), packStyle)
        }, LinearLayout.LayoutParams(-2, dp(48)))
        panel.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val cellImages = ArrayList<ImageView>(slotTargets.size)
        val cellButtons = ArrayList<TextView>(slotTargets.size)
        val cellChecks = ArrayList<CheckBox>(slotTargets.size)
        val gridContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun syncApplyButton() {
            val count = assignedTargets.indices.count { checked[it] && assignedTargets[it] != null }
            dialogRef?.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.apply {
                text = resources.getQuantityString(R.plurals.action_apply_n_icons, count, count)
                isEnabled = count > 0
            }
        }

        fun updatePreviews(size: Int = CustomIconImage.LIVE_PREVIEW_SIZE) {
            retainedState.options = options
            retainedState.autoAlignCells = autoAlignCells
            val previous = currentPreviews
            val nextList = ArrayList<Bitmap>(cellSources.size)
            cellSources.forEachIndexed { index, cell ->
                val effectiveOptions = if (cell.analysis.hasTransparency) options.copy(removeBackground = false) else options
                val bmp = cell.renderBitmap(size, effectiveOptions)
                nextList += bmp
                cellImages[index].setImageBitmap(bmp)
            }
            currentPreviews = nextList
            previous.forEach { if (!it.isRecycled) it.recycle() }
        }
        val previewRunnable = Runnable { if (!isDestroyed && !isFinishing) updatePreviews() }
        fun schedulePreview() {
            handler.removeCallbacks(previewRunnable)
            handler.postDelayed(previewRunnable, 90L)
        }

        fun syncCellLabel(index: Int) {
            val app = assignedTargets[index]
            cellButtons[index].text = app?.label ?: getString(R.string.batch_queue_tap_to_pick)
            cellButtons[index].setTextColor(color(if (app != null) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant))
            cellImages[index].contentDescription = app?.label ?: "#${index + 1}"
            cellChecks[index].isEnabled = app != null
            if (cellChecks[index].isChecked != (checked[index] && app != null)) {
                cellChecks[index].isChecked = checked[index] && app != null
            }
            retainedState.packages[index] = app?.packageName
        }

        val numRows = (slotTargets.size + cols - 1) / cols
        for (r in 0 until numRows) {
            val rowLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val index = r * cols + c
                val cellCard = MaterialCardView(this).apply {
                    cardElevation = 0f
                    radius = dp(14).toFloat()
                    strokeWidth = 0
                    setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
                }
                if (index < slotTargets.size) {
                    val colBox = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(6), dp(6), dp(6), dp(8))
                    }
                    val cb = CheckBox(this).apply {
                        text = "#${index + 1}"
                        textSize = 11f
                        isEnabled = assignedTargets[index] != null
                        isChecked = checked[index] && assignedTargets[index] != null
                        setOnCheckedChangeListener { _, isChecked ->
                            if (assignedTargets[index] != null) checked[index] = isChecked else if (isChecked) this.isChecked = false
                            syncApplyButton()
                        }
                    }
                    cellChecks += cb
                    colBox.addView(cb, LinearLayout.LayoutParams(-2, dp(32)))
                    val iv = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = CustomIconImage.checkerboardDrawable(this@MainActivity, tileDp = 6, cornerDp = 12)
                        contentDescription = assignedTargets[index]?.label ?: "#${index + 1}"
                    }
                    cellImages += iv
                    colBox.addView(iv, LinearLayout.LayoutParams(dp(64), dp(64)).apply { topMargin = dp(4) })
                    val appLabelView = label(
                        assignedTargets[index]?.label ?: getString(R.string.batch_queue_tap_to_pick),
                        12f,
                        muted = assignedTargets[index] == null,
                        bold = true,
                    ).apply {
                        gravity = Gravity.CENTER
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(2), dp(6), dp(2), dp(2))
                        setOnClickListener {
                            val defaults = defaultMappings()
                            visualSheet(
                                title = getString(R.string.sheet_choose_app_title),
                                subtitle = "#${index + 1}",
                                grid = false,
                                items = { query ->
                                    val states = HashMap<String, AppIconState>()
                                    fun state(t: ApplicationTarget) = states.getOrPut(t.packageName) { appIconState(t, defaults) }
                                    val ranked = query.rank(targets()) { listOf(searchText(it.label), searchText(it.packageName)) }
                                    (if (query.isBlank) ranked.sortedWith(compareBy<ApplicationTarget> { !state(it).needsIcon }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }) else ranked)
                                        .map { t -> VisualItem(t.packageName, t.label, t.packageName, appIconKey(t.packageName), null, state(t).status, state(t).needsIcon || state(t).unthemeable) }
                                },
                                onSelect = { item ->
                                    targets().firstOrNull { it.packageName == item.key }?.let { picked ->
                                        assignedTargets.indices.forEach { other ->
                                            if (other != index && assignedTargets[other]?.packageName == picked.packageName) {
                                                assignedTargets[other] = null
                                                checked[other] = false
                                                syncCellLabel(other)
                                            }
                                        }
                                        assignedTargets[index] = picked
                                        checked[index] = true
                                        syncCellLabel(index)
                                        syncApplyButton()
                                    }
                                },
                            )
                        }
                    }
                    cellButtons += appLabelView
                    colBox.addView(appLabelView, LinearLayout.LayoutParams(-1, -2))
                    cellCard.addView(colBox)
                    rowLayout.addView(cellCard, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    })
                } else {
                    rowLayout.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    })
                }
            }
            gridContainer.addView(rowLayout, LinearLayout.LayoutParams(-1, -2))
        }
        panel.addView(gridContainer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val autoAlignSwitch = MaterialSwitch(this).apply {
            setText(R.string.batch_grid_auto_align)
            isChecked = autoAlignCells
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) {
                    autoAlignCells = isChecked
                    cellSources = gridPrepared.sliceGrid(cols, rows, slotTargets.size, autoAlignCells)
                    updatePreviews()
                }
            }
        }
        panel.addView(autoAlignSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        panel.addView(label(getString(R.string.custom_icon_shape_label), 13f, muted = true, bold = true))
        val shapeGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val shapeChips = linkedMapOf<IconImageProcessor.IconShape, Chip>()
        fun shapeChip(textRes: Int, shape: IconImageProcessor.IconShape): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); setText(textRes); isCheckable = true; isChecked = options.shape == shape
                setOnClickListener { if (!syncingUi) { options = options.copy(shape = shape); updatePreviews() } }
            }.also { shapeChips[shape] = it }
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_original, IconImageProcessor.IconShape.ORIGINAL))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_rounded, IconImageProcessor.IconShape.ROUNDED))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_circle, IconImageProcessor.IconShape.CIRCLE))
        panel.addView(shapeGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })

        panel.addView(label(getString(R.string.custom_icon_fit_label), 13f, muted = true, bold = true))
        val fitGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val fitChips = linkedMapOf<IconImageProcessor.FitMode, Chip>()
        fun fitChip(textRes: Int, fit: IconImageProcessor.FitMode): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); setText(textRes); isCheckable = true; isChecked = options.fit == fit
                setOnClickListener { if (!syncingUi) { options = options.copy(fit = fit); updatePreviews() } }
            }.also { fitChips[fit] = it }
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fill, IconImageProcessor.FitMode.FILL))
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fit, IconImageProcessor.FitMode.FIT))
        panel.addView(fitGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })

        val removeBgSwitch = MaterialSwitch(this).apply {
            setText(R.string.custom_icon_remove_background)
            isChecked = options.removeBackground
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) { options = options.copy(removeBackground = isChecked); updatePreviews() }
            }
        }
        panel.addView(removeBgSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        val trimSwitch = MaterialSwitch(this).apply {
            setText(R.string.custom_icon_trim_padding)
            isChecked = options.trimTransparent
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) { options = options.copy(trimTransparent = isChecked); updatePreviews() }
            }
        }
        panel.addView(trimSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        val sizeLabel = label(getString(R.string.custom_icon_size_label, options.scalePercent), 13f, muted = true, bold = true)
        panel.addView(sizeLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val sizeSlider = Slider(this).apply {
            valueFrom = 60f; valueTo = 120f; stepSize = 1f; value = options.scalePercent.toFloat().coerceIn(60f, 120f)
            addOnChangeListener { _, value, _ ->
                if (!syncingUi) {
                    val percent = value.toInt()
                    sizeLabel.text = getString(R.string.custom_icon_size_label, percent)
                    options = options.copy(scalePercent = percent)
                    schedulePreview()
                }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) = Unit
                override fun onStopTrackingTouch(slider: Slider) {
                    handler.removeCallbacks(previewRunnable)
                    updatePreviews()
                }
            })
        }
        panel.addView(sizeSlider, LinearLayout.LayoutParams(-1, -2))

        val packName = packData?.pack?.label ?: appliedPack?.pack?.label ?: document?.title?.ifBlank { null }
            ?: getString(R.string.custom_icon_preset_default_name)
        if (origin != StyleOrigin.DEFAULT || packStyle.hasSamples) {
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val styleText = label(
                when (origin) {
                    StyleOrigin.SAVED_PRESET -> getString(R.string.custom_icon_preset_active, packName)
                    StyleOrigin.AUTO_MATCHED -> getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                    StyleOrigin.DEFAULT -> ""
                },
                12f, muted = true,
            )
            styleRow.addView(styleText, LinearLayout.LayoutParams(0, -2, 1f))
            val actionRes = if (packStyle.hasSamples) R.string.action_match_pack else R.string.action_reset_style
            styleRow.addView(button(getString(actionRes), borderless = true) {
                clearIconPreset()
                val nextOpts = if (packStyle.hasSamples) {
                    AiIconPromptFormatter.autoMatchOptions(gridPrepared.analysis, packStyle)
                } else {
                    IconImageProcessor.Options(IconImageProcessor.IconShape.ORIGINAL, IconImageProcessor.FitMode.FILL, 100, false, trimTransparent = false)
                }
                syncingUi = true
                try {
                    options = nextOpts
                    shapeChips[nextOpts.shape]?.isChecked = true
                    fitChips[nextOpts.fit]?.isChecked = true
                    removeBgSwitch.isChecked = nextOpts.removeBackground
                    trimSwitch.isChecked = nextOpts.trimTransparent
                    sizeSlider.value = nextOpts.scalePercent.toFloat().coerceIn(60f, 120f)
                    sizeLabel.text = getString(R.string.custom_icon_size_label, nextOpts.scalePercent)
                    if (packStyle.hasSamples) styleText.text = getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                    else styleRow.visibility = View.GONE
                } finally { syncingUi = false }
                handler.removeCallbacks(previewRunnable)
                updatePreviews()
            }, LinearLayout.LayoutParams(-2, dp(48)))
            panel.addView(styleRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        val initialCount = assignedTargets.indices.count { checked[it] && assignedTargets[it] != null }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_batch_grid_title)
            .setView(NestedScrollView(this).apply { addView(panel) })
            .setPositiveButton(resources.getQuantityString(R.plurals.action_apply_n_icons, initialCount, initialCount)) { _, _ ->
                applied = true
                val chosenOptions = options
                val jobs = assignedTargets.indices.mapNotNull { i ->
                    val app = assignedTargets[i]
                    if (checked[i] && app != null) app to cellSources[i] else null
                }
                if (jobs.isEmpty()) return@setPositiveButton
                saveIconPreset(chosenOptions)
                setBusy(true, getString(R.string.status_saving_custom_icon))
                vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
                    val saved = ArrayList<Pair<ApplicationTarget, String>>(jobs.size)
                    var skippedBlank = 0
                    for ((app, cell) in jobs) {
                        val effectiveOptions = if (cell.analysis.hasTransparency) chosenOptions.copy(removeBackground = false) else chosenOptions
                        val png = cell.renderPng(effectiveOptions)
                        if (png == null) { skippedBlank++; continue }
                        saved += app to writeCustomIconPng(vmRef, appCtx, png)
                    }
                    vmRef.dispatchUi { host ->
                        saved.forEach { (app, fileName) ->
                            host.failedIcons.remove("custom:$fileName")
                            host.choices[app.packageName] = MainViewModel.Choice.customImage(fileName)
                            host.removedPackages.remove(app.packageName)
                        }
                        vmRef.lastAiBatch = null
                        vmRef.lastAiShareMode = ""
                        host.saveSession(); host.persist(); host.refreshUi()
                        val msg = if (skippedBlank > 0) {
                            host.getString(R.string.status_batch_icons_applied_skipped, saved.size, skippedBlank)
                        } else {
                            host.resources.getQuantityString(R.plurals.status_batch_icons_applied, saved.size, saved.size)
                        }
                        host.setBusy(false, msg)
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialogRef = dialog
        activeCustomDialog = dialog
        dialog.setOnDismissListener {
            handler.removeCallbacks(previewRunnable)
            if (activeCustomDialog === dialog) activeCustomDialog = null
            if (!isChangingConfigurations) {
                if (!handedOff && vm.pendingCustomDialog === retainedState) vm.pendingCustomDialog = null
                if (!applied) {
                    vm.lastAiShareMode = ""
                    persist()
                }
            }
            cellImages.forEach { it.setImageDrawable(null) }
            currentPreviews.forEach { if (!it.isRecycled) it.recycle() }
            currentPreviews = emptyList()
        }
        updatePreviews()
        dialog.show()
        syncApplyButton()
    }

    private fun pickMultipleCustomIcons() {
        // Prefer ACTION_OPEN_DOCUMENT so Android preserves real filenames for offline auto-matching;
        // MediaStore.ACTION_PICK_IMAGES redacts DISPLAY_NAME to numeric media IDs on Android 13+.
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val fallback = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
                putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit().coerceIn(2, ShareIconActivity.MAX_SHARED_IMAGES))
            }
        } else {
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
        clearPendingBatchAiShare(clearArmedMode = true)
        persist()
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(picker, PICK_MULTIPLE_CUSTOM_ICONS) }
            .recoverCatching { startActivityForResult(fallback, PICK_MULTIPLE_CUSTOM_ICONS) }
            .onFailure { status.setText(R.string.status_picker_unavailable) }
    }

    private data class BatchQueueItem(
        val displayName: String,
        val source: CustomIconImage.PreparedSource,
        var target: ApplicationTarget?,
    )

    private fun importMultipleCustomIcons(uris: List<Uri>) {
        val bounded = uris.distinct().take(ShareIconActivity.MAX_SHARED_IMAGES)
        if (bounded.isEmpty()) return
        if (bounded.size == 1) {
            importCustomIcon(bounded.first(), null, allowChangeTarget = true)
            return
        }
        val defaults = defaultMappings()
        val allTargets = targets()
        val activePack = if (document == null) packData else appliedPack
        val sourceDoc = document
        val installedList = apps.map { it.packageName }
        val candidateApps = allTargets.map { target ->
            BatchIconMatcher.CandidateApp(
                packageName = target.packageName,
                label = target.label,
                needsIcon = appIconState(target, defaults).needsIcon,
            )
        }
        setBusy(true, getString(R.string.status_loading_batch_images, bounded.size))
        vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
            val decodedItems = ArrayList<Pair<String, CustomIconImage.PreparedSource>>(bounded.size)
            for (uri in bounded) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bmp = runCatching {
                    CustomIconImage.decodeSource(open = {
                        appCtx.contentResolver.openInputStream(uri) ?: throw userFailure(appCtx, R.string.error_file_unreadable)
                    }, maxSide = CustomIconImage.BATCH_SOURCE_MAX_SIDE)
                }.getOrNull() ?: continue
                val displayName = runCatching {
                    appCtx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull() ?: uri.lastPathSegment.orEmpty()
                decodedItems += displayName to CustomIconImage.PreparedSource.fromBitmap(bmp)
            }
            checkCondition(appCtx, decodedItems.isNotEmpty(), R.string.error_custom_icon_unreadable)
            val matchedPackages = BatchIconMatcher.matchFilenames(decodedItems.map { it.first }, candidateApps)
            val byPkg = allTargets.associateBy { it.packageName }
            val queue = decodedItems.mapIndexed { index, (name, source) ->
                BatchQueueItem(name, source, matchedPackages[index]?.let { byPkg[it] })
            }
            val packStyle = resolvePackStyle(vmRef, activePack, sourceDoc, installedList)
            vmRef.dispatchUi { host ->
                host.setBusy(false, "")
                host.showBatchImageQueueDialog(queue, packStyle)
            }
        }
    }

    private fun showBatchImageQueueDialog(
        items: List<BatchQueueItem>,
        packStyle: AiIconPromptFormatter.PackStyleProfile = AiIconPromptFormatter.analyzeStyle(emptyList()),
        initialOverrideOptions: IconImageProcessor.Options? = null,
    ) {
        val (loadedOptions, origin) = loadIconPreset(items.first().source.analysis, packStyle)
        var options = initialOverrideOptions ?: loadedOptions
        val retainedState = MainViewModel.PendingCustomDialog.BatchQueue(
            items = items.map { MainViewModel.BatchQueueState(it.displayName, it.source, it.target?.packageName) },
            options = options,
            packStyle = packStyle,
        )
        vm.pendingCustomDialog = retainedState
        var syncingUi = false
        var currentPreviews: List<Bitmap> = emptyList()
        val rowImages = ArrayList<ImageView>(items.size)
        val rowTitles = ArrayList<TextView>(items.size)
        val rowClearButtons = ArrayList<MaterialButton>(items.size)
        val summaryLabel = label("", 13f, muted = true)
        var dialogRef: androidx.appcompat.app.AlertDialog? = null

        val redactedNames = BatchIconMatcher.areAllRedactedNames(items.map { it.displayName })
        fun syncCounts() {
            val assigned = items.count { it.target != null }
            summaryLabel.text = if (assigned == 0 && redactedNames) {
                getString(R.string.batch_queue_summary_redacted, items.size)
            } else {
                getString(R.string.batch_queue_summary, items.size, assigned)
            }
            dialogRef?.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.apply {
                text = resources.getQuantityString(R.plurals.action_apply_n_icons, assigned, assigned)
                isEnabled = assigned > 0
            }
        }

        fun updatePreviews() {
            retainedState.options = options
            val previous = currentPreviews
            val next = ArrayList<Bitmap>(items.size)
            items.forEachIndexed { index, item ->
                val effective = if (item.source.analysis.hasTransparency) options.copy(removeBackground = false) else options
                val bmp = item.source.renderBitmap(CustomIconImage.LIVE_PREVIEW_SIZE, effective)
                next += bmp
                rowImages[index].setImageBitmap(bmp)
            }
            currentPreviews = next
            previous.forEach { if (!it.isRecycled) it.recycle() }
        }
        val previewRunnable = Runnable { if (!isDestroyed && !isFinishing) updatePreviews() }
        fun schedulePreview() {
            handler.removeCallbacks(previewRunnable)
            handler.postDelayed(previewRunnable, 90L)
        }

        fun syncRowLabel(index: Int) {
            val app = items[index].target
            retainedState.items[index].targetPackage = app?.packageName
            rowTitles[index].text = app?.label ?: getString(R.string.batch_queue_tap_to_pick)
            rowTitles[index].setTextColor(color(if (app != null) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant))
            rowTitles[index].setTypeface(null, if (app != null) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            rowClearButtons[index].visibility = if (app != null) View.VISIBLE else View.GONE
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        panel.addView(summaryLabel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        panel.addView(label(getString(R.string.custom_icon_shape_label), 13f, muted = true, bold = true))
        val shapeGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val shapeChips = linkedMapOf<IconImageProcessor.IconShape, Chip>()
        fun shapeChip(textRes: Int, shape: IconImageProcessor.IconShape): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); setText(textRes); isCheckable = true; isChecked = options.shape == shape
                setOnClickListener { if (!syncingUi) { options = options.copy(shape = shape); updatePreviews() } }
            }.also { shapeChips[shape] = it }
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_original, IconImageProcessor.IconShape.ORIGINAL))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_rounded, IconImageProcessor.IconShape.ROUNDED))
        shapeGroup.addView(shapeChip(R.string.custom_icon_shape_circle, IconImageProcessor.IconShape.CIRCLE))
        panel.addView(shapeGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })

        panel.addView(label(getString(R.string.custom_icon_fit_label), 13f, muted = true, bold = true))
        val fitGroup = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(8)
        }
        val fitChips = linkedMapOf<IconImageProcessor.FitMode, Chip>()
        fun fitChip(textRes: Int, fit: IconImageProcessor.FitMode): Chip =
            Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); setText(textRes); isCheckable = true; isChecked = options.fit == fit
                setOnClickListener { if (!syncingUi) { options = options.copy(fit = fit); updatePreviews() } }
            }.also { fitChips[fit] = it }
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fill, IconImageProcessor.FitMode.FILL))
        fitGroup.addView(fitChip(R.string.custom_icon_fit_fit, IconImageProcessor.FitMode.FIT))
        panel.addView(fitGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })

        val removeBgSwitch = MaterialSwitch(this).apply {
            setText(R.string.custom_icon_remove_background)
            isChecked = options.removeBackground
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) { options = options.copy(removeBackground = isChecked); updatePreviews() }
            }
        }
        panel.addView(removeBgSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        val trimSwitch = MaterialSwitch(this).apply {
            setText(R.string.custom_icon_trim_padding)
            isChecked = options.trimTransparent
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) { options = options.copy(trimTransparent = isChecked); updatePreviews() }
            }
        }
        panel.addView(trimSwitch, LinearLayout.LayoutParams(-1, dp(48)))

        val sizeLabel = label(getString(R.string.custom_icon_size_label, options.scalePercent), 13f, muted = true, bold = true)
        panel.addView(sizeLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        val sizeSlider = Slider(this).apply {
            valueFrom = 60f; valueTo = 120f; stepSize = 1f; value = options.scalePercent.toFloat().coerceIn(60f, 120f)
            addOnChangeListener { _, value, _ ->
                if (!syncingUi) {
                    val percent = value.toInt()
                    sizeLabel.text = getString(R.string.custom_icon_size_label, percent)
                    options = options.copy(scalePercent = percent)
                    schedulePreview()
                }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) = Unit
                override fun onStopTrackingTouch(slider: Slider) {
                    handler.removeCallbacks(previewRunnable)
                    updatePreviews()
                }
            })
        }
        panel.addView(sizeSlider, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val packName = packData?.pack?.label ?: appliedPack?.pack?.label ?: document?.title?.ifBlank { null }
            ?: getString(R.string.custom_icon_preset_default_name)
        if (origin != StyleOrigin.DEFAULT || packStyle.hasSamples) {
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val styleText = label(
                when (origin) {
                    StyleOrigin.SAVED_PRESET -> getString(R.string.custom_icon_preset_active, packName)
                    StyleOrigin.AUTO_MATCHED -> getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                    StyleOrigin.DEFAULT -> ""
                },
                12f, muted = true,
            )
            styleRow.addView(styleText, LinearLayout.LayoutParams(0, -2, 1f))
            val actionRes = if (packStyle.hasSamples) R.string.action_match_pack else R.string.action_reset_style
            styleRow.addView(button(getString(actionRes), borderless = true) {
                clearIconPreset()
                val nextOpts = if (packStyle.hasSamples) {
                    AiIconPromptFormatter.autoMatchOptions(items.first().source.analysis, packStyle)
                } else {
                    IconImageProcessor.Options(IconImageProcessor.IconShape.ORIGINAL, IconImageProcessor.FitMode.FILL, 100, false, trimTransparent = false)
                }
                syncingUi = true
                try {
                    options = nextOpts
                    shapeChips[nextOpts.shape]?.isChecked = true
                    fitChips[nextOpts.fit]?.isChecked = true
                    removeBgSwitch.isChecked = nextOpts.removeBackground
                    trimSwitch.isChecked = nextOpts.trimTransparent
                    sizeSlider.value = nextOpts.scalePercent.toFloat().coerceIn(60f, 120f)
                    sizeLabel.text = getString(R.string.custom_icon_size_label, nextOpts.scalePercent)
                    if (packStyle.hasSamples) styleText.text = getString(R.string.custom_icon_auto_matched, packName, packStyle.coveragePercent)
                    else styleRow.visibility = View.GONE
                } finally { syncingUi = false }
                handler.removeCallbacks(previewRunnable)
                updatePreviews()
            }, LinearLayout.LayoutParams(-2, dp(48)))
            panel.addView(styleRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        items.forEachIndexed { index, item ->
            val card = MaterialCardView(this).apply {
                cardElevation = 0f
                radius = dp(14).toFloat()
                strokeWidth = 0
                setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(6), dp(8))
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = CustomIconImage.checkerboardDrawable(this@MainActivity, tileDp = 6, cornerDp = 12)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            rowImages += iv
            row.addView(iv, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(12) })

            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val titleView = label(
                item.target?.label ?: getString(R.string.batch_queue_tap_to_pick),
                15f,
                muted = item.target == null,
                bold = item.target != null,
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            rowTitles += titleView
            labels.addView(titleView)
            labels.addView(label(item.displayName.ifBlank { "#${index + 1}" }, 12f, muted = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))

            val clearBtn = button(getString(R.string.action_clear), borderless = true) {
                item.target = null
                syncRowLabel(index)
                syncCounts()
            }.apply { visibility = if (item.target != null) View.VISIBLE else View.GONE }
            rowClearButtons += clearBtn
            row.addView(clearBtn, LinearLayout.LayoutParams(-2, dp(48)))

            card.setOnClickListener {
                val defaults = defaultMappings()
                visualSheet(
                    title = getString(R.string.sheet_choose_app_for_image_title),
                    subtitle = item.displayName.ifBlank { "#${index + 1}" },
                    grid = false,
                    items = { query ->
                        val states = HashMap<String, AppIconState>()
                        fun state(t: ApplicationTarget) = states.getOrPut(t.packageName) { appIconState(t, defaults) }
                        val ranked = query.rank(targets()) { listOf(searchText(it.label), searchText(it.packageName)) }
                        (if (query.isBlank) ranked.sortedWith(compareBy<ApplicationTarget> { !state(it).needsIcon }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }) else ranked)
                            .map { t -> VisualItem(t.packageName, t.label, t.packageName, appIconKey(t.packageName), null, state(t).status, state(t).needsIcon || state(t).unthemeable) }
                    },
                    onSelect = { picked ->
                        targets().firstOrNull { it.packageName == picked.key }?.let { app ->
                            items.indices.forEach { other ->
                                if (other != index && items[other].target?.packageName == app.packageName) {
                                    items[other].target = null
                                    syncRowLabel(other)
                                }
                            }
                            item.target = app
                            syncRowLabel(index)
                            syncCounts()
                        }
                    },
                )
            }
            card.addView(row)
            panel.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        val initialCount = items.count { it.target != null }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_batch_queue_title)
            .setView(NestedScrollView(this).apply { addView(panel) })
            .setPositiveButton(resources.getQuantityString(R.plurals.action_apply_n_icons, initialCount, initialCount)) { _, _ ->
                val chosenOptions = options
                val jobs = items.mapNotNull { item -> item.target?.let { app -> app to item.source } }
                if (jobs.isEmpty()) return@setPositiveButton
                saveIconPreset(chosenOptions)
                setBusy(true, getString(R.string.status_saving_custom_icon))
                vm.runBackground(R.string.error_custom_icon_failed) { vmRef, appCtx ->
                    val saved = ArrayList<Pair<ApplicationTarget, String>>(jobs.size)
                    var skippedBlank = 0
                    for ((app, source) in jobs) {
                        val effective = if (source.analysis.hasTransparency) chosenOptions.copy(removeBackground = false) else chosenOptions
                        val png = source.renderPng(effective)
                        if (png == null) { skippedBlank++; continue }
                        saved += app to writeCustomIconPng(vmRef, appCtx, png)
                    }
                    vmRef.dispatchUi { host ->
                        saved.forEach { (app, fileName) ->
                            host.failedIcons.remove("custom:$fileName")
                            host.choices[app.packageName] = MainViewModel.Choice.customImage(fileName)
                            host.removedPackages.remove(app.packageName)
                        }
                        host.saveSession(); host.persist(); host.refreshUi()
                        val msg = if (skippedBlank > 0) {
                            host.getString(R.string.status_batch_icons_applied_skipped, saved.size, skippedBlank)
                        } else {
                            host.resources.getQuantityString(R.plurals.status_batch_icons_applied, saved.size, saved.size)
                        }
                        host.setBusy(false, msg)
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialogRef = dialog
        activeCustomDialog = dialog
        dialog.setOnDismissListener {
            handler.removeCallbacks(previewRunnable)
            if (activeCustomDialog === dialog) activeCustomDialog = null
            if (!isChangingConfigurations && vm.pendingCustomDialog === retainedState) vm.pendingCustomDialog = null
            rowImages.forEach { it.setImageDrawable(null) }
            currentPreviews.forEach { if (!it.isRecycled) it.recycle() }
            currentPreviews = emptyList()
        }
        updatePreviews()
        dialog.show()
        syncCounts()
    }

    private fun openAiIconAssistant(target: ApplicationTarget) {
        val activePack = if (document == null) packData else appliedPack
        val sourceDoc = document
        val styleSourceLabel = activePack?.pack?.label ?: sourceDoc?.title?.ifBlank { null }
        val installedList = apps.map { it.packageName }
        setBusy(true, getString(R.string.status_preparing_ai_prompt))
        vm.runBackground(R.string.error_ai_prompt_failed) { vmRef, appCtx ->
            val original = originalAppIcon(target.packageName, 256)
                ?: runCatching { drawIcon(appCtx.packageManager.getApplicationIcon(target.packageName), 256) }.getOrNull()
            val sampleIcons = loadReferenceBitmaps(
                vmRef = vmRef,
                activePack = activePack,
                sourceDoc = sourceDoc,
                installedPackages = installedList,
                excludePackage = target.packageName,
                count = 9,
                size = 192,
            )
            val pixelSamples = sampleIcons.map { bmp ->
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                AiIconPromptFormatter.PixelBitmap(pixels, bmp.width, bmp.height)
            }
            val styleProfile = AiIconPromptFormatter.analyzeStyle(pixelSamples)
            val sheet = AiStyleSheetRenderer.render(target.label, target.packageName, original, styleSourceLabel, sampleIcons)
            val sheetBytes = AiStyleSheetRenderer.encodePng(sheet)
            val shareDir = File(appCtx.cacheDir, "ai-share").apply {
                if (!isDirectory && !mkdirs()) throw userFailure(appCtx, R.string.error_storage_unavailable)
                val cutoff = System.currentTimeMillis() - AI_SHARE_RETENTION_MS
                listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
            }
            val sheetFile = File(shareDir, "icon-reference-${System.currentTimeMillis()}.png")
            sheetFile.writeBytes(sheetBytes)

            val scale = (480f / maxOf(sheet.width, sheet.height)).coerceAtMost(1f)
            val preview = if (scale >= 1f) sheet else Bitmap.createScaledBitmap(
                sheet,
                (sheet.width * scale).toInt().coerceAtLeast(1),
                (sheet.height * scale).toInt().coerceAtLeast(1),
                true,
            ).also { sheet.recycle() }
            original?.let { if (!it.isRecycled) it.recycle() }
            sampleIcons.forEach { if (!it.isRecycled) it.recycle() }

            val defaultPrompt = AiIconPromptFormatter.buildPrompt(
                appLabel = target.label,
                packageName = target.packageName,
                categories = target.categories,
                packLabel = styleSourceLabel,
                style = styleProfile,
                hasReferenceImage = true,
            )
            vmRef.dispatchUi(onClearedDiscard = { if (!preview.isRecycled) preview.recycle() }) { host ->
                host.setBusy(false, "")
                host.showAiPromptDialog(target, sheetFile, preview, defaultPrompt, styleSourceLabel)
            }
        }
    }

    private fun showAiPromptDialog(
        target: ApplicationTarget,
        sheetFile: File,
        previewBitmap: Bitmap,
        defaultPrompt: String,
        styleSourceLabel: String?,
    ) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        panel.addView(
            label(
                if (styleSourceLabel.isNullOrBlank()) getString(R.string.ai_prompt_intro_generic)
                else getString(R.string.ai_prompt_intro, styleSourceLabel),
                13f,
                muted = true,
            ),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) },
        )
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            setImageBitmap(previewBitmap)
            contentDescription = getString(R.string.ai_prompt_preview_description)
        }
        val imageCard = MaterialCardView(this).apply {
            cardElevation = 0f
            radius = dp(16).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            addView(image, FrameLayout.LayoutParams(-1, -2))
        }
        panel.addView(imageCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val promptLayout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = getString(R.string.ai_prompt_field_hint)
        }
        val promptInput = TextInputEditText(promptLayout.context).apply {
            textSize = 13f
            minLines = 6
            maxLines = 12
            gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(defaultPrompt)
        }
        promptLayout.addView(promptInput)
        panel.addView(promptLayout, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        panel.addView(label(getString(R.string.ai_prompt_tip), 12f, muted = true))

        fun copyPrompt(text: String) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_prompt_clipboard_label), text))
        }

        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.action_copy_prompt), tonal = true) {
                    val promptText = promptInput.text.toString().trim().ifEmpty { defaultPrompt }
                    clearPendingBatchAiShare(clearArmedMode = false)
                    vm.lastAiTargetPackage = target.packageName
                    vm.lastAiShareMode = AI_SHARE_MODE_SINGLE
                    persist()
                    copyPrompt(promptText)
                    status.setText(R.string.status_ai_prompt_copied)
                    dialogRef?.dismiss()
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
                addView(button(getString(R.string.action_share_to_ai)) {
                    val promptText = promptInput.text.toString().trim().ifEmpty { defaultPrompt }
                    clearPendingBatchAiShare(clearArmedMode = false)
                    vm.lastAiTargetPackage = target.packageName
                    vm.lastAiShareMode = AI_SHARE_MODE_SINGLE
                    persist()
                    copyPrompt(promptText)
                    val subject = getString(R.string.ai_share_subject, target.label)
                    val shareIntent = if (sheetFile.isFile) {
                        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", sheetFile)
                        Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, promptText)
                            clipData = ClipData.newUri(contentResolver, subject, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    } else {
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, promptText)
                        }
                    }
                    dialogRef?.dismiss()
                    runCatching { startActivity(Intent.createChooser(shareIntent, getString(R.string.action_share_to_ai)).withoutOwnShareTarget()) }
                        .onFailure { status.setText(R.string.status_share_unavailable) }
                        .onSuccess { status.setText(R.string.status_ai_prompt_copied_and_shared) }
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                addView(button(getString(R.string.action_close), borderless = true, allowWhileBusy = true) {
                    dialogRef?.dismiss()
                }, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_ai_prompt_title, target.label))
            .setView(scrollableDialogBody(panel, footer))
            .create()
        dialogRef = dialog
        dialog.setOnDismissListener {
            image.setImageDrawable(null)
            if (!previewBitmap.isRecycled) previewBitmap.recycle()
        }
        dialog.show()
    }

    private fun loadReferenceBitmaps(
        vmRef: MainViewModel,
        activePack: PackData?,
        sourceDoc: ThemeDocument?,
        installedPackages: List<String>,
        excludePackage: String,
        count: Int,
        size: Int,
        excludePackages: Set<String> = emptySet(),
    ): List<Bitmap> {
        val result = ArrayList<Bitmap>(count)
        val usedKeys = HashSet<String>()
        val excluded = if (excludePackage.isNotEmpty()) excludePackages + excludePackage else excludePackages
        if (activePack != null) {
            val mappingByPkg = activePack.mappings.groupBy { it.packageName }
                .filterKeys { it !in excluded }
                .mapValues { (_, list) -> list.firstOrNull { activePack.isDrawableAvailable(it.drawableName) }?.drawableName }
                .filterValues { it != null }
                .mapValues { it.value!! }
            val pickedPkgs = AiIconPromptFormatter.selectReferencePackages(
                packPackages = mappingByPkg.keys,
                installedPackages = installedPackages.filter { it !in excluded },
                artwork = { pkg -> mappingByPkg[pkg] },
                excludePackage = excludePackage,
                count = count,
            )
            for (pkg in pickedPkgs) {
                if (result.size >= count) break
                val drawable = mappingByPkg[pkg] ?: continue
                if (!usedKeys.add(drawable)) continue
                vmRef.repository.renderDrawable(activePack, drawable, size)?.let(result::add)
            }
            if (result.size < count) {
                for (drawable in activePack.drawables) {
                    if (result.size >= count) break
                    if (!activePack.isDrawableAvailable(drawable) || !usedKeys.add(drawable)) continue
                    vmRef.repository.renderDrawable(activePack, drawable, size)?.let(result::add)
                }
            }
        } else if (sourceDoc != null) {
            val pickedPkgs = AiIconPromptFormatter.selectReferencePackages(
                packPackages = sourceDoc.iconEntries.keys.filter { it !in excluded },
                installedPackages = installedPackages.filter { it !in excluded },
                artwork = { pkg -> sourceDoc.iconEntries[pkg] },
                excludePackage = excludePackage,
                count = count,
            )
            for (pkg in pickedPkgs) {
                if (result.size >= count) break
                val png = ThemeEditor.readIcon(sourceDoc, pkg) ?: continue
                decodeThemePngBytes(png, size)?.let(result::add)
            }
        }
        return result
    }

    /** [restored]: Android redelivers a finished share when it rebuilds the activity, unlike a new share of the same address. */
    private fun captureSharedImageIntent(incoming: Intent?, fromCreate: Boolean, restored: Boolean = false) {
        val action = incoming?.action ?: return
        if (fromCreate && (incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        when (action) {
            ACTION_IMPORT_SHARED_ICON -> {
                val uri = incoming.data ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                incoming.action = null
                incoming.data = null
                incoming.clipData = null
                if (uri != null && isAllowedExternalContentUri(uri)) {
                    val shareKey = "$action|$uri"
                    if (restored && shareKey == preferences.getString(LAST_CONSUMED_SHARED_KEY, null)) return
                    preferences.edit().putString(LAST_CONSUMED_SHARED_KEY, shareKey).apply()
                    vm.pendingSharedImageUri = uri.toString()
                    vm.pendingSharedImageUris = emptyList()
                }
            }
            ACTION_IMPORT_SHARED_ICONS -> {
                val uris = incoming.clipData?.let { clip ->
                    buildList {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.takeIf(::isAllowedExternalContentUri)?.toString()?.let(::add)
                        }
                    }
                }.orEmpty().distinct().take(ShareIconActivity.MAX_SHARED_IMAGES)
                incoming.action = null
                incoming.data = null
                incoming.clipData = null
                if (uris.isNotEmpty()) {
                    val shareKey = "$action|${uris.joinToString(",")}"
                    if (restored && shareKey == preferences.getString(LAST_CONSUMED_SHARED_KEY, null)) return
                    preferences.edit().putString(LAST_CONSUMED_SHARED_KEY, shareKey).apply()
                    if (uris.size == 1) {
                        vm.pendingSharedImageUri = uris.first()
                        vm.pendingSharedImageUris = emptyList()
                    } else {
                        vm.pendingSharedImageUris = uris
                        vm.pendingSharedImageUri = null
                    }
                }
            }
        }
    }

    private fun isAllowedExternalContentUri(uri: Uri): Boolean =
        ShareIconActivity.isAllowedExternalContentUri(uri.scheme, uri.authority, "$packageName.fileprovider")

    /** Magic Themer accepts shared images itself, but it isn't an AI app. */
    private fun Intent.withoutOwnShareTarget(): Intent = putExtra(
        Intent.EXTRA_EXCLUDE_COMPONENTS,
        arrayOf(android.content.ComponentName(this@MainActivity, ShareIconActivity::class.java)),
    )

    private fun clearPendingBatchAiShare(clearArmedMode: Boolean) {
        preferences.edit().putBoolean(AiShareChooserReceiver.KEY_PENDING_AI_BATCH_SHARE, false)
            .remove(AiShareChooserReceiver.KEY_AI_BATCH_SHARE_CHOSEN).apply()
        if (clearArmedMode && vm.lastAiShareMode == AI_SHARE_MODE_BATCH) {
            vm.lastAiShareMode = ""
        }
    }

    /** Expect a grid back once the share sheet reported that an AI app was chosen. */
    private fun adoptChosenAiShare() {
        if (!preferences.getBoolean(AiShareChooserReceiver.KEY_AI_BATCH_SHARE_CHOSEN, false)) return
        preferences.edit().remove(AiShareChooserReceiver.KEY_AI_BATCH_SHARE_CHOSEN).apply()
        if (vm.lastAiBatch != null) vm.lastAiShareMode = AI_SHARE_MODE_BATCH
    }

    private fun consumePendingSharedImageIfReady() {
        if (vm.pendingReview != null) return
        adoptChosenAiShare()
        val multi = vm.pendingSharedImageUris
        if (multi.isNotEmpty()) {
            vm.pendingSharedImageUris = emptyList()
            importMultipleCustomIcons(multi.map(Uri::parse))
            return
        }
        val raw = vm.pendingSharedImageUri ?: return
        vm.pendingSharedImageUri = null
        val uri = Uri.parse(raw)
        val batch = vm.lastAiBatch
        if (vm.lastAiShareMode == AI_SHARE_MODE_BATCH && batch != null) {
            val knownCount = batch.packages.count { pkg -> targets().any { it.packageName == pkg } }
            if (knownCount >= 2) {
                importAiGridImage(uri, batch)
                return
            }
        }
        val lastPkg = vm.lastAiTargetPackage
        val target = lastPkg?.let { pkg -> targets().firstOrNull { it.packageName == pkg } }
        importCustomIcon(uri, target, allowChangeTarget = true)
    }

    private fun readAiBatch(raw: String?): MainViewModel.PendingAiBatch? = runCatching {
        if (raw.isNullOrBlank()) return@runCatching null
        val obj = JSONObject(raw)
        val array = obj.getJSONArray("packages")
        val pkgs = List(array.length()) { array.getString(it) }.filter { it.isNotBlank() }
        val cols = obj.optInt("cols", 2).coerceIn(1, 3)
        val rows = obj.optInt("rows", 2).coerceIn(1, 3)
        if (pkgs.isEmpty()) null else MainViewModel.PendingAiBatch(pkgs, cols, rows)
    }.getOrNull()

    private fun formatAiBatch(batch: MainViewModel.PendingAiBatch?): String? = batch?.let {
        JSONObject()
            .put("packages", JSONArray(it.packages))
            .put("cols", it.cols)
            .put("rows", it.rows)
            .toString()
    }

    private fun bitmapEdgeLuminance(bitmap: Bitmap): Double? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ThemePreview.edgeLuminance(pixels, bitmap.width, bitmap.height)
    }

    private fun showPackDetails() {
        val data = packData
        if (data == null) { showThemeDetails(); return }
        val mappings = data.mappings.map { it.packageName }.distinct().size
        val extras = when {
            data.fallbackStyle.hasAssets && data.calendarMappings.isNotEmpty() -> getString(R.string.pack_details_extras_both)
            data.fallbackStyle.hasAssets -> getString(R.string.pack_details_extras_fallback)
            data.calendarMappings.isNotEmpty() -> getString(R.string.pack_details_extras_calendar)
            else -> getString(R.string.pack_details_extras_none)
        }
        val warningsText = data.warnings.map(::noticeText).ifEmpty { listOf(getString(R.string.pack_details_no_warnings)) }.joinToString("\n\n")
        MaterialAlertDialogBuilder(this).setTitle(data.pack.label).setMessage(
            getString(R.string.dialog_pack_details_body, data.pack.packageName, data.drawables.size, mappings, extras, warningsText),
        ).setPositiveButton(R.string.action_close, null).show()
    }

    private fun showThemeDetails() {
        val source = document ?: run { showGuide(); return }
        val warningsText = source.warnings.map(::noticeText).ifEmpty { listOf(getString(R.string.imported_theme_default_note)) }.joinToString("\n\n")
        MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_imported_theme_title).setMessage(
            getString(R.string.dialog_imported_theme_body, source.title, source.iconEntries.size, warningsText),
        ).setPositiveButton(R.string.action_close, null).show()
    }

    private fun showGuide() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_guide_title)
            .setMessage(R.string.dialog_guide_message)
            .setPositiveButton(R.string.action_open_themes) { _, _ -> openThemes() }
            .setNeutralButton(R.string.action_app_info) { _, _ -> openThemesAppInfo() }
            .setNegativeButton(R.string.action_close, null).show()
    }

    private fun showSettings() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), 0, dp(24), dp(8)) }
        sectionHeading(panel, getString(R.string.settings_section_app_list))
        val original = MaterialSwitch(this).apply { setText(R.string.settings_show_original); isChecked = originalIcons }
        panel.addView(original, LinearLayout.LayoutParams(-1, dp(56)))
        panel.addView(label(getString(R.string.settings_show_original_note), 13f, muted = true))
        sectionHeading(panel, getString(R.string.settings_section_new_themes))
        val designer = editorField(panel, getString(R.string.settings_designer_credit), 128, false).apply { setText(preferences.getString("defaultDesigner", "")) }
        panel.addView(label(getString(R.string.settings_designer_note, deviceDesigner()), 13f, muted = true))
        sectionHeading(panel, getString(R.string.settings_section_saving))
        val folderSummary = label("", 14f)
        panel.addView(folderSummary, LinearLayout.LayoutParams(-1, -2))
        var settingsDialog: androidx.appcompat.app.AlertDialog? = null
        var showFolder: () -> Unit = {}
        val folderButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        folderButtons.addView(button(getString(R.string.action_choose_folder), outlined = true) {
            settingsDialog?.dismiss()
            @Suppress("DEPRECATION")
            runCatching { startActivityForResult(SaveFolder.pickerIntent(), CHOOSE_FOLDER) }.onFailure { status.setText(R.string.status_picker_unavailable) }
        }, LinearLayout.LayoutParams(-2, -2))
        val askEachTime = button(getString(R.string.action_ask_every_time), borderless = true) { saveFolder.clear(); showFolder() }
        folderButtons.addView(askEachTime, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        panel.addView(folderButtons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panel.addView(label(getString(R.string.settings_save_folder_note), 13f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        showFolder = {
            val tree = saveFolder.tree
            folderSummary.text = if (tree == null) getString(R.string.settings_save_folder_ask)
                else getString(R.string.settings_save_folder_set, saveFolder.displayName(tree) ?: tree.lastPathSegment.orEmpty())
            askEachTime.visibility = if (tree == null) View.GONE else View.VISIBLE
        }
        showFolder()
        val copies = recovery.pending()
        if (copies.isNotEmpty()) {
            panel.addView(label(getString(R.string.settings_recovery_note), 13f, muted = true))
            panel.addView(button(getString(R.string.action_recover_original), outlined = true) {
                settingsDialog?.dismiss()
                showRecovery(copies)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        sectionHeading(panel, getString(R.string.settings_section_about))
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        panel.addView(label(getString(R.string.settings_about_text, version), 13f, muted = true))
        val aboutRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        aboutRow.addView(button(getString(R.string.action_source_code), outlined = true) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL))) }.onFailure { status.text = SOURCE_URL }
        }, LinearLayout.LayoutParams(-2, -2))
        aboutRow.addView(button(getString(R.string.menu_report_result), tonal = true) {
            settingsDialog?.dismiss(); showReportResultDialog()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        panel.addView(aboutRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val scroll = NestedScrollView(this).apply { addView(panel) }
        settingsDialog = MaterialAlertDialogBuilder(this).setTitle(R.string.settings_title).setView(scroll)
            .setPositiveButton(R.string.action_done, null)
            .setOnDismissListener {
                val credit = designer.text.toString().trim()
                val previous = defaultDesigner()
                preferences.edit().putString("defaultDesigner", credit).apply()
                // A new theme still carrying the old default picks up the new credit.
                if (document == null && designerInput.text.toString().trim() == previous) designerInput.setText(defaultDesigner())
                originalIconsSwitch.isChecked = original.isChecked
            }.show()
    }

    private fun sectionHeading(parent: LinearLayout, text: String) {
        val heading = label(text, 14f, bold = true).apply {
            setTextColor(color(androidx.appcompat.R.attr.colorPrimary)); ViewCompat.setAccessibilityHeading(this, true)
        }
        parent.addView(heading, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); bottomMargin = dp(6) })
    }

    private fun showReportResultDialog() {
        val defaults = defaultMappings()
        val states = apps.associate { it.packageName to appIconState(it, defaults) }
        val unthemeableCount = states.values.count { it.unthemeable }
        val themedCount = apps.count { states[it.packageName]?.let { s -> !s.needsIcon && !s.unthemeable } == true }
        val appVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        val packLabel = vm.lastExportedPackLabel.ifBlank { (if (document == null) packData else appliedPack)?.pack?.label.orEmpty() }
        val exportedCount = vm.lastExportedIconCount.takeIf { it > 0 } ?: document?.iconEntries?.size ?: 0

        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(8)) }
        panel.addView(label(getString(R.string.dialog_report_intro), 13f, muted = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val outcomes = DeviceReportFormatter.Outcome.entries
        val outcomeLabels = listOf(
            getString(R.string.report_outcome_worked),
            getString(R.string.report_outcome_force_stop),
            getString(R.string.report_outcome_missing),
            getString(R.string.report_outcome_failed),
        )
        var selectedOutcome = DeviceReportFormatter.Outcome.WORKED
        val chips = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        outcomeLabels.forEachIndexed { idx, text ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                this.text = text
                isCheckable = true
                isChecked = idx == 0
            }
            chips.addView(chip)
        }
        panel.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val notesInput = editorField(panel, getString(R.string.report_notes_hint), 500, multiline = true)
        val previewLabel = label("", 12f, muted = true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerHighest))
        }
        panel.addView(previewLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        fun buildReport(): DeviceReportFormatter.Report = DeviceReportFormatter.Report(
            outcome = selectedOutcome,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            buildDisplay = Build.DISPLAY.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = appVersion,
            packLabel = packLabel.takeIf { it.isNotBlank() },
            exportedIcons = exportedCount,
            installedApps = apps.size,
            themedApps = themedCount,
            unthemeableApps = unthemeableCount,
            notes = notesInput.text.toString(),
        )

        fun refreshPreview() { previewLabel.text = DeviceReportFormatter.formatPlainText(buildReport()) }
        for (i in 0 until chips.childCount) {
            val idx = i
            chips.getChildAt(i).setOnClickListener { selectedOutcome = outcomes[idx]; refreshPreview() }
        }
        watchText(notesInput) { refreshPreview() }
        refreshPreview()

        val scroll = NestedScrollView(this).apply { addView(panel) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_report_title)
            .setView(scroll)
            .setPositiveButton(R.string.action_share_report) { _, _ ->
                val text = DeviceReportFormatter.formatPlainText(buildReport())
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.report_share_subject, Build.MODEL.orEmpty()))
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { startActivity(Intent.createChooser(share, getString(R.string.dialog_report_title))) }
                    .onFailure { status.setText(R.string.status_share_unavailable) }
            }
            .setNeutralButton(R.string.action_open_github_issue) { _, _ ->
                val url = DeviceReportFormatter.githubIssueUrl(buildReport())
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure {
                        copyReportToClipboard(DeviceReportFormatter.formatPlainText(buildReport()))
                    }
            }
            .setNegativeButton(R.string.action_copy_report) { _, _ ->
                copyReportToClipboard(DeviceReportFormatter.formatPlainText(buildReport()))
            }
            .show()
    }

    private fun copyReportToClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.dialog_report_title), text))
        status.setText(R.string.status_report_copied)
    }

    private fun openThemes() {
        // On MagicOS, launching PageActivity with CLEAR_TASK recreates PageActivity.onCreate()
        // and runs PageModel -> ThemeHelper.startScanThemeTask() without needing Force stop.
        val honorPageIntent = Intent().apply {
            component = ComponentName(HONOR_THEMES_PACKAGE, "$HONOR_THEMES_PACKAGE.PageActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val canLaunchPage = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.resolveActivity(honorPageIntent, PackageManager.ResolveInfoFlags.of(0)) != null
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(honorPageIntent, 0) != null
            }
        }.getOrDefault(false)
        val intent = if (canLaunchPage) honorPageIntent
            else THEME_PACKAGES.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        if (intent == null) MaterialAlertDialogBuilder(this).setTitle(R.string.dialog_open_themes_manual_title)
            .setMessage(R.string.dialog_open_themes_manual_message).setPositiveButton(R.string.action_close, null).show()
        else runCatching { startActivity(intent) }.onFailure { status.setText(R.string.status_open_themes_fallback) }
    }

    private fun openThemesAppInfo() {
        val pkg = THEME_PACKAGES.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        if (pkg == null) { openThemes(); return }
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
        runCatching { startActivity(intent) }.onFailure { status.setText(R.string.status_open_themes_info_fallback) }
    }

    private fun sessionKey(): String = document?.sourceFile?.name ?: "new:${packData?.pack?.packageName ?: "none"}"

    private fun saveSession() {
        if (!initialized) return
        val json = JSONObject()
        choices.forEach { (pkg, choice) -> json.put(pkg, JSONObject().put("pack", choice.pack).put("drawable", choice.drawable)) }
        vm.resetPackages.removeAll(choices.keys)
        vm.resetPackages.removeAll(removedPackages)
        preferences.edit().putString("choices:${sessionKey()}", json.toString())
            .putStringSet("reset:${sessionKey()}", vm.resetPackages.toSet())
            .putString("removed:${sessionKey()}", JSONArray(removedPackages.toList()).toString()).apply()
    }

    private fun restoreSession() {
        choices.clear(); removedPackages.clear()
        vm.resetPackages.clear()
        vm.resetPackages.addAll(preferences.getStringSet("reset:${sessionKey()}", null).orEmpty())
        val json = runCatching { JSONObject(preferences.getString("choices:${sessionKey()}", "{}") ?: "{}") }.getOrNull()
        json?.keys()?.forEach { pkg ->
            val choice = json.optJSONObject(pkg) ?: return@forEach
            val pack = choice.optString("pack"); val drawable = choice.optString("drawable")
            if (pack == SavedChoice.CUSTOM_IMAGE_PACK) {
                if (isPrivateName(drawable) && File(customIconsDir, drawable).isFile) {
                    choices[pkg] = MainViewModel.Choice.customImage(drawable)
                }
            } else if (packs.any { it.packageName == pack } && drawable.isNotBlank()) {
                choices[pkg] = MainViewModel.Choice(pack, drawable)
            }
        }
        val removed = runCatching { JSONArray(preferences.getString("removed:${sessionKey()}", "[]") ?: "[]") }.getOrNull()
        if (removed != null) for (i in 0 until removed.length()) removedPackages.add(removed.optString(i))
        loadChoicePacks()
    }

    /** Ensure icons chosen from other packs can be drawn, e.g. after a restart. */
    private fun loadChoicePacks() {
        val missing = choices.values.filterNot { it.isCustomImage }.map { it.pack }.distinct().filter { !loadedPacks.containsKey(it) }
        if (missing.isNotEmpty()) background {
            missing.forEach { pkg -> packs.firstOrNull { it.packageName == pkg }?.let { runCatching { repository.load(it) }.getOrNull()?.let(::cachePack) } }
            ui { thumbnails.clear(); ++revision; refreshUi(forceRebind = true) }
        }
    }

    private fun persist() {
        if (!ready || !initialized) return
        preferences.edit().putString("pack", packData?.pack?.packageName).putString("source", document?.sourceFile?.name)
            .putString("applied", appliedPack?.pack?.packageName).putString("title", titleInput.text.toString())
            .putString("designer", designerInput.text.toString()).putString("brief", briefInput.text.toString())
            .putBoolean("whole", wholePack.isChecked).putBoolean("replace", replaceIcons.isChecked)
            .putBoolean("styleUnmatched", styleUnmatched.isChecked).putBoolean("liveCalendar", liveCalendar.isChecked)
            .putBoolean("repair", repairCompatibility.isChecked).putBoolean("refreshPreview", refreshPreview.isChecked)
            .putString("iconShape", iconShape.serialize()).putString("systemIcons", systemIcons.name)
            .putString("extension", extension).putInt("tab", selectedTab).putInt("appFilter", appFilter)
            .putBoolean("originalIcons", originalIcons)
            .putString("pendingExport", pendingExport).putString("pendingReport", pendingReport)
            .putString("pendingPickerName", pendingPickerName)
            .putString("recipeId", vm.recipeId).putBoolean("copyOnly", vm.copyOnly)
            .putString("pendingReplacements", formatReplacements(vm.pendingReplacements)).putString("sourceUri", vm.sourceUri)
            .putString("wallpaperFile", wallpaperFile).putString("wallpaperLabel", wallpaperLabel)
            .putString("pendingCustomIconPackage", vm.pendingCustomIconPackage)
            .putString("lastAiTargetPackage", vm.lastAiTargetPackage)
            .putString("lastAiShareMode", vm.lastAiShareMode)
            .putString("lastAiBatch", formatAiBatch(vm.lastAiBatch)).apply()
    }

    private fun cachedImport(name: String?): File? = name?.takeIf(::isImportName)?.let { filename ->
        File(themeWorkDir, filename).takeIf(File::isFile)
            ?: File(cacheDir, filename).takeIf(File::isFile)?.let(::migrateWorkingFile)
    }

    private fun isImportName(name: String): Boolean = name.startsWith("imported-") && name.endsWith(".hnt") && '/' !in name && '\\' !in name
    private fun isExportName(name: String): Boolean = name.startsWith("export-") && (name.endsWith(".hnt") || name.endsWith(".hwt")) && '/' !in name && '\\' !in name
    private fun isWorkingExport(file: File): Boolean = isExportName(file.name) && file.absoluteFile.parentFile == themeWorkDir.absoluteFile

    /** Recover pre-0.3 working files only from this app's private cache. */
    private fun workingExport(path: String?): File? {
        val old = path?.let(::File) ?: return null
        if (!isExportName(old.name)) return null
        if (isWorkingExport(old)) return old.takeIf(File::isFile)
        if (old.absoluteFile.parentFile != cacheDir.absoluteFile) return null
        return File(themeWorkDir, old.name).takeIf(File::isFile)
            ?: old.takeIf(File::isFile)?.let(::migrateWorkingFile)
    }

    /** Rename is atomic on the app's volume; a bounded copy handles a fallback. */
    private fun migrateWorkingFile(source: File): File {
        require(source.absoluteFile.parentFile == cacheDir.absoluteFile && (isImportName(source.name) || isExportName(source.name))) { "Invalid legacy working file." }
        val destination = File(themeWorkDir, source.name)
        fun migratedByAnotherActivity(): Boolean = !source.isFile && destination.isFile && destination.length() in 1..ThemeEditor.MAX_ARCHIVE_BYTES
        if (migratedByAnotherActivity()) return destination
        require(source.length() in 1..ThemeEditor.MAX_ARCHIVE_BYTES) { "Legacy working file exceeds its supported size." }
        if (!destination.exists() && source.renameTo(destination)) return destination
        if (migratedByAnotherActivity()) return destination
        val prefix = if (isImportName(source.name)) "imported-" else "export-"
        val copy = File.createTempFile(prefix, ".${source.extension}", themeWorkDir)
        try {
            source.inputStream().use { input -> copy.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024); var total = 0L
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count = input.read(buffer); if (count < 0) break
                    total += count; require(total <= ThemeEditor.MAX_ARCHIVE_BYTES) { "Legacy working file exceeds its supported size." }
                    output.write(buffer, 0, count)
                }
                require(total > 0) { "Legacy working file is empty." }
            } }
            source.delete()
            return copy
        } catch (failure: Throwable) { copy.delete(); throw failure }
    }

    private fun migrateSession(oldName: String, newName: String) {
        preferences.edit().putString("choices:$newName", preferences.getString("choices:$oldName", "{}"))
            .putStringSet("reset:$newName", preferences.getStringSet("reset:$oldName", null))
            .putString("removed:$newName", preferences.getString("removed:$oldName", "[]")).apply()
    }

    /** Leave fresh files to workers from a rotating Activity; remove aged orphans. */
    private fun cleanupWorkingFiles(retained: Set<File>) {
        val keep = retained.mapTo(hashSetOf()) { it.absoluteFile }
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        themeWorkDir.listFiles()?.filter { file -> file.isFile && file.lastModified() in 1 until cutoff && file.absoluteFile !in keep && (
            isImportName(file.name) || isExportName(file.name) ||
                (file.name.endsWith(".zip") && listOf("theme-icons-", "theme-edited-", "theme-export-icons-", "theme-export-launcher-", "theme-edited-launcher-").any { prefix -> file.name.startsWith(prefix) }) ||
                (file.name.startsWith("theme-zip-payload-") && file.name.endsWith(".tmp")) || file.name.startsWith(SpooledIcons.FILE_PREFIX)
            ) }?.forEach { it.delete() }
    }

    private fun cachePack(data: PackData) = vm.cachePack(data)

    private fun failure(message: Int, vararg args: Any) = userFailure(this, message, *args)

    private fun ensure(condition: Boolean, message: Int, vararg args: Any) = checkCondition(this, condition, message, *args)

    private fun noticeText(notice: Notice): String {
        val a = notice.args
        return when (notice.kind) {
            Notice.Kind.PACK_CALENDAR_SNAPSHOT -> getString(R.string.notice_pack_calendar_snapshot, a[0])
            Notice.Kind.PACK_FALLBACK_STYLE -> getString(R.string.notice_pack_fallback_style)
            Notice.Kind.PACK_DYNAMIC_CLOCK -> getString(R.string.notice_pack_dynamic_clock)
            Notice.Kind.PACK_SKIPPED_MAPPINGS -> getString(R.string.notice_pack_skipped_mappings, a[0], a[1], a[2])
            Notice.Kind.PACK_SKIPPED_DRAWABLES -> getString(R.string.notice_pack_skipped_drawables, a[0])
            Notice.Kind.PACK_NO_APPFILTER -> getString(R.string.notice_pack_no_appfilter)
            Notice.Kind.PACK_MISSING_RESOURCES -> getString(R.string.notice_pack_missing_resources, a[0])
            Notice.Kind.PACK_XML_UNREADABLE -> getString(R.string.notice_pack_xml_unreadable, a[0], a[1], a[2])
            Notice.Kind.THEME_NO_STATIC_ICONS -> getString(R.string.notice_theme_no_static_icons)
            Notice.Kind.THEME_SEVERAL_ICON_PATHS -> getString(R.string.notice_theme_several_icon_paths)
            Notice.Kind.THEME_REPAIRABLE -> getString(R.string.notice_theme_repairable)
            Notice.Kind.PACK_NO_METADATA -> getString(R.string.notice_pack_no_metadata, a[0], a.getOrNull(1) ?: "").trim()
            Notice.Kind.THEME_NOT_A_THEME -> getString(R.string.notice_theme_not_a_theme)
            Notice.Kind.THEME_NO_ICONS_MODULE -> getString(R.string.notice_theme_no_icons_module)
            Notice.Kind.THEME_FILE_TOO_LARGE -> getString(R.string.notice_theme_file_too_large)
            Notice.Kind.THEME_CANNOT_OPEN -> getString(R.string.notice_theme_cannot_open, a[0])
            Notice.Kind.THEME_SOURCE_CHANGED -> getString(R.string.notice_theme_source_changed)
            Notice.Kind.THEME_EXPORT_TOO_LARGE -> getString(R.string.notice_theme_export_too_large)
            Notice.Kind.THEME_ICONS_TOO_LARGE -> getString(R.string.notice_theme_icons_too_large)
            Notice.Kind.THEME_ICON_LIMIT -> getString(R.string.notice_theme_icon_limit)
        }
    }

    /** Translated text for a failure; a system error keeps its detail after a translated summary. */
    private fun describe(failure: Throwable, context: Int = R.string.error_operation_failed): String = when (failure) {
        is UserFailure -> failure.message.orEmpty()
        is NoticeException -> noticeText(failure.notice)
        else -> getString(context, failure.message ?: failure.javaClass.simpleName)
    }

    internal fun finishBackgroundFailure(failure: Throwable, context: Int) {
        setBusy(false, describe(failure, context))
    }

    internal fun finishBackgroundOom() {
        setBusy(false, getString(R.string.status_out_of_memory))
    }

    private fun background(context: Int = R.string.error_operation_failed, block: () -> Unit) {
        vm.runBackground(context) { _, _ -> block() }
    }

    private fun ui(onDiscard: () -> Unit = {}, block: MainActivity.() -> Unit) {
        vm.dispatchUi(onClearedDiscard = onDiscard) { host -> host.block() }
    }

    /**
     * Marks an import, export or save until it reports back, so an activity
     * killed by process death while it ran can say it was interrupted.
     */
    private fun beginTask(kind: String, message: String) {
        taskMarked = true; preferences.edit().putString(RUNNING_TASK, kind).apply()
        setBusy(true, message)
    }

    private fun setBusy(value: Boolean, message: String) {
        if (!value && taskMarked) { taskMarked = false; preferences.edit().remove(RUNNING_TASK).apply() }
        vm.updateState { it.copy(busy = value, statusMessage = message) }
        if (::status.isInitialized) status.text = message
        if (::progress.isInitialized) progress.visibility = if (value) View.VISIBLE else View.GONE
        updateControls()
        if (!value && initialized && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            (vm.pendingSharedImageUri != null || vm.pendingSharedImageUris.isNotEmpty())
        ) {
            handler.post { if (!busy && !isDestroyed && !isFinishing) consumePendingSharedImageIfReady() }
        }
    }

    private fun updateControls() {
        if (!::saveButton.isInitialized) return
        val activePack = if (document == null) packData else appliedPack
        choosePackButton.isEnabled = !busy; importButton.isEnabled = !busy; changeSourceButton.isEnabled = !busy
        saveButton.isEnabled = !busy && (canStartSave(document != null, packData != null, choices.isNotEmpty(), vm.recipeId) ||
            (systemIcons != SystemIconStyle.PACK && apps.any { SystemIconStyle.covers(it.packageName, it.systemApp) }))
        applyPackButton.isEnabled = !busy && document != null && packData != null
        batchAiButton.isEnabled = !busy
        importImagesButton.isEnabled = !busy
        importAiGridButton.isEnabled = !busy
        shareRequestButton.isEnabled = !busy
        wallpaperChoose.isEnabled = !busy; wallpaperRemove.isEnabled = !busy
        titleInput.isEnabled = !busy; designerInput.isEnabled = !busy; briefInput.isEnabled = !busy
        wholePack.isEnabled = !busy; replaceIcons.isEnabled = !busy && appliedPack != null; formatInput.isEnabled = !busy
        listOf(shapeChips, systemIconsChips).forEach { group -> for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = !busy }
        roundnessSlider.isEnabled = !busy; honorSlider.isEnabled = !busy
        styleUnmatched.isEnabled = !busy && activePack?.fallbackStyle?.hasAssets == true
        liveCalendar.isEnabled = !busy && activePack?.calendarMappings?.isNotEmpty() == true
        repairCompatibility.isEnabled = !busy; refreshPreview.isEnabled = !busy
        appSearch.isEnabled = !busy; iconSearch.isEnabled = !busy
        toolbar.menu.findItem(MENU_NEW)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_REFRESH)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_OPEN)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_BATCH_AI)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_IMPORT_AI_GRID)?.apply {
            isVisible = vm.lastAiBatch != null
            isEnabled = !busy
        }
        toolbar.menu.findItem(MENU_IMPORT_IMAGES)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_SHARE_REQUEST)?.isEnabled = !busy
        toolbar.menu.findItem(MENU_REPORT)?.isEnabled = !busy
    }

    private fun showPage() { if (::pages.isInitialized) pages.forEachIndexed { index, view -> view.visibility = if (index == selectedTab) View.VISIBLE else View.GONE } }

    /** While the keyboard is open, the header and save bar give their height to search results. */
    private fun setTyping(value: Boolean) {
        if (typing == value || !::footer.isInitialized) return
        typing = value
        if (value) appBar.setExpanded(false, true)
        footer.visibility = if (value) View.GONE else View.VISIBLE
    }

    private fun hideKeyboard(view: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
        view.rootView.findFocus()?.takeIf { it is TextInputEditText }?.clearFocus()
    }

    /**
     * Columns follow the list's actual width, so an unfolded inner screen shows
     * more results than the cover screen and refits after folding or resizing.
     */
    private fun recycler(adapter: RecyclerView.Adapter<*>, grid: Boolean): RecyclerView = RecyclerView(this).apply {
        val columns = GridLayoutManager(this@MainActivity, 1)
        fun span(width: Int): Int = if (grid) (width / dp(104)).coerceIn(3, 10) else (width / dp(340)).coerceIn(1, 3)
        layoutManager = columns
        columns.spanCount = span(resources.displayMetrics.widthPixels)
        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val width = right - left
            if (width > 0 && width != oldRight - oldLeft && span(width) != columns.spanCount) post { columns.spanCount = span(width) }
        }
        // Dragging the results puts the keyboard away so every match is visible.
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING &&
                    ViewCompat.getRootWindowInsets(recyclerView)?.isVisible(WindowInsetsCompat.Type.ime()) == true) hideKeyboard(recyclerView)
            }
        })
        this.adapter = adapter; clipToPadding = false; setPadding(0, 0, 0, dp(8)); itemAnimator = null
    }

    private fun searchField(parent: LinearLayout, hint: String): TextInputEditText {
        val layout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply { this.hint = hint; endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT }
        val input = TextInputEditText(layout.context).apply {
            setSingleLine(); textSize = 15f; inputType = android.text.InputType.TYPE_CLASS_TEXT
            // No full-screen landscape editor: results must stay visible beside the keyboard.
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { view, action, _ -> (action == EditorInfo.IME_ACTION_SEARCH).also { if (it) hideKeyboard(view) } }
        }
        layout.addView(input); parent.addView(layout, LinearLayout.LayoutParams(-1, dp(60)))
        return input
    }

    private fun editorField(parent: LinearLayout, hint: String, limit: Int, multiline: Boolean): TextInputEditText {
        val layout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply { this.hint = hint }
        val input = TextInputEditText(layout.context).apply {
            filters = arrayOf(InputFilter.LengthFilter(limit)); textSize = 15f
            if (multiline) { minLines = 2; maxLines = 4; gravity = Gravity.TOP; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE }
            else setSingleLine()
        }
        layout.addView(input); parent.addView(layout, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return input
    }

    private fun scrollableDialogBody(panel: View, footer: View): View {
        val scroll = NestedScrollView(this).apply { addView(panel) }
        val divider = View(this).apply {
            setBackgroundColor(color(com.google.android.material.R.attr.colorOutlineVariant))
        }
        val dividerHeight = dp(1)
        return object : ViewGroup(this) {
            init {
                addView(scroll)
                addView(divider)
                addView(footer)
            }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val heightMode = MeasureSpec.getMode(heightMeasureSpec)
                val maxHeight = MeasureSpec.getSize(heightMeasureSpec)
                val childWidthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
                val unbounded = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                footer.measure(childWidthSpec, if (heightMode == MeasureSpec.UNSPECIFIED) unbounded else MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
                divider.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(dividerHeight, MeasureSpec.EXACTLY))
                val remaining = (maxHeight - footer.measuredHeight - dividerHeight).coerceAtLeast(0)
                val scrollHeightSpec = if (heightMode == MeasureSpec.UNSPECIFIED) unbounded else MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST)
                scroll.measure(childWidthSpec, scrollHeightSpec)
                val totalHeight = scroll.measuredHeight + dividerHeight + footer.measuredHeight
                setMeasuredDimension(width, if (heightMode == MeasureSpec.EXACTLY) maxHeight else totalHeight)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val width = r - l
                val scrollH = scroll.measuredHeight
                scroll.layout(0, 0, width, scrollH)
                divider.layout(0, scrollH, width, scrollH + dividerHeight)
                footer.layout(0, scrollH + dividerHeight, width, scrollH + dividerHeight + footer.measuredHeight)
            }
        }
    }

    private fun button(text: String, tonal: Boolean = false, outlined: Boolean = false, borderless: Boolean = false, allowWhileBusy: Boolean = false, action: () -> Unit): MaterialButton =
        MaterialButton(this, null, when {
            borderless -> androidx.appcompat.R.attr.borderlessButtonStyle
            outlined -> com.google.android.material.R.attr.materialButtonOutlinedStyle
            tonal -> com.google.android.material.R.attr.materialButtonTonalStyle
            else -> com.google.android.material.R.attr.materialButtonStyle
        }).apply {
            this.text = text; isAllCaps = false; textSize = 14f; minHeight = dp(48); setOnClickListener { if (allowWhileBusy || !busy) action() }
        }

    private fun label(value: String, size: Float, muted: Boolean = false, bold: Boolean = false): TextView = TextView(this).apply {
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        text = value; textSize = size
        setTextColor(color(if (muted) com.google.android.material.R.attr.colorOnSurfaceVariant else com.google.android.material.R.attr.colorOnSurface))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun watchText(input: TextInputEditText, changed: () -> Unit) { input.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = changed()
        override fun afterTextChanged(s: Editable?) = Unit
    }) }

    private fun watchSearch(input: TextInputEditText, changed: () -> Unit) {
        var callback: Runnable? = null
        watchText(input) {
            callback?.let(handler::removeCallbacks)
            callback = Runnable { if (!isDestroyed && !isFinishing) changed() }.also { handler.postDelayed(it, 180) }
        }
    }

    private fun friendlyName(value: String): String = value.trim('_').replace('_', ' ').replaceFirstChar { it.uppercase() }
    private fun color(attribute: Int): Int = MaterialColors.getColor(this, attribute, Color.GRAY)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        persist(); saveSession()
        outState.putString("source", document?.sourceFile?.name); outState.putString("pack", packData?.pack?.packageName)
        outState.putString("applied", appliedPack?.pack?.packageName); outState.putString("title", titleInput.text.toString())
        outState.putString("designer", designerInput.text.toString()); outState.putString("brief", briefInput.text.toString())
        outState.putBoolean("whole", wholePack.isChecked); outState.putBoolean("replace", replaceIcons.isChecked)
        outState.putBoolean("styleUnmatched", styleUnmatched.isChecked); outState.putBoolean("liveCalendar", liveCalendar.isChecked)
        outState.putBoolean("repair", repairCompatibility.isChecked); outState.putBoolean("refreshPreview", refreshPreview.isChecked)
        outState.putString("extension", extension); outState.putInt("tab", selectedTab); outState.putInt("appFilter", appFilter)
        outState.putBoolean("originalIcons", originalIcons)
        outState.putString("pendingExport", pendingExport); outState.putString("pendingReport", pendingReport)
        outState.putString("pendingPickerName", pendingPickerName)
        outState.putString("pendingCustomIconPackage", vm.pendingCustomIconPackage)
        outState.putString("pendingSharedImageUri", vm.pendingSharedImageUri)
        outState.putStringArrayList("pendingSharedImageUris", ArrayList(vm.pendingSharedImageUris))
        outState.putString("lastAiTargetPackage", vm.lastAiTargetPackage)
        outState.putString("lastAiShareMode", vm.lastAiShareMode)
        outState.putString("lastAiBatch", formatAiBatch(vm.lastAiBatch))
        deferredDocumentResult?.let { result ->
            outState.putInt("documentRequest", result.requestCode); outState.putInt("documentResult", result.resultCode)
            outState.putString("documentUri", result.uri)
            outState.putStringArrayList("documentUris", ArrayList(result.uris))
        }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() { if (ready) { persist(); saveSession() }; super.onPause() }

    override fun onDestroy() {
        ready = false
        activeCustomDialog?.dismiss()
        activeCustomDialog = null
        reviewDialog?.dismiss()
        vm.detach(this)
        thumbnails.close()
        super.onDestroy()
    }

    companion object {
        /** A failure whose message is already in the user's language. */
        private class UserFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

        private fun userFailure(context: android.content.Context, message: Int, vararg args: Any) =
            UserFailure(context.getString(message, *args))

        private fun checkCondition(context: android.content.Context, condition: Boolean, message: Int, vararg args: Any) {
            if (!condition) throw userFailure(context, message, *args)
        }

        private fun drawIcon(drawable: Drawable, size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            drawable.mutate().apply { setBounds(0, 0, size, size) }.draw(Canvas(bitmap))
        }

        /**
         * The launcher icon an app ships with. HONOR swaps in the applied theme's
         * icon while loading the registered icon drawable (HwResourcesImpl.loadDrawable),
         * so this reads the icon resource itself: raw PNG/WebP bytes, or the XML
         * whose layers are ordinary drawables. Null when the icon cannot be read this way.
         */
        private fun originalAppIcon(packageManager: PackageManager, packageName: String, size: Int): Bitmap? = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
            val activity = (if (Build.VERSION.SDK_INT >= 33) packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                else { @Suppress("DEPRECATION") packageManager.queryIntentActivities(intent, 0) }).firstOrNull()?.activityInfo
            val info = activity?.applicationInfo ?: packageManager.getApplicationInfo(packageName, 0)
            val id = activity?.iconResource?.takeIf { it != 0 } ?: info.icon
            if (id == 0) return@runCatching null
            val resources = packageManager.getResourcesForApplication(info)
            val value = TypedValue().also { resources.getValue(id, it, true) }
            if (value.string?.endsWith(".xml") == true) drawIcon(Drawable.createFromXml(resources, resources.getXml(id)), size)
            else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
                resources.openRawResource(id, value).use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                val largest = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (sample <= Int.MAX_VALUE / 2 && largest / (sample * 2) >= size) sample *= 2
                val options = BitmapFactory.Options().apply {
                    inScaled = false
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                resources.openRawResource(id, value).use { BitmapFactory.decodeStream(it, null, options) }?.let { decoded ->
                    if (decoded.width == size && decoded.height == size) decoded
                    else Bitmap.createScaledBitmap(decoded, size, size, true).also { decoded.recycle() }
                }
            }
        }.getOrNull()

        /** [packageName]'s own icon as a light or dark tile; null when it can't be read. */
        private fun renderSystemIcon(packageManager: PackageManager, packageName: String, style: SystemIconStyle, size: Int): Bitmap? =
            originalAppIcon(packageManager, packageName, size)?.let { original ->
                if (style == SystemIconStyle.PACK) original
                else editPixels(original) { pixels, side -> SystemIconRecolor.recolor(pixels, side, dark = style == SystemIconStyle.DARK) }
            }

        /** The mask at the first position of HONOR's rounding slider in an opened theme, or null without one. */
        private fun levelMask(source: ThemeDocument, size: Int): IntArray? =
            ThemeEditor.readInnerEntry(source, "${ThemeFallbackStyle.LEVEL_FOLDER}default.png")?.let { decodeThemePngBytes(it, size) }?.let { mask ->
                IntArray(size * size).also { mask.getPixels(it, 0, size, 0, 0, size, size); mask.recycle() }
            }

        /** A new bitmap with [square]'s pixels changed by [edit]; [square] is recycled. */
        private fun editPixels(square: Bitmap, edit: (IntArray, Int) -> IntArray): Bitmap {
            val size = square.width
            val pixels = IntArray(size * size)
            square.getPixels(pixels, 0, size, 0, 0, size, size)
            square.recycle()
            return Bitmap.createBitmap(edit(pixels, size), size, size, Bitmap.Config.ARGB_8888)
        }

        /** HONOR's slider clips the icons itself, so then they stay square rather than being cut twice. */
        private fun shapeForExport(pixels: IntArray, size: Int, shape: IconShapeStyle): IntArray =
            if (shape.usesHonorSlider) IconShaper.fill(pixels, size, shape.shape) else IconShaper.shape(pixels, size, shape)

        private fun pngOf(appCtx: android.content.Context, pixels: IntArray): ByteArray {
            val bitmap = Bitmap.createBitmap(pixels, ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
            return try { encodePngBitmap(appCtx, bitmap) } finally { bitmap.recycle() }
        }

        private fun reshapePng(appCtx: android.content.Context, png: ByteArray, shape: IconShapeStyle): ByteArray? =
            decodeThemePngBytes(png, ICON_SIZE)?.let { bitmap ->
                val shaped = editPixels(bitmap) { pixels, size -> IconShaper.shape(pixels, size, shape) }
                try { encodePngBitmap(appCtx, shaped) } finally { shaped.recycle() }
            }?.takeIf { it.size <= ThemeArchive.MAX_ICON_BYTES }

        /** The theme's shape for apps without an icon in it, over the pack's own tiles when [packStyle] has them. */
        private fun buildShapedFallback(appCtx: android.content.Context, shape: IconShapeStyle, packStyle: ThemeFallbackStyle?, packScale: Float): ThemeFallbackStyle {
            // The slider's masks clip whole icons, so a tile behind a smaller icon would not follow it.
            val backgrounds = if (shape.usesHonorSlider) emptyList() else packStyle?.backgroundPngs.orEmpty().mapNotNull { reshapePng(appCtx, it, shape) }
            return ThemeFallbackStyle(
                maskPng = pngOf(appCtx, IconShaper.mask(ICON_SIZE, shape, if (backgrounds.isEmpty()) 1f else packScale)),
                borderPng = pngOf(appCtx, ThemeDynamicAssets.minimalInvisibleBorderPixels(ICON_SIZE)),
                backgroundPngs = backgrounds,
                levelMasks = if (!shape.usesHonorSlider) emptyMap() else IconShaper.honorLevels(shape.roundness).associate { (level, roundness) ->
                    level to pngOf(appCtx, IconShaper.mask(ICON_SIZE, shape.copy(roundness = roundness)))
                },
                replacesLevelMasks = true,
            )
        }

        /**
         * The opened theme's live calendar tiles in the new shape, by entry name. Its weekday labels stay as they are.
         * Always cut, even for HONOR's slider: whether the slider clips the live calendar is unknown, and square days would stand out.
         */
        private fun reshapedCalendar(appCtx: android.content.Context, source: ThemeDocument, shape: IconShapeStyle): Map<String, ByteArray> {
            val folder = "dynamic_icons/com.android.calendar/"
            return ((1..31).map { "${folder}calendar$it.png" } + "${folder}ic_calendar_background.png" + "${folder}calendar_background.png").mapNotNull { name ->
                ThemeEditor.readInnerEntry(source, name)?.let { reshapePng(appCtx, it, shape) }?.let { name to it }
            }.toMap()
        }

        private fun MainViewModel.runExport(
            request: ReviewRequest?, opened: ThemeDocument?,
            build: (MainViewModel, android.app.Application, ThemeDocument?) -> Unit,
        ) = runBackground(R.string.error_build_failed) { model, app ->
            val file = request?.source?.file
            val before = when {
                request == null -> null
                file == null -> checkNotNull(opened)
                else -> try {
                    PackUpdate.openVerified(model.themeWorkDir, file.sha256) { app.contentResolver.openInputStream(file.uri.toUri()) }
                } catch (failure: Exception) {
                    if (failure is InterruptedException) throw failure
                    model.dispatchUi { host ->
                        host.setBusy(false, host.getString(R.string.review_unavailable))
                        host.askForCopy(request.prompt, request.source, request.keepPicks, unavailable = true)
                    }
                    return@runBackground
                }
            }
            try {
                build(model, app, before)
            } catch (failure: Throwable) {
                if (file != null && before != null) {
                    ThemeEditor.close(before)
                    before.sourceFile.delete()
                }
                throw failure
            }
        }

        private fun isPrivateName(name: String): Boolean = name.isNotEmpty() && name.length <= 64 && name.all { it.isLetterOrDigit() || it == '-' || it == '.' } && ".." !in name

        private fun readCustomPng(vm: MainViewModel, name: String): ByteArray? {
            if (!isPrivateName(name)) return null
            return PackUpdate.readPrivatePng(File(vm.customIconsDir, name)) { png ->
                decodeThemePngBytes(png, ICON_SIZE)?.also { it.recycle() } != null
            }
        }

        private fun buildExportCandidates(
            vm: MainViewModel,
            appCtx: android.content.Context,
            data: PackData?,
            assignments: Map<String, MainViewModel.Choice>,
            exportApps: List<ApplicationTarget>,
            exportPacks: List<IconPack>,
            includeAll: Boolean,
            imported: Boolean,
            removed: Set<String>,
            systemStyle: SystemIconStyle,
            keptCustomIcons: Set<String>,
            picks: PackUpdate.Picks?,
        ): List<RenderCandidate> {
            val selected = linkedMapOf<String, RenderCandidate>()
            data?.let { source ->
                ThemeMappingSelector.select(source.mappings, exportApps, includeAll).forEach { selected[it.packageName] = RenderCandidate.PackIcon(source, it) }
            }
            val installed = exportApps.mapTo(hashSetOf()) { it.packageName }
            // An icon the user chose in an earlier edit stays, unless the applied pack replaces it anyway.
            if (systemStyle != SystemIconStyle.PACK) exportApps.filter {
                SystemIconStyle.covers(it.packageName, it.systemApp) && (it.packageName !in keptCustomIcons || it.packageName in selected)
            }.forEach { app ->
                selected[app.packageName] = RenderCandidate.SystemIcon(app.packageName, systemStyle, selected[app.packageName] as? RenderCandidate.PackIcon)
            }
            val refreshed = mutableMapOf<String, PackData?>()
            data?.let { refreshed[it.pack.packageName] = it }
            fun resolveChoice(pkg: String, pack: String, drawable: String): RenderCandidate? {
                if (pack == SavedChoice.CUSTOM_IMAGE_PACK) {
                    if (picks != null && readCustomPng(vm, drawable) == null) return null
                    return RenderCandidate.CustomImage(pkg, drawable)
                }
                val source = if (picks == null) vm.loadedPacks[pack]
                    ?: exportPacks.firstOrNull { it.packageName == pack }?.let { vm.repository.load(it).also(vm::cachePack) }
                    ?: throw userFailure(appCtx, R.string.error_pack_uninstalled, pkg)
                else {
                    if (pack !in refreshed) refreshed[pack] = exportPacks.firstOrNull { it.packageName == pack }
                        ?.let { runCatching { vm.repository.load(it) }.getOrNull() }
                    refreshed[pack] ?: return null
                }
                val activity = exportApps.firstOrNull { it.packageName == pkg }?.activities?.firstOrNull().orEmpty()
                val mapping = IconMapping("ComponentInfo{$pkg/$activity}", pkg, activity, drawable)
                if (picks != null) {
                    val bitmap = vm.repository.render(source, mapping, ICON_SIZE) ?: return null
                    bitmap.recycle()
                }
                return RenderCandidate.PackIcon(source, mapping)
            }
            // Edit again can omit vanished sources. A reset or a new pack alone doesn't mean a source vanished.
            picks?.previousOnly?.forEach { old ->
                if (resolveChoice(old.packageName, old.pack, old.drawable) == null) picks.missing += old.packageName
            }
            assignments.forEach { (pkg, choice) ->
                if (imported || includeAll || pkg in installed || choice.isCustomImage) {
                    val candidate = resolveChoice(pkg, choice.pack, choice.drawable)
                    if (candidate == null) picks?.missing?.add(pkg) else selected[pkg] = candidate
                }
            }
            removed.forEach(selected::remove)
            // Prioritize installed apps and explicit user assignments ahead of uninstalled catalog extras.
            return selected.values.sortedWith(
                compareByDescending<RenderCandidate> { it.packageName in installed || it.packageName in assignments }
                    .thenBy { it.packageName },
            )
        }

        private fun encodePngBitmap(appCtx: android.content.Context, bitmap: Bitmap, buffer: ByteArrayOutputStream = ByteArrayOutputStream(16 * 1024)): ByteArray {
            buffer.reset()
            checkCondition(appCtx, bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer), R.string.error_icon_encode)
            return buffer.toByteArray()
        }

        private fun buildFallbackStyleAsset(
            repository: IconPackRepository,
            appCtx: android.content.Context,
            data: PackData?,
        ): ThemeFallbackStyle? {
            val style = data?.fallbackStyle?.takeIf { it.hasAssets } ?: return null
            val packPkg = data.pack.packageName
            val backgroundPngs = ArrayList<ByteArray>()
            var firstBackgroundPixels: IntArray? = null
            for (name in style.backgrounds.take(ThemeDynamicAssets.MAX_BACKGROUNDS)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bmp = repository.renderPackResource(packPkg, name, ICON_SIZE) ?: continue
                try {
                    val pixels = IntArray(ICON_SIZE * ICON_SIZE).also { bmp.getPixels(it, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE) }
                    if (ThemeDynamicAssets.isBlank(pixels)) continue
                    val png = encodePngBitmap(appCtx, bmp)
                    if (png.size <= ThemeArchive.MAX_ICON_BYTES) {
                        if (firstBackgroundPixels == null) firstBackgroundPixels = pixels
                        backgroundPngs += png
                    }
                } finally { bmp.recycle() }
            }
            val maskScale = if (backgroundPngs.isNotEmpty()) style.scale else 1f
            var maskPng: ByteArray? = null
            for (name in style.masks) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bmp = repository.renderPackResource(packPkg, name, ICON_SIZE) ?: continue
                val src = IntArray(ICON_SIZE * ICON_SIZE).also {
                    try { bmp.getPixels(it, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE) } finally { bmp.recycle() }
                }
                val honorPixels = ThemeDynamicAssets.invertAlphaToBlackMask(src, ICON_SIZE, ICON_SIZE, maskScale)
                if (ThemeDynamicAssets.isBlank(honorPixels)) continue
                val out = Bitmap.createBitmap(honorPixels, ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                try {
                    val png = encodePngBitmap(appCtx, out)
                    if (png.size <= ThemeArchive.MAX_ICON_BYTES) { maskPng = png; break }
                } finally { out.recycle() }
            }
            if (maskPng == null && firstBackgroundPixels != null) {
                val silhouette = ThemeDynamicAssets.alphaSilhouetteToBlackMask(firstBackgroundPixels, ICON_SIZE, ICON_SIZE, style.scale)
                if (!ThemeDynamicAssets.isBlank(silhouette)) {
                    val out = Bitmap.createBitmap(silhouette, ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                    try {
                        val png = encodePngBitmap(appCtx, out)
                        if (png.size <= ThemeArchive.MAX_ICON_BYTES) maskPng = png
                    } finally { out.recycle() }
                }
            }
            var borderPng: ByteArray? = null
            for (name in style.upons) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bmp = repository.renderPackResource(packPkg, name, ICON_SIZE) ?: continue
                try {
                    val pixels = IntArray(ICON_SIZE * ICON_SIZE).also { bmp.getPixels(it, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE) }
                    if (ThemeDynamicAssets.isBlank(pixels)) continue
                    val png = encodePngBitmap(appCtx, bmp)
                    if (png.size <= ThemeArchive.MAX_ICON_BYTES) { borderPng = png; break }
                } finally { bmp.recycle() }
            }
            // EMUI/HONOR HwResourcesImpl.getAllBgImage() only loads icon_background*.png
            // when icon_border.png is present, so supply a visually invisible non-blank border if needed.
            if (borderPng == null && backgroundPngs.isNotEmpty()) {
                val borderPixels = ThemeDynamicAssets.minimalInvisibleBorderPixels(ICON_SIZE)
                val invisible = Bitmap.createBitmap(borderPixels, ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                try { borderPng = encodePngBitmap(appCtx, invisible) } finally { invisible.recycle() }
            }
            return ThemeFallbackStyle(maskPng, borderPng, backgroundPngs).takeUnless { it.isEmpty }
        }

        private fun buildDynamicCalendarAsset(
            repository: IconPackRepository,
            appCtx: android.content.Context,
            data: PackData?,
            installedPackages: Set<String>,
            removed: Set<String>,
            assignments: Map<String, MainViewModel.Choice>,
            shape: IconShapeStyle,
        ): ThemeDynamicCalendar? {
            if (data == null || data.calendarMappings.isEmpty()) return null
            val calendarPkgs = setOf("com.hihonor.calendar", "com.android.calendar", "com.huawei.calendar")
            if (calendarPkgs.any { it in removed || it in assignments }) return null
            val chosen = ThemeDynamicAssets.selectCalendarMapping(data.calendarMappings, installedPackages) ?: return null
            val packPkg = data.pack.packageName
            // Render all 31 day-of-month icons directly from the icon pack so HONOR's
            // CalenderDynamicUpdater / DynamicIconDrawer displays the pack's exact artwork
            // for each day of the month (1..31) without synthetic font overlays.
            val dayPngs = linkedMapOf<Int, ByteArray>()
            val fallbackSamples = ArrayList<IntArray>()
            for (day in 1..31) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bmp = repository.renderPackResource(packPkg, chosen.prefix + day, ICON_SIZE) ?: continue
                val pixels = IntArray(ICON_SIZE * ICON_SIZE)
                val png = try {
                    bmp.getPixels(pixels, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE)
                    if (ThemeDynamicAssets.isBlank(pixels)) null
                    else if (shape.isActive) pngOf(appCtx, IconShaper.shape(pixels, ICON_SIZE, shape))
                    else encodePngBitmap(appCtx, bmp)
                } finally { bmp.recycle() }
                if (png != null && png.size <= ThemeArchive.MAX_ICON_BYTES) {
                    dayPngs[day] = png
                    if (day in ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS || fallbackSamples.size < ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS.size) {
                        fallbackSamples += pixels
                    }
                }
            }
            if (dayPngs.size == 31) return ThemeDynamicCalendar(dayPngs = dayPngs)
            if (fallbackSamples.size < 4) return null
            val (bgPixels, dateColorHex) = ThemeDynamicAssets.extractBackgroundAndDateColor(
                fallbackSamples.take(ThemeDynamicAssets.CALENDAR_SAMPLE_DAYS.size), ICON_SIZE, ICON_SIZE,
            )
            // Frameless digit-only calendars reconstruct an all-transparent background; skip them
            // intentionally so the theme never emits a blank PNG and keeps the pack's static icon.
            if (ThemeDynamicAssets.isBlank(bgPixels)) return null
            val out = Bitmap.createBitmap(IconShaper.shape(bgPixels, ICON_SIZE, shape), ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
            return try {
                val png = encodePngBitmap(appCtx, out)
                if (png.size <= ThemeArchive.MAX_ICON_BYTES) ThemeDynamicCalendar(backgroundPng = png, dateColorHex = dateColorHex) else null
            } finally { out.recycle() }
        }

        private fun isBlankPngBytes(png: ByteArray): Boolean {
            val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return false
            return try {
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                ThemeDynamicAssets.isBlank(pixels)
            } finally { bmp.recycle() }
        }

        private fun decodeThemePngBytes(bytes: ByteArray, size: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            return if (decoded.width == size && decoded.height == size) decoded else {
                Bitmap.createScaledBitmap(decoded, size, size, true).also { decoded.recycle() }
            }
        }

        /** A 360 × 640 copy of a theme preview for the Saved themes list. */
        private fun encodeSavedThumbnail(preview: ByteArray): ByteArray? {
            val decoded = BitmapFactory.decodeByteArray(preview, 0, preview.size, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return null
            return try {
                ByteArrayOutputStream().use { out -> if (decoded.compress(Bitmap.CompressFormat.JPEG, 80, out)) out.toByteArray() else null }
            } finally { decoded.recycle() }
        }

        private const val HONOR_THEMES_PACKAGE = "com.hihonor.android.thememanager"
        private val THEME_PACKAGES = listOf(HONOR_THEMES_PACKAGE, "com.huawei.android.thememanager")
        private const val ICON_SIZE = 192
        private const val SHAPE_PREVIEW_ICONS = 5
        private const val EXPORT_PNG_CACHE_MAX_BYTES = 4L * 1024 * 1024
        private const val RUNNING_TASK = "runningTask"
        private const val PENDING_FINGERPRINT = "pendingFingerprint"
        private const val SAVED_FINGERPRINT = "savedFingerprint"
        private const val PENDING_SAVED = "pendingSaved"
        private const val PENDING_PREVIEW = "pending.jpg"
        /** The " (1)" a file picker adds to a name that is taken. */
        private val COPY_NUMBER = Regex("""\s*\(\d+\)$""")
        private const val RECOVERY_SELECTION = "recoverySelection"
        private const val MAX_WALLPAPER_PACKS = 24
        private const val PICK_WALLPAPER = 102
        private const val CHOOSE_FOLDER = 103
        private const val PICK_CUSTOM_ICON = 104
        private const val PICK_MULTIPLE_CUSTOM_ICONS = 105
        private const val PICK_AI_GRID = 106
        private const val RECOVER_DOCUMENT = 107
        const val ACTION_IMPORT_SHARED_ICON = "dev.magicthemer.action.IMPORT_SHARED_ICON"
        const val ACTION_IMPORT_SHARED_ICONS = "dev.magicthemer.action.IMPORT_SHARED_ICONS"
        private const val AI_SHARE_MODE_SINGLE = "single"
        private const val AI_SHARE_MODE_BATCH = AiShareChooserReceiver.AI_SHARE_MODE_BATCH
        private const val AI_BATCH_SHARE_CHOSEN_REQUEST = 2901
        private const val AI_SHARE_RETENTION_MS = 10L * 60 * 1000
        private const val LAST_CONSUMED_SHARED_KEY = "lastConsumedSharedUri"
        private const val MENU_SAVED = 209
        private const val MENU_BATCH_AI = 211
        private const val MENU_IMPORT_IMAGES = 212
        private const val MENU_IMPORT_AI_GRID = 213
        private const val TASK_OPEN = "open"
        private const val TASK_EXPORT = "export"
        private const val TASK_SAVE = "save"
        private const val DEFAULT_TITLE = "My Magic Icons"
        private const val DEFAULT_IMPORTED_TITLE = "My Magic Theme"
        /** Designer credit before 0.7; still replaced by the phone's name on new themes. */
        private const val LEGACY_DESIGNER = "Magic Themer"
        private const val OPEN_THEME = 101
        private const val SAVE_THEME = 100
        private const val MENU_NEW = 201
        private const val MENU_REFRESH = 202
        private const val MENU_DETAILS = 203
        private const val MENU_THEMES = 204
        private const val MENU_HELP = 205
        private const val MENU_OPEN = 206
        private const val MENU_SETTINGS = 207
        private const val MENU_SHARE_REQUEST = 208
        private const val MENU_REPORT = 210
        private const val SOURCE_URL = "https://github.com/tzii/magic-themer"
        private const val FILTER_ALL = 0
        private const val FILTER_MISSING = 1
        private const val FILTER_CUSTOMIZED = 2
        private const val FILTER_UNTHEMEABLE = 3
        private const val MAX_SEARCH_TEXTS = 200_000
    }
}
