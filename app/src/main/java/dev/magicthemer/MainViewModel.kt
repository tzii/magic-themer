package dev.magicthemer

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import dev.magicthemer.icons.AiIconPromptFormatter
import dev.magicthemer.icons.IconPack
import dev.magicthemer.icons.IconPackRepository
import dev.magicthemer.icons.IconSuggestions
import dev.magicthemer.icons.PackData
import dev.magicthemer.theme.IconImageProcessor
import dev.magicthemer.theme.IconShapeStyle
import dev.magicthemer.theme.SavedChoice
import dev.magicthemer.theme.SavedThemeLibrary
import dev.magicthemer.theme.SystemIconStyle
import dev.magicthemer.theme.ThemeDocument
import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportHistory
import dev.magicthemer.ui.CustomIconImage
import dev.magicthemer.ui.SearchText
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Immutable snapshot of top-level screen state retained across configuration changes. */
internal data class MainScreenState(
    val initialized: Boolean = false,
    val busy: Boolean = false,
    val statusMessage: String = "",
    val taskMarked: Boolean = false,
    val revision: Long = 0L,
)

/**
 * Retained screen-state holder and single background worker for [MainActivity].
 *
 * Owns loaded icon packs, imported theme document, user icon assignments, application-scoped
 * storage helpers, and active background jobs (pack loading, theme import, icon export,
 * verified save) so folding, unfolding, rotation, dark-mode switches, font-scale changes,
 * or locale changes keep active exports running uninterrupted. Long export, pack-load, and
 * folder-check jobs run via [runBackground] without capturing a [MainActivity] instance.
 */
internal class MainViewModel(application: Application) : AndroidViewModel(application) {
    data class Choice(val pack: String, val drawable: String) {
        val isCustomImage: Boolean get() = pack == SavedChoice.CUSTOM_IMAGE_PACK

        companion object {
            fun customImage(fileName: String) = Choice(SavedChoice.CUSTOM_IMAGE_PACK, fileName)
        }
    }
    data class DocumentResult(
        val requestCode: Int,
        val resultCode: Int,
        val uri: String?,
        val uris: List<String> = listOfNotNull(uri),
    )
    data class PendingAiBatch(val packages: List<String>, val cols: Int, val rows: Int)
    data class BatchQueueState(
        val displayName: String,
        val source: CustomIconImage.PreparedSource,
        var targetPackage: String?,
    )
    sealed interface PendingCustomDialog {
        data class SingleEditor(
            val targetPackage: String,
            val prepared: CustomIconImage.PreparedSource,
            var options: IconImageProcessor.Options,
            val allowChangeTarget: Boolean,
            val packStyle: AiIconPromptFormatter.PackStyleProfile,
        ) : PendingCustomDialog

        data class BatchGrid(
            val gridPrepared: CustomIconImage.PreparedSource,
            val packages: MutableList<String?>,
            val cols: Int,
            val rows: Int,
            var autoAlignCells: Boolean,
            val checked: BooleanArray,
            var options: IconImageProcessor.Options,
            val packStyle: AiIconPromptFormatter.PackStyleProfile,
        ) : PendingCustomDialog

        data class BatchQueue(
            val items: List<BatchQueueState>,
            var options: IconImageProcessor.Options,
            val packStyle: AiIconPromptFormatter.PackStyleProfile,
        ) : PendingCustomDialog
    }
    data class ReplacePrompt(val treeUri: String, val name: String, val existingUri: String, val folderName: String, val sha256: String)
    /** Asks what to do about [found]; [renaming] is this app's just-saved file that takes the new [title] with it. */
    data class NamePrompt(val title: String, val found: ThemeCopies.Found, val renaming: ThemeCopies.Copy?)
    private data class PendingUiAction(val onDiscard: () -> Unit, val block: (MainActivity) -> Unit)

    val worker: ExecutorService = Executors.newSingleThreadExecutor()
    val mainHandler = Handler(Looper.getMainLooper())
    val repository = IconPackRepository(application)
    val preferences = application.getSharedPreferences("builder", Context.MODE_PRIVATE)
    val exportHistory = ThemeExportHistory(File(application.filesDir, "export-history.tsv"))
    internal val recovery = OverwriteRecovery(File(application.noBackupFilesDir, "overwrite-recovery"))
    val savedThemes = SavedThemeLibrary(File(application.filesDir, "saved-themes.tsv"))
    val saveFolder = SaveFolder(application, preferences)
    val themeCopies = ThemeCopies(application, savedThemes, exportHistory, saveFolder)

