package com.minosuko.kitsunebox

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.minosuko.kitsunebox.core.BackupEntry
import com.minosuko.kitsunebox.core.BackupScan
import com.minosuko.kitsunebox.core.BackupStore
import com.minosuko.kitsunebox.core.DexoptApp
import com.minosuko.kitsunebox.core.DexoptJob
import com.minosuko.kitsunebox.core.DexoptMode
import com.minosuko.kitsunebox.core.DexoptPrefs
import com.minosuko.kitsunebox.core.DexoptReport
import com.minosuko.kitsunebox.core.DexoptReportStore
import com.minosuko.kitsunebox.core.DexoptRunner
import com.minosuko.kitsunebox.core.DexoptRuntime
import com.minosuko.kitsunebox.core.DexoptScope
import com.minosuko.kitsunebox.core.DexoptService
import com.minosuko.kitsunebox.core.DexoptStore
import com.minosuko.kitsunebox.core.DexoptThreads
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.CrashStore
import com.minosuko.kitsunebox.core.listDexoptApps
import com.minosuko.kitsunebox.core.InstallResult
import com.minosuko.kitsunebox.core.KeyboxAutoUpdater
import com.minosuko.kitsunebox.core.KeyboxInstaller
import com.minosuko.kitsunebox.core.KeyboxUpdateScheduler
import com.minosuko.kitsunebox.core.KeyboxMeta
import com.minosuko.kitsunebox.core.KeyboxParser
import com.minosuko.kitsunebox.core.KeyboxSecurityLevel
import com.minosuko.kitsunebox.core.AppRelease
import com.minosuko.kitsunebox.core.AppUpdateChecker
import com.minosuko.kitsunebox.core.ModuleFamily
import com.minosuko.kitsunebox.core.ModuleLoadChecker
import com.minosuko.kitsunebox.core.ModuleLoadStatus
import com.minosuko.kitsunebox.core.TargetAutoSelector
import com.minosuko.kitsunebox.core.TargetDecision
import com.minosuko.kitsunebox.core.ModuleUpdateChecker
import com.minosuko.kitsunebox.core.CatalogDownload
import com.minosuko.kitsunebox.core.CatalogDownloadStore
import com.minosuko.kitsunebox.core.CatalogIndex
import com.minosuko.kitsunebox.core.CatalogModule
import com.minosuko.kitsunebox.core.ModuleCatalogStore
import com.minosuko.kitsunebox.core.ModuleRelease
import com.minosuko.kitsunebox.core.ModuleUpdateItem
import com.minosuko.kitsunebox.core.RevocationStore
import com.minosuko.kitsunebox.core.RkpBrand
import com.minosuko.kitsunebox.core.RkpBrandCatalog
import com.minosuko.kitsunebox.core.RkpCdiResult
import com.minosuko.kitsunebox.core.RkpCdiSign
import com.minosuko.kitsunebox.core.RkpCdiUi
import com.minosuko.kitsunebox.core.RkpInstallResult
import com.minosuko.kitsunebox.core.RkpInstallUi
import com.minosuko.kitsunebox.core.RkpProtocol
import com.minosuko.kitsunebox.core.RkpRunResult
import com.minosuko.kitsunebox.core.RkpSelfSign
import com.minosuko.kitsunebox.core.RkpUi
import com.minosuko.kitsunebox.data.RkpSeedStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.minosuko.kitsunebox.core.DownloadedModule
import com.minosuko.kitsunebox.core.ModuleDownloadStore
import com.minosuko.kitsunebox.core.ModuleInstaller
import com.minosuko.kitsunebox.core.AttestationChecker
import com.minosuko.kitsunebox.core.AttestationResult
import com.minosuko.kitsunebox.core.RootChecker
import com.minosuko.kitsunebox.core.RootInfo
import com.minosuko.kitsunebox.core.InstalledModule
import com.minosuko.kitsunebox.core.PifConfig
import com.minosuko.kitsunebox.core.PifConfigEditor
import com.minosuko.kitsunebox.core.PifFormat
import com.minosuko.kitsunebox.core.PifInstaller
import com.minosuko.kitsunebox.core.PifScan
import com.minosuko.kitsunebox.core.PifScanner
import com.minosuko.kitsunebox.core.PifWriteResult
import com.minosuko.kitsunebox.core.Shell
import com.minosuko.kitsunebox.core.shQuote
import com.minosuko.kitsunebox.core.TrickyStoreScan
import com.minosuko.kitsunebox.core.TrickyStoreScanner
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.AppearanceStyle
import com.minosuko.kitsunebox.data.PaletteAlgorithm
import com.minosuko.kitsunebox.data.TopBarStyle
import com.minosuko.kitsunebox.data.currentBootId
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.DownloadCancelledException
import com.minosuko.kitsunebox.data.Http
import com.minosuko.kitsunebox.data.InstallPreview
import com.minosuko.kitsunebox.data.KeyboxItem
import com.minosuko.kitsunebox.data.KeyboxSecurityRecord
import com.minosuko.kitsunebox.data.KeyboxSecurityStore
import com.minosuko.kitsunebox.data.keyboxSecurityFingerprint
import com.minosuko.kitsunebox.data.GooglePifBuild
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.data.KeyboxUpdateStore
import com.minosuko.kitsunebox.data.PifChannel
import com.minosuko.kitsunebox.data.PifGoogle
import com.minosuko.kitsunebox.data.PifGoogleCache
import com.minosuko.kitsunebox.data.PixelDevice
import com.minosuko.kitsunebox.data.SettingsStore
import com.minosuko.kitsunebox.data.SourceResult
import com.minosuko.kitsunebox.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.minosuko.kitsunebox.i18n.AppLanguage
import com.minosuko.kitsunebox.i18n.I18n
import com.minosuko.kitsunebox.i18n.tr

data class InstallUi(
    val uid: String,
    val name: String,
    val phase: String,
    val fraction: Float,
    val running: Boolean,
    val result: InstallResult? = null,
)

/** Full state of the module update check page. */
data class ModuleUpdateUi(
    val items: List<ModuleUpdateItem> = emptyList(),
    val loading: Boolean = false,
    /** Check progress: done / total, used for the live progress bar. */
    val checked: Int = 0,
    val total: Int = 0,
    val error: String? = null,
    val checkedAt: Long? = null,
    val files: List<DownloadedModule> = emptyList(),
    /** Module id currently downloading -> progress. */
    val downloading: Map<String, DownloadProgress> = emptyMap(),
    /** Module id currently installing (non-null means an install is in progress). */
    val installingId: String? = null,
    /** Install result message, shown via toast and then cleared. */
    val installMessage: String? = null,
)

/** State of the dex2oat compile page. */
data class DexoptUi(
    /** All apps (including system), compile targets filtered by [scope]. */
    val apps: List<DexoptApp> = emptyList(),
    val loadingApps: Boolean = false,
    val scope: DexoptScope = DexoptScope.CURRENT_USER,
    val mode: DexoptMode = DexoptMode.SPEED_PROFILE,
    val threads: DexoptThreads = DexoptThreads.SYSTEM,
    val runtime: DexoptRuntime = DexoptRuntime(),
    val savedJob: DexoptJob? = null,
    val reports: List<DexoptReport> = emptyList(),
    val error: String? = null,
) {
    /** Apps to compile for the current scope. */
    val scopedApps: List<DexoptApp> get() = apps.filter { scope.includeSystem || !it.isSystem }
}

/** State of the module download page. */
data class CatalogUi(
    val index: CatalogIndex = CatalogIndex(1, null, emptyList(), emptyList()),
    val indexSource: String = "Built-in repo",
    val indexAt: Long = 0L,
    val loadingIndex: Boolean = false,
    /** Whether the index file is ready (local cache / bundled copy / online refresh, whichever finishes); categories cannot be entered before it is ready. */
    val indexReady: Boolean = false,
    val releases: Map<String, ModuleRelease> = emptyMap(),
    val loadingReleases: Boolean = false,
    val releaseChecked: Int = 0,
    val releaseTotal: Int = 0,
    val error: String? = null,
    val downloading: Map<String, DownloadProgress> = emptyMap(),
    val files: List<CatalogDownload> = emptyList(),
    /** Online module search (mmrl.dev repository): the active query and its results, with a busy flag for the skeleton loader. */
    val searchQuery: String = "",
    val searchResults: List<CatalogModule> = emptyList(),
    val searching: Boolean = false,
    val searchDone: Boolean = false,
    /** Server-side search page currently loaded (magiskmodule.com `page` parameter). */
    val searchPage: Int = 1,
    /** Whether more server-side search pages may follow the one currently shown. */
    val searchHasMore: Boolean = false,
    val searchPageFailed: Boolean = false,
)

data class DownloadProgress(
    val name: String,
    val read: Long,
    val total: Long,
    val fraction: Float,
)

/** One cleanable data item for the Settings cleanup section. */
data class CleanupItem(
    val id: String,
    val title: String,
    /** Human-readable footprint shown as the row subtitle. */
    val detail: String,
    /** False when there is nothing to clean; the row then has no action. */
    val hasData: Boolean,
)

/** State of the built-in repo (the project's own `modules/index.json`), independent from the merged MMRL catalog. */
data class BuiltInUi(
    val index: CatalogIndex = CatalogIndex(1, null, emptyList(), emptyList()),
    val indexAt: Long = 0L,
    val loadingIndex: Boolean = false,
    /** GitHub Release metadata (repo -> release) for the built-in modules, used to resolve their download asset. */
    val releases: Map<String, ModuleRelease> = emptyMap(),
)