    val themeWorkDir: File
        get() = File(getApplication<Application>().filesDir, "theme-work").apply {
            if (!isDirectory && !mkdirs()) throw IllegalStateException(getApplication<Application>().getString(R.string.error_storage_unavailable))
        }
    val wallpaperDir: File
        get() = File(getApplication<Application>().filesDir, "wallpapers").apply {
            if (!isDirectory && !mkdirs()) throw IllegalStateException(getApplication<Application>().getString(R.string.error_storage_unavailable))
        }
    val savedPreviewDir: File
        get() = File(getApplication<Application>().filesDir, "saved-previews").apply {
            if (!isDirectory && !mkdirs()) throw IllegalStateException(getApplication<Application>().getString(R.string.error_storage_unavailable))
        }
    val customIconsDir: File
        get() = File(getApplication<Application>().filesDir, "custom-icons").apply {
            if (!isDirectory && !mkdirs()) throw IllegalStateException(getApplication<Application>().getString(R.string.error_storage_unavailable))
        }

    val loadedPacks = ConcurrentHashMap<String, PackData>()
    val suggestionIndexes = ConcurrentHashMap<String, IconSuggestions>()
    val iconSearchIndexes = ConcurrentHashMap<String, Map<String, List<SearchText>>>()
    val packStyleCache = ConcurrentHashMap<String, AiIconPromptFormatter.PackStyleProfile>()
    val failedIcons: MutableSet<String> = ConcurrentHashMap.newKeySet()

    var packs: List<IconPack> = emptyList()
    var apps: List<ApplicationTarget> = emptyList()
    var installedPackages: Set<String> = emptySet()
    var selectedPackPackages: Set<String> = emptySet()

    @Volatile var document: ThemeDocument? = null
    @Volatile var packData: PackData? = null
    var appliedPack: PackData? = null

    val choices: LinkedHashMap<String, Choice> = linkedMapOf()
    val removedPackages: LinkedHashSet<String> = linkedSetOf()
    val resetPackages = mutableSetOf<String>()
    val importedCustomizations: LinkedHashSet<String> = linkedSetOf()
    var importedHistoryMatched: Boolean = false

    var extension: String = "hnt"
    var pendingExport: String? = null
    var pendingReport: String = ""
    var pendingPickerName: String? = null
    var pendingReplacePrompt: ReplacePrompt? = null
    var pendingNamePrompt: NamePrompt? = null
    var pendingReview: PackReview? = null
    var recipeId: String? = null
    var copyOnly = false
    /** Files the working export replaces once it is saved and verified, as the user agreed. */
    var pendingReplacements: List<ThemeCopies.Copy> = emptyList()
    /** Earlier saves of the working export's theme this app can no longer reach, mentioned after saving. */
    var unreachableCopies: List<String> = emptyList()
    /** Where the theme being edited was opened from; its grant lasts only as long as the app's task. */
    var sourceUri: String? = null
    /** The silhouette every exported icon gets, or the pack's own shapes. */
    var iconShape: IconShapeStyle = IconShapeStyle()
    /** Whether the phone's own system apps use the pack's icons or a matching light or dark set. */
    var systemIcons: SystemIconStyle = SystemIconStyle.PACK
    var wallpaperFile: String? = null
    var wallpaperLabel: String = ""
    var selectedTab: Int = 0
    var appFilter: Int = 0
    var originalIcons: Boolean = false
    var deferredDocumentResult: DocumentResult? = null
    var pendingCustomIconPackage: String? = null
    var pendingSharedImageUri: String? = null
    var pendingSharedImageUris: List<String> = emptyList()
    var lastAiTargetPackage: String? = null
    var lastAiBatch: PendingAiBatch? = null
    var lastAiShareMode: String = ""
    var pendingCustomDialog: PendingCustomDialog? = null
    var lastExportedIconCount: Int = 0
    var lastExportedPackLabel: String = ""

    var state: MainScreenState = MainScreenState()
        private set

    private var host: MainActivity? = null
    private val pendingUiActions = ArrayDeque<PendingUiAction>()
    private var cleared = false

    fun updateState(transform: (MainScreenState) -> MainScreenState) {
        state = transform(state)
    }