/** State of the "Manage Module" tab: the list of installed modules with enable/disable/remove controls. */
data class ModuleManagerUi(
    val modules: List<InstalledModule> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** In-app update state: the app checks its own GitHub releases and can self-update. */
data class AppUpdateUi(
    val checking: Boolean = false,
    /** True when the latest release versionCode is newer than the running build. */
    val available: Boolean = false,
    val latestVersion: String? = null,
    val releaseUrl: String? = null,
    val notes: String? = null,
    val publishedAt: String? = null,
    val apkUrl: String? = null,
    val apkSize: Long = 0,
    val checkingError: String? = null,
    val downloading: Boolean = false,
    /** 0f..1f while [downloading]. */
    val progress: Float = 0f,
)

/** Replacement-target situations that need user confirmation. */
enum class TargetAlert { CONFLICT, DUAL_ENABLED }

/** Security-level resolution state for keybox list entries; only affects small list badges. */
sealed interface KeyboxSecurityState {
    data object Loading : KeyboxSecurityState

    /** Parsing finished; [level] null means the format / field could not be recognized (not a network failure). */
    data class Resolved(val level: KeyboxSecurityLevel?) : KeyboxSecurityState
}

/** Developer-options state read through root; null means "not read yet" or "not available". */
data class DeveloperSettings(
    val enabled: Boolean? = null,
    val usbDebugging: Boolean? = null,
    val busy: Boolean = false,
)

/** State of the keybox auto-update runner (Settings → Keybox update). */
data class KeyboxUpdateUi(
    val running: Boolean = false,
    val lastAttemptAt: Long = 0L,
    val lastOk: Boolean? = null,
    val lastResult: String? = null,
)

/** Device/channel picker that fetches Pixel fingerprints directly from Google (with a disk cache). */
data class PifGoogleUi(
    val devices: List<PixelDevice> = emptyList(),
    val devicesLoading: Boolean = false,
    val devicesLoaded: Boolean = false,
    val devicesError: String? = null,
    val devicesFetchedAt: Long = 0L,
    val selectedDevice: String? = null,
    val channel: PifChannel = PifChannel.RELEASE,
    val fetching: Boolean = false,
    val result: GooglePifBuild? = null,
    val resultFetchedAt: Long = 0L,
    val resultFromCache: Boolean = false,
    /** True while the fetched build is waiting for the user to preview/confirm before applying. */
    val previewPending: Boolean = false,
    val error: String? = null,
    /** True while the Custom fingerprint editor is shown in the Fingerprint subtab. */
    val customSelected: Boolean = false,
)

/** State of the Play Integrity Fix page. */
data class PifUi(
    val scan: PifScan? = null,
    val scanning: Boolean = false,
    /** The file currently being edited; null until a config is opened. */
    val config: PifConfig? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    /** True while the Play services / Play Store restart command is running. */
    val restartingProcesses: Boolean = false,
    val error: String? = null,
    /** Unsaved edits, keyed by config key. */
    val draft: Map<String, String> = emptyMap(),
    /** Pending validation message for the security patch field. */
    val dateError: String? = null,
    /** Last save result, shown as a banner until the page reloads. */
    val lastSaved: PifWriteResult? = null,
    /** PIF config path the user chose to edit; null uses the module's active file. */
    val selectedPath: String? = null,
    /** Google fingerprint picker state. */
    val google: PifGoogleUi = PifGoogleUi(),
) {
    /** The value to show for [key]: the unsaved edit, else the file's value. */
    fun valueOf(key: String): String = draft[key] ?: config?.value(key).orEmpty()

    fun toggleOf(key: String): Boolean? =
        draft[key]?.let { PifConfigEditor.parseToggle(it) } ?: config?.toggle(key)

    val dirty: Boolean get() = draft.isNotEmpty()
}

data class AppState(
    val rootChecking: Boolean = true,
    val root: RootInfo? = null,
    val scanning: Boolean = false,
    val scan: TrickyStoreScan? = null,
    val targetPath: String? = null,
    /** Target anomaly needing user confirmation; shown as a global dialog and cleared by consumeTargetAlert. */
    val targetAlert: TargetAlert? = null,
    val currentMeta: KeyboxMeta? = null,
    /** Reading/parsing the current keybox.xml: shown as a skeleton on Home instead of flashing "not read". */
    val keyboxLoading: Boolean = false,
    val currentError: String? = null,
    val sources: List<SourceResult> = emptyList(),
    val keysLoading: Boolean = false,
    val keysLoadedOnce: Boolean = false,
    val refreshDone: Int = 0,
    val refreshTotal: Int = 2,
    /** Key loading progress: entries fully ready (incl. device-source parsing) / total entries. */
    val keysReady: Int = 0,
    val keysTotal: Int = 0,
    /** Keybox library list: favoriteKey → security-level state (evoker entries, resolved progressively). */
    val keyboxSecurity: Map<String, KeyboxSecurityState> = emptyMap(),
    val showArchived: Boolean = false,
    val install: InstallUi? = null,
    val message: String? = null,
    /** Stage A product: ready in the preview but not yet written. */
    val preview: InstallPreview? = null,
    val previewLoading: Boolean = false,
    val backups: BackupScan? = null,
    val backupsLoading: Boolean = false,
    val moduleLoad: ModuleLoadStatus? = null,
    val moduleLoadChecking: Boolean = false,
    val installingModule: Boolean = false,
    val attestation: AttestationResult? = null,
    val attestationRunning: Boolean = false,
    /** Revocation-list cache: time of the last successful fetch and number of entries (0 means never fetched). */
    val revocationAt: Long = 0L,
    val revocationCount: Int = 0,
    val revocationUpdating: Boolean = false,
    /**
     * True when no revocation list is available at all (cache and bundled snapshot both missing)
     * and the automatic fetch failed: the check is refused until the user fetches a fresh one.
     * A stale list is still used and flagged as expired in the result instead of blocking.
     */
    val revocationBlocked: Boolean = false,
    val moduleUpdates: ModuleUpdateUi = ModuleUpdateUi(),
    val catalog: CatalogUi = CatalogUi(),
    /** Manage Module tab: installed modules + enable/disable/remove. */
    val manageModules: ModuleManagerUi = ModuleManagerUi(),
    /** The built-in repo (project's own modules/index.json), kept separate from the merged catalog. */
    val builtIn: BuiltInUi = BuiltInUi(),
    val dexopt: DexoptUi = DexoptUi(),
    /** Device RKP keybox self-signing (experimental). */
    val rkp: RkpUi = RkpUi(),
    /** CDI_Leaf seed signer backed by the bundled Duck ToolBox RKP profile flow. */
    val rkpCdi: RkpCdiUi = RkpCdiUi(),
    /** In-app self-update (checked against this project's GitHub releases). */
    val appUpdate: AppUpdateUi = AppUpdateUi(),
    /** Newer release found by the cold-start automatic check; cleared after the global dialog is dismissed. */
    val startupUpdate: AppRelease? = null,
    val developer: DeveloperSettings = DeveloperSettings(),
    val keyboxUpdate: KeyboxUpdateUi = KeyboxUpdateUi(),
    /** Play Integrity Fix management (module detection + pif.prop / pif.json editing). */
    val pif: PifUi = PifUi(),
    /** Live install log (Magisk / KernelSU / APatch style), appended by the module installer. */
    val installLog: List<com.minosuko.kitsunebox.core.ModuleInstaller.LogLine> = emptyList(),
    /** Whether a module install is running (drives the install-log screen's busy state). */
    val installLogActive: Boolean = false,
) {
    val allItems: List<KeyboxItem> get() = sources.flatMap { it.items }
}

class AppViewModel(application: Application) : AndroidViewModel(application) {

    // Cap for module downloads: large enough for any real module, small enough that a
    // compromised host cannot balloon the heap.
    private val MODULE_DOWNLOAD_MAX_BYTES = 256L * 1024 * 1024

    /** A keybox inside its final day counts as expired: refresh it right away. */
    private val EXPIRY_REFRESH_MARGIN_MS = 24L * 60 * 60 * 1000

    /** Minimum attestation spinner duration; an instant verdict otherwise reads as a glitch. */
    private val MIN_ATTEST_SPIN_MS = 800L

    private val settingsStore = SettingsStore(application)
    private val rkpSeedStore = RkpSeedStore(application)

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _state = MutableStateFlow(
        AppState(
            showArchived = _settings.value.showArchivedByDefault,
            pif = PifUi(google = PifGoogleUi(customSelected = _settings.value.pifCustomSelected)),
            rkp = RkpUi(autoOverwrite = _settings.value.rkpAutoOverwrite),
            rkpCdi = RkpCdiUi(seedSaved = rkpSeedStore.hasSeed()),
            keyboxUpdate = KeyboxUpdateStore.status.value.let {
                KeyboxUpdateUi(
                    lastAttemptAt = it.lastAttemptAt,
                    lastOk = it.lastOk,
                    lastResult = it.lastResult,
                )
            },
        ),
    )
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** Bytes downloaded during the preview stage live only here; never written to disk or logged. */
    private var pendingBytes: ByteArray? = null

    init {
        // "Awaiting reboot" markers are only valid for the boot session they were recorded in. If the
        // boot id changed, a reboot happened, so the installs are now active — clear the stale set.
        val bootId = currentBootId()
        if (_settings.value.awaitingRebootIds.isNotEmpty() && _settings.value.awaitingRebootBootId != bootId) {
            updateSettings { it.copy(awaitingRebootIds = emptySet(), awaitingRebootBootId = bootId) }
        } else if (_settings.value.awaitingRebootBootId != bootId) {
            updateSettings { it.copy(awaitingRebootBootId = bootId) }
        }
        // Restore the compile parameters and reports from last time.
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                dexopt = it.dexopt.copy(
                    scope = DexoptPrefs.loadScope(app),
                    mode = DexoptPrefs.loadMode(app),
                    threads = DexoptPrefs.loadThreads(app),
                    reports = DexoptReportStore.load(app),
                ),
            )
        }
        // The dex2oat runner is a singleton; the UI only mirrors its state. When compilation finishes (running flips from true to false) refresh the reports.
        viewModelScope.launch {
            var wasRunning = false
            DexoptRunner.state.collect { runtime ->
                _state.update { it.copy(dexopt = it.dexopt.copy(runtime = runtime)) }
                if (wasRunning && !runtime.running) {
                    val reports = DexoptReportStore.load(getApplication())
                    _state.update { it.copy(dexopt = it.dexopt.copy(reports = reports)) }
                }
                wasRunning = runtime.running
            }
        }
        // Mirror background keybox-update results recorded by the JobService.
        viewModelScope.launch {
            KeyboxUpdateStore.status.collect { status ->
                _state.update {
                    it.copy(
                        keyboxUpdate = it.keyboxUpdate.copy(
                            lastAttemptAt = status.lastAttemptAt,
                            lastOk = status.lastOk,
                            lastResult = status.lastResult,
                        ),
                    )
                }
            }
        }
    }

    private var started = false

    /** Any manually saved target still passes the same write boundary; invalid legacy values fall back to auto selection. */
    private fun validSavedTarget(): String? = _settings.value.savedTarget?.takeIf {
        KeyboxInstaller.targetPathError(it) == null
    }

    fun start() {
        // Configuration changes/recomposition may call start again; the one-shot flag guarantees only a real cold start auto-detects.
        if (started) return
        started = true
        refreshRevocationInfo()
        if (_settings.value.autoCheckUpdate) checkAppUpdate()
        _state.update {
            it.copy(dexopt = it.dexopt.copy(savedJob = DexoptStore.load(getApplication())))
        }
        // Module Repo: refresh both repo indexes online on app open, but only when the cached copy
        // is older than the auto-refresh TTL — quick re-opens cost no HTTP requests. Failures are
        // silent (the cached/bundled copy stays on screen); release lookups keep their own 6 h cache.
        autoRefreshCatalog()
        autoRefreshBuiltInIndex()
        // In-app update check is silent on failure; automatic results also show on the About screen.
        if (_settings.value.autoCheckUpdate) checkAppUpdate()
        if (_settings.value.autoCheckRoot) {
            refreshRoot()
            runAttestation()
        } else {
            viewModelScope.launch { prepareWithoutRootProbe() }
        }
    }

    /** Fetch on demand the first time the key store is entered; not triggered again afterwards. */
    fun ensureKeysLoaded() {
        if (_state.value.keysLoadedOnce || _state.value.keysLoading) return
        loadKeys()
    }

    private suspend fun prepareWithoutRootProbe() {
        _state.update { it.copy(rootChecking = false, root = null) }
        scanModule(false)
    }

    fun refreshRoot() {
        viewModelScope.launch { refreshAll() }
    }

    suspend fun refreshAll() {
        _state.update { it.copy(rootChecking = true) }
        val info = RootChecker.detect()
        _state.update { it.copy(rootChecking = false, root = info) }
        scanModule(info.granted)
        // Developer options / USB debugging live behind root; read their live values when possible.
        if (info.granted) loadDeveloperSettings() else _state.update { it.copy(developer = DeveloperSettings()) }
        // Populate the installed-module list on cold start as well. The WebUI route resolves its target
        // from this list, so without it "Open Web" from the catalog rendered a blank page until the user
        // had visited the Manage Module tab at least once.
        refreshInstalledModules()
        // Pull-to-refresh also re-runs the module update check so the home pill stays fresh.
        loadModuleUpdates()
        // Keybox auto-update: once per TTL while enabled, after Root is confirmed.
        maybeAutoUpdateKeybox()
        // Detect Play Integrity Fix on the same refresh so its Home card is populated on launch.
        refreshPifConfig()
    }

    fun rescan() {
        // Single-flight: a scan already running (or the module-load check it triggers) makes an
        // extra pull-to-refresh a no-op instead of stacking parallel su sessions.
        if (_state.value.scanning || _state.value.moduleLoadChecking || _state.value.rootChecking) return
        if (_state.value.root?.granted != true) {
            // Root may not have been granted yet / the earlier grant timed out: re-check Root
            // instead of querying modules with a stale "not granted" state.
            _state.update { it.copy(rootChecking = true) }
            viewModelScope.launch { refreshAll() }
        } else {
            viewModelScope.launch { scanModule(true) }
        }
    }

    /** Reads the system Developer options / USB debugging flags through root. */
    private suspend fun loadDeveloperSettings() {
        if (_state.value.root?.granted != true) {
            _state.update { it.copy(developer = DeveloperSettings()) }
            return
        }
        val result = Shell.su(
            "settings get global development_settings_enabled; settings get global adb_enabled",
            timeoutMs = 8_000,
        )
        if (!result.ok) {
            _state.update { it.copy(developer = it.developer.copy(enabled = null, usbDebugging = null)) }
            return
        }
        // `settings get` prints one value per line, or the literal "null" when unset.
        val values = result.out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        fun flag(value: String?): Boolean? = when (value) {
            "1" -> true
            "0" -> false
            else -> null
        }
        _state.update {
            it.copy(
                developer = it.developer.copy(
                    enabled = flag(values.getOrNull(0)),
                    usbDebugging = flag(values.getOrNull(1)),
                ),
            )
        }
    }

    /** Switches Developer options on/off; turning it off also disables USB debugging. */
    fun setDeveloperOptions(enabled: Boolean) {
        updateDeveloperSettings(
            script = buildString {
                append("settings put global development_settings_enabled ")
                append(if (enabled) "1" else "0")
                if (!enabled) append("; settings put global adb_enabled 0")
            },
        ) { developer ->
            developer.copy(
                enabled = enabled,
                usbDebugging = if (enabled) developer.usbDebugging else false,
            )
        }
    }

    /** Switches USB debugging on/off; enabling it also turns Developer options on. */
    fun setUsbDebugging(enabled: Boolean) {
        updateDeveloperSettings(
            script = if (enabled) {
                "settings put global development_settings_enabled 1; settings put global adb_enabled 1"
            } else {
                "settings put global adb_enabled 0"
            },
        ) { developer ->
            developer.copy(
                usbDebugging = enabled,
                enabled = if (enabled) true else developer.enabled,
            )
        }
    }

    private fun updateDeveloperSettings(
        script: String,
        apply: (DeveloperSettings) -> DeveloperSettings,
    ) {
        if (_state.value.root?.granted != true) {
            _state.update { it.copy(message = tr("Root permission is required to change developer settings")) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(developer = it.developer.copy(busy = true)) }
            val result = Shell.su(script, timeoutMs = 8_000)
            _state.update {
                if (result.ok) {
                    it.copy(developer = apply(it.developer).copy(busy = false))
                } else {
                    it.copy(
                        developer = it.developer.copy(busy = false),
                        message = tr(
                            "Failed to update developer settings: {0}",
                            result.err.trim().ifBlank { "su ${result.code}" },
                        ),
                    )
                }
            }
        }
    }

    private suspend fun scanModule(granted: Boolean) {
        if (!granted) {
            val empty = TrickyStoreScan(
                module = com.minosuko.kitsunebox.core.ModuleInfo(false, null, null, null, null, null),
                candidates = emptyList(),
                defaultTarget = TrickyStoreScanner.PRIMARY_TARGET,
                warnings = listOf(tr("Root permission not granted; cannot read /data/adb")),
            )
            val saved = validSavedTarget()
            _state.update {
                it.copy(
                    scan = empty,
                    scanning = false,
                    keyboxLoading = false,
                    targetPath = saved ?: empty.defaultTarget,
                    targetAlert = null,
                    message = tr("Cannot confirm which module family is active. The replacement target is unchanged."),
                    currentMeta = null,
                )
            }
            return
        }
        if (_state.value.scanning) return
        _state.update { it.copy(scanning = true, moduleLoadChecking = true, keyboxLoading = true) }
        try {
            // Module installed/enabled/running state is detected once by ModuleLoadChecker; both the
            // keybox candidates and module info reuse this result instead of running a second pid /
            // module.prop implementation.
            val load = ModuleLoadChecker.check(_state.value.root)
            _state.update { it.copy(moduleLoad = load, moduleLoadChecking = false) }
            val scan = TrickyStoreScanner.scan(load)
            val previousFamily = _settings.value.lastRunningFamily
            when (val decision = TargetAutoSelector.decide(load)) {
                is TargetDecision.Active -> {
                    val changed = previousFamily != null && previousFamily != decision.family
                    val label = if (decision.family == ModuleFamily.TRICKY_STORE) load.tsLabel else load.omkLabel
                    if (_settings.value.savedTarget != decision.path || previousFamily != decision.family) {
                        updateSettings {
                            it.copy(
                                savedTarget = decision.path,
                                lastRunningFamily = decision.family,
                            )
                        }
                    }
                    _state.update {
                        it.copy(
                            scan = scan,
                            targetPath = decision.path,
                            targetAlert = if (load.bothEnabled) TargetAlert.DUAL_ENABLED else null,
                            message = if (changed) tr("Replacement target switched automatically based on the running module: {0}", label) else it.message,
                        )
                    }
                    loadCurrentKeybox(decision.path)
                }
                TargetDecision.Conflict -> {
                    val target = validSavedTarget()
                        ?: _state.value.targetPath?.takeIf { KeyboxInstaller.targetPathError(it) == null }
                        ?: scan.defaultTarget
                    _state.update {
                        it.copy(
                            scan = scan,
                            targetPath = target,
                            targetAlert = TargetAlert.CONFLICT,
                        )
                    }
                    loadCurrentKeybox(target)
                }
                TargetDecision.Uncertain -> {
                    val target = validSavedTarget()
                        ?: _state.value.targetPath?.takeIf { KeyboxInstaller.targetPathError(it) == null }
                        ?: scan.defaultTarget
                    _state.update {
                        it.copy(
                            scan = scan,
                            targetPath = target,
                            targetAlert = if (load.bothEnabled) TargetAlert.DUAL_ENABLED else null,
                            message = tr("Cannot confirm which module family is active. The replacement target is unchanged."),
                        )
                    }
                    loadCurrentKeybox(target)
                }
            }
        } finally {
            _state.update { it.copy(scanning = false, moduleLoadChecking = false) }
        }
    }

    private suspend fun loadCurrentKeybox(path: String) {
        _state.update { it.copy(keyboxLoading = true) }
        try {
            // Read through base64: `cat` through String(UTF-8) replaces invalid UTF-8 bytes with
            // U+FFFD and would change the SHA-256 of a valid non-UTF-8 file.
            // sensitive: the output is the whole keybox (with private key); do not log the body.
            val result = Shell.su("base64 ${quotePath(path)} 2>/dev/null | tr -d '\\n'", sensitive = true)
            if (!result.ok || result.truncated) {
                val reason = if (result.truncated) tr("Output was truncated") else result.brief()
                _state.update { it.copy(currentMeta = null, currentError = tr("Read failed: {0}", reason)) }
                return
            }
            if (result.out.isBlank()) {
                _state.update { it.copy(currentMeta = null, currentError = tr("File is empty or does not exist")) }
                return
            }
            // Decode + parse (including the key/cert pairing probe) on IO, not the main thread.
            val meta = withContext(Dispatchers.IO) {
                val bytes = runCatching {
                    android.util.Base64.decode(result.out.trim(), android.util.Base64.DEFAULT)
                }.getOrNull()
                if (bytes == null || bytes.isEmpty()) null else KeyboxParser.parse(bytes)
            }
            if (meta == null) {
                _state.update {
                    it.copy(
                        currentMeta = null,
                        currentError = tr("Cannot decode the file content: not valid base64 text"),
                    )
                }
                return
            }
            _state.update { it.copy(currentMeta = meta, currentError = meta.error) }
        } finally {
            _state.update { it.copy(keyboxLoading = false) }
        }
    }

    // ---------------------------------------------------------------- Play Integrity Fix

    /** Scans for PIF modules and the config file each flavour reads. */
    fun refreshPifConfig() {
        if (_state.value.pif.scanning) return
        viewModelScope.launch {
            _state.update { it.copy(pif = it.pif.copy(scanning = true, error = null)) }
            if (_state.value.root?.granted != true) {
                _state.update {
                    it.copy(
                        pif = it.pif.copy(
                            scanning = false,
                            scan = null,
                            error = tr("Root permission not granted; cannot read /data/adb"),
                        ),
                    )
                }
                return@launch
            }
            val scan = PifScanner.scan()
            _state.update { it.copy(pif = it.pif.copy(scan = scan, scanning = false)) }
            // Keep the file the user is editing (and any unsaved edits) across a rescan; only pick
            // a file when the editor is empty or the current one no longer exists on the device.
            val current = _state.value.pif.config?.path
            if (_state.value.pif.dirty && current != null) return@launch
            val stillPresent = current != null && scan.files.any { it.path == current }
            val path = when {
                stillPresent -> current
                else -> scan.activePath ?: scan.recommendedPath
            }
            if (path != null && path != current) loadPifConfig(path)
        }
    }

    /** Loads [path] into the editor; a missing file starts from a template at that path. */
    fun loadPifConfig(path: String) {
        if (!PifScanner.isAllowedPath(path)) {
            _state.update { it.copy(pif = it.pif.copy(error = tr("Unsupported configuration path: {0}", path))) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(pif = it.pif.copy(loading = true, error = null, selectedPath = path)) }
            val read = Shell.su("cat ${shQuote(path)}", sensitive = true)
            // A config the module does not ship yet starts from a template at the same path, so the
            // editor still shows the keys PIF reads; saving creates the file.
            val text = if (read.ok && read.out.isNotBlank()) read.out else PifConfigEditor.template(PifScanner.formatOf(path))
            val format = PifScanner.formatOf(path)
            val config = withContext(Dispatchers.IO) { PifConfigEditor.parse(path, text, format) }
            _state.update {
                it.copy(
                    pif = it.pif.copy(
                        config = config,
                        loading = false,
                        draft = emptyMap(),
                        dateError = null,
                        lastSaved = null,
                        error = null,
                        google = it.pif.google.copy(
                            result = null,
                            resultFromCache = false,
                            customSelected = it.pif.google.customSelected,
                            error = null,
                        ),
                    ),
                )
            }
        }
    }

    private var pifGoogleCache: PifGoogleCache? = null

    private fun pifCache(): PifGoogleCache =
        pifGoogleCache ?: PifGoogleCache(getApplication()).also { pifGoogleCache = it }

    /** Loads the Pixel device list from cache first, then refreshes it from Google when stale. */
    fun loadPifGoogleDevices(force: Boolean = false) {
        val current = _state.value.pif.google
        if (current.devicesLoading) return
        val cache = pifCache()
        val now = System.currentTimeMillis()
        val cached = cache.loadDevices()
        if (cached != null) {
            _state.update { state ->
                val google = state.pif.google
                if (google.devicesLoaded && !force) return@update state
                val own = android.os.Build.DEVICE
                val selected = google.selectedDevice?.takeIf { s -> cached.devices.any { it.codename == s } }
                    ?: cached.devices.firstOrNull { it.codename == own }?.codename
                    ?: cached.devices.firstOrNull()?.codename
                state.copy(
                    pif = state.pif.copy(
                        google = google.copy(
                            devices = cached.devices,
                            devicesLoaded = true,
                            devicesFetchedAt = cached.fetchedAt,
                            selectedDevice = selected,
                        ),
                    ),
                )
            }
        }
        val fresh = cached != null && now - cached.fetchedAt <= PifGoogleCache.DEVICES_TTL_MS
        if (!force && fresh) return
        viewModelScope.launch {
            _state.update {
                it.copy(pif = it.pif.copy(google = it.pif.google.copy(devicesLoading = true, devicesError = null)))
            }
            val result = runCatching { PifGoogle.fetchDevices() }
            result.onSuccess { devices ->
                val fetchedAt = System.currentTimeMillis()
                cache.saveDevices(devices, fetchedAt)
                val own = android.os.Build.DEVICE
                val previous = _state.value.pif.google.selectedDevice
                    ?.takeIf { selected -> devices.any { it.codename == selected } }
                val selected = previous
                    ?: devices.firstOrNull { it.codename == own }?.codename
                    ?: devices.firstOrNull()?.codename
                _state.update {
                    it.copy(
                        pif = it.pif.copy(
                            google = it.pif.google.copy(
                                devices = devices,
                                devicesLoading = false,
                                devicesLoaded = true,
                                devicesFetchedAt = fetchedAt,
                                devicesError = null,
                                selectedDevice = selected,
                            ),
                        ),
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        pif = it.pif.copy(
                            google = it.pif.google.copy(
                                devicesLoading = false,
                                devicesError = tr("Failed to fetch from Google: {0}", fetchErrorText(error)),
                            ),
                        ),
                    )
                }
            }
        }
    }

    fun selectPifGoogleDevice(codename: String) {
        _state.update { state ->
            val google = state.pif.google
            if (google.selectedDevice == codename) return@update state
            state.copy(
                pif = state.pif.copy(
                    google = google.copy(
                        selectedDevice = codename,
                        customSelected = false,
                        result = null,
                        resultFetchedAt = 0L,
                        resultFromCache = false,
                        previewPending = false,
                        error = null,
                    ),
                ),
            )
        }
    }

    fun selectPifGoogleChannel(channel: PifChannel) {
        _state.update {
            it.copy(
                pif = it.pif.copy(
                    google = it.pif.google.copy(
                        channel = channel,
                        customSelected = false,
                        result = null,
                        resultFetchedAt = 0L,
                        resultFromCache = false,
                        previewPending = false,
                        error = null,
                    ),
                ),
            )
        }
        fetchPifGoogleBuild()
    }

    fun setPifCustomSelected(selected: Boolean) {
        updateSettings { it.copy(pifCustomSelected = selected) }
        _state.update {
            it.copy(
                pif = it.pif.copy(
                    google = it.pif.google.copy(
                        customSelected = selected,
                        previewPending = if (selected) false else it.pif.google.previewPending,
                        error = null,
                    ),
                ),
            )
        }
    }

    /**
     * Fetches (or reuses the cached) newest build for the selected Pixel and channel from Google
     * and fills its fields into the draft. Nothing is written to the device until [savePifConfig]
     * runs. [force] bypasses the cache and always asks Google.
     */
    fun fetchPifGoogleBuild(force: Boolean = false) {
        val google = _state.value.pif.google
        if (google.fetching) return
        if (_state.value.pif.config == null) {
            _state.update {
                it.copy(message = tr("Open a configuration file before fetching a fingerprint"))
            }
            return
        }
        val device = google.devices.firstOrNull { it.codename == google.selectedDevice }
        if (device == null) {
            _state.update {
                it.copy(pif = it.pif.copy(google = it.pif.google.copy(error = tr("Select a Pixel device first"))))
            }
            return
        }
        val channel = google.channel
        val cache = pifCache()
        val now = System.currentTimeMillis()
        if (!force) {
            val cached = cache.loadBuild(device.codename, channel)
            if (cached != null && now - cached.fetchedAt <= PifGoogleCache.BUILD_TTL_MS) {
                stagePifGooglePreview(cached.build, cached.fetchedAt, fromCache = true)
                return
            }
        }
        viewModelScope.launch {
            _state.update {
                it.copy(pif = it.pif.copy(google = it.pif.google.copy(fetching = true, error = null)))
            }
            val result = runCatching { PifGoogle.fetchBuild(device, channel) }
            result.onSuccess { build ->
                val fetchedAt = System.currentTimeMillis()
                cache.saveBuild(build, fetchedAt)
                stagePifGooglePreview(build, fetchedAt, fromCache = false)
            }.onFailure { error ->
                val cached = cache.loadBuild(device.codename, channel)
                if (cached != null) {
                    stagePifGooglePreview(cached.build, cached.fetchedAt, fromCache = true)
                    _state.update {
                        it.copy(
                            pif = it.pif.copy(
                                google = it.pif.google.copy(
                                    error = tr("Could not reach Google; showing the cached fingerprint"),
                                ),
                            ),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            pif = it.pif.copy(
                                google = it.pif.google.copy(
                                    fetching = false,
                                    error = tr("Failed to fetch from Google: {0}", fetchErrorText(error)),
                                ),
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Stores a fetched build for preview without touching the draft yet. */
    private fun stagePifGooglePreview(build: GooglePifBuild, fetchedAt: Long, fromCache: Boolean) {
        _state.update { state ->
            state.copy(
                pif = state.pif.copy(
                    google = state.pif.google.copy(
                        fetching = false,
                        result = build,
                        resultFetchedAt = fetchedAt,
                        resultFromCache = fromCache,
                        previewPending = true,
                        error = null,
                    ),
                ),
                message = if (fromCache) tr("Fingerprint loaded from cache") else tr("Fingerprint fetched from Google"),
            )
        }
    }

    /** Applies the previewed Google build to the draft so it can be reviewed in the fields. */
    fun applyPifGooglePreview() {
        val google = _state.value.pif.google
        val build = google.result ?: return
        if (!google.previewPending) return
        applyPifGoogleBuild(build, google.resultFetchedAt, google.resultFromCache)
    }

    /** Dismisses the preview without changing the draft. */
    fun dismissPifGooglePreview() {
        _state.update { state ->
            state.copy(
                pif = state.pif.copy(
                    google = state.pif.google.copy(
                        previewPending = false,
                        result = null,
                        resultFetchedAt = 0L,
                        resultFromCache = false,
                    ),
                ),
            )
        }
    }

    private fun applyPifGoogleBuild(build: GooglePifBuild, fetchedAt: Long, fromCache: Boolean) {
        _state.update { state ->
            val draft = state.pif.draft.toMutableMap()
            val original = state.pif.config
            build.fields.forEach { (key, value) ->
                if (value == original?.value(key).orEmpty()) draft.remove(key) else draft[key] = value
            }
            state.copy(
                pif = state.pif.copy(
                    google = state.pif.google.copy(
                        fetching = false,
                        result = build,
                        resultFetchedAt = fetchedAt,
                        resultFromCache = fromCache,
                        previewPending = false,
                        error = null,
                    ),
                    draft = draft,
                    dateError = null,
                    lastSaved = null,
                ),
                message = if (fromCache) tr("Fingerprint loaded from cache") else tr("Fingerprint fetched from Google"),
            )
        }
    }

    private fun fetchErrorText(error: Throwable): String =
        error.message?.trim()?.takeIf { it.isNotEmpty() } ?: error.javaClass.simpleName

    /** Records an unsaved edit; the value only reaches the device when [savePifConfig] runs. */
    fun setPifDraft(key: String, value: String) {
        _state.update { state ->
            val updated = state.pif.draft.toMutableMap()
            val original = state.pif.config?.value(key).orEmpty()
            // A blank value differs from "no value": it means "remove this key on save", so it
            // must stay in the draft even when the file has no such key.
            if (value.isEmpty() && original.isEmpty()) {
                updated.remove(key)
            } else if (value == original) {
                updated.remove(key)
            } else {
                updated[key] = value
            }
            state.copy(pif = state.pif.copy(draft = updated))
        }
    }

    /** Toggles a `spoof*` switch (written as `1` / `0`, which every PIF flavour accepts). */
    fun setPifToggle(key: String, enabled: Boolean) {
        setPifDraft(key, if (enabled) "1" else "0")
    }

    /**
     * Adds, updates or renames an arbitrary property in the draft. [originalKey] is the key being
     * edited (null when adding a new custom property); a rename removes the old key on save.
     */
    fun putPifProp(originalKey: String?, key: String, value: String) {
        val newKey = key.trim()
        if (newKey.isEmpty()) return
        val oldKey = originalKey?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { state ->
            val config = state.pif.config
            val updated = state.pif.draft.toMutableMap()
            fun applyValue(name: String, newValue: String) {
                val original = config?.value(name).orEmpty()
                if (newValue.isEmpty() && original.isEmpty()) updated.remove(name)
                else if (newValue == original) updated.remove(name)
                else updated[name] = newValue
            }
            if (oldKey != null && oldKey != newKey) {
                val oldOriginal = config?.value(oldKey).orEmpty()
                if (oldOriginal.isEmpty()) updated.remove(oldKey) else updated[oldKey] = ""
            }
            applyValue(newKey, value)
            state.copy(
                pif = state.pif.copy(
                    draft = updated,
                    dateError = if (newKey == PifConfigEditor.SecurityPatchKey || oldKey == PifConfigEditor.SecurityPatchKey) null else state.pif.dateError,
                ),
            )
        }
    }

    /**
     * Toggles `SECURITY_PATCH`: off removes the key, on restores it with a valid date. When the
     * prop has no date, the date is auto-selected from the fingerprint's build id.
     */
    fun setPifSecurityPatchEnabled(enabled: Boolean) {
        val pif = _state.value.pif
        val current = pif.draft[PifConfigEditor.SecurityPatchKey]?.takeIf(PifConfigEditor::isValidDate)
            ?: pif.config?.securityPatch
            ?: pif.valueOf("FINGERPRINT").let(PifConfigEditor::securityPatchFromFingerprint)
        _state.update { state ->
            val draft = state.pif.draft.toMutableMap()
            if (enabled) {
                draft[PifConfigEditor.SecurityPatchKey] = current ?: todayDate()
            } else if (state.pif.config?.has(PifConfigEditor.SecurityPatchKey) == true) {
                // An explicit empty draft value means "remove the key on save"; it must stay
                // distinct from "no edit" so the toggle can visibly turn off.
                draft[PifConfigEditor.SecurityPatchKey] = ""
            } else {
                draft.remove(PifConfigEditor.SecurityPatchKey)
            }
            state.copy(pif = state.pif.copy(draft = draft, dateError = null))
        }
    }

    /** Fills SECURITY_PATCH with the date derived from the current fingerprint. */
    fun setPifSecurityPatchAuto(value: String) {
        if (!PifConfigEditor.isValidDate(value)) return
        _state.update { state ->
            val draft = state.pif.draft.toMutableMap()
            val original = state.pif.config?.value(PifConfigEditor.SecurityPatchKey).orEmpty()
            if (value == original) draft.remove(PifConfigEditor.SecurityPatchKey)
            else draft[PifConfigEditor.SecurityPatchKey] = value
            state.copy(pif = state.pif.copy(draft = draft, dateError = null))
        }
    }

    /** Validates a `YYYY-MM-DD` security patch date; invalid input never enters the draft. */
    fun setPifSecurityPatchDate(value: String) {
        val text = value.trim()
        if (text.isEmpty()) {
            _state.update { state ->
                val draft = state.pif.draft.toMutableMap()
                if (state.pif.config?.has(PifConfigEditor.SecurityPatchKey) == true) {
                    draft[PifConfigEditor.SecurityPatchKey] = ""
                } else {
                    draft.remove(PifConfigEditor.SecurityPatchKey)
                }
                state.copy(pif = state.pif.copy(draft = draft, dateError = null))
            }
            return
        }
        if (!PifConfigEditor.isValidDate(text)) {
            _state.update {
                it.copy(pif = it.pif.copy(dateError = tr("Use a real date in YYYY-MM-DD format")))
            }
            return
        }
        _state.update {
            it.copy(
                pif = it.pif.copy(
                    draft = it.pif.draft + (PifConfigEditor.SecurityPatchKey to text),
                    dateError = null,
                ),
            )
        }
    }

    fun resetPifDraft() {
        _state.update { it.copy(pif = it.pif.copy(draft = emptyMap(), dateError = null)) }
    }

    /**
     * Rewrites the configuration with the pending edits, then writes it with a backup and
     * verification. A key whose draft value is blank is removed from the file, so PIF falls back
     * to its own default instead of reading an empty string.
     */
    /** Keeps the current PIF draft in memory only; the main PIF page still has to save it. */
    fun savePifDraftToMemory() {
        if (_state.value.pif.config == null) return
        _state.update {
            it.copy(
                pif = it.pif.copy(lastSaved = null),
                message = tr("Changes kept in memory; press Save configuration on the main page to write them."),
            )
        }
    }

    fun savePifConfig() {
        val pif = _state.value.pif
        val config = pif.config ?: return
        if (pif.saving || pif.draft.isEmpty()) return
        if (_state.value.root?.granted != true) {
            _state.update { it.copy(message = tr("Root permission is required to edit the PIF configuration")) }
            return
        }
        if (pif.dateError != null) {
            _state.update { it.copy(message = pif.dateError) }
            return
        }
        val patch = pif.draft[PifConfigEditor.SecurityPatchKey]
        if (patch != null && patch.isNotBlank() && !PifConfigEditor.isValidDate(patch)) {
            _state.update { it.copy(message = tr("Use a real date in YYYY-MM-DD format")) }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(pif = it.pif.copy(saving = true, error = null)) }
            val updated = withContext(Dispatchers.IO) {
                var text = config.raw
                pif.draft.forEach { (key, value) ->
                    // An emptied key is removed from the file, so PIF falls back to its own default
                    // instead of reading an empty string (which its parser treats as a value).
                    text = if (value.isBlank()) {
                        removeKey(text, config.format, key)
                    } else {
                        PifConfigEditor.setValue(text, config.format, key, value)
                    }
                }
                text
            }
            val result = PifInstaller.write(config.path, updated) { }
            val restarted = if (result.success) restartPlayServices() else false
            val reparsed = if (result.success) {
                withContext(Dispatchers.IO) { PifConfigEditor.parse(config.path, updated, config.format) }
            } else {
                null
            }
            _state.update { state ->
                state.copy(
                    pif = state.pif.copy(
                        saving = false,
                        config = reparsed ?: state.pif.config,
                        draft = if (result.success) emptyMap() else state.pif.draft,
                        lastSaved = result,
                        error = if (result.success) null else result.detail,
                    ),
                    message = when {
                        result.success && restarted ->
                            tr("Saved {0} · Play services restarted", config.path.substringAfterLast('/'))
                        result.success -> result.title
                        else -> null
                    },
                )
            }
            if (result.success) refreshPifConfig()
        }
    }

    /** Restarts Google Play services so PIF's zygisk hook reloads the new configuration immediately. */
    /** Manually restarts Google Play services and Google Play Store. */
    fun restartPifProcesses() {
        if (_state.value.pif.restartingProcesses) return
        viewModelScope.launch {
            _state.update { it.copy(pif = it.pif.copy(restartingProcesses = true)) }
            val restarted = restartPlayServices()
            _state.update {
                it.copy(
                    pif = it.pif.copy(restartingProcesses = false),
                    message = if (restarted) {
                        tr("Play services and Store restarted")
                    } else {
                        tr("Could not restart Play services and Store")
                    },
                )
            }
        }
    }

    private suspend fun restartPlayServices(): Boolean {
        val result = Shell.su(
            "pkill -f com.google.android.gms.unstable 2>/dev/null; " +
                "killall com.google.android.gms.unstable 2>/dev/null; " +
                "am force-stop com.google.android.gms >/dev/null 2>&1; " +
                "killall com.android.vending >/dev/null 2>&1; " +
                "am force-stop com.android.vending >/dev/null 2>&1; " +
                "true",
        )
        return result.ok
    }

    /** Removes a key from a PROP file (its whole line) or a JSON object (the member). */
    private fun removeKey(raw: String, format: PifFormat, key: String): String {
        if (format == PifFormat.JSON) return PifConfigEditor.removeValue(raw, key)
        return raw.split('\n').filterNot { line ->
            val trimmed = line.trim()
            val eq = trimmed.indexOf('=')
            eq > 0 && !trimmed.startsWith("#") && trimmed.substring(0, eq).trim() == key
        }.joinToString("\n")
    }

    private fun todayDate(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    fun selectPifPath(path: String) {
        loadPifConfig(path)
    }

    /**
     * Imports a `pif.prop` / `pif.json` file and fills the custom fingerprint editor with its
     * values. Non-blank entries become unsaved edits; blank lines are ignored.
     */
    fun importPifProp(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = stream.read(chunk)
                            if (read < 0) break
                            total += read
                            if (total > MAX_IMPORT_BYTES) error(tr("File exceeds {0}MB", MAX_IMPORT_BYTES / 1024 / 1024))
                            buffer.write(chunk, 0, read)
                        }
                        String(buffer.toByteArray(), Charsets.UTF_8)
                    } ?: error(tr("Cannot read the selected file"))
                }
                val name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
                val format = when {
                    name.endsWith(".json", ignoreCase = true) -> PifFormat.JSON
                    text.trimStart().startsWith("{") -> PifFormat.JSON
                    else -> PifFormat.PROP
                }
                val parsed = PifConfigEditor.parse(name.ifBlank { "import" }, text, format)
                val draft = parsed.entries
                    .filter { it.value.isNotBlank() }
                    .associate { it.key to it.value }
                if (draft.isEmpty()) error(tr("No usable properties found in the file"))
                _state.update {
                    it.copy(
                        pif = it.pif.copy(
                            draft = draft,
                            dateError = null,
                            lastSaved = null,
                            google = it.pif.google.copy(customSelected = true, error = null),
                        ),
                        message = tr("Imported {0} properties", draft.size),
                    )
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(message = tr("Import failed: {0}: {1}", t.javaClass.simpleName, t.message))
                }
            }
        }
    }

    fun selectTarget(path: String) {
        // Path allow-list: the written file must be a keybox.xml under /data/adb (or the Oh My
        // Keymint keystore directory) — never /data/local/tmp, /system, or a path containing "..".
        val error = KeyboxInstaller.targetPathError(path)
        if (error != null) {
            _state.update {
                it.copy(message = tr("Invalid target: {0}", error))
            }
            return
        }
        updateSettings { it.copy(savedTarget = path) }
        _state.update { it.copy(targetPath = path) }
        viewModelScope.launch {
            loadCurrentKeybox(path)
            loadBackups()
        }
    }

    fun loadKeys() {
        if (_state.value.keysLoading) return
        viewModelScope.launch { refreshKeys() }
    }

    suspend fun refreshKeys() {
        if (_state.value.keysLoading) return
        _state.update {
            it.copy(
                keysLoading = true,
                refreshDone = 0,
                refreshTotal = 2,
                keysReady = 0,
                keysTotal = 0,
            )
        }
        val loaded = KeyboxRepository.loadAll { done, total ->
            _state.update { it.copy(refreshDone = done, refreshTotal = total) }
        }

        // Resolve device sources on temporary data and publish the list once everything is ready:
        // a cold start never shows unbranded keys, and a manual refresh does not flash a loading
        // card or append brand pills one by one.
        val pending = loaded.flatMap { it.items }.filter { it.rkpBrand == null && it.rkpLookup != null }
        val total = loaded.sumOf { it.items.size }
        val readyBase = total - pending.size
        _state.update { it.copy(keysTotal = total, keysReady = readyBase) }

        val resolvedBrands = java.util.concurrent.ConcurrentHashMap<String, RkpBrand>()
        if (pending.isNotEmpty()) {
            val gate = Semaphore(BRAND_ENRICH_CONCURRENCY)
            val completed = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                pending.forEach { item ->
                    val lookup = item.rkpLookup ?: return@forEach
                    launch {
                        val brand = try {
                            gate.withPermit { KeyboxRepository.resolveBrand(lookup) }
                        } catch (t: kotlinx.coroutines.CancellationException) {
                            throw t
                        } catch (t: Throwable) {
                            DiagLog.warn("rkp", tr("Device-source lookup failed for {0}: {1}", item.name, t.message))
                            null
                        }
                        if (brand != null) resolvedBrands[item.uid] = brand
                        val ready = (readyBase + completed.incrementAndGet()).coerceAtMost(total)
                        _state.update { it.copy(keysReady = ready) }
                    }
                }
            }
        }

        val finalSources = if (resolvedBrands.isEmpty()) {
            loaded
        } else {
            loaded.map { source ->
                if (source.items.none { resolvedBrands.containsKey(it.uid) }) return@map source
                source.copy(
                    items = source.items.map { item ->
                        val brand = resolvedBrands[item.uid]
                        if (brand != null && item.rkpBrand == null) {
                            item.copy(rkpBrand = brand, rkpLookup = null)
                        } else {
                            item
                        }
                    },
                )
            }
        }
        _state.update {
            it.copy(
                sources = finalSources,
                keysLoading = false,
                keysLoadedOnce = true,
                keysReady = total,
                keysTotal = total,
            )
        }
        startKeyboxSecurityResolution(finalSources)
    }

    /**
     * Completes evoker security levels in the background after the list is revealed: show locally
     * persisted results first, then download / parse the remaining entries one by one.
     *
     * This is deliberately outside the refreshKeys wait chain: a slow network never holds back the
     * first screen, and a failed lookup only removes that entry's loading badge.
     */
    private fun startKeyboxSecurityResolution(sources: List<SourceResult>) {
        keyboxSecurityJob?.cancel()
        val items = sources.flatMap { it.items }.filter {
            it.sourceId == KeyboxRepository.EVOKER_ID && it.downloadUrl != null
        }
        if (items.isEmpty()) {
            _state.update { it.copy(keyboxSecurity = emptyMap()) }
            return
        }
        val app = getApplication<Application>()
        keyboxSecurityJob = viewModelScope.launch {
            val stored = withContext(Dispatchers.IO) { KeyboxSecurityStore.load(app) }
            val fingerprints = items.associate { it.favoriteKey to keyboxSecurityFingerprint(it) }
            val initial = LinkedHashMap<String, KeyboxSecurityState>()
            val pending = ArrayList<KeyboxItem>()
            for (item in items) {
                val cached = stored[item.favoriteKey]
                if (cached != null && cached.fingerprint == fingerprints[item.favoriteKey]) {
                    initial[item.favoriteKey] = KeyboxSecurityState.Resolved(cached.level)
                } else {
                    initial[item.favoriteKey] = KeyboxSecurityState.Loading
                    pending.add(item)
                }
            }
            _state.update { it.copy(keyboxSecurity = initial) }
            if (pending.isEmpty()) return@launch
            val gate = Semaphore(KEYBOX_SECURITY_CONCURRENCY)
            coroutineScope {
                pending.forEach { item ->
                    launch {
                        gate.withPermit {
                            try {
                                val url = item.downloadUrl ?: return@withPermit
                                val bytes = withContext(Dispatchers.IO) { Http.getBytes(url) }
                                val meta = withContext(Dispatchers.IO) { KeyboxParser.parse(bytes) }
                                val record = KeyboxSecurityRecord(
                                    fingerprint = fingerprints[item.favoriteKey] ?: keyboxSecurityFingerprint(item),
                                    level = meta.securityLevel,
                                )
                                withContext(Dispatchers.IO) {
                                    KeyboxSecurityStore.update(app, item.favoriteKey, record)
                                }
                                _state.update {
                                    it.copy(
                                        keyboxSecurity = it.keyboxSecurity + (
                                            item.favoriteKey to KeyboxSecurityState.Resolved(record.level)
                                            ),
                                    )
                                }
                            } catch (t: CancellationException) {
                                throw t
                            } catch (t: Throwable) {
                                DiagLog.warn(
                                    "keybox",
                                    tr("Failed to resolve list security level for {0}: {1}: {2}", item.name, t.javaClass.simpleName, t.message),
                                )
                                _state.update {
                                    if (it.keyboxSecurity[item.favoriteKey] is KeyboxSecurityState.Loading) {
                                        it.copy(keyboxSecurity = it.keyboxSecurity - item.favoriteKey)
                                    } else {
                                        it
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- keybox auto-update

    private var keyboxSecurityJob: kotlinx.coroutines.Job? = null

    /** Refreshes the keybox module's keybox.xml: primary source first, fallback second, RKP first inside the pool. */
    fun runKeyboxAutoUpdate(manual: Boolean = false) {
        if (_state.value.keyboxUpdate.running) return
        val target = _state.value.targetPath
        if (target.isNullOrBlank()) {
            if (manual) {
                _state.update {
                    it.copy(
                        keyboxUpdate = it.keyboxUpdate.copy(lastOk = false, lastResult = tr("No target selected; choose a keybox target first")),
                        message = tr("No target selected; choose a keybox target first"),
                    )
                }
            }
            return
        }
        if (_state.value.root?.granted != true) {
            if (manual) {
                _state.update {
                    it.copy(
                        keyboxUpdate = it.keyboxUpdate.copy(lastOk = false, lastResult = tr("Root permission is required to update the keybox")),
                        message = tr("Root permission is required to update the keybox"),
                    )
                }
            }
            return
        }
        val settings = _settings.value
        val primary = settings.keyboxPrimarySource
        val fallback = settings.keyboxFallbackSource
        viewModelScope.launch {
            _state.update { it.copy(keyboxUpdate = it.keyboxUpdate.copy(running = true)) }
            val outcome = try {
                KeyboxAutoUpdater.run(getApplication(), target, primary, fallback)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                KeyboxAutoUpdater.Outcome(false, tr("Keybox update failed: {0}", t.message ?: t.javaClass.simpleName))
            }
            recordKeyboxUpdate(outcome.ok, outcome.message)
            DiagLog.info("keybox-update", outcome.message)
            _state.update {
                it.copy(
                    keyboxUpdate = it.keyboxUpdate.copy(running = false),
                    message = outcome.message,
                )
            }
            if (outcome.ok) loadCurrentKeybox(target)
        }
    }

    /** Persists a keybox update result and mirrors it into the in-memory screen state. */
    private fun recordKeyboxUpdate(ok: Boolean, message: String, at: Long = System.currentTimeMillis()) {
        KeyboxUpdateStore.record(getApplication(), at, ok, message)
        _state.update {
            it.copy(
                keyboxUpdate = it.keyboxUpdate.copy(
                    lastAttemptAt = at,
                    lastOk = ok,
                    lastResult = message,
                ),
            )
        }
    }

    /**
     * Runs the automatic keybox refresh when enabled and Root is available. Two triggers:
     * - the current keybox is expired (or inside its last 24h) — refresh immediately, the TTL
     *   does not hold this back because a dead keybox fails attestation right now;
     * - otherwise the regular 24h TTL since the last attempt.
     */
    private fun maybeAutoUpdateKeybox() {
        val settings = _settings.value
        if (!settings.keyboxAutoUpdate) return
        if (_state.value.root?.granted != true) return
        val now = System.currentTimeMillis()
        val expiry = _state.value.currentMeta?.earliestExpiry
        val expired = expiry != null && expiry <= now + EXPIRY_REFRESH_MARGIN_MS
        val age = now - _state.value.keyboxUpdate.lastAttemptAt
        if (!expired && age < KeyboxAutoUpdater.TTL_MS) return
        runKeyboxAutoUpdate(manual = false)
    }

    // ---------------------------------------------------------------- Install preview (stage A)

    /** Download + parse + validate; read-only, produces no device writes. */
    fun prepareInstall(item: KeyboxItem) {
        val url = item.downloadUrl
        if (url == null) {
            _state.update { it.copy(message = tr("{0} requires a CAPTCHA. Please open it in a browser", item.sourceTitle)) }
            return
        }
        if (_state.value.previewLoading || _state.value.install?.running == true) return
        val target = _state.value.targetPath
        if (target.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No replacement target selected. Choose a path on the Home screen first")) }
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(
                    previewLoading = true,
                    install = InstallUi(item.uid, item.name, tr("Downloading"), 0.02f, running = true),
                )
            }
            try {
                val bytes = Http.getBytes(url) { read, total ->
                    val fraction = if (total > 0) (read.toFloat() / total.toFloat()) * 0.9f else 0.02f
                    val label = if (total > 0) {
                        tr("Downloading {0}KB / {1}KB", read / 1024, total / 1024)
                    } else {
                        tr("Downloading {0}KB", read / 1024)
                    }
                    _state.update { state ->
                        state.install?.let {
                            state.copy(install = it.copy(phase = label, fraction = fraction.coerceIn(0.02f, 0.9f)))
                        } ?: state
                    }
                }
                val preview = buildPreview(
                    bytes = bytes,
                    origin = item.sourceTitle,
                    fileName = item.name.ifBlank { "keybox.xml" },
                    expectedSha256 = item.sha256,
                    item = item,
                    target = target,
                )
                pendingBytes = bytes.takeIf { preview.canConfirm }
                _state.update { it.copy(previewLoading = false, install = null, preview = preview) }
                DiagLog.info("preview", tr("Preview ready. Can confirm={0}, issues={1}", preview.canConfirm, preview.issues.size))
            } catch (t: Throwable) {
                DiagLog.error("preview", tr("Download failed"), t)
                _state.update {
                    it.copy(
                        previewLoading = false,
                        install = null,
                        message = tr("Download failed: {0}: {1}", t.javaClass.simpleName, t.message),
                    )
                }
            }
        }
    }

    /** Local import: the user picks an xml file, which also goes through the preview first. */
    fun prepareLocalImport(uri: Uri) {
        if (_state.value.previewLoading || _state.value.install?.running == true) return
        val target = _state.value.targetPath
        if (target.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No replacement target selected. Choose a path on the Home screen first")) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(previewLoading = true) }
            try {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = stream.read(chunk)
                            if (read < 0) break
                            total += read
                            if (total > MAX_IMPORT_BYTES) error(tr("File exceeds {0}MB", MAX_IMPORT_BYTES / 1024 / 1024))
                            buffer.write(chunk, 0, read)
                        }
                        buffer.toByteArray()
                    } ?: error(tr("Cannot read the selected file"))
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "keybox.xml"
                val preview = buildPreview(
                    bytes = bytes,
                    origin = tr("Local file"),
                    fileName = name,
                    expectedSha256 = null,
                    item = null,
                    target = target,
                )
                pendingBytes = bytes.takeIf { preview.canConfirm }
                _state.update { it.copy(previewLoading = false, preview = preview) }
            } catch (t: Throwable) {
                DiagLog.error("preview", tr("Local import failed"), t)
                _state.update {
                    it.copy(
                        previewLoading = false,
                        message = tr("Import failed: {0}: {1}", t.javaClass.simpleName, t.message),
                    )
                }
            }
        }
    }

    /**
     * Reusable pre-processing for stage A: parse bytes -> compare with the index hash -> summarise the preview and the issue list.
     * Any failed check is written into [InstallPreview.issues] so the UI blocks entering the confirm state.
     */
    private suspend fun buildPreview(
        bytes: ByteArray,
        origin: String,
        fileName: String,
        expectedSha256: String?,
        item: KeyboxItem?,
        target: String,
    ): InstallPreview {
        val meta = withContext(Dispatchers.IO) { KeyboxParser.parse(bytes) }
        val current = _state.value.currentMeta
        val currentSha = readCurrentSha(target)
        val issues = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (bytes.size > MAX_IMPORT_BYTES) issues += tr("File too large ({0}KB), beyond the acceptable range.", bytes.size / 1024)
        if (!meta.valid) issues += tr("Invalid structure: {0}", meta.error ?: tr("Unknown error"))
        if (expectedSha256.isNullOrBlank()) {
            warnings += tr("The source provided no checksum. Only structure and certificate checks were performed, so the download cannot be confirmed to match the index.")
        } else if (!expectedSha256.equals(meta.sha256, ignoreCase = true)) {
            issues += tr("SHA-256 does not match the source index (index {0}… / actual {1}…).", expectedSha256.take(16), meta.sha256.take(16))
        }
        if (current != null && current.deviceId != null && meta.deviceId != null &&
            current.deviceId != meta.deviceId
        ) {
            warnings += tr("DeviceID will change: {0} → {1}.", current.deviceId, meta.deviceId)
        }
        if (current != null && current.sha256.equals(meta.sha256, ignoreCase = true)) {
            warnings += tr("Content is identical to the existing file on the device; replacing it would change nothing.")
        }
        if (currentSha == null) {
            warnings += tr("The current file on the device cannot be read; a new file will be created on replacement.")
        }

        return InstallPreview(
            origin = origin,
            fileName = fileName,
            targetPath = target,
            meta = meta,
            expectedSha256 = expectedSha256,
            indexItem = item,
            currentMeta = current,
            currentSha = currentSha,
            issues = issues,
            warnings = warnings,
            sourceItemUid = item?.uid,
        )
    }

    private suspend fun readCurrentSha(path: String): String? {
        if (_state.value.root?.granted != true) return null
        // sensitive: reads the current keybox (secret content).
        val result = Shell.su("cat ${quotePath(path)} 2>/dev/null", sensitive = true)
        if (!result.ok || result.out.isEmpty()) return null
        return KeyboxMeta.sha256Hex(result.out.toByteArray(Charsets.UTF_8))
    }

    fun cancelPreview() {
        pendingBytes = null
        _state.update { it.copy(preview = null) }
        DiagLog.info("preview", tr("Preview cancelled by the user; nothing was written"))
    }

    /** `keybox<yyyyMMddHHmm>.xml` stamp for exports into the public Downloads directory. */
    private val exportStamp = java.text.SimpleDateFormat("yyyyMMddHHmm", java.util.Locale.US)

    /** Writes XML into the public Download directory; [nameFor] resolves collisions on the IO thread. */
    private fun writeXmlToDownloads(
        bytes: ByteArray,
        nameFor: (android.content.ContentResolver) -> String,
    ): Result<String> = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val fileName = nameFor(resolver)
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/xml")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            // Pending until fully written, so a crash cannot leave a half file behind.
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error(tr("Cannot create a file in the Download directory"))
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error(tr("Cannot write the file"))
            resolver.update(
                uri,
                android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null,
            )
        } catch (t: Throwable) {
            // Delete the pending entry so no orphan file is left in Downloads.
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        fileName
    }

    /** File names already present in the public Download directory (empty set when the query fails). */
    private fun downloadNames(resolver: android.content.ContentResolver): Set<String> {
        val existing = mutableSetOf<String>()
        runCatching {
            resolver.query(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf("${android.os.Environment.DIRECTORY_DOWNLOADS}/"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { existing += it }
                }
            }
        }
        return existing
    }

    /** Returns `base.xml`, or `base-2.xml` / `base-3.xml` ... when the name already exists in Download. */
    private fun uniqueDownloadName(resolver: android.content.ContentResolver, base: String): String {
        val existing = downloadNames(resolver)
        if ("$base.xml" !in existing) return "$base.xml"
        var index = 2
        while ("$base-$index.xml" in existing) index++
        return "$base-$index.xml"
    }

    /**
     * Saves the pending keybox into the public `Download` directory as `keybox<stamp>.xml`.
     *
     * Keybox material is secret: hand it out only on an explicit user action, never auto-write.
     * Written through MediaStore with IS_PENDING, so a failed write leaves no orphan file.
     */
    fun savePreviewToDownloads() {
        val bytes = pendingBytes
        if (bytes == null) {
            _state.update { it.copy(message = tr("Nothing is pending; open a keybox first")) }
            return
        }
        viewModelScope.launch {
            val stamp = synchronized(exportStamp) { exportStamp.format(java.util.Date()) }
            val outcome = withContext(Dispatchers.IO) {
                writeXmlToDownloads(bytes) { resolver -> uniqueDownloadName(resolver, "keybox$stamp") }
            }
            outcome.onSuccess { name ->
                DiagLog.info("preview", tr("Keybox exported to Download/{0} ({1}B)", name, bytes.size))
                _state.update { it.copy(message = tr("Saved to Download/{0}", name)) }
            }.onFailure { t ->
                DiagLog.warn("preview", tr("Export to Download failed: {0}", t.message))
                _state.update { it.copy(message = tr("Export failed: {0}", t.message ?: tr("Unknown error"))) }
            }
        }
    }

    /** Saves the keybox produced by RKP self-signing into the public Download directory. */
    fun saveRkpKeyboxToDownloads() {
        val result = _state.value.rkp.result
        val xml = result?.keyboxXml
        if (result?.success != true || xml.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No exportable keybox")) }
            return
        }
        val bytes = xml.toByteArray(Charsets.UTF_8)
        viewModelScope.launch {
            val stamp = com.minosuko.kitsunebox.ui.fileStampSeconds()
            val outcome = withContext(Dispatchers.IO) {
                writeXmlToDownloads(bytes) { resolver -> uniqueDownloadName(resolver, "rkp-keybox-$stamp") }
            }
            outcome.onSuccess { name ->
                DiagLog.info("rkp", tr("Keybox exported to Download/{0} ({1}B)", name, bytes.size))
                _state.update { it.copy(message = tr("Saved to Download/{0}", name)) }
            }.onFailure { t ->
                DiagLog.warn("rkp", tr("Export to Download failed: {0}", t.message))
                _state.update { it.copy(message = tr("Save failed: {0}", t.message ?: tr("Unknown error"))) }
            }
        }
    }

    /** Saves the keybox produced by the CDI_Leaf signer into the public Download directory. */
    fun saveRkpCdiKeyboxToDownloads() {
        val result = _state.value.rkpCdi.result
        val xml = result?.keyboxXml
        if (result?.success != true || xml.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No exportable keybox")) }
            return
        }
        val bytes = xml.toByteArray(Charsets.UTF_8)
        viewModelScope.launch {
            val stamp = com.minosuko.kitsunebox.ui.fileStampSeconds()
            val outcome = withContext(Dispatchers.IO) {
                writeXmlToDownloads(bytes) { resolver -> uniqueDownloadName(resolver, "rkp-cdi-keybox-$stamp") }
            }
            outcome.onSuccess { name ->
                DiagLog.info("cdi-signer", tr("Keybox exported to Download/{0} ({1}B)", name, bytes.size))
                _state.update { it.copy(message = tr("Saved to Download/{0}", name)) }
            }.onFailure { t ->
                DiagLog.warn("cdi-signer", tr("Export to Download failed: {0}", t.message))
                _state.update { it.copy(message = tr("Save failed: {0}", t.message ?: tr("Unknown error"))) }
            }
        }
    }

    /** Installs the keybox produced by the device RKP signer to the current target. */
    fun installRkpKeybox() = installSavedRkpKeybox(cdi = false)

    /** Installs the keybox produced by the CDI_Leaf seed signer to the current target. */
    fun installRkpCdiKeybox() = installSavedRkpKeybox(cdi = true)

    /**
     * Installs the saved keybox from a signer result to the current target. Goes through the same
     * backup-first installer as Keybox update and records the outcome there.
     */
    private fun installSavedRkpKeybox(cdi: Boolean) {
        if (_state.value.rkp.installProgress.running || _state.value.rkpCdi.installProgress.running) return
        if (_state.value.rkp.running || _state.value.rkpCdi.running) return
        val xml = if (cdi) {
            _state.value.rkpCdi.result?.takeIf { it.success }?.keyboxXml
        } else {
            _state.value.rkp.result?.takeIf { it.success }?.keyboxXml
        }
        if (xml.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No exportable keybox")) }
            return
        }
        val target = _state.value.targetPath
        if (target.isNullOrBlank()) {
            _state.update { it.copy(message = tr("No target selected; choose a keybox target first")) }
            return
        }
        viewModelScope.launch {
            updateRkpInstallProgress(cdi, running = true, phase = tr("Preparing to write"), fraction = 0.02f)
            val installed = try {
                KeyboxInstaller.install(target, xml.toByteArray(Charsets.UTF_8)) { progress ->
                    updateRkpInstallProgress(
                        cdi,
                        running = true,
                        phase = progress.phase,
                        fraction = 0.05f + progress.fraction * 0.85f,
                    )
                }
            } catch (cancelled: CancellationException) {
                updateRkpInstallProgress(cdi, running = false, phase = "", fraction = 1f)
                throw cancelled
            } catch (t: Throwable) {
                val errorMessage = tr("Keybox update failed: {0}", t.message ?: t.javaClass.simpleName)
                recordKeyboxUpdate(false, errorMessage)
                _state.update { it.copy(message = errorMessage) }
                updateRkpInstallProgress(cdi, running = false, phase = errorMessage, fraction = 1f)
                return@launch
            }
            updateRkpInstallProgress(
                cdi,
                running = false,
                phase = if (installed.success) tr("Done") else installed.title,
                fraction = 1f,
            )
            val rkpInstall = RkpInstallResult(
                success = installed.success,
                title = installed.title,
                detail = installed.detail,
                target = installed.target,
                backupPath = installed.backupPath,
            )
            sendRkpInstallToKeyboxUpdate(installed = rkpInstall, cdi = cdi)
            DiagLog.info(
                if (cdi) "cdi-signer" else "rkp",
                "install saved keybox ${if (installed.success) "ok" else "failed"} target=${installed.target}" +
                    " backup=${installed.backupPath ?: "-"}",
            )
            _state.update { current ->
                val updatedRkp = if (cdi) {
                    current.rkp
                } else {
                    current.rkp.copy(result = current.rkp.result?.copy(install = rkpInstall))
                }
                val updatedCdi = if (cdi) {
                    current.rkpCdi.copy(result = current.rkpCdi.result?.copy(install = rkpInstall))
                } else {
                    current.rkpCdi
                }
                current.copy(
                    rkp = updatedRkp,
                    rkpCdi = updatedCdi,
                    message = if (installed.success) tr("Keybox written to {0}", target) else installed.title,
                )
            }
            if (installed.success) loadCurrentKeybox(installed.target.ifBlank { target })
        }
    }

    private fun updateRkpInstallProgress(cdi: Boolean, running: Boolean, phase: String, fraction: Float) {
        val progress = RkpInstallUi(running = running, phase = phase, fraction = fraction)
        _state.update { current ->
            if (cdi) {
                current.copy(rkpCdi = current.rkpCdi.copy(installProgress = progress))
            } else {
                current.copy(rkp = current.rkp.copy(installProgress = progress))
            }
        }
    }

    /** Records a signer install in the Keybox update status and timestamp. */
    private fun sendRkpInstallToKeyboxUpdate(installed: RkpInstallResult?, cdi: Boolean) {
        if (installed == null) return
        val updateMessage = if (installed.success) {
            if (cdi) tr("Keybox updated: CDI_Leaf seed") else tr("Keybox updated: device RKP")
        } else {
            tr("Keybox update failed: {0}", installed.detail)
        }
        recordKeyboxUpdate(installed.success, updateMessage)
    }

    /** Stage B: only after user confirmation is anything written to disk; still goes through KeyboxInstaller's backup -> write -> verify -> rollback. */
    fun confirmPreview() {
        val preview = _state.value.preview ?: return
        val bytes = pendingBytes
        if (bytes == null) {
            _state.update { it.copy(message = tr("The preview has expired. Please select again")) }
            return
        }
        if (!preview.canConfirm) {
            _state.update { it.copy(message = tr("The preview failed validation and cannot be written")) }
            return
        }
        if (_state.value.install?.running == true) return

        _state.update { it.copy(preview = null) }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    install = InstallUi(
                        uid = preview.sourceItemUid ?: "local",
                        name = preview.fileName,
                        phase = tr("Preparing to write"),
                        fraction = 0.02f,
                        running = true,
                    ),
                )
            }
            try {
                val result = KeyboxInstaller.install(preview.targetPath, bytes) { progress ->
                    updateInstall(progress.phase, 0.05f + progress.fraction * 0.85f)
                }
                pendingBytes = null
                _state.update {
                    it.copy(
                        install = it.install?.copy(
                            running = false,
                            fraction = 1f,
                            phase = if (result.success) tr("Done") else result.title,
                            result = result,
                        ),
                        message = if (result.success) tr("Replacement complete") else result.title,
                    )
                }
                DiagLog.info("install", tr("Result {0}", result.title))
                scanModule(true)
                loadBackups()
            } catch (t: Throwable) {
                DiagLog.error("install", tr("Write error"), t)
                _state.update {
                    it.copy(
                        install = it.install?.copy(running = false, phase = tr("Failed: {0}", t.message), result = null),
                        message = tr("Failed: {0}: {1}", t.javaClass.simpleName, t.message),
                    )
                }
            }
        }
    }

    private fun updateInstall(phase: String, fraction: Float, running: Boolean = true) {
        _state.update { state ->
            state.install?.let { state.copy(install = it.copy(phase = phase, fraction = fraction, running = running)) } ?: state
        }
    }

    fun dismissInstall() {
        if (_state.value.install?.running == true) return
        _state.update { it.copy(install = null) }
    }

    // ---------------------------------------------------------------- Backup centre

    fun loadBackups() {
        if (_state.value.backupsLoading) return
        viewModelScope.launch { refreshBackups() }
    }

    suspend fun refreshBackups() {
        if (_state.value.backupsLoading) return
        _state.update { it.copy(backupsLoading = true) }
        val scan = BackupStore.scan(
            targetPath = _state.value.targetPath,
            savedTarget = _settings.value.savedTarget,
            rootAvailable = _state.value.root?.granted == true,
        )
        _state.update { it.copy(backups = scan, backupsLoading = false) }
    }

    fun restoreBackup(entry: BackupEntry) {
        if (_state.value.install?.running == true) return
        val target = _state.value.targetPath ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    install = InstallUi(
                        uid = entry.path,
                        name = entry.fileName,
                        phase = tr("Restore from backup"),
                        fraction = 0.02f,
                        running = true,
                    ),
                )
            }
            val result = BackupStore.restore(target, entry) { progress ->
                updateInstall(progress.phase, 0.05f + progress.fraction * 0.85f)
            }
            _state.update {
                it.copy(
                    install = it.install?.copy(
                        running = false,
                        fraction = 1f,
                        phase = if (result.success) tr("Restore complete") else result.title,
                        result = result,
                    ),
                    message = if (result.success) tr("Restored from backup") else result.title,
                )
            }
            loadCurrentKeybox(target)
            refreshBackups()
            checkModuleLoad()
        }
    }

    fun deleteBackups(entries: List<BackupEntry>) {
        if (entries.isEmpty()) return
        viewModelScope.launch {
            val (removed, failures) = BackupStore.delete(entries)
            refreshBackups()
            _state.update {
                it.copy(
                    message = if (failures.isEmpty()) {
                        tr("Deleted {0} backups", removed)
                    } else {
                        tr("Deleted {0}, {1} failed: {2}", removed, failures.size, failures.first())
                    },
                )
            }
        }
    }

    /** Deletes every backup listed in the Backup centre (used by the destructive "Clean all" action). */
    fun deleteAllBackups() {
        val entries = _state.value.backups?.entries.orEmpty()
        if (entries.isEmpty()) {
            _state.update { it.copy(message = tr("No backups to clean up")) }
            return
        }
        viewModelScope.launch {
            val (removed, failures) = BackupStore.delete(entries)
            refreshBackups()
            _state.update {
                it.copy(
                    message = if (failures.isEmpty()) {
                        tr("Deleted {0} backups", removed)
                    } else {
                        tr("Deleted {0}, {1} failed: {2}", removed, failures.size, failures.first())
                    },
                )
            }
        }
    }

    fun pruneBackups() {
        val entries = _state.value.backups?.entries.orEmpty()
        if (entries.isEmpty()) {
            _state.update { it.copy(message = tr("No backups to clean up")) }
            return
        }
        val keep = _settings.value.keepBackups
        viewModelScope.launch {
            val (removed, kept, failures) = BackupStore.prune(entries, keep)
            refreshBackups()
            _state.update {
                it.copy(
                    message = if (removed == 0) {
                        tr("There are no more than {0} backups; cleanup is unnecessary", keep)
                    } else if (failures.isEmpty()) {
                        tr("Cleaned up {0}, kept the latest {1}", removed, kept)
                    } else {
                        tr("Cleaned up {0}, {1} failed", removed, failures.size)
                    },
                )
            }
        }
    }

    // ---------------------------------------------------------------- Module load state

    fun checkModuleLoad() {
        // Wait until the Root check finishes (root is still null before that, which would be
        // misreported as "root permission not granted"); refreshAll triggers checkModuleLoad afterwards.
        if (_state.value.rootChecking || _state.value.moduleLoadChecking) return
        viewModelScope.launch {
            _state.update { it.copy(moduleLoadChecking = true) }
            val status = ModuleLoadChecker.check(_state.value.root)
            _state.update { it.copy(moduleLoad = status, moduleLoadChecking = false) }
        }
    }

    // ---------------------------------------------------------------- Key attestation

    /** Called only on cold start or when the user manually taps "Re-check"; switching away to background does not trigger it. */
    /** Minimum duration of the attestation spinner: avoids a jarring flash when the check is instant. */
    private suspend fun awaitMinSpin(startedAt: Long) {
        val elapsed = System.currentTimeMillis() - startedAt
        if (elapsed < MIN_ATTEST_SPIN_MS) kotlinx.coroutines.delay(MIN_ATTEST_SPIN_MS - elapsed)
    }

    fun runAttestation() {
        if (_state.value.attestationRunning) return
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            _state.update { it.copy(attestationRunning = true) }

            // Revocation list: cache first, bundled snapshot next. A stale list is still used for
            // the verdict (flagged as expired in the result); only fetch online when no list exists
            // at all, and refuse the verdict if that fetch fails.
            var snapshot = withContext(Dispatchers.IO) { RevocationStore.load(getApplication()) }
            if (snapshot == null) {
                val refreshed = try {
                    withContext(Dispatchers.IO) { RevocationStore.fetch(getApplication()) }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (failure: Throwable) {
                    DiagLog.warn(
                        "attest",
                        tr("Automatic revocation-list update failed: {0}", failure.message ?: failure.javaClass.simpleName),
                    )
                    null
                }
                if (refreshed != null) {
                    snapshot = refreshed
                    _state.update {
                        it.copy(revocationAt = refreshed.fetchedAt, revocationCount = refreshed.count)
                    }
                } else {
                    awaitMinSpin(started)
                    _state.update {
                        it.copy(
                            attestationRunning = false,
                            attestation = null,
                            revocationAt = 0L,
                            revocationCount = 0,
                            revocationBlocked = true,
                            message = tr("No revocation list yet; fetch the latest list before checking"),
                        )
                    }
                    DiagLog.warn("attest", tr("Revocation list missing; check refused"))
                    return@launch
                }
            }

            val timeoutMs = _settings.value.attestationTimeoutSec * 1000L
            val result = AttestationChecker.check(getApplication(), timeoutMs)
            // Keep the spinner visible for at least MIN_ATTEST_SPIN_MS so the state change reads as a real check.
            awaitMinSpin(started)
            _state.update {
                it.copy(
                    attestation = result,
                    attestationRunning = false,
                    revocationBlocked = false,
                    revocationAt = result.revocationAt ?: snapshot.fetchedAt,
                    revocationCount = result.revocationCount ?: snapshot.count,
                )
            }
        }
    }

    /** Read the locally cached metadata (update time / entry count), without going online. */
    fun refreshRevocationInfo() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                RevocationStore.load(getApplication())
            }
            _state.update {
                it.copy(
                    revocationAt = snapshot?.fetchedAt ?: 0L,
                    revocationCount = snapshot?.count ?: 0,
                )
            }
        }
    }

    private var revocationJob: kotlinx.coroutines.Job? = null

    /**
     * Manually fetch the latest revocation list (the "Get latest" action on the settings / attestation page).
     * Accesses Google servers, which may need a VPN on domestic networks; on failure the existing cache is kept; cancellable.
     */
    fun refreshRevocationList() {
        if (_state.value.revocationUpdating) return
        revocationJob = viewModelScope.launch {
            _state.update { it.copy(revocationUpdating = true) }
            try {
                val snapshot = withContext(Dispatchers.IO) { RevocationStore.fetch(getApplication()) }
                _state.update {
                    it.copy(
                        revocationAt = snapshot.fetchedAt,
                        revocationCount = snapshot.count,
                        revocationBlocked = false,
                        message = tr("Revocation list updated: {0} entries", snapshot.count),
                    )
                }
                // The list changed (or a stale-block was lifted); recompute the conclusion either way.
                runAttestation()
            } catch (t: kotlinx.coroutines.CancellationException) {
                // User cancelled actively: no error, no state change.
                throw t
            } catch (t: Throwable) {
                _state.update {
                    it.copy(message = tr("Fetch failed: {0} (existing cache kept)", t.message ?: tr("Network unavailable")))
                }
            } finally {
                _state.update { it.copy(revocationUpdating = false) }
            }
        }
    }

    /** Cancel an in-progress revocation-list fetch. */
    fun cancelRevocationRefresh() {
        revocationJob?.cancel()
        revocationJob = null
        _state.update { it.copy(revocationUpdating = false) }
    }

    // ---------------------------------------------------------------- dex2oat compile

    /** The app list changes rarely; a 5-minute cache avoids re-listing on every screen visit. */
    private var dexoptAppsLoadedAt = 0L
    private var dexoptRescanRequested = false

    fun loadDexoptApps(force: Boolean = false) {
        if (_state.value.dexopt.loadingApps) {
            if (force) dexoptRescanRequested = true
            return
        }
        val cached = _state.value.dexopt.apps
        val fresh = cached.isNotEmpty() &&
            System.currentTimeMillis() - dexoptAppsLoadedAt < 5 * 60_000L
        if (!force && fresh) return
        viewModelScope.launch {
            _state.update { it.copy(dexopt = it.dexopt.copy(loadingApps = true, error = null)) }
            val apps = withContext(Dispatchers.IO) {
                runCatching { listDexoptApps(getApplication(), includeSystem = true) }
            }
            if (apps.isSuccess) dexoptAppsLoadedAt = System.currentTimeMillis()
            _state.update { state ->
                val list = apps.getOrNull().orEmpty()
                state.copy(
                    dexopt = state.dexopt.copy(
                        apps = list,
                        loadingApps = false,
                        error = apps.exceptionOrNull()?.let { tr("Failed to read app list: {0}", it.message) },
                    ),
                )
            }
            if (dexoptRescanRequested) {
                dexoptRescanRequested = false
                loadDexoptApps(force = true)
            }
        }
    }

    fun setDexoptScope(scope: DexoptScope) {
        _state.update { it.copy(dexopt = it.dexopt.copy(scope = scope)) }
        persistDexoptPrefs()
    }

    fun setDexoptMode(mode: DexoptMode) {
        _state.update { it.copy(dexopt = it.dexopt.copy(mode = mode)) }
        persistDexoptPrefs()
    }

    fun setDexoptThreads(threads: DexoptThreads) {
        _state.update { it.copy(dexopt = it.dexopt.copy(threads = threads)) }
        persistDexoptPrefs()
    }

    private fun persistDexoptPrefs() {
        val d = _state.value.dexopt
        DexoptPrefs.save(getApplication(), d.scope, d.mode, d.threads)
    }

    fun startDexopt() {
        val ui = _state.value.dexopt
        if (ui.runtime.running) return
        if (_state.value.root?.granted != true) {
            _state.update { it.copy(message = tr("dex2oat requires Root permission")) }
            return
        }
        val packages = ui.scopedApps.map { it.packageName }
        if (packages.isEmpty()) {
            _state.update { it.copy(message = tr("No apps to compile")) }
            return
        }
        val labels = ui.scopedApps.associate { it.packageName to it.label }
        val job = DexoptJob(
            id = System.currentTimeMillis().toString(),
            packages = packages,
            labels = labels,
            mode = ui.mode.name,
            threads = ui.threads.value,
            scope = ui.scope.name,
        )
        DexoptService.start(getApplication())
        DexoptRunner.start(getApplication(), job)
        _state.update { it.copy(dexopt = it.dexopt.copy(savedJob = job, error = null)) }
    }

    fun pauseDexopt() {
        DexoptRunner.cancel(getApplication())
        _state.update { it.copy(dexopt = it.dexopt.copy(savedJob = DexoptStore.load(getApplication()))) }
    }

    /**
     * Accessibility keep-alive auto-enable: enabled manually the first time; afterwards, if the system disables it and Root is available,
     * it is re-enabled directly by writing to Settings.Secure as Root, so the user does not have to go into settings again.
     */
    fun autoEnableAccessibility() {
        if (_state.value.root?.granted != true) return
        // Respect the user's choice: when disabled the app never touches the secure settings on its own.
        if (!_settings.value.autoRestoreAccessibility) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val component = "${app.packageName}/com.minosuko.kitsunebox.core.KeepAliveService"
            val current = withContext(Dispatchers.IO) {
                Settings.Secure.getString(
                    app.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
            }
            if (current.split(':').any { it.trim() == component }) return@launch
            val merged = if (current.isBlank()) component else "$current:$component"
            // shQuote instead of raw quotes: the merged list can contain characters that would
            // otherwise break out of the quoting.
            val result = Shell.su(
                "settings put secure enabled_accessibility_services ${quotePath(merged)} && " +
                    "settings put secure accessibility_enabled 1",
            )
            if (result.ok) {
                DiagLog.info("accessibility", tr("Accessibility keep-alive enabled automatically with Root"))
            } else {
                DiagLog.warn("accessibility", tr("Failed to enable accessibility automatically: {0}", result.brief()))
            }
        }
    }

    /** Resume the previously interrupted task (runs only the packages not yet finished). */
    fun resumeDexopt() {
        val job = DexoptStore.load(getApplication()) ?: return
        if (job.remaining().isEmpty()) {
            _state.update { it.copy(message = tr("The previous task is already complete")) }
            return
        }
        if (_state.value.root?.granted != true) {
            _state.update { it.copy(message = tr("dex2oat requires Root permission")) }
            return
        }
        DexoptService.start(getApplication())
        DexoptRunner.start(getApplication(), job.copy(status = "running"))
        _state.update { it.copy(dexopt = it.dexopt.copy(savedJob = job)) }
    }

    fun clearDexoptJob() {
        DexoptStore.clear(getApplication())
        _state.update { it.copy(dexopt = it.dexopt.copy(savedJob = null)) }
    }

    // ---------------------------------------------------------------- Module download

    /** Resolves the enabled index-source ids: the user's selection, or all sources when nothing was chosen yet. */
    private fun enabledCatalogSources(): Set<String> {
        val saved = _settings.value.catalogSources
        return if (saved.isEmpty()) ModuleCatalogStore.ALL_SOURCE_IDS else saved
    }

    /** Persists which index sources are enabled (used by the "Index source" subtab). */
    fun setCatalogSourceEnabled(id: String, enabled: Boolean) {
        val current = _settings.value.catalogSources
        val next = if (current.isEmpty()) ModuleCatalogStore.ALL_SOURCE_IDS else current
        val updated = if (enabled) next + id else next - id
        val settings = _settings.value.copy(catalogSources = updated)
        settingsStore.save(settings)
        _settings.value = settings
    }

    /** Whether an index source is enabled; a source with an unknown id counts as enabled. */
    fun isCatalogSourceEnabled(id: String): Boolean {
        val saved = _settings.value.catalogSources
        if (saved.isEmpty()) return true
        return id in saved
    }

    /** Force a refresh of the index using only the currently enabled sources. */
    fun refreshCatalogIndex() {
        loadCatalog(force = true)
    }

    /**
     * Runs on every app open: refresh the Module Repo index online — but only when the cached copy
     * is older than [AUTO_REFRESH_TTL_MS], so a quick app re-open costs zero HTTP requests. Release
     * lookups stay on their 6-hour cache (`forceReleases = false`); the manual refresh button still
     * forces both.
     */
    fun autoRefreshCatalog() {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { ModuleCatalogStore.loadIndex(getApplication()) }
            if (!ModuleCatalogStore.isIndexStale(cached, AUTO_REFRESH_TTL_MS)) return@launch
            loadCatalog(force = true, forceReleases = false)
        }
    }

    /** Same TTL-gated refresh for the built-in repo's own index.json. */
    fun autoRefreshBuiltInIndex() {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { ModuleCatalogStore.loadBuiltInIndex(getApplication()) }
            if (!ModuleCatalogStore.isIndexStale(cached, AUTO_REFRESH_TTL_MS)) return@launch
            refreshBuiltInIndex()
        }
    }

    /** Fill the built-in repo (the project's own modules/index.json) from its cached GitHub copy or the bundled asset. */
    fun loadBuiltInIndex() {
        if (_state.value.builtIn.loadingIndex) return
        viewModelScope.launch {
            val local = withContext(Dispatchers.IO) { ModuleCatalogStore.loadBuiltInIndex(getApplication()) }
            // Seed the built-in repo's release metadata from the local cache so downloads are available
            // immediately (and offline); refreshBuiltInReleases() updates it online.
            val cached = withContext(Dispatchers.IO) { ModuleCatalogStore.loadReleases(getApplication()) }
            _state.update {
                it.copy(builtIn = it.builtIn.copy(index = local.index, indexAt = local.fetchedAt, releases = cached))
            }
            // Now that the module list is in state, resolve the Release assets that power the Download
            // button (calling it before the index is loaded would find no repos and silently skip).
            refreshBuiltInReleases()
        }
    }

    /** Manually update the built-in repo from the project's modules/index.json on GitHub; never touches the other repos' catalog. */
    fun refreshBuiltInIndex() {
        if (_state.value.builtIn.loadingIndex) return
        viewModelScope.launch {
            _state.update { it.copy(builtIn = it.builtIn.copy(loadingIndex = true)) }
            val refreshed = withContext(Dispatchers.IO) {
                runCatching { ModuleCatalogStore.refreshBuiltInIndex(getApplication()) }
            }
            _state.update { state ->
                val result = refreshed.getOrNull()
                state.copy(
                    builtIn = state.builtIn.copy(
                        index = result?.index ?: state.builtIn.index,
                        indexAt = result?.fetchedAt ?: state.builtIn.indexAt,
                        loadingIndex = false,
                    ),
                )
            }
            refreshBuiltInReleases(manual = true)
        }
    }

    /**
     * Built-in repo: ensure the GitHub Release metadata for the built-in modules' repos is loaded so the
     * Download button works. Built-in modules carry no direct zipUrl (they come from the project's
     * modules/index.json), so their package is the Release asset resolved by repo. Results are stored in
     * the built-in repo's own state and merged with any previously known releases (never clobbering the
     * main catalog's data).
     */
    fun refreshBuiltInReleases(manual: Boolean = false) {
        val repos = _state.value.builtIn.index.modules
            .filter { it.zipUrl == null && it.repo.isNotBlank() }
            .map { it.repo }
            .distinct()
        if (repos.isEmpty()) return
        viewModelScope.launch {
            val merged = withContext(Dispatchers.IO) {
                runCatching {
                    ModuleCatalogStore.refreshReleases(getApplication(), repos, force = manual)
                }
            }.getOrNull().orEmpty()
            _state.update { state ->
                state.copy(
                    builtIn = state.builtIn.copy(
                        // Merge so a partial / rate-limited response never drops already-known releases.
                        releases = state.builtIn.releases + merged,
                    ),
                )
            }
        }
    }

    /**
     * Fill the page from the bundled/cached index; [force] also updates the index online, and
     * [forceReleases] (default: same as [force]) re-queries every repo's latest release instead of
     * using the 6-hour cache.
     */
    fun loadCatalog(force: Boolean = false, forceReleases: Boolean = force) {
        if (_state.value.catalog.loadingIndex || _state.value.catalog.loadingReleases) return
        viewModelScope.launch {
            val enabled = enabledCatalogSources()
            val local = withContext(Dispatchers.IO) { ModuleCatalogStore.loadIndex(getApplication()) }
            _state.update {
                it.copy(
                    catalog = it.catalog.copy(
                        index = local.index,
                        indexSource = local.source,
                        indexAt = local.fetchedAt,
                        // Bundled/cached index is ready immediately, so categories can be entered directly without auto-refreshing online
                        indexReady = true,
                    ),
                )
            }
            if (force) {
                // Only manual refresh updates the index online; on failure silently keep the bundled/cached copy without popping up errors like "failed to connect".
                _state.update { it.copy(catalog = it.catalog.copy(loadingIndex = true)) }
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching { ModuleCatalogStore.refreshIndex(getApplication(), enabled) }
                }
                _state.update { state ->
                    val result = refreshed.getOrNull()
                    state.copy(
                        catalog = state.catalog.copy(
                            index = result?.index ?: state.catalog.index,
                            indexSource = result?.source ?: state.catalog.indexSource,
                            indexAt = result?.fetchedAt ?: state.catalog.indexAt,
                            loadingIndex = false,
                        ),
                    )
                }
            }
            fetchCatalogReleases(forceReleases)
            refreshCatalogFiles()
        }
    }

    private var catalogSearchJob: kotlinx.coroutines.Job? = null

    /** Online module search (magiskmodule.com): queries the directory server-side with the keyword + page. */
    fun searchOnlineModules(query: String, force: Boolean = false) {
        val q = query.trim()
        val current = _state.value.catalog
        if (!force && current.searchQuery == q && (q.isEmpty() || current.searching || current.searchDone)) return
        catalogSearchJob?.cancel()
        _state.update {
            it.copy(
                catalog = it.catalog.copy(
                    searchQuery = q,
                    searching = q.isNotEmpty(),
                    searchDone = false,
                    searchResults = emptyList(),
                    searchPage = 1,
                    searchHasMore = false,
                    searchPageFailed = false,
                ),
            )
        }
        if (q.isEmpty()) return
        catalogSearchJob = viewModelScope.launch {
            val source = ModuleCatalogStore.INDEX_SOURCES
                .firstOrNull { it.format == com.minosuko.kitsunebox.core.ModuleCatalogStore.SourceFormat.MAGISKMODULE }
            if (source != null) {
                val page = try {
                    withContext(Dispatchers.IO) {
                        ModuleCatalogStore.searchMagiskModule(source, q, 1)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                if (page.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            catalog = it.catalog.copy(
                                searchResults = page.distinctBy { it.id },
                                searching = false,
                                searchDone = true,
                                searchPage = 1,
                                searchHasMore = true,
                            ),
                        )
                    }
                    return@launch
                }
            }
            // Fall back to filtering the local / cached index when the server-side search fails.
            val needle = q.lowercase()
            val results = _state.value.catalog.index.modules
                .filter {
                    it.name.lowercase().contains(needle) ||
                        it.id.lowercase().contains(needle) ||
                        it.category.lowercase().contains(needle) ||
                        it.description?.lowercase()?.contains(needle) == true
                }
                .sortedBy { it.name.lowercase() }
            _state.update {
                it.copy(
                    catalog = it.catalog.copy(
                        searchResults = results,
                        searching = false,
                        searchDone = true,
                        searchPage = 1,
                        searchHasMore = false,
                    ),
                )
            }
        }
    }

    /** Loads the next server-side search page and appends it to the current results ("Load more"). */
    fun searchMoreResults(expectedQuery: String) {
        val state = _state.value
        val q = state.catalog.searchQuery
        if (q.isEmpty() || q != expectedQuery || state.catalog.searching || !state.catalog.searchHasMore) return
        val nextPage = state.catalog.searchPage + 1
        _state.update { it.copy(catalog = it.catalog.copy(searching = true, searchPageFailed = false)) }
        catalogSearchJob = viewModelScope.launch {
            val source = ModuleCatalogStore.INDEX_SOURCES
                .firstOrNull { it.format == com.minosuko.kitsunebox.core.ModuleCatalogStore.SourceFormat.MAGISKMODULE }
            val more = try {
                if (source != null) withContext(Dispatchers.IO) {
                    ModuleCatalogStore.searchMagiskModule(source, q, nextPage)
                } else emptyList()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _state.update {
                    it.copy(
                        catalog = it.catalog.copy(searching = false, searchPageFailed = true),
                        message = tr("Could not load more modules: {0}", failure.message ?: tr("Network unavailable")),
                    )
                }
                return@launch
            }
            // "Stop when there is nothing in the next page": only continue while the newly fetched
            // page actually brings unseen modules. A server that repeats the same items on pages past
            // the end (or returns an empty page) would otherwise make auto-load loop forever.
            val currentIds = state.catalog.searchResults.map { it.id }.toSet()
            val fresh = more.distinctBy { it.id }.filterNot { currentIds.contains(it.id) }
            _state.update {
                it.copy(
                    catalog = it.catalog.copy(
                        searchResults = it.catalog.searchResults + fresh,
                        searching = false,
                        searchDone = true,
                        searchPage = nextPage,
                        searchHasMore = fresh.isNotEmpty(),
                    ),
                )
            }
        }
    }

    private suspend fun fetchCatalogReleases(force: Boolean) {
        // MMRL modules carry their own direct link and version, so no GitHub Release lookup is needed; only old-format modules are queried.
        val repos = _state.value.catalog.index.modules
            .filter { it.zipUrl == null && it.repo.isNotBlank() }
            .map { it.repo }
        if (repos.isEmpty()) return
        _state.update {
            it.copy(
                catalog = it.catalog.copy(
                    loadingReleases = true,
                    releaseChecked = 0,
                    releaseTotal = repos.size,
                ),
            )
        }
        val cached = withContext(Dispatchers.IO) { ModuleCatalogStore.loadReleases(getApplication()) }
        _state.update { it.copy(catalog = it.catalog.copy(releases = cached)) }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                ModuleCatalogStore.refreshReleases(getApplication(), repos, force) { done, total ->
                    _state.update { state ->
                        state.copy(
                            catalog = state.catalog.copy(
                                releaseChecked = done,
                                releaseTotal = total,
                                releases = ModuleCatalogStore.loadReleases(getApplication()),
                            ),
                        )
                    }
                }
            }
        }
        _state.update { state ->
            state.copy(
                catalog = state.catalog.copy(
                    loadingReleases = false,
                    releases = result.getOrNull() ?: state.catalog.releases,
                    // Version lookup failures are silent (keep cache / show "temporarily unavailable"), with no network error copy.
                ),
            )
        }
    }

    fun refreshCatalogFiles() {
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { CatalogDownloadStore.list(getApplication()) }
            _state.update { it.copy(catalog = it.catalog.copy(files = files)) }
        }
    }

    /** Download a module / manager installer package into the app private directory; supports cancel and live progress. */
    fun downloadCatalogModule(module: CatalogModule) {
        val id = module.id
        if (_state.value.catalog.downloading.containsKey(id)) return
        // MMRL modules use the direct link from the index; old-format modules use the GitHub Release asset.
        val directUrl = module.zipUrl
        val release = if (directUrl == null) {
            // Built-in repo modules live in the project's own index; their release metadata is stored in
            // the built-in repo state, so fall back to it when the merged catalog has no entry.
            _state.value.catalog.releases[module.repo] ?: _state.value.builtIn.releases[module.repo]
        } else null
        val asset = release?.asset
        if (directUrl == null && asset == null) {
            // No download URL yet (release metadata still loading or the source has no asset). Tell the
            // user instead of failing silently, and kick off a metadata refresh so a retry can succeed.
            _state.update {
                it.copy(message = tr("Download link is not ready yet. Pull to refresh, then try again."))
            }
            if (release == null && module.repo.isNotBlank()) refreshBuiltInReleases()
            return
        }
        val url = directUrl ?: asset!!.url
        val totalBytes = if (directUrl != null) module.size else asset!!.size
        val fileName = if (directUrl != null) {
            CatalogDownloadStore.fileName(id, module.version ?: "", "${module.name}.zip")
        } else {
            CatalogDownloadStore.fileName(id, release!!.tag, asset!!.name)
        }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            _state.update { state ->
                state.copy(
                    catalog = state.catalog.copy(
                        downloading = state.catalog.downloading + (
                            id to DownloadProgress(fileName, 0, totalBytes, 0f)
                        ),
                    ),
                )
            }
            try {
                // magiskmodule.com links are HTML "download ready" pages, not binary files. Resolve the
                // real ZIP/APK URL first, otherwise we would save the HTML page as a corrupt ".zip".
                val resolvedUrl = Http.resolveModuleDownloadUrl(url)
                val bytes = Http.getBytes(resolvedUrl, maxBytes = MODULE_DOWNLOAD_MAX_BYTES) { read, total ->
                    val fraction = if (total > 0) read.toFloat() / total.toFloat() else 0f
                    _state.update { state ->
                        val current = state.catalog.downloading[id] ?: return@update state
                        state.copy(
                            catalog = state.catalog.copy(
                                downloading = state.catalog.downloading + (
                                    id to current.copy(read = read, total = total, fraction = fraction)
                                ),
                            ),
                        )
                    }
                }
                if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                    throw DownloadCancelledException()
                }
                // Validate before saving: a short/error/plain-HTML response saved as `.zip` is what
                // makes "downloaded module zip always corrupted". Reject it here and keep the failure
                // visible instead of writing a broken file that only fails much later at install time.
                if (!Http.isValidZip(bytes)) {
                    throw java.io.IOException(tr("The download is not a valid ZIP archive (the server returned an HTML page or an incomplete file). Please try again or use another source."))
                }
                if (totalBytes > 0 && bytes.size.toLong() != totalBytes) {
                    DiagLog.warn(
                        "catalog",
                        tr("Download size mismatch for {0}: expected {1} bytes, got {2} bytes", fileName, totalBytes, bytes.size),
                    )
                }
                val saved = CatalogDownloadStore.save(getApplication(), fileName, bytes)
                // An APK is an app, not a flashable module: hand it straight to the system installer.
                val isApk = withContext(Dispatchers.IO) { Http.looksLikeApk(saved) }
                _state.update { state ->
                    state.copy(
                        catalog = state.catalog.copy(
                            downloading = state.catalog.downloading - id,
                            files = CatalogDownloadStore.list(getApplication()),
                        ),
                        message = tr("Downloaded {0}", fileName),
                    )
                }
                if (isApk) installApk(saved.absolutePath)
            } catch (t: DownloadCancelledException) {
                _state.update { state ->
                    state.copy(catalog = state.catalog.copy(downloading = state.catalog.downloading - id))
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
                _state.update { state ->
                    state.copy(catalog = state.catalog.copy(downloading = state.catalog.downloading - id))
                }
            } catch (t: Throwable) {
                DiagLog.error("catalog", tr("Failed to download {0}", id), t)
                _state.update { state ->
                    state.copy(
                        catalog = state.catalog.copy(downloading = state.catalog.downloading - id),
                        message = tr("Download failed: {0}: {1}", t.javaClass.simpleName, t.message),
                    )
                }
            } finally {
                val self = kotlinx.coroutines.currentCoroutineContext().job
                catalogJobs.remove(id, self)
            }
        }
        catalogJobs[id] = job
        job.start()
    }

    fun cancelCatalogDownload(id: String) {
        val job = catalogJobs.remove(id) ?: return
        job.cancel()
        _state.update { state ->
            state.copy(catalog = state.catalog.copy(downloading = state.catalog.downloading - id))
        }
    }

    fun deleteCatalogFile(file: CatalogDownload) {
        if (CatalogDownloadStore.delete(file.path)) {
            _state.update { state ->
                state.copy(
                    catalog = state.catalog.copy(files = CatalogDownloadStore.list(getApplication())),
                    message = tr("Deleted {0}", file.name),
                )
            }
        } else {
            _state.update { it.copy(message = tr("Delete failed: {0}", file.name)) }
        }
    }

    fun clearCatalogFiles() {
        val count = CatalogDownloadStore.clear(getApplication())
        _state.update { state ->
            state.copy(
                catalog = state.catalog.copy(files = CatalogDownloadStore.list(getApplication())),
                message = tr("Cleared {0} files", count),
            )
        }
    }

    // ---------------------------------------------------------------- Module update check

    /** Lists only the locally downloaded zips: no network, no module scan; refresh when entering the page. */
    fun refreshDownloadedFiles() {
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { ModuleDownloadStore.list(getApplication()) }
            _state.update { state ->
                state.copy(moduleUpdates = state.moduleUpdates.copy(files = files))
            }
        }
    }

    /**
     * Resolves a single installed module by id directly from root, independent of whether the Manage
     * Module tab has ever been visited. Used by the WebUI route: the catalog's "Open Web" entry used to
     * render a blank page because `manageModules.modules` is only populated by the Manage Module screen.
     */
    suspend fun findInstalledModule(id: String): InstalledModule? {
        val modules = ModuleUpdateChecker.scan(_state.value.root?.granted == true).first
        return modules.firstOrNull { it.id == id }
    }

    /**
     * Reconciles the freshly scanned module ids against the persisted "known" set. A module id that
     * appears for the first time was just installed and needs a reboot to activate, so we flag it as
     * awaiting reboot. The very first scan ever (empty known set) establishes the baseline without
     * flagging anything.
     */
    private fun reconcileAwaitingReboot(scanned: List<InstalledModule>): List<InstalledModule> {
        val settings = _settings.value
        val scannedIds = scanned.map { it.id }.toSet()
        val known = settings.knownModuleIds
        val newlyInstalled = if (known.isEmpty()) emptySet() else scannedIds - known
        val awaiting = (settings.awaitingRebootIds + newlyInstalled) intersect scannedIds
        val bootId = currentBootId()
        if (newlyInstalled.isNotEmpty() || known != scannedIds || settings.awaitingRebootIds != awaiting ||
            settings.awaitingRebootBootId != bootId
        ) {
            updateSettings {
                it.copy(
                    knownModuleIds = scannedIds,
                    awaitingRebootIds = awaiting,
                    awaitingRebootBootId = bootId,
                )
            }
        }
        return scanned.map { it.copy(awaitingReboot = it.id in awaiting) }
    }

    /** Manage Module: scan the installed module list (reads module.prop files under /data/adb/modules as root). */
    fun refreshInstalledModules() {
        if (_state.value.manageModules.loading) return
        viewModelScope.launch {
            _state.update { it.copy(manageModules = it.manageModules.copy(loading = true, error = null)) }
            val (modules, scanError) = ModuleUpdateChecker.scan(_state.value.root?.granted == true)
            val reconciled = if (scanError == null) reconcileAwaitingReboot(modules) else modules
            _state.update { state ->
                state.copy(
                    manageModules = state.manageModules.copy(
                        modules = reconciled,
                        loading = false,
                        error = scanError,
                    ),
                )
            }
        }
    }

    /** Marks a module (by id) as installed-but-waiting-for-reboot after a successful flash. */
    fun markAwaitingReboot(moduleId: String) {
        if (moduleId.isBlank()) return
        updateSettings {
            it.copy(
                awaitingRebootIds = it.awaitingRebootIds + moduleId,
                awaitingRebootBootId = currentBootId(),
            )
        }
        refreshInstalledModules()
    }

    /** Manage Module: enable (remove the `disable` marker) or disable (create it) an installed module. */
    fun setModuleEnabled(module: InstalledModule, enabled: Boolean) {
        val dir = module.propPath.substringBeforeLast('/')
        val disableFile = "$dir/disable"
        viewModelScope.launch {
            val script = if (enabled) {
                "rm -f ${shQuote(disableFile)}"
            } else {
                "touch ${shQuote(disableFile)}"
            }
            val result = Shell.su(script)
            val message = when {
                !result.ok -> tr("Failed to update module state: {0}", result.brief())
                enabled -> tr("Module enabled")
                else -> tr("Module disabled")
            }
            _state.update { it.copy(message = message) }
            refreshInstalledModules()
        }
    }

    /**
     * Manage Module: mark a module for removal. Like Magisk / KernelSU / APatch we only create a
     * `remove` marker now — the module disappears after the next reboot and can still be restored
     * before then. Nothing is deleted from disk until reboot.
     */
    fun removeModule(module: InstalledModule) {
        val dir = module.propPath.substringBeforeLast('/')
        viewModelScope.launch {
            val result = Shell.su("touch ${shQuote("$dir/remove")}")
            val message = if (result.ok) {
                tr("Module removal pending — it will be removed after reboot. You can still restore it.")
            } else {
                tr("Failed to mark module for removal: {0}", result.brief())
            }
            _state.update { it.copy(message = message) }
            refreshInstalledModules()
        }
    }

    /** Manage Module: undo a pending removal by deleting the `remove` marker (before reboot). */
    fun restoreModule(module: InstalledModule) {
        val dir = module.propPath.substringBeforeLast('/')
        viewModelScope.launch {
            val result = Shell.su("rm -f ${shQuote("$dir/remove")}")
            val message = if (result.ok) tr("Module restored") else tr("Failed to restore module: {0}", result.brief())
            _state.update { it.copy(message = message) }
            refreshInstalledModules()
        }
    }

    /**
     * Manage Module: run a module's `action.sh` / `action.lua` with the standard root environment.
     * Output is streamed into the same live log the installer uses, so tapping Action opens a log
     * screen that shows each line as it runs (Magisk / KernelSU style).
     */
    fun runModuleAction(module: InstalledModule) {
        val action = module.actionPath ?: return
        val dir = module.propPath.substringBeforeLast('/')
        viewModelScope.launch {
            _state.update {
                it.copy(
                    message = tr("Running action for {0}…", module.name),
                    installLogActive = true,
                    installLog = listOf(
                        com.minosuko.kitsunebox.core.ModuleInstaller.LogLine(tr("Running action for {0}…", module.name)),
                    ),
                )
            }
            val script =
                "MODID=${shQuote(module.id)}; MODDIR=${shQuote(dir)}; MODPATH=${shQuote(dir)};" +
                    "NVBASE=/data/adb; APATCH=false; KSU=false; MAGISK=true;" +
                    "ASH_STANDALONE=1; export MODID MODDIR MODPATH NVBASE APATCH KSU MAGISK ASH_STANDALONE;" +
                    "cd ${shQuote(dir)}; sh ${shQuote(action)} 2>&1"
            val result = Shell.suLive(script, 60_000) { line ->
                _state.update { it.copy(installLog = it.installLog + com.minosuko.kitsunebox.core.ModuleInstaller.LogLine(line)) }
            }
            val message = if (result.ok) {
                tr("Action completed for {0}", module.name)
            } else {
                tr("Action failed for {0}: {1}", module.name, result.brief())
            }
            _state.update {
                it.copy(
                    message = message,
                    installLog = it.installLog + com.minosuko.kitsunebox.core.ModuleInstaller.LogLine(message, error = !result.ok),
                    installLogActive = false,
                )
            }
        }
    }

    /** Signature of the installed module list that produced the current update results. */
    private var moduleUpdateSignature: String? = null

    fun loadModuleUpdates(manual: Boolean = false) {
        if (_state.value.moduleUpdates.loading) return
        viewModelScope.launch { checkModuleUpdates(manual) }
    }

    private suspend fun checkModuleUpdates(manual: Boolean) {
        _state.update {
            it.copy(moduleUpdates = it.moduleUpdates.copy(loading = true, error = null, checked = 0, total = 0))
        }
        val (modules, scanError) = ModuleUpdateChecker.scan(_state.value.root?.granted == true)
        if (scanError != null) {
            _state.update {
                it.copy(
                    moduleUpdates = it.moduleUpdates.copy(
                        items = emptyList(), loading = false, error = scanError,
                        files = ModuleDownloadStore.list(getApplication()),
                    ),
                )
            }
            return
        }
        val signature = modules.sortedBy { it.id }.joinToString("\n") { module ->
            "${module.id}|${module.version.orEmpty()}|${module.versionCode ?: ""}|${module.updateJson.orEmpty()}"
        }
        // Automatic refreshes only hit the update sources again when the installed module list
        // (ids / versions / update URLs) changed; rechecking every pull-to-refresh took too long.
        // The manual "Check for updates" button still forces a full recheck.
        if (!manual && signature == moduleUpdateSignature && _state.value.moduleUpdates.items.isNotEmpty()) {
            _state.update {
                it.copy(
                    moduleUpdates = it.moduleUpdates.copy(
                        loading = false,
                        error = null,
                        files = ModuleDownloadStore.list(getApplication()),
                    ),
                )
            }
            return
        }
        // Put the scanned module names into the list first: while versions are being compared these labels are blurred library-style,
        // then all at once they are replaced with the results, so the user sees "each module is being checked".
        _state.update {
            it.copy(
                moduleUpdates = it.moduleUpdates.copy(
                    items = modules
                        .sortedWith(
                            compareByDescending<com.minosuko.kitsunebox.core.InstalledModule> {
                                if (it.updateJson.isNullOrBlank()) 0 else 1
                            }.thenBy { it.name.lowercase() },
                        )
                        .map { ModuleUpdateItem(it) },
                    total = modules.size,
                    checked = 0,
                ),
            )
        }
        val items = ModuleUpdateChecker.check(getApplication(), modules, manual) { done, total ->
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(checked = done, total = total),
                )
            }
        }
        moduleUpdateSignature = signature
        _state.update {
            it.copy(
                moduleUpdates = it.moduleUpdates.copy(
                    items = items,
                    loading = false,
                    checkedAt = System.currentTimeMillis(),
                    files = ModuleDownloadStore.list(getApplication()),
                ),
            )
        }
    }

    /** In-flight Jobs stored by module id; the IO thread also reads the cancel collection, so a concurrent container is used. */
    private val downloadJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val catalogJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** Download a zip into the app private directory; the UI shows live progress. */
    fun downloadModuleUpdate(item: ModuleUpdateItem) {
        val url = item.zipUrl ?: return
        val id = item.module.id
        if (_state.value.moduleUpdates.downloading.containsKey(id)) return
        val fileName = ModuleDownloadStore.safeFileName(id, item.latestVersion)
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(
                        downloading = state.moduleUpdates.downloading + (
                            id to DownloadProgress(fileName, 0, -1, 0f)
                        ),
                    ),
                )
            }
            try {
                // Some updateJson zipUrls also point at HTML download pages; resolve to the real file first.
                val resolvedUrl = Http.resolveModuleDownloadUrl(url)
                val bytes = Http.getBytes(resolvedUrl, maxBytes = MODULE_DOWNLOAD_MAX_BYTES) { read, total ->
                        val fraction = if (total > 0) read.toFloat() / total.toFloat() else 0f
                        _state.update { state ->
                            val current = state.moduleUpdates.downloading[id] ?: return@update state
                            state.copy(
                                moduleUpdates = state.moduleUpdates.copy(
                                    downloading = state.moduleUpdates.downloading + (
                                        id to current.copy(read = read, total = total, fraction = fraction)
                                    ),
                                ),
                            )
                        }
                    }
                // Check once more between the cancel point and writing to disk, so a half-written file is not left in the directory at the moment of cancel.
                if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                    throw DownloadCancelledException()
                }
                if (!Http.isValidZip(bytes)) {
                    throw java.io.IOException(tr("The download is not a valid ZIP archive (the server returned an HTML page or an incomplete file). Please try again or use another source."))
                }
                val saved = ModuleDownloadStore.save(getApplication(), fileName, bytes)
                _state.update { state ->
                    state.copy(
                        moduleUpdates = state.moduleUpdates.copy(
                            downloading = state.moduleUpdates.downloading - id,
                            files = ModuleDownloadStore.list(getApplication()),
                        ),
                        message = tr("Downloaded {0}", fileName),
                    )
                }
                // Auto-install: an update is downloaded only to be flashed, so flash it right away
                // and clean the temporary zip afterwards (kept on failure for a manual retry).
                if (_state.value.root?.granted == true) {
                    // Auto-install: flash right away. The temporary zip is cleaned by
                    // installModuleUpdate after a successful flash (deleting it here would race
                    // with the installer still staging the file).
                    installModuleUpdate(DownloadedModule(saved.name, saved.absolutePath, saved.length(), System.currentTimeMillis()))
                }
            } catch (t: DownloadCancelledException) {
                _state.update { state ->
                    state.copy(
                        moduleUpdates = state.moduleUpdates.copy(
                            downloading = state.moduleUpdates.downloading - id,
                        ),
                    )
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
                _state.update { state ->
                    state.copy(
                        moduleUpdates = state.moduleUpdates.copy(
                            downloading = state.moduleUpdates.downloading - id,
                        ),
                    )
                }
            } catch (t: Throwable) {
                DiagLog.error("update", tr("Failed to download {0}", id), t)
                _state.update { state ->
                    state.copy(
                        moduleUpdates = state.moduleUpdates.copy(
                            downloading = state.moduleUpdates.downloading - id,
                        ),
                        message = tr("Download failed: {0}: {1}", t.javaClass.simpleName, t.message),
                    )
                }
            } finally {
                // Remove only itself: if the user cancels and immediately re-downloads, the old coroutine's finally must not delete the new Job.
                val self = kotlinx.coroutines.currentCoroutineContext().job
                downloadJobs.remove(id, self)
            }
        }
        // LAZY: put the Job into the table before starting it, so the table state read at any point inside the coroutine is complete.
        downloadJobs[id] = job
        job.start()
    }

    /** User taps "Cancel download": mark the cancellation and cancel the coroutine so getBytes disconnects and writes nothing to disk. */
    fun cancelModuleDownload(id: String) {
        if (!downloadJobs.containsKey(id)) return
        val job = downloadJobs.remove(id)
        job?.cancel()
        _state.update { state ->
            state.copy(
                moduleUpdates = state.moduleUpdates.copy(
                    downloading = state.moduleUpdates.downloading - id,
                ),
                message = tr("Download cancelled"),
            )
        }
    }

    /** Flash a local module zip (already copied to a writable path) into /data/adb/modules (requires Root). */
    /**
     * Installs a downloaded package from the repo cards. APKs are installed as an **app** (silent
     * root `pm install`) and never open the module install log; only real module zips flash through
     * the module installer, with [onModuleLog] opening the live log screen.
     */
    fun installModuleZip(path: String, onModuleLog: () -> Unit = {}) {
        if (_state.value.installingModule) return
        viewModelScope.launch {
            // A downloaded package may be an Android app (APK) rather than a flashable module zip:
            // route those to the system package installer instead of the root module installer.
            val apk = withContext(Dispatchers.IO) { Http.looksLikeApk(java.io.File(path)) }
            if (apk) {
                installApk(path)
                return@launch
            }
            onModuleLog()
            _state.update {
                it.copy(
                    installingModule = true,
                    installLogActive = true,
                    installLog = listOf(com.minosuko.kitsunebox.core.ModuleInstaller.LogLine(tr("Installing {0}", path.substringAfterLast('/')))),
                )
            }
            val result = runCatching {
                ModuleInstaller.install(getApplication(), path, _state.value.root?.manager) { line ->
                    _state.update { it.copy(installLog = it.installLog + line) }
                }
            }.getOrElse { t ->
                ModuleInstaller.Result(false, null, null, false, tr("Install failed: {0}", t.message))
            }
            // Only modules staged under modules_update actually need a reboot; a first-time flash
            // lands directly in /data/adb/modules and is live immediately (hotload), so no
            // "Awaiting reboot" badge for those.
            if (result.ok && result.rebootRequired) result.moduleId?.let { markAwaitingReboot(it) }
            // Refresh the module scan and the installed-module list right away so the new module
            // shows up on Home / Manage Module without waiting for the next manual refresh.
            if (result.ok) {
                scanModule(_state.value.root?.granted == true)
                refreshInstalledModules()
            }
            _state.update {
                it.copy(installingModule = false, installLogActive = false, message = result.message)
            }
        }
    }

    /**
     * Installs a downloaded APK **silently with root**: `pm install -r` through the persistent root
     * shell, exactly like an `adb install`. No `REQUEST_INSTALL_PACKAGES` permission and no
     * "install unknown apps" user flow are involved. If root is unavailable or the package manager
     * rejects the install (e.g. a downgrade, or an OEM installer restriction), it falls back to
     * opening the system installer UI, which needs no special permission either.
     */
    private fun installApk(path: String) {
        viewModelScope.launch {
            _state.update { it.copy(message = tr("Installing app {0}", path.substringAfterLast('/'))) }
            val result = withContext(Dispatchers.IO) {
                runCatching { Shell.su("pm install -r ${quotePath(path)}", 180_000L) }
            }.getOrNull()
            if (result != null && result.ok && result.out.contains("Success", ignoreCase = true)) {
                DiagLog.info("catalog", tr("Installed app {0} via root pm install", path.substringAfterLast('/')))
                _state.update { it.copy(message = tr("App installed: {0}", path.substringAfterLast('/'))) }
                return@launch
            }
            val reason = result?.let { (it.err.ifBlank { it.out }).trim().take(140) }.orEmpty()
            DiagLog.warn("catalog", tr("Root pm install failed for {0}: {1}", path.substringAfterLast('/'), reason))
            _state.update {
                it.copy(message = tr("Root install failed ({0}); opening the system installer", reason.ifBlank { "no root" }))
            }
            launchAppInstall(path)
        }
    }

    /**
     * Fallback: sends a downloaded APK to the system package installer through a FileProvider
     * content URI (the app-private download dir is not directly readable by the installer).
     * `ACTION_VIEW` with the package-archive MIME type needs no install-package permission.
     */
    private fun launchAppInstall(path: String) {
        val context = getApplication<Application>()
        runCatching {
            val file = java.io.File(path)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK,
                )
            context.startActivity(intent)
            _state.update { it.copy(message = tr("Installing app {0}", file.name)) }
        }.onFailure { t ->
            DiagLog.error("catalog", tr("Cannot install APK {0}", path), t)
            _state.update { it.copy(message = tr("Cannot install APK: {0}", t.message)) }
        }
    }

    // ---------------------------------------------------------------- in-app self-update

    /**
     * Checks this project's latest GitHub release and compares it with the running build.
     * [manual] checks surface failures as a message; automatic checks stay silent (DiagLog only).
     */
    fun checkAppUpdate(manual: Boolean = false) {
        if (_state.value.appUpdate.checking || _state.value.appUpdate.downloading) return
        viewModelScope.launch {
            _state.update { it.copy(appUpdate = it.appUpdate.copy(checking = true, checkingError = null)) }
            try {
                val json = JSONObject(
                    com.minosuko.kitsunebox.data.GitHubReleases.get(getApplication(), AppUpdateChecker.REPO, manual),
                )
                val release = AppUpdateChecker.parseRelease(json)
                val tag = release.version
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                var apkSize = 0L
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url")
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }
                val newer = AppUpdateChecker.isNewer(BuildConfig.VERSION_NAME, tag)
                val available = newer && !apkUrl.isNullOrBlank()
                _state.update {
                    it.copy(
                        appUpdate = it.appUpdate.copy(
                            checking = false,
                            available = available,
                            latestVersion = tag.ifBlank { null },
                            releaseUrl = release.htmlUrl,
                            notes = release.notes,
                            publishedAt = release.publishedAt,
                            apkUrl = apkUrl,
                            apkSize = apkSize,
                            checkingError = null,
                        ),
                    )
                }
                if (!manual && _settings.value.autoCheckUpdate) {
                    AppUpdateChecker.startupUpdate(BuildConfig.VERSION_NAME, release)?.let { prompt ->
                        _state.update { it.copy(startupUpdate = prompt) }
                    }
                }
                DiagLog.info(
                    "update",
                    tr("App update check: running {0}, latest {1}, update {2}", BuildConfig.VERSION_NAME, tag, if (available) "available" else "not needed"),
                )
            } catch (t: kotlinx.coroutines.CancellationException) {
                throw t
            } catch (t: Throwable) {
                DiagLog.warn("update", tr("App update check failed: {0}", t.message))
                _state.update {
                    it.copy(
                        appUpdate = it.appUpdate.copy(
                            checking = false,
                            checkingError = if (manual) (t.message ?: t.javaClass.simpleName) else null,
                        ),
                    )
                }
                if (manual) {
                    _state.update { it.copy(message = tr("Update check failed: {0}", t.message ?: tr("Network unavailable"))) }
                }
            }
        }
    }

    /**
     * Downloads the latest release APK and installs it through the shared APK path (silent root
     * `pm install`, falling back to the system installer). Progress is reported in [AppUpdateUi].
     */
    fun downloadAndInstallAppUpdate() {
        val update = _state.value.appUpdate
        val url = update.apkUrl ?: return
        if (update.downloading || update.checking) return
        viewModelScope.launch {
            _state.update { it.copy(appUpdate = it.appUpdate.copy(downloading = true, progress = 0f)) }
            try {
                val bytes = Http.getBytes(url, maxBytes = MODULE_DOWNLOAD_MAX_BYTES) { read, total ->
                    val fraction = if (total > 0) (read.toFloat() / total.toFloat()) else 0f
                    _state.update { it.copy(appUpdate = it.appUpdate.copy(progress = fraction)) }
                }
                val apkName = "KitsuneBox-${update.latestVersion ?: BuildConfig.VERSION_NAME}.apk"
                val file = withContext(Dispatchers.IO) {
                    val dir = java.io.File(getApplication<Application>().filesDir, "app-updates").apply { mkdirs() }
                    java.io.File(dir, apkName).apply { writeBytes(bytes) }
                }
                if (!withContext(Dispatchers.IO) { Http.looksLikeApk(file) }) {
                    file.delete()
                    throw IllegalStateException(tr("The downloaded file is not a valid APK"))
                }
                DiagLog.info("update", tr("App update downloaded: {0} ({1}B)", apkName, bytes.size))
                _state.update { it.copy(appUpdate = it.appUpdate.copy(downloading = false, progress = 1f)) }
                installApk(file.absolutePath)
            } catch (t: kotlinx.coroutines.CancellationException) {
                _state.update { it.copy(appUpdate = it.appUpdate.copy(downloading = false, progress = 0f)) }
                throw t
            } catch (t: Throwable) {
                DiagLog.warn("update", tr("App update download failed: {0}", t.message))
                _state.update {
                    it.copy(
                        appUpdate = it.appUpdate.copy(downloading = false, progress = 0f),
                        message = tr("Update download failed: {0}", t.message ?: tr("Network unavailable")),
                    )
                }
            }
        }
    }

    /** Flash a downloaded module zip into /data/adb/modules (requires Root). */
    fun installModuleUpdate(file: DownloadedModule) {
        val moduleId = file.name.substringBeforeLast('.').replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        if (_state.value.moduleUpdates.installingId != null) return
        viewModelScope.launch {
            // Some releases ship an APK instead of a flashable zip: route those to the app installer.
            if (withContext(Dispatchers.IO) { Http.looksLikeApk(java.io.File(file.path)) }) {
                installApk(file.path)
                return@launch
            }
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(installingId = moduleId),
                    installLogActive = true,
                    installLog = listOf(com.minosuko.kitsunebox.core.ModuleInstaller.LogLine(tr("Installing {0}", file.name))),
                )
            }
            val result = runCatching {
                ModuleInstaller.install(getApplication(), file.path, _state.value.root?.manager) { line ->
                    _state.update { state -> state.copy(installLog = state.installLog + line) }
                }
            }.getOrElse { t ->
                ModuleInstaller.Result(false, null, null, false, tr("Install failed: {0}", t.message))
            }
            // Hotload-aware: only flag the reboot badge when the module was staged under
            // modules_update (an in-place update of an active module). First-time flashes are
            // live immediately and never get the badge.
            if (result.ok && result.rebootRequired) result.moduleId?.let { markAwaitingReboot(it) }
            // Cleanup: the update was flashed, the temporary zip is no longer needed. Kept on
            // failure so the user can retry from the Downloads screen.
            if (result.ok) {
                withContext(Dispatchers.IO) { ModuleDownloadStore.delete(file.path) }
                _state.update { state ->
                    state.copy(
                        moduleUpdates = state.moduleUpdates.copy(
                            files = ModuleDownloadStore.list(getApplication()),
                        ),
                    )
                }
                // Refresh the module scan and the installed-module list right away so the updated
                // module's status is current without waiting for the next manual refresh.
                scanModule(_state.value.root?.granted == true)
                refreshInstalledModules()
                // Re-run the update check so the freshly flashed version leaves the update list.
                loadModuleUpdates()
            }
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(
                        installingId = null,
                        installMessage = result.message,
                    ),
                    installLogActive = false,
                )
            }
        }
    }

    /** Clears the live install log (e.g. when the install-log screen is closed or a new install begins). */
    fun clearInstallLog() {
        _state.update { it.copy(installLog = emptyList(), installLogActive = false) }
    }

    /** Reboots the device through the root shell (used from the install log screen). */
    fun rebootDevice() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Shell.su("reboot", 30_000L) } }
            if (result.getOrNull()?.ok != true) {
                _state.update { it.copy(message = tr("Reboot failed: {0}", result.exceptionOrNull()?.message ?: "no root")) }
            }
        }
    }

    /** The install result message is read by ModuleUpdateScreen and then cleared. */
    fun consumeModuleInstallMessage() {
        _state.update { state ->
            state.copy(moduleUpdates = state.moduleUpdates.copy(installMessage = null))
        }
    }

    fun deleteDownloaded(file: DownloadedModule) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { ModuleDownloadStore.delete(file.path) }
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(
                        files = ModuleDownloadStore.list(getApplication()),
                    ),
                    message = if (ok) tr("Deleted {0}", file.name) else tr("Delete failed"),
                )
            }
        }
    }

    fun clearDownloaded() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) { ModuleDownloadStore.clear(getApplication()) }
            _state.update { state ->
                state.copy(
                    moduleUpdates = state.moduleUpdates.copy(
                        files = ModuleDownloadStore.list(getApplication()),
                    ),
                    message = tr("Cleared {0} temporary files", count),
                )
            }
        }
    }

    // ---------------------------------------------------------------- Cleanup (Settings)

    /** Computes the cleanup footprints off the main thread and hands them to the Settings screen. */
    fun loadCleanupItems(onLoaded: (List<CleanupItem>) -> Unit) {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { computeCleanupItems(getApplication()) }
            onLoaded(items)
        }
    }

    /** Cleans one item by id, reports the result via the global toast, and returns fresh footprints. */
    fun runCleanup(id: String, onDone: (List<CleanupItem>) -> Unit) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val result = withContext(Dispatchers.IO) { runCatching { performCleanup(context, id) } }
            val message = result.getOrNull()
                ?: tr("Cleanup failed: {0}", result.exceptionOrNull()?.message ?: "unknown")
            _state.update { it.copy(message = message) }
            val items = withContext(Dispatchers.IO) { computeCleanupItems(context) }
            onDone(items)
        }
    }

    private fun performCleanup(context: Context, id: String): String = when (id) {
        "module-downloads" -> {
            val n = ModuleDownloadStore.clear(context)
            _state.update { s ->
                s.copy(moduleUpdates = s.moduleUpdates.copy(files = ModuleDownloadStore.list(context)))
            }
            tr("Cleared {0} temporary files", n)
        }
        "catalog-downloads" -> tr("Cleaned {0} downloaded packages", CatalogDownloadStore.clear(context))
        "catalog-cache" -> {
            ModuleCatalogStore.clearCache(context)
            tr("Module list cache cleared")
        }
        "github-cache" -> {
            com.minosuko.kitsunebox.data.GitHubReleases.clearCache(context)
            tr("GitHub release cache cleared")
        }
        "pif-cache" -> {
            pifCache().clear()
            tr("PIF Google cache cleared")
        }
        "rkp-cache" -> {
            KeyboxRepository.clearBrandCache()
            tr("RKP device-source cache cleared")
        }
        "revocation" -> {
            RevocationStore.clear(context)
            tr("Revocation list cleared")
        }
        "crash" -> {
            CrashStore.clear(context)
            tr("Crash report cleared")
        }
        "dexopt-reports" -> {
            DexoptReportStore.clear(context)
            tr("dex2oat reports cleared")
        }
        else -> throw IllegalArgumentException("unknown cleanup item: $id")
    }

    private fun computeCleanupItems(context: Context): List<CleanupItem> {
        val moduleZips = ModuleDownloadStore.list(context)
        val catalogZips = CatalogDownloadStore.list(context)
        val catalogCache = ModuleCatalogStore.cacheSize(context)
        val githubCache = com.minosuko.kitsunebox.data.GitHubReleases.cacheSize(context)
        val pifEntries = pifCache().entryCount()
        val rkpEntries = KeyboxRepository.brandCacheSize
        val revocationBytes = RevocationStore.cachedSize(context)
        val crashBytes = CrashStore.size(context)
        val dexoptBytes = DexoptReportStore.size(context)
        return listOf(
            CleanupItem(
                "module-downloads",
                tr("Temporary update files"),
                cleanupDetail(moduleZips.size, moduleZips.sumOf { it.size }),
                moduleZips.isNotEmpty(),
            ),
            CleanupItem(
                "catalog-downloads",
                tr("Downloaded module packages"),
                cleanupDetail(catalogZips.size, catalogZips.sumOf { it.size }),
                catalogZips.isNotEmpty(),
            ),
            CleanupItem(
                "catalog-cache",
                tr("Module list cache"),
                bytesLabel(catalogCache),
                catalogCache > 0,
            ),
            CleanupItem(
                "github-cache",
                tr("GitHub release cache"),
                bytesLabel(githubCache),
                githubCache > 0,
            ),
            CleanupItem(
                "pif-cache",
                tr("PIF Google cache"),
                tr("{0} entries", pifEntries),
                pifEntries > 0,
            ),
            CleanupItem(
                "rkp-cache",
                tr("RKP device-source cache"),
                tr("{0} entries", rkpEntries),
                rkpEntries > 0,
            ),
            CleanupItem(
                "revocation",
                tr("Revocation list cache"),
                bytesLabel(revocationBytes),
                revocationBytes > 0,
            ),
            CleanupItem(
                "crash",
                tr("Crash reports"),
                bytesLabel(crashBytes),
                crashBytes > 0,
            ),
            CleanupItem(
                "dexopt-reports",
                tr("dex2oat reports"),
                bytesLabel(dexoptBytes),
                dexoptBytes > 0,
            ),
        )
    }

    /** "3 items · 12.4 MB" for multi-file stores, "Nothing to clean" when empty. */
    private fun cleanupDetail(count: Int, bytes: Long): String =
        if (count > 0) tr("{0} items · {1}", count, bytesLabel(bytes)) else tr("Nothing to clean")

    private fun bytesLabel(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    // ---------------------------------------------------------------- Settings

    fun setDarkMode(mode: DarkMode) = updateSettings { it.copy(darkMode = mode) }
    fun setAmoledDark(enabled: Boolean) = updateSettings { it.copy(amoledDark = enabled) }

    fun setKeyboxAutoUpdate(enabled: Boolean) {
        updateSettings { it.copy(keyboxAutoUpdate = enabled) }
        val app = getApplication<Application>()
        if (enabled) KeyboxUpdateScheduler.enable(app) else KeyboxUpdateScheduler.cancel(app)
    }

    /** Selects the primary keybox source; if it equals the fallback the two swap automatically. */
    fun setKeyboxPrimarySource(id: String) = updateSettings {
        if (id == it.keyboxFallbackSource) {
            it.copy(keyboxPrimarySource = id, keyboxFallbackSource = it.keyboxPrimarySource)
        } else {
            it.copy(keyboxPrimarySource = id)
        }
    }

    /** Selects the fallback keybox source; if it equals the primary the two swap automatically. */
    fun setKeyboxFallbackSource(id: String) = updateSettings {
        if (id == it.keyboxPrimarySource) {
            it.copy(keyboxFallbackSource = id, keyboxPrimarySource = it.keyboxFallbackSource)
        } else {
            it.copy(keyboxFallbackSource = id)
        }
    }

    /**
     * Switches the in-app language. Stored labels that were generated with [tr] (root info,
     * module status, backup scan, attestation result) are refreshed so the whole UI follows.
     */
    fun setLanguage(language: AppLanguage) {
        I18n.setLanguage(getApplication(), language)
        loadBackups()
        checkModuleLoad()
        refreshRevocationInfo()
        if (_state.value.attestation != null && !_state.value.attestationRunning) {
            runAttestation()
        }
        viewModelScope.launch { refreshAll() }
    }

    fun setMonet(enabled: Boolean) = updateSettings { it.copy(monet = enabled) }
    fun setAppearanceStyle(style: AppearanceStyle) = updateSettings { it.copy(appearanceStyle = style) }
    fun setPaletteAlgorithm(algorithm: PaletteAlgorithm) = updateSettings { it.copy(paletteAlgorithm = algorithm) }
    fun setTopBarStyle(style: TopBarStyle) = updateSettings { it.copy(topBarStyle = style) }
    fun setSerifTitles(enabled: Boolean) = updateSettings { it.copy(serifTitles = enabled) }
    fun setLegacyFullLiquidGlass(enabled: Boolean) = updateSettings { it.copy(legacyFullLiquidGlass = enabled) }
    fun setPowerSaver(enabled: Boolean) = updateSettings { it.copy(powerSaver = enabled) }
    fun setReduceMotion(enabled: Boolean) = updateSettings { it.copy(reduceMotion = enabled) }
    fun setScrollBlur(enabled: Boolean) = updateSettings { it.copy(scrollBlur = enabled) }

    private fun rkpBusy(): Boolean {
        val current = _state.value
        return current.rkp.running || current.rkpCdi.running ||
            current.rkp.installProgress.running || current.rkpCdi.installProgress.running
    }

    fun setRkpProtocol(protocol: RkpProtocol) {
        if (rkpBusy()) return
        _state.update { it.copy(rkp = it.rkp.copy(protocol = protocol)) }
    }

    fun setRkpAutoOverwrite(enabled: Boolean) {
        if (rkpBusy()) return
        updateSettings { it.copy(rkpAutoOverwrite = enabled) }
        _state.update { it.copy(rkp = it.rkp.copy(autoOverwrite = enabled)) }
    }

    /**
     * Duck's RKP signing runs in a separate `duckd` process; the generated result stays in memory.
     * Whether to overwrite the current keybox is an explicit opt-in, and overwriting still goes
     * through the normal backup / verification / rollback install flow.
     */
    fun runRkpSelfSign() {
        if (rkpBusy()) return
        val protocol = _state.value.rkp.protocol
        val auto = _settings.value.rkpAutoOverwrite
        _state.update {
            it.copy(rkp = it.rkp.copy(running = true, result = null, log = ""))
        }
        viewModelScope.launch {
            val result = try {
                RkpSelfSign.sign(
                    context = getApplication(),
                    protocol = protocol,
                    autoOverwrite = auto,
                    installTarget = _state.value.targetPath,
                    onLog = { text ->
                        _state.update { current ->
                            if (current.rkp.running) {
                                current.copy(rkp = current.rkp.copy(log = text))
                            } else {
                                current
                            }
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                val liveLog = _state.value.rkp.log
                val errorLine = "unexpected error: ${t.javaClass.simpleName}"
                RkpRunResult(
                    success = false,
                    protocol = protocol.wire,
                    error = tr("Self-signing threw an exception: {0}", t.message ?: t.javaClass.simpleName),
                    errorCode = "unexpected_error",
                    log = if (liveLog.isBlank()) errorLine else "$liveLog\n$errorLine",
                )
            }
            _state.update {
                it.copy(
                    rkp = it.rkp.copy(
                        running = false,
                        result = result,
                        protocol = protocol,
                        autoOverwrite = auto,
                        log = result.log,
                    ),
                )
            }
            DiagLog.info(
                "rkp",
                tr(
                    "RKP self-sign finished: success={0} protocol={1} attempts={2} errorCode={3} install={4} generated={5}",
                    result.success,
                    result.protocol ?: protocol.wire,
                    result.attempts.size,
                    result.errorCode ?: "-",
                    result.install?.success?.toString() ?: "-",
                    result.keyboxXml != null,
                ),
            )
            result.install?.let { sendRkpInstallToKeyboxUpdate(it, cdi = false) }
            val installedTarget = result.install?.target ?: _state.value.targetPath
            if (result.install?.success == true && installedTarget != null) {
                runCatching { loadCurrentKeybox(installedTarget) }
            }
        }
    }

    /** Validates and stores a CDI_Leaf seed encrypted with Android Keystore. */
    fun saveRkpSeed(input: String): Boolean {
        if (rkpBusy()) return false
        val seedHex = RkpCdiSign.normalizeSeed(input)
        if (seedHex == null) {
            _state.update {
                it.copy(message = tr("Invalid CDI_Leaf seed: enter 32 bytes as 64 hex characters or base64"))
            }
            return false
        }
        return try {
            rkpSeedStore.saveSeed(seedHex)
            _state.update {
                it.copy(
                    rkpCdi = it.rkpCdi.copy(seedSaved = true, result = null, log = ""),
                    message = tr("CDI_Leaf seed saved (encrypted)"),
                )
            }
            true
        } catch (t: Throwable) {
            DiagLog.warn("cdi-signer", tr("Failed to save CDI_Leaf seed: {0}", t.javaClass.simpleName))
            _state.update {
                it.copy(message = tr("Failed to save CDI_Leaf seed: {0}", t.message ?: t.javaClass.simpleName))
            }
            false
        }
    }

    fun clearRkpSeed() {
        if (rkpBusy()) return
        rkpSeedStore.clear()
        _state.update {
            it.copy(
                rkpCdi = it.rkpCdi.copy(seedSaved = false, result = null, log = ""),
                message = tr("Saved CDI_Leaf seed cleared"),
            )
        }
    }

    /**
     * Runs the CDI_Leaf seed signer with the encrypted saved seed. The seed is decrypted only for
     * the duration of the signing run; only metadata is written to diagnostics.
     */
    fun runRkpCdiSign() {
        if (rkpBusy()) return
        val auto = _settings.value.rkpAutoOverwrite
        _state.update {
            it.copy(rkpCdi = it.rkpCdi.copy(running = true, result = null, log = ""))
        }
        viewModelScope.launch {
            val seedHex = try {
                withContext(Dispatchers.IO) { rkpSeedStore.loadSeed() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                null
            }
            if (seedHex.isNullOrBlank()) {
                val hasSaved = _state.value.rkpCdi.seedSaved
                _state.update {
                    it.copy(
                        rkpCdi = it.rkpCdi.copy(running = false, seedSaved = false),
                        message = if (hasSaved) {
                            tr("Saved CDI_Leaf seed could not be decrypted; clear it and save it again")
                        } else {
                            tr("Save a CDI_Leaf seed before signing")
                        },
                    )
                }
                return@launch
            }
            val result = try {
                RkpCdiSign.sign(
                    context = getApplication(),
                    seedInput = seedHex,
                    autoOverwrite = auto,
                    installTarget = _state.value.targetPath,
                    onLog = { text ->
                        _state.update { current ->
                            if (current.rkpCdi.running) {
                                current.copy(rkpCdi = current.rkpCdi.copy(log = text))
                            } else {
                                current
                            }
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                val liveLog = _state.value.rkpCdi.log
                val errorLine = "unexpected error: ${t.javaClass.simpleName}"
                RkpCdiResult(
                    success = false,
                    error = tr("CDI_Leaf signing threw an exception: {0}", t.javaClass.simpleName),
                    errorCode = "unexpected_error",
                    log = if (liveLog.isBlank()) errorLine else "$liveLog\n$errorLine",
                )
            }
            _state.update {
                it.copy(
                    rkpCdi = it.rkpCdi.copy(
                        running = false,
                        seedSaved = true,
                        result = result,
                        log = result.log,
                    ),
                )
            }
            DiagLog.info(
                "cdi-signer",
                tr(
                    "CDI_Leaf signer run finished: success={0} errorCode={1} install={2} generated={3}",
                    result.success,
                    result.errorCode ?: "-",
                    result.install?.success?.toString() ?: "-",
                    result.keyboxXml != null,
                ),
            )
            result.install?.let { sendRkpInstallToKeyboxUpdate(it, cdi = true) }
            val installedTarget = result.install?.target ?: _state.value.targetPath
            if (result.install?.success == true && installedTarget != null) {
                runCatching { loadCurrentKeybox(installedTarget) }
            }
        }
    }

    fun setKeyColor(color: Long?) = updateSettings { it.copy(keyColor = color) }

    fun setTextScale(scale: Float) = updateSettings { it.copy(textScale = scale.coerceIn(0.7f, 1.5f)) }

    fun setLiquidGlass(enabled: Boolean) = updateSettings { it.copy(liquidGlass = enabled) }

    fun setFloatingBottomBar(enabled: Boolean) = updateSettings { it.copy(floatingBottomBar = enabled) }

    fun setGlassBlurOnly(enabled: Boolean) = updateSettings { it.copy(glassBlurOnly = enabled) }

    fun setCustomBackground(enabled: Boolean) = updateSettings { it.copy(customBackground = enabled) }

    fun setBackgroundGradient(enabled: Boolean) = updateSettings { it.copy(backgroundGradient = enabled) }

    /** Discards a picked background image and returns to the bundled stock one (Kitsune.jpg). */
    fun useStockBackground() {
        runCatching {
            java.io.File(getApplication<Application>().filesDir, BACKGROUND_FILE).delete()
        }
        updateSettings { it.copy(backgroundPath = null) }
    }

    /**
     * Copies the picked image into app storage (so it survives without the picker's permission) and
     * makes it the custom background.
     */
    fun importCustomBackground(context: Context, uri: Uri) {
        viewModelScope.launch {
            val target = java.io.File(getApplication<Application>().filesDir, BACKGROUND_FILE)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } != null
                }.getOrDefault(false)
            }
            if (ok) {
                updateSettings { it.copy(backgroundPath = target.absolutePath) }
            } else {
                _state.update { it.copy(message = tr("Cannot read the selected image")) }
            }
        }
    }

    fun setPredictiveBack(enabled: Boolean) = updateSettings { it.copy(predictiveBack = enabled) }

    fun setSwipeTabs(enabled: Boolean) = updateSettings { it.copy(swipeTabs = enabled) }

    /** Adjusts the open-card transition speed multiplier (0.5x…2x). */
    fun setOpenCardAnimSpeed(speed: Float) =
        updateSettings { it.copy(openCardAnimSpeed = speed.coerceIn(0.5f, 2f)) }

    fun setAutoCheckRoot(enabled: Boolean) = updateSettings { it.copy(autoCheckRoot = enabled) }

    fun setAutoCheckUpdate(enabled: Boolean) = updateSettings { it.copy(autoCheckUpdate = enabled) }

    fun setShowGreenBadge(enabled: Boolean) = updateSettings { it.copy(showGreenBadge = enabled) }

    fun setKeepBackups(count: Int) = updateSettings { it.copy(keepBackups = count.coerceIn(1, 50)) }

    fun setRequireCredential(enabled: Boolean) = updateSettings { it.copy(requireCredential = enabled) }

    fun setSecureScreen(enabled: Boolean) = updateSettings { it.copy(secureScreen = enabled) }

    fun setAutoRestoreAccessibility(enabled: Boolean) =
        updateSettings { it.copy(autoRestoreAccessibility = enabled) }

    fun setAttestationShowDetails(enabled: Boolean) =
        updateSettings { it.copy(attestationShowDetails = enabled) }

    fun setAttestationTimeout(seconds: Int) =
        updateSettings { it.copy(attestationTimeoutSec = seconds.coerceIn(5, 30)) }

    fun setShowArchivedDefault(enabled: Boolean) {
        updateSettings { it.copy(showArchivedByDefault = enabled) }
        _state.update { it.copy(showArchived = enabled) }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        settingsStore.save(next)
    }

    fun toggleArchived() {
        _state.update { it.copy(showArchived = !it.showArchived) }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    fun consumeStartupUpdate() {
        _state.update { it.copy(startupUpdate = null) }
    }

    fun consumeTargetAlert() {
        _state.update { it.copy(targetAlert = null) }
    }

    fun clearLog() = DiagLog.clear()

    private companion object {
        const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
        /** RKP brand lookup concurrency cap; the sites are small files, but do not spam them. */
        const val BRAND_ENRICH_CONCURRENCY = 6
        /** Keybox list security-level lookup concurrency cap. */
        const val KEYBOX_SECURITY_CONCURRENCY = 6

        /** File name (inside filesDir) of the user-picked background image. */
        const val BACKGROUND_FILE = "background-custom"

        /** Minimum age of a cached repo index before an app open refreshes it online. */
        const val AUTO_REFRESH_TTL_MS = 6 * 60 * 60 * 1000L
    }
}

/** Quotes a path for the `su -c` shell. */
internal fun quotePath(path: String): String = "'" + path.replace("'", "'\\''") + "'"