    /** Pack reads and index construction stay on the shared background worker. */
    fun cachePack(data: PackData) {
        if (loadedPacks[data.pack.packageName] !== data || !suggestionIndexes.containsKey(data.pack.packageName)) {
            suggestionIndexes[data.pack.packageName] = IconSuggestions(data)
            iconSearchIndexes[data.pack.packageName] = iconSearchIndex(data)
        }
        loadedPacks[data.pack.packageName] = data
    }

    /** Each artwork name plus the packages the pack maps to it, normalized once per pack. */
    private fun iconSearchIndex(data: PackData): Map<String, List<SearchText>> {
        val mapped = HashMap<String, MutableSet<String>>()
        data.mappings.forEach { mapping ->
            val packages = mapped.getOrPut(mapping.drawableName) { linkedSetOf() }
            if (packages.size < 8) packages += mapping.packageName
        }
        return data.drawables.associateWith { name ->
            val packages = mapped[name]
            if (packages == null) listOf(SearchText.of(name)) else listOf(SearchText.of(name), SearchText.of(packages.joinToString(" ")))
        }
    }

    fun packVersion(packageName: String): Long? =
        runCatching { PackageInfoCompat.getLongVersionCode(getApplication<Application>().packageManager.getPackageInfo(packageName, 0)) }.getOrNull()

    /** Attach a newly created or recreated [MainActivity] and flush any queued completions. */
    fun attach(activity: MainActivity) {
        host = activity
        while (pendingUiActions.isNotEmpty()) {
            if (activity.isDestroyed || activity.isFinishing) break
            val action = pendingUiActions.removeFirst()
            action.block(activity)
        }
    }

    /** Detach a [MainActivity] undergoing destruction; background work continues uninterrupted. */
    fun detach(activity: MainActivity) {
        if (host === activity) host = null
    }

    /**
     * Executes [block] on the retained single-thread worker without referencing a [MainActivity]
     * instance. Callers should pass only value snapshots and [MainViewModel]/[Application] refs.
     */
    fun runBackground(contextRes: Int = R.string.error_operation_failed, block: (MainViewModel, Application) -> Unit) {
        if (worker.isShutdown) return
        val app = getApplication<Application>()
        worker.execute {
            try {
                block(this, app)
            } catch (failure: Exception) {
                if (failure !is InterruptedException) {
                    dispatchUi { activity -> activity.finishBackgroundFailure(failure, contextRes) }
                }
            } catch (_: OutOfMemoryError) {
                dispatchUi { activity -> activity.finishBackgroundOom() }
            }
        }
    }

    /**
     * Runs [block] on the main thread against the currently attached [MainActivity].
     * If the activity is mid-recreation (e.g., folding/unfolding or dark-mode switch),
     * queues [block] so it executes as soon as the recreated activity attaches.
     * [onClearedDiscard] runs whenever the ViewModel is cleared before [block] executes.
     */
    fun dispatchUi(onClearedDiscard: () -> Unit = {}, block: (MainActivity) -> Unit) {
        mainHandler.post {
            if (cleared) {
                onClearedDiscard()
                return@post
            }
            val current = host
            if (current != null && !current.isDestroyed && !current.isFinishing) {
                block(current)
            } else {
                // Progress ticks go through postStatus(); queued actions are completions/cleanups
                // and must never be silently dropped without invoking onClearedDiscard.
                pendingUiActions.addLast(PendingUiAction(onClearedDiscard, block))
            }
        }
    }

    /**
     * Updates busy/status progress in retained [state] immediately on the main thread
     * without queueing redundant progress ticks while the activity is detached.
     */
    fun postStatus(message: String) {
        mainHandler.post {
            if (cleared) return@post
            state = state.copy(statusMessage = message)
            host?.takeIf { !it.isDestroyed && !it.isFinishing }?.applyRetainedStatus(message)
        }
    }

    override fun onCleared() {
        cleared = true
        host = null
        while (pendingUiActions.isNotEmpty()) {
            runCatching { pendingUiActions.removeFirst().onDiscard() }
        }
        // An action can dismiss the review immediately before the Activity finishes.
        // Drain only cleanup jobs that never started, not the cancelled exports.
        worker.shutdownNow().filterIsInstance<ReviewCleanup>().forEach { it.run() }
        pendingReview?.close()
        pendingReview = null
        document?.let(ThemeEditor::close)
        document = null
        super.onCleared()
    }
}
