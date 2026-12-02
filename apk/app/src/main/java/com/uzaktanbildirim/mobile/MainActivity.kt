package com.uzaktanbildirim.mobile

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.provider.Settings
import android.provider.OpenableColumns
import android.util.Base64
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.work.WorkManager
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.material.tabs.TabLayout
import com.uzaktanbildirim.mobile.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.RendererCommon
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_R2_UPLOAD_BYTES = 25 * 1024 * 1024
private object LocalSaveJobs {
    val executor = Executors.newSingleThreadExecutor()
    val savingVideos = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val recordingFiles = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
}
private const val MAX_LEGACY_FILE_BYTES = 256 * 1024
private const val TOUCHPAD_SEND_INTERVAL_MS = 35L
private const val P2P_TOUCHPAD_SEND_INTERVAL_MS = 6L
private const val TOUCHPAD_MOVE_SCALE = 1.25f
private const val LIVE_PREVIEW_INTERVAL_MS = 1000L
private const val LIVE_PREVIEW_HD_1080_INTERVAL_MS = 1000L
private const val CLIPBOARD_FOREGROUND_POLL_INTERVAL_MS = 1500L
private const val CLIPBOARD_BACKGROUND_POLL_INTERVAL_MS = 2500L
private const val CLIPBOARD_RETRY_DELAY_MS = 3000L
private const val DEFAULT_NOTIFICATION_DISPLAY_LIMIT = 5
private const val MIN_NOTIFICATION_DISPLAY_LIMIT = 5
private const val MAX_NOTIFICATION_DISPLAY_LIMIT = 50
private const val PROCESS_ICON_SIZE_DP = 24
private const val PROCESS_ICON_BATCH_SIZE = 8
private const val PROCESS_SEARCH_DEBOUNCE_MS = 220L
private const val PROCESS_SEARCH_RENDER_LIMIT = 120
private const val PROCESS_ICON_FOLLOWUP_DELAY_MS = 80L
private const val AGENT_VISIBILITY_REFRESH_INTERVAL_MS = 5000L
private const val SHORTCUT_ICON_SIZE_DP = 38
private const val SHORTCUT_TILE_HEIGHT_DP = 118
private const val SHORTCUT_TILE_MARGIN_DP = 6
private const val EXTRA_SYSTEM_INSET_DP = 18
private const val MAX_PREVIEW_BYTES = 8 * 1024 * 1024
private const val MAX_MULTI_DOWNLOAD_ZIP_BYTES = 80 * 1024 * 1024
private const val BACKGROUND_PERMISSION_RECHECK_MS = 3L * 24 * 60 * 60 * 1000
private const val TAB_INDEX_SHORTCUTS = 1
private const val TAB_INDEX_FILES = 2
private const val TAB_INDEX_NOTIFICATIONS = 4
private const val TAB_INDEX_SETTINGS = 5
private const val WORKER_R2_STATE_UNKNOWN = -1
private const val WORKER_R2_STATE_LEGACY = 0
private const val WORKER_R2_STATE_SUPPORTED = 1
private const val DEFAULT_SHORTCUT_ACCENT_ID = "violet"
private const val LIVE_PREVIEW_MODE_ORIGINAL = "original"
private const val LIVE_PREVIEW_MODE_HD_1080 = "hd_1080"
private const val CAMERA_QUALITY_MODE_HD_720 = "hd_720"
private const val CAMERA_QUALITY_MODE_HD_720_FAST = "hd_720_fast"
private const val CAMERA_QUALITY_MODE_HD_1080 = "hd_1080"
private const val CAMERA_LIVE_MODE_SESSION = "session"
private const val CAMERA_LIVE_MODE_REOPEN = "reopen"
private const val CAMERA_PREVIEW_INTERVAL_720_MS = 300L
private const val CAMERA_PREVIEW_INTERVAL_720_FAST_MS = 100L
private const val CAMERA_PREVIEW_INTERVAL_1080_MS = 600L
private const val P2P_SCREEN_QUALITY_ORIGINAL_30 = "original_30"
private const val P2P_SCREEN_QUALITY_1080_30 = "hd_1080_30"
private const val P2P_SCREEN_QUALITY_720_30 = "hd_720_30"
private const val P2P_FIRST_FRAME_TIMEOUT_MS = 20_000L
private const val P2P_VIDEO_TRANSPORT_DATA_CHANNEL = "data_channel_jpeg"
private const val P2P_VIDEO_TRANSPORT_WEBRTC_TRACK = "webrtc_video_track"
private const val P2P_CAMERA_QUALITY_ORIGINAL = "original"
private const val P2P_CAMERA_QUALITY_1080 = "hd_1080"
private const val P2P_CAMERA_QUALITY_720 = "hd_720"

private data class LivePreviewProfile(
    val modeId: String,
    val label: String,
    val quality: Int,
    val maxWidth: Int,
    val maxHeight: Int,
    val intervalMs: Long,
)

private val LIVE_PREVIEW_PROFILE_ORIGINAL =
    LivePreviewProfile(
        modeId = LIVE_PREVIEW_MODE_ORIGINAL,
        label = "Orijinal",
        quality = 90,
        maxWidth = 0,
        maxHeight = 0,
        intervalMs = LIVE_PREVIEW_INTERVAL_MS,
    )

private val LIVE_PREVIEW_PROFILE_HD_1080 =
    LivePreviewProfile(
        modeId = LIVE_PREVIEW_MODE_HD_1080,
        label = "1080p",
        quality = 85,
        maxWidth = 1920,
        maxHeight = 1080,
        intervalMs = LIVE_PREVIEW_HD_1080_INTERVAL_MS,
    )

private fun resolveLivePreviewProfile(modeId: String?): LivePreviewProfile =
    when (modeId?.trim()?.lowercase(Locale.ROOT)) {
        LIVE_PREVIEW_MODE_HD_1080 -> LIVE_PREVIEW_PROFILE_HD_1080
        else -> LIVE_PREVIEW_PROFILE_ORIGINAL
    }

private data class CameraQualityProfile(
    val modeId: String,
    val label: String,
    val jpegQuality: Int,
    val maxWidth: Int,
    val maxHeight: Int,
    val intervalMs: Long,
)

private val CAMERA_QUALITY_PROFILE_HD_720 =
    CameraQualityProfile(
        modeId = CAMERA_QUALITY_MODE_HD_720,
        label = "720p",
        jpegQuality = 72,
        maxWidth = 1280,
        maxHeight = 720,
        intervalMs = CAMERA_PREVIEW_INTERVAL_720_MS,
    )

private val CAMERA_QUALITY_PROFILE_HD_720_FAST =
    CameraQualityProfile(
        modeId = CAMERA_QUALITY_MODE_HD_720_FAST,
        label = "720p hizli",
        jpegQuality = 62,
        maxWidth = 1280,
        maxHeight = 720,
        intervalMs = CAMERA_PREVIEW_INTERVAL_720_FAST_MS,
    )

private val CAMERA_QUALITY_PROFILE_HD_1080 =
    CameraQualityProfile(
        modeId = CAMERA_QUALITY_MODE_HD_1080,
        label = "1080p",
        jpegQuality = 76,
        maxWidth = 1920,
        maxHeight = 1080,
        intervalMs = CAMERA_PREVIEW_INTERVAL_1080_MS,
    )

private fun resolveCameraQualityProfile(modeId: String?): CameraQualityProfile =
    when (modeId?.trim()?.lowercase(Locale.ROOT)) {
        CAMERA_QUALITY_MODE_HD_720_FAST -> CAMERA_QUALITY_PROFILE_HD_720_FAST
        CAMERA_QUALITY_MODE_HD_1080 -> CAMERA_QUALITY_PROFILE_HD_1080
        else -> CAMERA_QUALITY_PROFILE_HD_720
    }

private data class CameraLiveModeOption(
    val modeId: String,
    val label: String,
)

private val CAMERA_LIVE_MODE_OPTION_SESSION =
    CameraLiveModeOption(
        modeId = CAMERA_LIVE_MODE_SESSION,
        label = "Canli oturum",
    )

private val CAMERA_LIVE_MODE_OPTION_REOPEN =
    CameraLiveModeOption(
        modeId = CAMERA_LIVE_MODE_REOPEN,
        label = "Kare kare ac",
    )

private fun resolveCameraLiveModeOption(modeId: String?): CameraLiveModeOption =
    when (modeId?.trim()?.lowercase(Locale.ROOT)) {
        CAMERA_LIVE_MODE_REOPEN -> CAMERA_LIVE_MODE_OPTION_REOPEN
        else -> CAMERA_LIVE_MODE_OPTION_SESSION
    }

private data class P2pScreenQualityProfile(
    val modeId: String,
    val label: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val quality: Int,
)

private data class P2pCameraQualityProfile(
    val modeId: String,
    val label: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val quality: Int,
)

private data class P2pFpsOption(
    val label: String,
    val fps: Int,
)

private data class P2pVideoTransportOption(
    val modeId: String,
    val label: String,
)

private val P2P_SCREEN_PROFILE_ORIGINAL_30 =
    P2pScreenQualityProfile(P2P_SCREEN_QUALITY_ORIGINAL_30, "Orijinal", 0, 0, 58)

private val P2P_SCREEN_PROFILE_1080_30 =
    P2pScreenQualityProfile(P2P_SCREEN_QUALITY_1080_30, "1080p", 1920, 1080, 62)

private val P2P_SCREEN_PROFILE_720_30 =
    P2pScreenQualityProfile(P2P_SCREEN_QUALITY_720_30, "720p", 1280, 720, 64)

private fun resolveP2pScreenQualityProfile(modeId: String?): P2pScreenQualityProfile =
    when (modeId?.trim()?.lowercase(Locale.ROOT)) {
        P2P_SCREEN_QUALITY_1080_30 -> P2P_SCREEN_PROFILE_1080_30
        P2P_SCREEN_QUALITY_720_30 -> P2P_SCREEN_PROFILE_720_30
        else -> P2P_SCREEN_PROFILE_ORIGINAL_30
    }

private val P2P_CAMERA_PROFILE_ORIGINAL =
    P2pCameraQualityProfile(P2P_CAMERA_QUALITY_ORIGINAL, "Orijinal", 0, 0, 72)

private val P2P_CAMERA_PROFILE_1080 =
    P2pCameraQualityProfile(P2P_CAMERA_QUALITY_1080, "1080p", 1920, 1080, 72)

private val P2P_CAMERA_PROFILE_720 =
    P2pCameraQualityProfile(P2P_CAMERA_QUALITY_720, "720p", 1280, 720, 74)

private fun resolveP2pCameraQualityProfile(modeId: String?): P2pCameraQualityProfile =
    when (modeId?.trim()?.lowercase(Locale.ROOT)) {
        P2P_CAMERA_QUALITY_ORIGINAL -> P2P_CAMERA_PROFILE_ORIGINAL
        P2P_CAMERA_QUALITY_1080 -> P2P_CAMERA_PROFILE_1080
        else -> P2P_CAMERA_PROFILE_720
    }

private fun resolveP2pFps(value: Int): Int =
    when (value) {
        60 -> 60
        15 -> 15
        else -> 30
    }

private fun resolveP2pVideoTransportMode(value: String?): String =
    when (value?.trim()?.lowercase(Locale.ROOT)) {
        P2P_VIDEO_TRANSPORT_WEBRTC_TRACK -> P2P_VIDEO_TRANSPORT_WEBRTC_TRACK
        else -> P2P_VIDEO_TRANSPORT_DATA_CHANNEL
    }

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var store: DeviceStore
    private lateinit var clipboardManager: ClipboardManager
    private val api by lazy(LazyThreadSafetyMode.NONE) { WorkerApi(applicationContext) }
    private val p2pClient by lazy(LazyThreadSafetyMode.NONE) { P2pClient(applicationContext, store, api) }
    private val p2pAudioPlayer = P2pAudioPlayer()
    private val executor = Executors.newSingleThreadExecutor()
    private val inputExecutor = Executors.newSingleThreadExecutor()
    private val previewDecodeExecutor = Executors.newSingleThreadExecutor()
    private val screenshotDecodeInFlight = AtomicBoolean(false)
    private var activityNetworkCancellation = NetworkCancellation()
    private var ownerEventSubscription: AutoCloseable? = null
    private var lastOwnerEventRefreshAt = 0L
    private var ownerEventGeneration = 0
    private val ownerEventRetryRunnable = Runnable {
        if (isActivityResumed) {
            refreshPcState(showErrors = false, logSuccess = false)
            if (currentSectionTabIndex == TAB_INDEX_SETTINGS) refreshAgentVisibility(showFeedback = false)
            startOwnerEvents()
        }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentRemotePath = ""
    private var fileListGeneration = 0
    private var fileListLoading = false
    private var fileNextCursor = ""
    private var filePageCursor = ""
    private val filePreviousCursors = mutableListOf<String>()
    private lateinit var compactFileAdapter: CompactFileList
    private lateinit var filePageStatus: TextView
    private lateinit var fileCurrentPathLabel: TextView
    private lateinit var fileNextPageButton: Button
    private lateinit var filePreviousPageButton: Button
    private lateinit var fileFavoriteStrip: LinearLayout
    private var fileQuery = ""
    private val saveExecutor = LocalSaveJobs.executor
    private val downloadDestination by lazy { DownloadDestination(applicationContext) }
    private val waitingSaves = java.util.ArrayDeque<() -> Unit>()
    private val waitingSaveKeys = mutableSetOf<String>()
    private var folderPickerOpen = false
    private lateinit var destinationLabel: TextView
    private lateinit var screenFpsLabel: TextView
    private lateinit var cameraFpsLabel: TextView
    private lateinit var screenRecordButton: Button
    private lateinit var cameraRecordButton: Button
    private val screenFpsMeter = PreviewFpsMeter()
    private val cameraFpsMeter = PreviewFpsMeter()
    private var screenRecorder: PreviewVideoRecorder? = null
    private var cameraRecorder: PreviewVideoRecorder? = null
    private var screenRecordingFinalizing = false
    private var cameraRecordingFinalizing = false
    private var screenRecordingSink: RecordingFrameSink? = null
    private var cameraRecordingSink: RecordingFrameSink? = null
    private var screenRecordingTrack: VideoTrack? = null
    private var cameraRecordingTrack: VideoTrack? = null
    private var screenContentSize = 0 to 0
    private var cameraContentSize = 0 to 0
    private var currentRemoteParentPath: String? = null
    private var selectedRemoteFilePath: String? = null
    private var selectedRemoteEntry: RemoteEntry? = null
    private val selectedRemoteEntries = linkedMapOf<String, RemoteEntry>()
    private var lastRemoteEntries: List<RemoteEntry> = emptyList()
    private var selectedProcessName: String? = null
    private var selectedProcessId: Int? = null
    private val selectedProcessIds = linkedSetOf<Int>()
    private var lastProcessEntries: List<RemoteProcessEntry> = emptyList()
    private var lastProcessScope = "foreground"
    private var processIconLoadGeneration = 0
    private val processIconRequestsInFlight = linkedSetOf<Int>()
    private val processIconUnavailableIds = linkedSetOf<Int>()
    private val processIconCache = linkedMapOf<Int, String>()
    private val processSearchRenderRunnable = Runnable {
        renderProcessEntries(lastProcessEntries, lastProcessScope)
    }
    private val processIconFollowupRunnable = Runnable {
        requestMissingProcessIcons(currentRenderedProcessEntries(), trigger = "devam")
    }
    private val agentVisibilityRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isActivityResumed || currentSectionTabIndex != TAB_INDEX_SETTINGS) {
                return
            }
            refreshAgentVisibility(showFeedback = false)
        }
    }
    private var lastScreenshotBytes: ByteArray? = null
    private var lastScreenshotFileName = "pc-screenshot.jpg"
    private var lastScreenshotWidth = 0
    private var lastScreenshotHeight = 0
    private var isScreenshotClickModeEnabled = false
    private var protectedWindowNoticeShown = false
    private var lastCameraPreviewBytes: ByteArray? = null
    private var lastCameraPreviewFileName = "pc-camera.jpg"
    private var isDragModeEnabled = false
    private var touchpadLastX = 0f
    private var touchpadLastY = 0f
    private var touchpadLastSentAt = 0L
    private var isTouchpadDragging = false
    private var touchpadPendingDx = 0
    private var touchpadPendingDy = 0
    private var isTouchpadCommandInFlight = false
    private var pendingTouchpadRelease = false
    private var availablePcs: List<RemotePcSummary> = emptyList()
    private var isLivePreviewRunning = false
    private var isLivePreviewInFlight = false
    private var activeLivePreviewProfile = LIVE_PREVIEW_PROFILE_ORIGINAL
    private var isCameraPreviewRunning = false
    private var isCameraPreviewInFlight = false
    private var activeCameraQualityProfile = CAMERA_QUALITY_PROFILE_HD_720
    private var activeCameraLiveModeOption = CAMERA_LIVE_MODE_OPTION_SESSION
    private var activeP2pScreenQualityProfile = P2P_SCREEN_PROFILE_ORIGINAL_30
    private var activeP2pScreenFps = 30
    private var activeP2pCameraQualityProfile = P2P_CAMERA_PROFILE_720
    private var activeP2pCameraFps = 30
    private var activeP2pVideoTransportMode = P2P_VIDEO_TRANSPORT_DATA_CHANNEL
    private var availableAudioOutputDevices: List<RemoteAudioDevice> = emptyList()
    private var availableAudioInputDevices: List<RemoteAudioDevice> = emptyList()
    private var suppressAudioDeviceCallbacks = false
    private var suppressVolumeCallback = false
    private var currentVolumeLevel = 50
    private var livePreviewGeneration = 0
    private var cameraPreviewGeneration = 0
    @Volatile private var audioSessionGeneration = 0
    @Volatile private var audioRequested = false
    private val audioPlaybackLock = Any()
    private var audioCancellation = NetworkCancellation()
    private var systemSessionGeneration = 0
    private var inputSessionGeneration = 0
    private var inputRetryAfter = 0L
    private var appliedPcScopeId: String? = null
    private val previewResume = PreviewResumeState()
    private var screenP2pRequested = false
    private var cameraP2pRequested = false
    private var screenPreviewCancellation = NetworkCancellation()
    private var cameraPreviewCancellation = NetworkCancellation()
    private var lastVisibilityPcId: String? = null
    private var lastVisibilityReadAt = 0L
    private var activeScreenP2pSession: P2pSession? = null
    private var activeCameraP2pSession: P2pSession? = null
    private var activeAudioP2pSession: P2pSession? = null
    private var activeInputP2pSession: P2pSession? = null
    private var activeSystemP2pSession: P2pSession? = null
    private var activePhoneMicP2pSession: P2pSession? = null
    private var activeScreenVideoSink: P2pVideoFrameSink? = null
    private var activeCameraVideoSink: P2pVideoFrameSink? = null
    private var activeScreenVideoTrack: VideoTrack? = null
    private var activeCameraVideoTrack: VideoTrack? = null
    private val screenVideoRenderer by lazy {
        // Canli onizleme (video track) modunda tap DAIMA mouse gonderir — kullanicinin en cok kullandigi mod.
        // isScreenshotClickModeEnabled bayragi yalniz JPEG screenshot modu icin gecerli, video track modunda yok sayilir.
        VideoRendererController(
            renderer = binding.screenshotVideoRenderer,
            imageView = binding.screenshotPreview,
            onTap = { xRatio, yRatio ->
                sendAwaitedCommand(
                    label = "Mouse konumlandir",
                    type = "input-mouse",
                    payload = JSONObject()
                        .put("action", "move-normalized")
                        .put("xRatio", xRatio.toDouble())
                        .put("yRatio", yRatio.toDouble()),
                )
            },
        )
    }
    private val cameraVideoRenderer by lazy {
        // Kamera video track modunda tap ile buyutmeli onizleme dialog'u ac.
        VideoRendererController(
            renderer = binding.cameraVideoRenderer,
            imageView = binding.cameraPreviewImage,
            onTap = { _, _ -> openCameraPreviewDialog() },
        )
    }
    private var phoneMicStreamer: P2pMicrophoneStreamer? = null
    private val inputP2pConnecting = AtomicBoolean(false)
    private val phoneMicP2pConnecting = AtomicBoolean(false)
    private var phoneMicSessionGeneration = 0
    private var activeCameraPreviewPcId: String? = null
    private var availableCameraDevices: List<RemoteCameraDevice> = emptyList()
    private var selectedCameraId = ""
    private var isActivityResumed = false
    private var suppressClipboardCallback = false
    private var suppressClipboardSwitchCallback = false
    private var suppressBackgroundClipboardSwitchCallback = false
    private var suppressAgentVisibilityCallback = false
    private var suppressAutoStartServiceCallback = false
    private var isAgentVisibilityRefreshInFlight = false
    private var isClipboardDispatchInFlight = false
    private var lastClipboardReadErrorMessage: String? = null
    private var lastLocalClipboardSignature = ""
    private var unreadNotificationCount = 0
    private var currentSectionTabIndex = 0
    private var workerSupportsR2: Boolean? = null
    private var isPcRefreshInFlight = false
    private var lastPcStatusLogAt = 0L
    private var suppressCameraSelectionCallback = false
    private var suppressCameraQualityCallback = false
    private var suppressCameraLiveModeCallback = false
    private var suppressCameraMirrorCallback = false
    private var suppressP2pCallbacks = false
    private var activeShortcutId: String? = null
    private var isShortcutReorderMode = false
    private var draggingShortcutId: String? = null
    private var shortcutDropHandled = false
    private var lastRenderedNotifications: List<RemoteNotificationItem> = emptyList()
    private val shortcutItems = mutableListOf<ShortcutItem>()
    private val shortcutTypeOptions = listOf(
        ShortcutTypeOption(
            id = "auto",
            label = "Otomatik Belirle",
            targetHint = "Uygulama adi, dosya, klasor veya URL yazin",
            helperText = "Hedef otomatik algilanir (steam://, youtube.com, klasor vb.)",
            supportsArguments = true,
            pickerMode = null,
        ),
        ShortcutTypeOption(
            id = "application",
            label = "Uygulama / kisayol",
            targetHint = "Ornek: chrome veya C:\\Program Files\\App\\app.exe",
            helperText = "EXE, LNK, BAT, CMD, COM veya chrome / opera / spotify / discord gibi kisayollar icin kullan.",
            supportsArguments = true,
            pickerMode = ShortcutPickerMode.APPLICATION,
        ),
        ShortcutTypeOption(
            id = "store-app",
            label = "Windows uygulama ara",
            targetHint = "Windows aramasinda cikan uygulamalari PC'den sec",
            helperText = "Start menu ve Microsoft Store uygulamalarini listeler. EXE yolu gorunmeyen uygulamalar icin kullan.",
            supportsArguments = false,
            pickerMode = ShortcutPickerMode.INSTALLED_APP,
        ),
        ShortcutTypeOption(
            id = "folder",
            label = "Klasor",
            targetHint = "Ornek: C:\\Users\\Efe\\Desktop",
            helperText = "Tiklaninca secilen klasor Windows Gezgini ile acilir.",
            supportsArguments = false,
            pickerMode = ShortcutPickerMode.FOLDER,
        ),
        ShortcutTypeOption(
            id = "url",
            label = "Link / URL",
            targetHint = "Ornek: https://example.com veya discord://",
            helperText = "HTTP linkleri varsayilan tarayicida, ozel protokoller destekleyen uygulamada acilir.",
            supportsArguments = false,
            pickerMode = null,
        ),
        ShortcutTypeOption(
            id = "cmd",
            label = "CMD komutu",
            targetHint = "Ornek: ipconfig /all",
            helperText = "Komut Istemi penceresi acar ve yazdigin komutu /K ile calistirir.",
            supportsArguments = false,
            pickerMode = null,
        ),
        ShortcutTypeOption(
            id = "powershell",
            label = "PowerShell komutu",
            targetHint = "Ornek: Get-Process | Select-Object -First 10",
            helperText = "PowerShell penceresi acar ve komutu -NoExit ile calistirir.",
            supportsArguments = false,
            pickerMode = null,
        ),
        ShortcutTypeOption(
            id = "run",
            label = "Calistir komutu",
            targetHint = "Ornek: shell:startup, control veya ms-settings:display",
            helperText = "Windows Calistir kutusuna yazilabilecek shell ve sistem komutlari icin kullan.",
            supportsArguments = true,
            pickerMode = null,
        ),
        ShortcutTypeOption(
            id = "hotkey",
            label = "Tus kombinasyonu",
            targetHint = "",
            helperText = "Secili PC'de tek vurusluk klavye kombinasyonu calistirir. Ctrl+Alt+Delete gibi guvenli dikkat kombinasyonlari desteklenmez.",
            supportsArguments = false,
            pickerMode = null,
        ),
    )
    private val shortcutAccentOptions = listOf(
        ShortcutAccentOption("violet", "Mor", R.color.shortcut_accent_violet_fill, R.color.shortcut_accent_violet_stroke),
        ShortcutAccentOption("aqua", "Aqua", R.color.shortcut_accent_aqua_fill, R.color.shortcut_accent_aqua_stroke),
        ShortcutAccentOption("emerald", "Zumrut", R.color.shortcut_accent_emerald_fill, R.color.shortcut_accent_emerald_stroke),
        ShortcutAccentOption("coral", "Coral", R.color.shortcut_accent_coral_fill, R.color.shortcut_accent_coral_stroke),
        ShortcutAccentOption("amber", "Amber", R.color.shortcut_accent_amber_fill, R.color.shortcut_accent_amber_stroke),
        ShortcutAccentOption("slate", "Slate", R.color.shortcut_accent_slate_fill, R.color.shortcut_accent_slate_stroke),
    )
    private val hotkeyModifierOptions = listOf(
        HotkeyKeyOption("LCTRL", "Left Ctrl", isModifier = true),
        HotkeyKeyOption("RCTRL", "Right Ctrl", isModifier = true),
        HotkeyKeyOption("LSHIFT", "Left Shift", isModifier = true),
        HotkeyKeyOption("RSHIFT", "Right Shift", isModifier = true),
        HotkeyKeyOption("LALT", "Left Alt", isModifier = true),
        HotkeyKeyOption("RALT", "Right Alt", isModifier = true),
        HotkeyKeyOption("LWIN", "Left Win", isModifier = true),
        HotkeyKeyOption("RWIN", "Right Win", isModifier = true),
    )
    private val hotkeyPrimaryOptions = buildList {
        ('A'..'Z').forEach { add(HotkeyKeyOption(it.toString(), it.toString())) }
        ('0'..'9').forEach { add(HotkeyKeyOption("DIGIT_$it", it.toString())) }
        (1..24).forEach { add(HotkeyKeyOption("F$it", "F$it")) }
        addAll(
            listOf(
                HotkeyKeyOption("SPACE", "Space"),
                HotkeyKeyOption("TAB", "Tab"),
                HotkeyKeyOption("ENTER", "Enter"),
                HotkeyKeyOption("ESC", "Esc"),
                HotkeyKeyOption("BACKSPACE", "Backspace"),
                HotkeyKeyOption("DELETE", "Delete"),
                HotkeyKeyOption("INSERT", "Insert"),
                HotkeyKeyOption("HOME", "Home"),
                HotkeyKeyOption("END", "End"),
                HotkeyKeyOption("PAGE_UP", "Page Up"),
                HotkeyKeyOption("PAGE_DOWN", "Page Down"),
                HotkeyKeyOption("ARROW_UP", "Arrow Up"),
                HotkeyKeyOption("ARROW_DOWN", "Arrow Down"),
                HotkeyKeyOption("ARROW_LEFT", "Arrow Left"),
                HotkeyKeyOption("ARROW_RIGHT", "Arrow Right"),
                HotkeyKeyOption("PRINT_SCREEN", "Print Screen"),
                HotkeyKeyOption("PAUSE", "Pause"),
                HotkeyKeyOption("CAPS_LOCK", "Caps Lock"),
                HotkeyKeyOption("NUM_LOCK", "Num Lock"),
                HotkeyKeyOption("SCROLL_LOCK", "Scroll Lock"),
                HotkeyKeyOption("APPS", "Apps / Menu"),
                HotkeyKeyOption("MINUS", "-"),
                HotkeyKeyOption("EQUALS", "="),
                HotkeyKeyOption("LBRACKET", "["),
                HotkeyKeyOption("RBRACKET", "]"),
                HotkeyKeyOption("BACKSLASH", "\\"),
                HotkeyKeyOption("SEMICOLON", ";"),
                HotkeyKeyOption("QUOTE", "'"),
                HotkeyKeyOption("BACKQUOTE", "`"),
                HotkeyKeyOption("COMMA", ","),
                HotkeyKeyOption("PERIOD", "."),
                HotkeyKeyOption("SLASH", "/"),
                HotkeyKeyOption("NUMPAD_0", "Numpad 0"),
                HotkeyKeyOption("NUMPAD_1", "Numpad 1"),
                HotkeyKeyOption("NUMPAD_2", "Numpad 2"),
                HotkeyKeyOption("NUMPAD_3", "Numpad 3"),
                HotkeyKeyOption("NUMPAD_4", "Numpad 4"),
                HotkeyKeyOption("NUMPAD_5", "Numpad 5"),
                HotkeyKeyOption("NUMPAD_6", "Numpad 6"),
                HotkeyKeyOption("NUMPAD_7", "Numpad 7"),
                HotkeyKeyOption("NUMPAD_8", "Numpad 8"),
                HotkeyKeyOption("NUMPAD_9", "Numpad 9"),
                HotkeyKeyOption("NUMPAD_ADD", "Numpad +"),
                HotkeyKeyOption("NUMPAD_SUBTRACT", "Numpad -"),
                HotkeyKeyOption("NUMPAD_MULTIPLY", "Numpad *"),
                HotkeyKeyOption("NUMPAD_DIVIDE", "Numpad /"),
                HotkeyKeyOption("NUMPAD_DECIMAL", "Numpad ."),
                HotkeyKeyOption("NUMPAD_ENTER", "Numpad Enter"),
            ),
        )
    }
    private val hotkeyModifierIdSet = hotkeyModifierOptions.map { it.id }.toSet()
    private val hotkeyOptionMap = (hotkeyModifierOptions + hotkeyPrimaryOptions).associateBy { it.id }
    private val cameraQualityOptions =
        listOf(CAMERA_QUALITY_PROFILE_HD_720, CAMERA_QUALITY_PROFILE_HD_720_FAST, CAMERA_QUALITY_PROFILE_HD_1080)
    private val cameraLiveModeOptions = listOf(CAMERA_LIVE_MODE_OPTION_SESSION, CAMERA_LIVE_MODE_OPTION_REOPEN)
    private val p2pScreenQualityOptions =
        listOf(P2P_SCREEN_PROFILE_ORIGINAL_30, P2P_SCREEN_PROFILE_1080_30, P2P_SCREEN_PROFILE_720_30)
    private val p2pCameraQualityOptions =
        listOf(P2P_CAMERA_PROFILE_ORIGINAL, P2P_CAMERA_PROFILE_1080, P2P_CAMERA_PROFILE_720)
    private val p2pFpsOptions =
        listOf(P2pFpsOption("60 FPS", 60), P2pFpsOption("30 FPS", 30), P2pFpsOption("15 FPS", 15))
    private val p2pVideoTransportOptions = listOf(
        P2pVideoTransportOption(P2P_VIDEO_TRANSPORT_DATA_CHANNEL, "DataChannel JPEG"),
        P2pVideoTransportOption(P2P_VIDEO_TRANSPORT_WEBRTC_TRACK, "WebRTC video track"),
    )

    private val clipboardChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (suppressClipboardCallback || enabledClipboardSyncPcIds().isEmpty()) {
            return@OnPrimaryClipChangedListener
        }

        processLocalClipboardChange()
    }

    private val livePreviewRunnable = Runnable { pollLivePreview() }
    private val cameraPreviewRunnable = Runnable { pollCameraPreview() }
    private val clipboardRetryRunnable = Runnable {
        if (!shouldClipboardMonitoringBeActive()) {
            return@Runnable
        }

        processLocalClipboardChange()
    }
    private val clipboardPollRunnable = object : Runnable {
        override fun run() {
            if (!shouldClipboardMonitoringBeActive()) {
                return
            }

            processLocalClipboardChange()
            if (shouldClipboardMonitoringBeActive()) {
                mainHandler.postDelayed(this, currentClipboardPollIntervalMs())
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startPhoneMicToPc()
        } else {
            binding.p2pSystemStatusText.text = "Telefon mikrofonu icin RECORD_AUDIO izni gerekli."
            showToast("Telefon mikrofonu izni verilmedi.")
        }
    }

    private val uploadFileLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            uploadSelectedPhoneFile(uri)
        }
    }

    private val uploadImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            uploadSelectedPhoneFile(uri)
        }
    }

    private val chooseSaveFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        folderPickerOpen = false
        if (uri != null) {
            saveExecutor.execute {
                runCatching { downloadDestination.select(uri) }.onSuccess {
                    runOnUiThread { if (!isDestroyed) {
                        updateDestinationLabel()
                        while (waitingSaves.isNotEmpty()) waitingSaves.removeFirst().invoke()
                        retryPendingRecordings()
                    } }
                }.onFailure { error -> runOnUiThread { if (!isDestroyed) showToast("Klasor izni alinamadi: ${error.message}") } }
            }
        } else if (waitingSaves.isNotEmpty()) {
            showToast("Kayit bekliyor. Ayarlar'dan kayit klasoru sectiginde devam edecek.")
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiTextLocalizer.install(binding.root)
        applySystemBarInsets()
        val retainedState = lastCustomNonConfigurationInstance as? RetainedUiState

        store = DeviceStore(this)
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        lastLocalClipboardSignature = store.lastLocalClipboardSignature
        workerSupportsR2 = readStoredWorkerCapability()
        sanitizeStoredSetup()
        BackgroundPermissionMonitorWorker.schedule(this)
        if (store.autoStartServiceEnabled) {
            RemoteBackgroundService.start(applicationContext)
        }
        requestNotificationPermissionIfNeeded()

        binding.workerUrlInput.setText(store.workerUrl)
        binding.deviceNameInput.setText(store.deviceName)
        binding.pairingCodeInput.setText("")
        binding.filesPathInput.setText("")
        binding.notificationDisplayLimitInput.setText(store.notificationDisplayLimit.toString())
        updateSelectedPcDisplay(store.pairedPcName.takeIf { it.isNotBlank() }, null)
        binding.unpairButton.isEnabled = store.pairedPcId.isNotBlank()
        binding.notificationSettingsText.text = "Bildirim tercihlerini buradan yonetebilirsin."
        binding.clipboardSyncStatusText.text = "Clipboard senkronizasyonu icin once bir PC sec."
        binding.cameraStatusText.text = "Kamera icin once bir PC sec."
        binding.livePreviewStatusText.text = "Canli ekran onizlemesi icin once bir PC sec."
        updateAppVersionText()
        store.backgroundClipboardMonitoringEnabled = false
        setBackgroundClipboardMonitoringSwitchChecked(false)
        binding.backgroundClipboardMonitoringSwitch.visibility = View.GONE
        setAgentHiddenModeSwitchChecked(store.agentHiddenModeDesired)
        binding.agentVisibilityStatusText.text = "Gorunmez mod durumu PC'den okunacak."

        updateSelectedRemoteFile(null)
        updateSelectedProcess(null)
        updateCameraPreview()
        updateScreenshotActions()
        updateDragButton()
        setupP2pControls()
        setupCameraControls()
        updateCameraControls()
        updateLivePreviewButtons()
        renderUsageSummaryPlaceholder()
        renderPcSummary(emptyList())
        renderTransferIdleState()
        renderFilePreviewPlaceholder()
        updateWorkerCapabilityStatusViews()
        updateNotificationLimitLabels()
        setupSectionTabs(initialTabIndex = retainedState?.selectedTabIndex ?: 0)
        setupMediaFileTools()
        PreviewPlaybackService.onStopRequested = { stopLivePreview(); stopCameraPreview(); stopP2pAudio() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isLivePreviewRunning || isCameraPreviewRunning || audioRequested ||
                    screenRecordingFinalizing || cameraRecordingFinalizing) moveTaskToBack(true)
                else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        UiTextLocalizer.applyToViewTree(binding.root)
        setupButtons()
        applySelectedPcScopedState(restoreLivePreview = false)
        restoreRetainedUiState(retainedState)
        if (savedInstanceState != null && selectedPcIdOrNull() != null && savedInstanceState.getString("preview_pc") == selectedPcIdOrNull()) {
            previewResume.background(savedInstanceState.getBoolean("preview_screen"), savedInstanceState.getBoolean("preview_camera"))
        }
        renderRecoveredDurableCommandResults()
        refreshBackgroundPermissionState(promptIfDue = shouldCheckBackgroundPermission())
        handleBackgroundPermissionIntent(intent)
        if (store.workerUrl.isNotBlank()) {
            refreshWorkerCapabilities(showFeedback = false)
        }
        FirebaseMessaging.getInstance().token.addOnSuccessListener(this) { token ->
            store.fcmToken = token
            appendLog("FCM token alindi.")
            registerTokenIfPossible()
        }.addOnFailureListener(this) { error ->
            appendLog("FCM token alinamadi: ${friendlyErrorMessage(error.message, "FCM token alinamadi.")}")
        }

        if (store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()) {
            refreshPcState(showErrors = false, logSuccess = false)
            refreshAudioDevices(showFeedback = false)
            refreshAgentVisibility(showFeedback = false)
        }
    }

    override fun onResume() {
        super.onResume()
        if (runCatching { activityNetworkCancellation.check() }.isFailure) activityNetworkCancellation = NetworkCancellation()
        isActivityResumed = true
        registerTokenIfPossible()
        refreshUsageSummary()
        refreshBackgroundPermissionState(promptIfDue = shouldCheckBackgroundPermission())
        if (store.workerUrl.isNotBlank() && workerSupportsR2 == null) {
            refreshWorkerCapabilities(showFeedback = false)
        }
        if (enabledClipboardSyncPcIds().isNotEmpty()) {
            startClipboardSync()
        }
        if (store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()) {
            refreshAgentVisibility(showFeedback = false)
        }
        scheduleAgentVisibilityRefreshIfNeeded()
        startOwnerEvents()
        if (store.effectiveP2p(P2pFeature.RemoteControl)) ensureInputP2pSession("on-plan")
        if (previewResume.screen && !isLivePreviewRunning) {
            startLivePreview(activeLivePreviewProfile, persistPreference = false)
        }
        if (previewResume.camera && !isCameraPreviewRunning) {
            startCameraPreview(persistPreference = false)
        }
        if (isLivePreviewRunning && activeScreenVideoTrack == null) renderCurrentScreenshotPreview()
        if (isCameraPreviewRunning && activeCameraVideoTrack == null) updateCameraPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("preview_pc", selectedPcIdOrNull())
        outState.putBoolean("preview_screen", previewResume.screen || isLivePreviewRunning)
        outState.putBoolean("preview_camera", previewResume.camera || isCameraPreviewRunning)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        isActivityResumed = false
        previewResume.background(isLivePreviewRunning, isCameraPreviewRunning)
        if (isTouchpadDragging || pendingTouchpadRelease) {
            // DataChannel acceptance is not delivery; durable idempotent release survives peer teardown.
            sendP2pInputIfPossible("input-mouse", JSONObject().put("action", "left-up"))
            CommandDispatchWorker.enqueue(this, store.workerUrl, store.ownerToken, store.pairedPcId,
                "input-mouse", JSONObject().put("action", "left-up"), "Fare birak")
        }
        isTouchpadCommandInFlight = false
        isTouchpadDragging = false
        pendingTouchpadRelease = false
        touchpadPendingDx = 0
        touchpadPendingDy = 0
        closeP2pInputSession()
        stopLiveSystemInfo()
        stopPhoneMicToPc()
        mainHandler.removeCallbacks(agentVisibilityRefreshRunnable)
        refreshClipboardMonitoringState(processImmediately = false)
        ownerEventSubscription?.close()
        ownerEventSubscription = null
        ownerEventGeneration++
        mainHandler.removeCallbacks(ownerEventRetryRunnable)
        activityNetworkCancellation.cancel()
        isPcRefreshInFlight = false
        isAgentVisibilityRefreshInFlight = false
        super.onPause()
    }

    override fun onDestroy() {
        screenPreviewCancellation.cancel()
        cameraPreviewCancellation.cancel()
        PreviewPlaybackService.onStopRequested = null
        PreviewPlaybackService.stop(applicationContext)
        activityNetworkCancellation.cancel()
        ownerEventSubscription?.close()
        mainHandler.removeCallbacks(ownerEventRetryRunnable)
        mainHandler.removeCallbacks(processSearchRenderRunnable)
        mainHandler.removeCallbacks(processIconFollowupRunnable)
        mainHandler.removeCallbacks(agentVisibilityRefreshRunnable)
        mainHandler.removeCallbacks(livePreviewRunnable)
        mainHandler.removeCallbacks(cameraPreviewRunnable)
        mainHandler.removeCallbacks(clipboardPollRunnable)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.removePrimaryClipChangedListener(clipboardChangedListener)
        
        if (!isChangingConfigurations) {
            stopLivePreview(updateStoredPreference = true)
            stopCameraPreview(updateStoredPreference = true)
            stopClipboardSync()
            closeP2pInputSession()
            stopP2pAudio()
            stopLiveSystemInfo()
            stopPhoneMicToPc()
        } else {
            stopLivePreview(updateStoredPreference = false)
            stopCameraPreview(updateStoredPreference = false)
            closeP2pInputSession()
            stopP2pAudio()
            stopPhoneMicToPc()
        }
        runCatching { screenVideoRenderer.release() }
        runCatching { cameraVideoRenderer.release() }
        previewDecodeExecutor.shutdownNow()
        executor.shutdownNow()
        inputExecutor.shutdownNow()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRetainCustomNonConfigurationInstance(): Any {
        return RetainedUiState(
            selectedTabIndex = binding.mainTabLayout.selectedTabPosition.coerceAtLeast(0),
            screenshotBytes = lastScreenshotBytes,
            screenshotFileName = lastScreenshotFileName,
            screenshotWidth = lastScreenshotWidth,
            screenshotHeight = lastScreenshotHeight,
            screenshotClickModeEnabled = isScreenshotClickModeEnabled,
            cameraPreviewBytes = lastCameraPreviewBytes,
            cameraPreviewFileName = lastCameraPreviewFileName,
            notifications = lastRenderedNotifications,
            unreadNotificationCount = unreadNotificationCount,
            availablePcs = availablePcs,
            availableCameraDevices = availableCameraDevices,
            livePreviewWasRunning = previewResume.screen || isLivePreviewRunning,
            livePreviewMode = activeLivePreviewProfile.modeId,
            cameraPreviewWasRunning = previewResume.camera || isCameraPreviewRunning,
            cameraQualityMode = activeCameraQualityProfile.modeId,
            cameraLiveMode = activeCameraLiveModeOption.modeId,
            selectedCameraId = selectedCameraId,
            statusText = binding.statusText.text?.toString().orEmpty(),
            resultText = binding.resultText.text?.toString().orEmpty(),
            logText = binding.logText.text?.toString().orEmpty(),
        )
    }

    private fun applySystemBarInsets() {
        val initialLeft = binding.root.paddingLeft
        val initialTop = binding.root.paddingTop
        val initialRight = binding.root.paddingRight
        val initialBottom = binding.root.paddingBottom
        val extraInset = (resources.displayMetrics.density * EXTRA_SYSTEM_INSET_DP).roundToInt()

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                initialLeft,
                initialTop + systemBars.top,
                initialRight,
                initialBottom + systemBars.bottom + extraInset,
            )
            insets
        }

        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun setupSectionTabs(initialTabIndex: Int = 0) {
        val root = binding.contentRootLayout
        val sectionSpecs = listOf(
            SectionSpec(
                title = "Ana Panel",
                container = binding.homeSection,
                anchorIds = listOf(
                    R.id.refreshStatusButton,
                    R.id.selectedPcText,
                    R.id.selectedPcCapabilityText,
                    R.id.selectPcButton,
                    R.id.statusText,
                    R.id.pcListSummaryText,
                    R.id.securityHeading,
                    R.id.lockButton,
                    R.id.restartButton,
                    R.id.mediaHeading,
                    R.id.playPauseButton,
                    R.id.previousTrackButton,
                    R.id.audioOutputHeading,
                    R.id.audioOutputSpinner,
                    R.id.volumeLevelText,
                    R.id.volumeSeekBar,
                    R.id.muteButton,
                    R.id.appLaunchHeading,
                    R.id.launchChromeButton,
                    R.id.launchSpotifyButton,
                    R.id.launchCoreAppsButton,
                    R.id.customAppPathInput,
                    R.id.customAppArgumentsInput,
                    R.id.launchCustomAppButton,
                    R.id.cameraHeading,
                    R.id.cameraHintText,
                    R.id.cameraSelectionHeading,
                    R.id.cameraSpinner,
                    R.id.refreshCameraListButton,
                    R.id.cameraQualityHeading,
                    R.id.cameraQualitySpinner,
                    R.id.cameraLiveModeHeading,
                    R.id.cameraLiveModeSpinner,
                    R.id.cameraMirrorSwitch,
                    R.id.cameraSnapshotButton,
                    R.id.startCameraPreviewButton,
                    R.id.stopCameraPreviewButton,
                    R.id.cameraStatusText,
                    R.id.cameraPreviewImage,
                    R.id.cameraVideoRenderer,
                    R.id.screenshotHeading,
                    R.id.screenshotButton,
                    R.id.saveScreenshotButton,
                    R.id.startLivePreviewButton,
                    R.id.startHdLivePreviewButton,
                    R.id.toggleScreenshotClickModeButton,
                    R.id.livePreviewStatusText,
                    R.id.screenshotPreview,
                    R.id.screenshotVideoRenderer,
                    R.id.screenshotClickActionsRow,
                    R.id.resultHeading,
                    R.id.resultText,
                ),
            ),
            SectionSpec(
                title = "Kisayollar",
                container = binding.shortcutsSection,
                anchorIds = emptyList(),
            ),
            SectionSpec(
                title = "Dosyalar",
                container = binding.filesSection,
                anchorIds = listOf(
                    R.id.filesHeading,
                    R.id.filesPathInput,
                    R.id.listRootsButton,
                    R.id.goUpButton,
                    R.id.selectedRemoteEntryText,
                    R.id.fileSelectionSummaryText,
                    R.id.newFolderNameInput,
                    R.id.createFolderButton,
                    R.id.renameTargetInput,
                    R.id.launchSelectedFileButton,
                    R.id.previewSelectedFileButton,
                    R.id.renameSelectedFileButton,
                    R.id.deleteMultiSelectedFilesButton,
                    R.id.transferProgressBar,
                    R.id.transferStatusText,
                    R.id.filesHintText,
                    R.id.remoteFilesContainer,
                    R.id.filePreviewContainer,
                ),
            ),
            SectionSpec(
                title = "Sistem",
                container = binding.systemSection,
                anchorIds = listOf(
                    R.id.processHeading,
                    R.id.loadForegroundProcessesButton,
                    R.id.processSearchInput,
                    R.id.killProcessInput,
                    R.id.killSelectedProcessButton,
                    R.id.processListContainer,
                    R.id.systemInfoHeading,
                    R.id.systemInfoActions,
                    R.id.systemInfoText,
                    R.id.clipboardHeading,
                    R.id.clipboardInput,
                    R.id.clipboardSetButton,
                    R.id.clipboardSyncSwitch,
                    R.id.clipboardSyncStatusText,
                    R.id.keyboardInput,
                    R.id.sendKeyboardButton,
                    R.id.sendEnterButton,
                    R.id.ctrlAButton,
                    R.id.mouseHeading,
                    R.id.mouseHintText,
                    R.id.touchpadView,
                    R.id.dragModeButton,
                    R.id.mouseUpButton,
                    R.id.mouseLeftButton,
                    R.id.leftClickButton,
                    R.id.scrollUpButton,
                ),
            ),
            SectionSpec(
                title = "Bildirimler",
                container = binding.notificationsSection,
                anchorIds = listOf(
                    R.id.notificationSettingsHeading,
                    R.id.notificationSettingsText,
                    R.id.loadNotificationSettingsButton,
                    R.id.startupNotificationSwitch,
                    R.id.shutdownNotificationSwitch,
                    R.id.agentStopNotificationSwitch,
                    R.id.sleepNotificationSwitch,
                    R.id.wakeNotificationSwitch,
                    R.id.offlineNotificationSwitch,
                    R.id.commandFailedNotificationSwitch,
                    R.id.notificationDisplayLimitHeading,
                    R.id.notificationDisplayLimitInput,
                    R.id.notificationDisplayLimitHintText,
                    R.id.notificationCenterHeading,
                    R.id.notificationStatusText,
                    R.id.refreshNotificationCenterButton,
                    R.id.notificationCenterContainer,
                ),
            ),
            SectionSpec(
                title = "Ayarlar",
                container = binding.settingsSection,
                anchorIds = listOf(
                    R.id.workerUrlInput,
                    R.id.deviceNameInput,
                    R.id.saveConfigButton,
                    R.id.workerCapabilityStatusText,
                    R.id.p2pMasterSwitch,
                    R.id.p2pGlobalStatusText,
                    R.id.p2pOptionsContainer,
                    R.id.backgroundPermissionHeading,
                    R.id.backgroundPermissionStatusText,
                    R.id.backgroundPermissionActions,
                    R.id.autoStartServiceSwitch,
                    R.id.autoStartServiceHintText,
                    R.id.backgroundClipboardMonitoringSwitch,
                    R.id.cleanInstallHintText,
                    R.id.agentHiddenModeSwitch,
                    R.id.agentVisibilityStatusText,
                    R.id.pairingCodeInput,
                    R.id.pairButton,
                    R.id.notificationButtonsHeading,
                    R.id.notificationButtonsHintText,
                    R.id.notificationButtonsSummaryText,
                    R.id.manageNotificationButtonsButton,
                    R.id.logHeading,
                    R.id.copyLogButton,
                    R.id.logText,
                    R.id.usageSummaryText,
                    R.id.appVersionText,
                ),
            ),
        )

        sectionSpecs.forEach { spec ->
            spec.anchorIds.forEach { anchorId ->
                moveAnchoredView(root, spec.container, anchorId)
            }
        }

        binding.mainTabLayout.removeAllTabs()
        sectionSpecs.forEach { spec ->
            binding.mainTabLayout.addTab(
                binding.mainTabLayout.newTab().setText(UiTextLocalizer.translate(spec.title)),
                false,
            )
        }

        val allSections = sectionSpecs.map { it.container }
        val resolvedTabIndex = initialTabIndex.coerceIn(0, sectionSpecs.lastIndex)
        currentSectionTabIndex = resolvedTabIndex
        showSection(sectionSpecs[resolvedTabIndex].container, allSections)
        scheduleAgentVisibilityRefreshIfNeeded()
        updateFilesTabBadge()
        updateNotificationsTabBadge(0)
        updateSettingsTabBadge()
        binding.mainTabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val selected = sectionSpecs.getOrNull(tab.position) ?: return
                currentSectionTabIndex = tab.position
                showSection(selected.container, allSections)
                if (tab.position == TAB_INDEX_SETTINGS) {
                    refreshAgentVisibility(showFeedback = false)
                }
                scheduleAgentVisibilityRefreshIfNeeded()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        binding.mainTabLayout.getTabAt(resolvedTabIndex)?.select()
    }

    private fun moveAnchoredView(root: LinearLayout, target: LinearLayout, anchorId: Int) {
        val anchor = root.findViewById<View>(anchorId) ?: return
        var movable = anchor
        while (movable.parent is ViewGroup && movable.parent != root) {
            movable = movable.parent as View
        }

        if (movable.parent == root && movable !== target && movable !in listOf(
                binding.headerCard,
                binding.mainTabLayout,
                binding.homeSection,
                binding.shortcutsSection,
                binding.filesSection,
                binding.systemSection,
                binding.notificationsSection,
                binding.settingsSection,
            )
        ) {
            root.removeView(movable)
            target.addView(movable)
        }
    }

    private fun showSection(selected: View, allSections: List<View>) {
        allSections.forEach { section ->
            section.visibility = if (section === selected) View.VISIBLE else View.GONE
        }
        binding.root.post { binding.root.fullScroll(View.FOCUS_UP) }
    }

    private fun sanitizeStoredSetup() {
        val normalizedWorkerUrl = normalizeWorkerUrl(store.workerUrl)
        if (normalizedWorkerUrl != store.workerUrl) {
            store.workerUrl = normalizedWorkerUrl
        }

        if (store.ownerToken.isBlank()) {
            store.pairedPcId = ""
            store.pairedPcName = ""
        }
    }

    private fun selectedPcIdOrNull(): String? = store.pairedPcId.takeIf { it.isNotBlank() }

    private fun setClipboardSyncSwitchChecked(isChecked: Boolean) {
        suppressClipboardSwitchCallback = true
        binding.clipboardSyncSwitch.isChecked = isChecked
        suppressClipboardSwitchCallback = false
    }

    private fun setBackgroundClipboardMonitoringSwitchChecked(isChecked: Boolean) {
        suppressBackgroundClipboardSwitchCallback = true
        binding.backgroundClipboardMonitoringSwitch.isChecked = isChecked
        suppressBackgroundClipboardSwitchCallback = false
    }

    private fun applySelectedPcScopedState(restoreLivePreview: Boolean) {
        val scopedPcId = selectedPcIdOrNull()
        if (restoreLivePreview && scopedPcId != null && appliedPcScopeId == scopedPcId) return
        appliedPcScopeId = scopedPcId
        previewResume.clear()
        fileListGeneration++; fileListLoading = false; fileNextCursor = ""; filePreviousCursors.clear()
        lastRemoteEntries = emptyList()
        renderRemoteEntries(emptyList())
        renderFileFavorites()
        screenVideoRenderer.resetZoom()
        cameraVideoRenderer.resetZoom()
        val selectedPcName = store.pairedPcName.ifBlank { "Secili PC" }
        store.migrateLegacyPcScopedStateIfNeeded(scopedPcId)

        stopClipboardSync()
        stopLivePreview(updateStoredPreference = false)
        stopCameraPreview(updateStoredPreference = false)
        closeP2pInputSession()

        val clipboardEnabled = scopedPcId != null && store.getClipboardSyncEnabled(scopedPcId)
        val livePreviewEnabled = false
        val cameraPreviewEnabled = false
        activeLivePreviewProfile =
            scopedPcId?.let { resolveLivePreviewProfile(store.getLivePreviewMode(it)) }
                ?: LIVE_PREVIEW_PROFILE_ORIGINAL
        activeCameraQualityProfile =
            scopedPcId?.let { resolveCameraQualityProfile(store.getCameraQualityMode(it)) }
                ?: CAMERA_QUALITY_PROFILE_HD_720
        activeCameraLiveModeOption =
            scopedPcId?.let { resolveCameraLiveModeOption(store.getCameraLiveMode(it)) }
                ?: CAMERA_LIVE_MODE_OPTION_SESSION
        selectedCameraId = scopedPcId?.let { store.getSelectedCameraId(it) }.orEmpty()
        currentRemotePath = scopedPcId?.let { store.getRemotePath(it) }.orEmpty()
        currentRemoteParentPath = null
        binding.filesPathInput.setText(currentRemotePath)
        setCameraMirrorSwitchChecked(scopedPcId != null && store.getCameraMirrorEnabled(scopedPcId))

        setClipboardSyncSwitchChecked(clipboardEnabled)
        store.backgroundClipboardMonitoringEnabled = false
        setBackgroundClipboardMonitoringSwitchChecked(false)
        binding.clipboardSyncStatusText.text = when {
            scopedPcId == null -> "Clipboard senkronizasyonu icin once bir PC sec."
            clipboardEnabled -> "$selectedPcName icin clipboard senkronizasyonu hazir.${buildBackgroundClipboardModeSuffix()}"
            else -> "$selectedPcName icin clipboard senkronizasyonu kapali."
        }
        binding.livePreviewStatusText.text = when {
            scopedPcId == null -> "Canli ekran onizlemesi icin once bir PC sec."
            livePreviewEnabled -> "$selectedPcName icin canli ekran onizlemesi hazir (${activeLivePreviewProfile.label})."
            else -> "$selectedPcName icin canli ekran onizlemesi kapali."
        }
        binding.cameraStatusText.text = when {
            scopedPcId == null -> "Kamera icin once bir PC sec."
            cameraPreviewEnabled -> "$selectedPcName icin kamera canli izleme hazir (${activeCameraQualityProfile.label}, ${activeCameraLiveModeOption.label})."
            else -> "$selectedPcName icin kamera hazir. Bir kamera secip tek kare veya canli izleme baslat."
        }

        shortcutItems.clear()
        activeShortcutId = null
        clearShortcutDragState(refreshGrid = false)
        shortcutItems += readStoredShortcutItems(scopedPcId)
        renderShortcutGrid()
        updateCameraSelectionViews()
        updateCameraPreview()
        updateCameraControls()
        updateLivePreviewButtons()
        updateP2pControls()

        if (enabledClipboardSyncPcIds().isNotEmpty()) {
            startClipboardSync()
        }
        if (isActivityResumed) startOwnerEvents()
        if (restoreLivePreview && livePreviewEnabled) {
            startLivePreview(activeLivePreviewProfile, persistPreference = false)
        }
        if (scopedPcId != null) {
            refreshCameraList(showFeedback = false)
        } else {
            availableCameraDevices = emptyList()
            updateCameraSelectionViews()
        }
        if (restoreLivePreview && cameraPreviewEnabled) {
            startCameraPreview(persistPreference = false)
        }
    }

    private fun restoreRetainedUiState(state: RetainedUiState?) {
        if (state == null) {
            return
        }

        currentSectionTabIndex = state.selectedTabIndex
        lastScreenshotBytes = state.screenshotBytes
        lastScreenshotFileName = state.screenshotFileName
        lastScreenshotWidth = state.screenshotWidth
        lastScreenshotHeight = state.screenshotHeight
        isScreenshotClickModeEnabled = state.screenshotClickModeEnabled
        lastCameraPreviewBytes = state.cameraPreviewBytes
        lastCameraPreviewFileName = state.cameraPreviewFileName
        availablePcs = state.availablePcs
        availableCameraDevices = state.availableCameraDevices
        if (state.availablePcs.isNotEmpty()) {
            renderPcSummary(state.availablePcs)
        }
        activeLivePreviewProfile = resolveLivePreviewProfile(state.livePreviewMode)
        activeCameraQualityProfile = resolveCameraQualityProfile(state.cameraQualityMode)
        activeCameraLiveModeOption = resolveCameraLiveModeOption(state.cameraLiveMode)
        selectedCameraId = state.selectedCameraId
        updateCameraSelectionViews()
        if (state.statusText.isNotBlank()) {
            binding.statusText.text = state.statusText
        }
        if (state.resultText.isNotBlank()) {
            binding.resultText.text = state.resultText
        }
        if (state.logText.isNotBlank()) {
            binding.logText.text = state.logText
        }
        updateCameraPreview()
        renderCurrentScreenshotPreview()
        if (state.notifications.isNotEmpty() || state.unreadNotificationCount > 0) {
            renderNotificationCenter(state.notifications, state.unreadNotificationCount)
        } else {
            updateNotificationsTabBadge(0)
            updateNotificationLimitLabels()
        }
        if (state.livePreviewWasRunning) {
            previewResume.screen = true
        }
        if (state.cameraPreviewWasRunning) {
            previewResume.camera = true
        }
    }

    private fun requestScreenshot() {
        persistLocalConfig()
        binding.resultText.text = "Screenshot -> komut kuyruga hazirlaniyor..."
        runInBackground {
            val payload = buildScreenshotCommandPayload(
                filePrefix = "pc-screenshot",
                quality = 70,
                maxWidth = 0,
                maxHeight = 0,
            )
            val handle = CommandDispatchWorker.enqueue(
                context = this,
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = store.pairedPcId,
                type = "screenshot",
                payload = payload,
                label = "Screenshot",
                awaitResult = true,
                timeoutMs = 25_000,
                pollIntervalMs = 300,
            )
            runOnUiThread {
                binding.resultText.text = "Screenshot -> komut kuyruga alindi. Uygulama kapansa da PC'ye iletilecek."
                appendLog("Screenshot kuyruga alindi.")
                observeDurableCommand(handle, "Screenshot") { screenshotPayload ->
                    applyScreenshotResultAsync(
                        payload = screenshotPayload,
                        filePrefix = "pc-screenshot",
                        successMessagePrefix = "Screenshot alindi",
                    )
                }
            }
        }
    }

    private fun buildScreenshotCommandPayload(
        filePrefix: String,
        quality: Int,
        maxWidth: Int,
        maxHeight: Int,
    ): JSONObject {
        val payload = JSONObject()
            .put("quality", quality)
            .put("maxWidth", maxWidth)
            .put("maxHeight", maxHeight)

        return attachR2ImageDelivery(payload, filePrefix)
    }

    private fun attachR2ImageDelivery(payload: JSONObject, filePrefix: String): JSONObject {
        if (!shouldTryR2Transfers()) {
            return payload
        }

        val reservation = runCatching {
            api.reserveFile(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = requirePcId(),
                direction = "pc-download",
                fileName = "$filePrefix-${System.currentTimeMillis()}.jpg",
            )
        }.getOrElse { error ->
            if (isR2UnsupportedError(error.message)) {
                markWorkerAsLegacy()
                return payload
            }
            throw error
        }

        if (workerSupportsR2 != true) {
            setWorkerCapabilityState(true)
        }
        return payload
            .put("delivery", "r2")
            .put("objectKey", reservation.objectKey)
    }

    private fun applyScreenshotResultAsync(
        payload: JSONObject,
        filePrefix: String,
        successMessagePrefix: String,
        onApplied: (() -> Unit)? = null,
    ) {
        runInBackground {
            val bytes = readImageBytesFromPayload(payload)
            if (bytes.isEmpty()) {
                throw IllegalStateException("Screenshot sonucu bos dondu.")
            }

            runOnUiThread {
                lastScreenshotBytes = bytes
                lastScreenshotFileName = "$filePrefix-${System.currentTimeMillis()}.jpg"
                lastScreenshotWidth = payload.optInt("width", 0)
                lastScreenshotHeight = payload.optInt("height", 0)
                renderCurrentScreenshotPreview()
                binding.resultText.text = "$successMessagePrefix: ${payload.optInt("width")} x ${payload.optInt("height")}"
                onApplied?.invoke()
            }
        }
    }

    private fun readImageBytesFromPayload(payload: JSONObject): ByteArray {
        val objectKey = payload.optString("objectKey", "")
        if (payload.optString("delivery", "").equals("r2", ignoreCase = true) && objectKey.isNotBlank()) {
            val downloaded = api.downloadReservedFile(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                objectKey = objectKey,
            )
            runCatching { api.deleteReservedFile(store.workerUrl, store.ownerToken, objectKey) }
            return downloaded.bytes
        }

        val base64Image = payload.optString("imageBase64", "")
        return if (base64Image.isBlank()) {
            ByteArray(0)
        } else {
            Base64.decode(base64Image, Base64.DEFAULT)
        }
    }

    private fun renderCurrentScreenshotPreview() {
        if (!isActivityResumed && isLivePreviewRunning) return
        val bytes = lastScreenshotBytes
        if (bytes == null) {
            binding.screenshotPreview.setImageDrawable(null)
            binding.screenshotPreview.resetZoom()
            lastScreenshotWidth = 0
            lastScreenshotHeight = 0
            updateScreenshotActions()
            return
        }

        if (previewDecodeExecutor.isShutdown || !screenshotDecodeInFlight.compareAndSet(false, true)) return
        previewDecodeExecutor.execute {
            val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            runOnUiThread {
                screenshotDecodeInFlight.set(false)
                if (isDestroyed) {
                    bitmap?.recycle()
                    return@runOnUiThread
                }
                if (lastScreenshotBytes !== bytes) {
                    bitmap?.recycle()
                    renderCurrentScreenshotPreview()
                    return@runOnUiThread
                }
                if (bitmap == null) {
                    binding.screenshotPreview.setImageDrawable(null)
                    lastScreenshotBytes = null
                    lastScreenshotWidth = 0
                    lastScreenshotHeight = 0
                } else {
                    lastScreenshotWidth = bitmap.width
                    lastScreenshotHeight = bitmap.height
                    binding.screenshotPreview.setImageBitmap(bitmap)
                    if (isLivePreviewRunning && activeScreenVideoTrack == null) displayPreviewFps(false)
                }
                updateScreenshotActions()
            }
        }
    }

    private fun currentNotificationDisplayLimit(): Int = store.notificationDisplayLimit

    private fun updateNotificationLimitLabels() {
        val limit = currentNotificationDisplayLimit()
        binding.notificationCenterHeading.text = "Son $limit bildirim"
        if (lastRenderedNotifications.isEmpty()) {
            binding.notificationStatusText.text = "Son $limit bildirim burada gorunecek."
        }
    }

    private fun parseNotificationDisplayLimit(): Int? {
        val rawValue = binding.notificationDisplayLimitInput.text?.toString()?.trim().orEmpty()
        val parsed = rawValue.toIntOrNull()
        if (parsed == null || parsed !in MIN_NOTIFICATION_DISPLAY_LIMIT..MAX_NOTIFICATION_DISPLAY_LIMIT) {
            binding.notificationDisplayLimitInput.error =
                "$MIN_NOTIFICATION_DISPLAY_LIMIT ile $MAX_NOTIFICATION_DISPLAY_LIMIT arasinda bir sayi gir."
            return null
        }

        binding.notificationDisplayLimitInput.error = null
        return parsed
    }

    private fun shouldCheckBackgroundPermission(): Boolean {
        val lastCheckedAt = store.backgroundPermissionLastCheckedAt
        return lastCheckedAt == 0L || System.currentTimeMillis() - lastCheckedAt >= BACKGROUND_PERMISSION_RECHECK_MS
    }

    private fun handleBackgroundPermissionIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("open_background_settings", false) == true) {
            requestBackgroundPermission()
            intent.removeExtra("open_background_settings")
        }
    }

    private fun refreshBackgroundPermissionState(
        promptIfDue: Boolean,
        forceTimestampUpdate: Boolean = false,
    ) {
        val isGranted = isBackgroundPermissionGranted()
        val now = System.currentTimeMillis()
        val due = shouldCheckBackgroundPermission()

        store.backgroundPermissionGranted = isGranted
        if (forceTimestampUpdate || due) {
            store.backgroundPermissionLastCheckedAt = now
        }

        val nextCheckAt = if (store.backgroundPermissionLastCheckedAt == 0L) {
            "Ilk kontrol bekleniyor."
        } else {
            val nextCheck = store.backgroundPermissionLastCheckedAt + BACKGROUND_PERMISSION_RECHECK_MS
            "Bir sonraki otomatik kontrol: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(nextCheck)}"
        }

        val limitationNote =
            "Not: Android 10+ ve cihaz ureticisi kisitlari nedeniyle telefondan PC'ye pano senkronu arka planda garanti edilemez. Uygulama bunu denemeye devam eder, ancak cihaz engelleyebilir."
        val manufacturerNote = if (isMiuiFamilyDevice()) {
            "Bu cihazda ayrica Otomatik baslat ve pil kisitini Sinirsiz/Yok olarak ayarlamak gerekebilir."
        } else {
            null
        }

        binding.backgroundPermissionStatusText.text = if (isGranted) {
            buildString {
                append("Arka plan calisma izni acik. Bildirimler, canli baglanti ve PC'den telefona gelen pano daha stabil calisir.")
                append('\n')
                append(limitationNote)
                manufacturerNote?.let {
                    append('\n')
                    append(it)
                }
                append('\n')
                append(nextCheckAt)
            }
        } else {
            buildString {
                append("Arka plan calisma izni kapali gorunuyor. Batarya optimizasyonu bildirimleri, canli baglantiyi ve PC'den telefona gelen panoyu zayiflatabilir.")
                append('\n')
                append(limitationNote)
                manufacturerNote?.let {
                    append('\n')
                    append(it)
                }
                append('\n')
                append(nextCheckAt)
            }
        }
        binding.requestBackgroundPermissionButton.isEnabled = !isGranted
        updateSettingsTabBadge()

        if (!isGranted && promptIfDue) {
            AlertDialog.Builder(this)
                .setTitle("Arka plan izni onerilir")
                .setMessage(
                    buildString {
                        append("Batarya optimizasyonundan muaf olmak bildirimler, canli baglanti ve PC'den telefona gelen pano icin daha sagliklidir.")
                        append("\n\n")
                        append("Telefon -> PC clipboard senkronu ise Android kisiti nedeniyle diger uygulamalarda arka planda calismaz; bunun icin uygulamanin acik olmasi gerekir.")
                        if (isMiuiFamilyDevice()) {
                            append("\n\n")
                            append("Xiaomi/Redmi/POCO cihazlarda ayrica Otomatik baslat ve pil kisitini Sinirsiz/Yok yapman gerekebilir.")
                        }
                    },
                )
                .setPositiveButton("Ayarı ac") { _, _ -> requestBackgroundPermission() }
                .setNegativeButton("Sonra", null)
                .show()
        }
    }

    private fun requestBackgroundPermission() {
        if (isBackgroundPermissionGranted()) {
            refreshBackgroundPermissionState(promptIfDue = false, forceTimestampUpdate = true)
            showToast("Arka plan izni zaten acik.")
            return
        }

        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )

        val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (!tryStartFirstActivity(listOf(directIntent, fallbackIntent))) {
            showToast("Bu cihazda batarya optimizasyon ayari acilamadi.")
            return
        }

        if (isMiuiFamilyDevice()) {
            showToast("Xiaomi/Redmi/POCO cihazlarda ayrica Otomatik baslat ve pil kisitini Sinirsiz/Yok yap.")
        }
    }

    private fun openAdditionalBackgroundSettings() {
        if (!tryStartFirstActivity(buildAdditionalBackgroundSettingIntents())) {
            showToast("Ek arka plan ayari bu cihazda acilamadi.")
            return
        }

        showToast("Ek arka plan ayari acildi.")
    }

    private fun tryStartFirstActivity(intents: List<Intent>): Boolean {
        intents.forEach { intent ->
            try {
                startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }

    private fun buildAdditionalBackgroundSettingIntents(): List<Intent> {
        val packageUri = Uri.parse("package:$packageName")

        fun componentIntent(targetPackage: String, targetClass: String): Intent =
            Intent().apply {
                component = ComponentName(targetPackage, targetClass)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        return listOf(
            componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            componentIntent("com.miui.securitycenter", "com.miui.appmanager.ApplicationsDetailsActivity").apply {
                putExtra("package_name", packageName)
            },
            componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            componentIntent("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
            Intent(Settings.ACTION_APPLICATION_SETTINGS),
        )
    }

    private fun isBackgroundPermissionGranted(): Boolean {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return powerManager.isIgnoringBatteryOptimizations(packageName)
    }

    private fun updateFilesTabBadge() {
        val tab = binding.mainTabLayout.getTabAt(TAB_INDEX_FILES) ?: return
        val selectionCount = selectedRemoteEntries.size
        if (selectionCount <= 0) {
            tab.removeBadge()
            return
        }

        tab.orCreateBadge.apply {
            number = selectionCount.coerceAtMost(99)
            isVisible = true
        }
    }

    private fun updateNotificationsTabBadge(unreadCount: Int) {
        unreadNotificationCount = unreadCount
        val tab = binding.mainTabLayout.getTabAt(TAB_INDEX_NOTIFICATIONS) ?: return
        if (unreadCount <= 0) {
            tab.removeBadge()
            return
        }

        tab.orCreateBadge.apply {
            number = unreadCount.coerceAtMost(99)
            isVisible = true
        }
    }

    private fun updateSettingsTabBadge() {
        val tab = binding.mainTabLayout.getTabAt(TAB_INDEX_SETTINGS) ?: return
        if (store.backgroundPermissionGranted) {
            tab.removeBadge()
            return
        }

        tab.orCreateBadge.apply {
            clearNumber()
            isVisible = true
        }
    }

    private fun readStoredWorkerCapability(): Boolean? {
        return when (store.workerR2SupportState) {
            WORKER_R2_STATE_SUPPORTED -> true
            WORKER_R2_STATE_LEGACY -> false
            else -> null
        }
    }

    private fun setWorkerCapabilityState(supportsR2: Boolean?) {
        workerSupportsR2 = supportsR2
        store.workerR2SupportState = when (supportsR2) {
            true -> WORKER_R2_STATE_SUPPORTED
            false -> WORKER_R2_STATE_LEGACY
            null -> WORKER_R2_STATE_UNKNOWN
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            updateWorkerCapabilityStatusViews()
        } else {
            mainHandler.post { updateWorkerCapabilityStatusViews() }
        }
    }

    private fun updateWorkerCapabilityStatusViews() {
        val status = when {
            store.workerUrl.isBlank() -> Triple(
                "Worker dosya modu: Worker URL bekleniyor.",
                "Secili Worker: URL girilmedi.",
                R.color.text_secondary,
            )
            workerSupportsR2 == true -> Triple(
                "Worker dosya modu: R2 aktif. Buyuk dosya aktarimi hazir.",
                "Secili Worker: R2 destekliyor.",
                R.color.success_green,
            )
            workerSupportsR2 == false -> Triple(
                "Worker dosya modu: Legacy. Dosya limiti 256 KB.",
                "Secili Worker: R2 yok, legacy mod aktif.",
                R.color.warning_amber,
            )
            else -> Triple(
                "Worker dosya modu: Kontrol ediliyor. Gerekirse otomatik fallback denenir.",
                "Secili Worker: R2 destegi kontrol ediliyor.",
                R.color.text_secondary,
            )
        }

        val color = ContextCompat.getColor(this, status.third)
        binding.workerCapabilityStatusText.text = status.first
        binding.workerCapabilityStatusText.setTextColor(color)
        binding.selectedPcCapabilityText.text = status.second
        binding.selectedPcCapabilityText.setTextColor(color)
    }

    private fun refreshWorkerCapabilities(showFeedback: Boolean) {
        val workerUrl = normalizeWorkerUrl(binding.workerUrlInput.text.toString())
        if (workerUrl.isBlank()) {
            setWorkerCapabilityState(null)
            return
        }

        runInBackground {
            val healthResult = runCatching { api.getHealth(workerUrl) }
            val health = healthResult.getOrNull()
            val detectedSupport = when {
                health?.optJSONObject("capabilities")?.has("r2") == true -> health.optJSONObject("capabilities")?.optBoolean("r2")
                health?.has("supportsR2") == true -> health.optBoolean("supportsR2")
                else -> null
            }
            val error = healthResult.exceptionOrNull()

            runOnUiThread {
                setWorkerCapabilityState(detectedSupport)
            }

            if (showFeedback || error != null) {
                runOnUiThread {
                    error?.let {
                        val (message, detail) = describeUiError(it, "Worker durumu alinamadi.")
                        appendLog("Worker durumu alinamadi: $message")
                        detail?.let { raw -> appendLog("Detay: $raw") }
                    }

                    val message = when (detectedSupport) {
                        true -> "Worker R2 destekliyor. Dosya aktarimi gelismis modda calisacak."
                        false -> "Worker R2 desteklemiyor. Dosya aktarimi legacy modda calisacak."
                        null -> "Worker dosya modu belirlenemedi. Uygulama gerektiğinde otomatik fallback deneyecek."
                    }
                    appendLog(message)
                }
            }
        }
    }

    private fun shouldTryR2Transfers(): Boolean = workerSupportsR2 != false

    private fun markWorkerAsLegacy() {
        if (workerSupportsR2 != false) {
            setWorkerCapabilityState(false)
            runOnUiThread {
                appendLog("Bu Worker icin legacy dosya aktarim moduna gecildi.")
            }
        }
    }

    private fun isR2UnsupportedError(message: String?): Boolean {
        val text = message?.lowercase(Locale.ROOT).orEmpty()
        return text.contains("r2 bucket binding is missing") ||
            text.contains("bucket binding is missing") ||
            text.contains("/api/mobile/files/reserve") ||
            text.contains("objectkey") ||
            text == "not found" ||
            text.contains("\"error\":\"not found\"")
    }

    private fun setupP2pControls() {
        activeP2pScreenQualityProfile = resolveP2pScreenQualityProfile(store.p2pScreenQualityMode)
        activeP2pScreenFps = resolveP2pFps(store.p2pScreenFps)
        activeP2pCameraQualityProfile = resolveP2pCameraQualityProfile(store.p2pCameraQualityMode)
        activeP2pCameraFps = resolveP2pFps(store.p2pCameraFps)
        activeP2pVideoTransportMode = resolveP2pVideoTransportMode(store.p2pVideoTransportMode)
        binding.p2pVideoTransportSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            p2pVideoTransportOptions.map { it.label },
        )
        binding.p2pScreenQualitySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            p2pScreenQualityOptions.map { it.label },
        )
        binding.p2pScreenFpsSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            p2pFpsOptions.map { it.label },
        )
        binding.p2pCameraQualitySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            p2pCameraQualityOptions.map { it.label },
        )
        binding.p2pCameraFpsSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            p2pFpsOptions.map { it.label },
        )
        binding.p2pScreenQualitySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressP2pCallbacks) {
                    return
                }

                activeP2pScreenQualityProfile = p2pScreenQualityOptions.getOrElse(position) { P2P_SCREEN_PROFILE_ORIGINAL_30 }
                store.p2pScreenQualityMode = activeP2pScreenQualityProfile.modeId
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pScreenFpsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressP2pCallbacks) {
                    return
                }

                activeP2pScreenFps = p2pFpsOptions.getOrElse(position) { P2pFpsOption("30 FPS", 30) }.fps
                store.p2pScreenFps = activeP2pScreenFps
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pCameraQualitySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressP2pCallbacks) {
                    return
                }

                activeP2pCameraQualityProfile = p2pCameraQualityOptions.getOrElse(position) { P2P_CAMERA_PROFILE_720 }
                store.p2pCameraQualityMode = activeP2pCameraQualityProfile.modeId
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pCameraFpsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressP2pCallbacks) {
                    return
                }

                activeP2pCameraFps = p2pFpsOptions.getOrElse(position) { P2pFpsOption("30 FPS", 30) }.fps
                store.p2pCameraFps = activeP2pCameraFps
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pVideoTransportSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressP2pCallbacks) {
                    return
                }

                activeP2pVideoTransportMode =
                    p2pVideoTransportOptions.getOrElse(position) { p2pVideoTransportOptions.first() }.modeId
                store.p2pVideoTransportMode = activeP2pVideoTransportMode
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pMicrophoneInputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAudioDeviceCallbacks) {
                    return
                }
                availableAudioInputDevices.getOrNull(position)?.deviceNumber?.let { deviceNumber ->
                    store.selectedP2pMicrophoneDeviceNumber = deviceNumber
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.p2pPhoneMicOutputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAudioDeviceCallbacks) {
                    return
                }
                availableAudioOutputDevices.getOrNull(position)?.let { device ->
                    store.selectedPhoneMicOutputId = device.id
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.p2pMasterSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressP2pCallbacks) {
                return@setOnCheckedChangeListener
            }
            store.p2pEnabled = isChecked
            if (!isChecked) {
                closeP2pLiveSessions()
                closeP2pInputSession()
                stopP2pAudio()
                stopLiveSystemInfo()
                stopPhoneMicToPc()
            }
            updateP2pControls()
        }

        bindP2pFeatureSwitch(binding.p2pScreenLiveSwitch, P2pFeature.ScreenLive)
        bindP2pFeatureSwitch(binding.p2pCameraLiveSwitch, P2pFeature.CameraLive)
        bindP2pFeatureSwitch(binding.p2pRemoteControlSwitch, P2pFeature.RemoteControl)
        bindP2pFeatureSwitch(binding.p2pPcAudioSwitch, P2pFeature.PcAudio)
        bindP2pFeatureSwitch(binding.p2pMicrophoneAudioSwitch, P2pFeature.MicrophoneAudio)
        bindP2pFeatureSwitch(binding.p2pFileTransferSwitch, P2pFeature.FileTransfer)
        bindP2pFeatureSwitch(binding.p2pSystemMonitorSwitch, P2pFeature.SystemMonitor)
        bindP2pFeatureSwitch(binding.p2pProcessIconsSwitch, P2pFeature.ProcessIcons)
        bindP2pFeatureSwitch(binding.p2pPhoneMicToPcSwitch, P2pFeature.PhoneMicToPc)

        binding.startPcAudioButton.setOnClickListener { startP2pAudio(P2pFeature.PcAudio, "pc-audio") }
        binding.startMicrophoneAudioButton.setOnClickListener { startP2pAudio(P2pFeature.MicrophoneAudio, "microphone-audio") }
        binding.stopP2pAudioButton.setOnClickListener { stopP2pAudio() }
        binding.startPhoneMicToPcButton.setOnClickListener { startPhoneMicToPc() }
        binding.stopPhoneMicToPcButton.setOnClickListener { stopPhoneMicToPc() }

        updateP2pControls()
    }

    private fun bindP2pFeatureSwitch(
        switchView: androidx.appcompat.widget.SwitchCompat,
        feature: P2pFeature,
    ) {
        switchView.setOnCheckedChangeListener { _, isChecked ->
            if (suppressP2pCallbacks) {
                return@setOnCheckedChangeListener
            }

            if (isChecked && !store.p2pEnabled) {
                showToast("Once Ayarlar sekmesinden P2P ana ayarini ac.")
                binding.p2pSystemStatusText.text = "P2P ana ayari kapaliyken alt ozellikler acilamaz."
                suppressP2pCallbacks = true
                switchView.isChecked = false
                suppressP2pCallbacks = false
                return@setOnCheckedChangeListener
            }

            store.setP2pFeatureEnabled(feature, isChecked)
            updateP2pControls()
        }
    }

    private fun updateP2pControls() {
        val master = store.p2pEnabled
        activeP2pScreenQualityProfile = resolveP2pScreenQualityProfile(store.p2pScreenQualityMode)
        activeP2pScreenFps = resolveP2pFps(store.p2pScreenFps)
        activeP2pCameraQualityProfile = resolveP2pCameraQualityProfile(store.p2pCameraQualityMode)
        activeP2pCameraFps = resolveP2pFps(store.p2pCameraFps)
        activeP2pVideoTransportMode = resolveP2pVideoTransportMode(store.p2pVideoTransportMode)
        suppressP2pCallbacks = true
        binding.p2pMasterSwitch.isChecked = master
        binding.p2pScreenLiveSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.ScreenLive)
        binding.p2pCameraLiveSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.CameraLive)
        binding.p2pRemoteControlSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.RemoteControl)
        binding.p2pPcAudioSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.PcAudio)
        binding.p2pMicrophoneAudioSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.MicrophoneAudio)
        binding.p2pFileTransferSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.FileTransfer)
        binding.p2pSystemMonitorSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.SystemMonitor)
        binding.p2pProcessIconsSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.ProcessIcons)
        binding.p2pPhoneMicToPcSwitch.isChecked = store.getP2pFeatureEnabled(P2pFeature.PhoneMicToPc)
        binding.p2pVideoTransportSpinner.setSelection(
            p2pVideoTransportOptions.indexOfFirst { it.modeId == activeP2pVideoTransportMode }.coerceAtLeast(0),
            false,
        )
        binding.p2pScreenQualitySpinner.setSelection(
            p2pScreenQualityOptions.indexOfFirst { it.modeId == activeP2pScreenQualityProfile.modeId }.coerceAtLeast(0),
            false,
        )
        binding.p2pScreenFpsSpinner.setSelection(
            p2pFpsOptions.indexOfFirst { it.fps == activeP2pScreenFps }.let { if (it >= 0) it else 1 },
            false,
        )
        binding.p2pCameraQualitySpinner.setSelection(
            p2pCameraQualityOptions.indexOfFirst { it.modeId == activeP2pCameraQualityProfile.modeId }.let { if (it >= 0) it else 2 },
            false,
        )
        binding.p2pCameraFpsSpinner.setSelection(
            p2pFpsOptions.indexOfFirst { it.fps == activeP2pCameraFps }.let { if (it >= 0) it else 1 },
            false,
        )
        suppressP2pCallbacks = false

        val childViews = listOf(
            binding.p2pScreenLiveSwitch,
            binding.p2pCameraLiveSwitch,
            binding.p2pRemoteControlSwitch,
            binding.p2pPcAudioSwitch,
            binding.p2pMicrophoneAudioSwitch,
            binding.p2pFileTransferSwitch,
            binding.p2pSystemMonitorSwitch,
            binding.p2pProcessIconsSwitch,
            binding.p2pPhoneMicToPcSwitch,
            binding.p2pVideoTransportSpinner,
            binding.p2pMicrophoneInputSpinner,
            binding.p2pPhoneMicOutputSpinner,
            binding.p2pScreenQualitySpinner,
            binding.p2pScreenFpsSpinner,
            binding.p2pCameraQualitySpinner,
            binding.p2pCameraFpsSpinner,
        )
        childViews.forEach { it.isEnabled = master }
        binding.startPcAudioButton.isEnabled = store.effectiveP2p(P2pFeature.PcAudio)
        binding.startMicrophoneAudioButton.isEnabled = store.effectiveP2p(P2pFeature.MicrophoneAudio)
        binding.stopP2pAudioButton.isEnabled = audioRequested || activeAudioP2pSession != null
        binding.startPhoneMicToPcButton.isEnabled = store.effectiveP2p(P2pFeature.PhoneMicToPc) &&
            activePhoneMicP2pSession == null &&
            !phoneMicP2pConnecting.get()
        binding.stopPhoneMicToPcButton.isEnabled = activePhoneMicP2pSession != null || phoneMicP2pConnecting.get()
        binding.startLiveSystemInfoButton.isEnabled = store.effectiveP2p(P2pFeature.SystemMonitor) && activeSystemP2pSession == null
        binding.stopLiveSystemInfoButton.isEnabled = activeSystemP2pSession != null

        binding.p2pGlobalStatusText.text = if (master) {
            "P2P acik. Secilen ozellikler once P2P dener, uygun olanlarda otomatik fallback yapar."
        } else {
            "P2P kapali. Tum alt ozellikler effective-off ve eski Worker/R2 yolu kullanilir."
        }
        binding.p2pSystemStatusText.text = when {
            !master -> "P2P sistem ozellikleri ana ayar kapali oldugu icin devre disi."
            activeAudioP2pSession != null -> "P2P ses oturumu acik."
            audioRequested -> "P2P ses baglantisi kuruluyor."
            phoneMicP2pConnecting.get() -> "Telefon mikrofonu P2P baglantisi kuruluyor."
            activePhoneMicP2pSession != null -> "Telefon mikrofonu P2P ile PC'ye aktariliyor."
            activeSystemP2pSession != null -> "Canli sistem izleme P2P ile acik."
            activeInputP2pSession != null -> "P2P input oturumu acik."
            inputP2pConnecting.get() -> "P2P input oturumu baglaniyor."
            else -> "P2P sistem ozellikleri hazir."
        }
        if (!store.effectiveP2p(P2pFeature.RemoteControl)) {
            closeP2pInputSession()
        }
        updateLivePreviewButtons()
        updateCameraControls()
    }

    private fun startP2pAudio(feature: P2pFeature, sessionFeature: String) {
        if (!store.effectiveP2p(feature)) {
            showToast("Bu ses ozelligi icin P2P ana ayarini ve ilgili alt ayari ac.")
            binding.p2pSystemStatusText.text = "Ses ozelligi sadece P2P ile calisir; D1/R2 fallback yok."
            return
        }

        stopP2pAudio()
        audioRequested = true
        audioCancellation = NetworkCancellation()
        PreviewPlaybackService.start(applicationContext)
        if (!audioRequested) return
        val generation = audioSessionGeneration
        updateP2pControls()
        binding.p2pSystemStatusText.text = "P2P ses baglantisi kuruluyor..."
        appendP2pLog("${if (feature == P2pFeature.PcAudio) "PC sesi" else "Mikrofon"} oturumu başlatılıyor.")
        runInBackground(
            networkCancellation = audioCancellation,
            afterFailure = { error ->
                mainHandler.post {
                    if (generation != audioSessionGeneration) return@post
                    stopP2pAudio()
                    binding.p2pSystemStatusText.text = describeUiError(error, "P2P baglantisi kurulamadı.").first
                    appendP2pLog("Ses bağlantısı kurulamadı: ${error.message ?: error.javaClass.simpleName}")
                    updateP2pControls()
                }
            },
        ) {
            val options = JSONObject()
            if (feature == P2pFeature.MicrophoneAudio && store.selectedP2pMicrophoneDeviceNumber >= 0) {
                options.put("microphoneDeviceNumber", store.selectedP2pMicrophoneDeviceNumber)
            }
            val session = p2pClient.startSession(
                feature = sessionFeature,
                options = options,
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            if (generation != audioSessionGeneration) return@runOnUiThread
                            appendP2pLog("Ses: $status")
                            binding.p2pSystemStatusText.text = status
                        }
                    },
                    onAudio = { bytes, sampleRate, channels ->
                        synchronized(audioPlaybackLock) {
                            if (generation == audioSessionGeneration && audioRequested)
                                p2pAudioPlayer.playPcm16(bytes, sampleRate, channels)
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            if (generation != audioSessionGeneration) return@runOnUiThread
                            stopP2pAudio()
                            appendP2pLog("Ses hatası: $message")
                            binding.p2pSystemStatusText.text = "P2P ses hatasi: $message"
                        }
                    },
                ),
            )
            runOnUiThread {
                if (generation != audioSessionGeneration || !audioRequested || isDestroyed) {
                    session.close()
                    return@runOnUiThread
                }
                activeAudioP2pSession = session
                binding.p2pSystemStatusText.text =
                    if (feature == P2pFeature.PcAudio) "PC sesi P2P ile dinleniyor." else "Mikrofon P2P ile dinleniyor."
                updateP2pControls()
            }
        }
    }

    private fun stopP2pAudio() {
        synchronized(audioPlaybackLock) {
            audioSessionGeneration++
            audioRequested = false
            p2pAudioPlayer.stop()
        }
        audioCancellation.cancel()
        activeAudioP2pSession?.close()
        activeAudioP2pSession = null
        stopPreviewPlaybackIfIdle()
        updateP2pControls()
    }

    private fun startPhoneMicToPc() {
        if (!store.effectiveP2p(P2pFeature.PhoneMicToPc)) {
            showToast("Telefon mikrofonu -> PC icin P2P ana ayarini ve deneysel alt ayari ac.")
            binding.p2pSystemStatusText.text = "Telefon mikrofonu aktarimi sadece P2P ile calisir."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        stopPhoneMicToPc()
        if (!phoneMicP2pConnecting.compareAndSet(false, true)) {
            appendP2pLog("Telefon mikrofonu P2P baglantisi zaten kuruluyor.")
            return
        }
        val generation = ++phoneMicSessionGeneration
        binding.p2pSystemStatusText.text = "Telefon mikrofonu P2P baglantisi kuruluyor..."
        appendP2pLog("Telefon mikrofonu -> PC oturumu baslatiliyor.")
        updateP2pControls()
        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    phoneMicP2pConnecting.set(false)
                    activePhoneMicP2pSession = null
                    phoneMicStreamer?.close()
                    phoneMicStreamer = null
                    binding.p2pSystemStatusText.text =
                        describeUiError(error, "Telefon mikrofonu P2P baglantisi kurulamadi.").first
                    updateP2pControls()
                }
            },
        ) {
            val options = JSONObject()
            if (store.selectedPhoneMicOutputId.isNotBlank()) {
                options.put("audioOutputDeviceId", store.selectedPhoneMicOutputId)
            }
            val session = p2pClient.startSession(
                feature = "phone-mic-to-pc",
                options = options,
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            appendP2pLog("Telefon mikrofonu: $status")
                            binding.p2pSystemStatusText.text = status
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            appendP2pLog("Telefon mikrofonu hatasi: $message")
                            binding.p2pSystemStatusText.text = "Telefon mikrofonu hatasi: $message"
                            stopPhoneMicToPc()
                        }
                    },
                ),
            )
            runOnUiThread {
                if (generation != phoneMicSessionGeneration || !phoneMicP2pConnecting.get()) {
                    session.close()
                    return@runOnUiThread
                }
                phoneMicP2pConnecting.set(false)
                activePhoneMicP2pSession = session
                phoneMicStreamer = P2pMicrophoneStreamer(
                    onAudioPacket = { bytes, sampleRate, channels ->
                        session.sendPhoneAudio(bytes, sampleRate, channels)
                    },
                    onStats = { packets, bytesSent ->
                        runOnUiThread {
                            appendP2pLog("Telefon mikrofonu gonderiyor: $packets paket, $bytesSent byte.")
                        }
                    },
                    onStopped = { reason ->
                        runOnUiThread {
                            appendP2pLog("Telefon mikrofonu streamer durdu: $reason")
                            if (activePhoneMicP2pSession === session) {
                                binding.p2pSystemStatusText.text = reason
                                stopPhoneMicToPc()
                            }
                        }
                    },
                    onError = { error ->
                        runOnUiThread {
                            val message = friendlyErrorMessage(error.message, "Telefon mikrofonu kaydi durdu.")
                            appendP2pLog("Telefon mikrofonu kayit hatasi: $message")
                            binding.p2pSystemStatusText.text = message
                            stopPhoneMicToPc()
                        }
                    },
                ).also { it.start() }
                binding.p2pSystemStatusText.text = "Telefon mikrofonu PC hoparlorune aktariliyor."
                updateP2pControls()
            }
        }
    }

    private fun stopPhoneMicToPc() {
        phoneMicSessionGeneration += 1
        phoneMicP2pConnecting.set(false)
        phoneMicStreamer?.close()
        phoneMicStreamer = null
        activePhoneMicP2pSession?.close()
        activePhoneMicP2pSession = null
        updateP2pControls()
    }

    private fun sendP2pInputIfPossible(
        type: String,
        payload: JSONObject,
        allowScreenSessionFallback: Boolean = true,
    ): Boolean {
        if (!store.effectiveP2p(P2pFeature.RemoteControl)) {
            return false
        }

        val inputSession = activeInputP2pSession
        if (inputSession?.isOpen() == true && inputSession.sendInput(type, payload)) {
            return true
        }

        ensureInputP2pSession("input")
        return allowScreenSessionFallback &&
            activeScreenP2pSession?.isOpen() == true &&
            activeScreenP2pSession?.sendInput(type, payload) == true
    }

    private fun ensureInputP2pSession(reason: String) {
        if (!isActivityResumed || !store.effectiveP2p(P2pFeature.RemoteControl) || selectedPcIdOrNull() == null
            || android.os.SystemClock.elapsedRealtime() < inputRetryAfter) {
            return
        }
        if (activeInputP2pSession?.isOpen() == true || inputP2pConnecting.get()) {
            return
        }

        activeInputP2pSession?.close()
        activeInputP2pSession = null
        if (!inputP2pConnecting.compareAndSet(false, true)) {
            return
        }

        appendP2pLog("Input oturumu baglaniyor ($reason).")
        val generation = ++inputSessionGeneration
        runInBackground(
            executorService = inputExecutor,
            logErrors = false,
            afterFailure = { error ->
                mainHandler.post {
                    if (generation != inputSessionGeneration) return@post
                    inputRetryAfter = android.os.SystemClock.elapsedRealtime() + 30_000L
                    inputP2pConnecting.set(false)
                    activeInputP2pSession = null
                    appendP2pLog("Input oturumu kurulamadi: ${error.message ?: error.javaClass.simpleName}")
                    updateP2pControls()
                }
            },
        ) {
            val session = p2pClient.startSession(
                feature = "remote-input",
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            appendP2pLog("Input: $status")
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            appendP2pLog("Input hatasi: $message")
                            if (generation != inputSessionGeneration) return@runOnUiThread
                            inputRetryAfter = android.os.SystemClock.elapsedRealtime() + 30_000L
                            val sessionToClose = activeInputP2pSession
                            activeInputP2pSession = null
                            inputP2pConnecting.set(false)
                            sessionToClose?.close()
                            updateP2pControls()
                        }
                    },
                ),
                timeoutMs = 8_000,
            )
            runOnUiThread {
                if (generation != inputSessionGeneration || !isActivityResumed || isDestroyed) {
                    session.close()
                    return@runOnUiThread
                }
                activeInputP2pSession?.close()
                activeInputP2pSession = session
                inputP2pConnecting.set(false)
                appendP2pLog("Input oturumu acik.")
                updateP2pControls()
            }
        }
    }

    private fun closeP2pInputSession() {
        inputSessionGeneration++
        inputP2pConnecting.set(false)
        activeInputP2pSession?.close()
        activeInputP2pSession = null
    }

    private fun setupCameraControls() {
        binding.cameraQualitySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            cameraQualityOptions.map { it.label },
        )
        binding.cameraLiveModeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            cameraLiveModeOptions.map { it.label },
        )

        binding.cameraSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCameraSelectionCallback || availableCameraDevices.isEmpty()) {
                    return
                }

                val device = availableCameraDevices.getOrNull(position) ?: return
                selectedCameraId = device.id
                selectedPcIdOrNull()?.let { scopedPcId -> store.setSelectedCameraId(scopedPcId, device.id) }
                updateCameraControls()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.cameraQualitySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCameraQualityCallback) {
                    return
                }

                activeCameraQualityProfile = cameraQualityOptions.getOrElse(position) { CAMERA_QUALITY_PROFILE_HD_720 }
                selectedPcIdOrNull()?.let { scopedPcId -> store.setCameraQualityMode(scopedPcId, activeCameraQualityProfile.modeId) }
                updateCameraControls()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.cameraLiveModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCameraLiveModeCallback) {
                    return
                }

                activeCameraLiveModeOption = cameraLiveModeOptions.getOrElse(position) { CAMERA_LIVE_MODE_OPTION_SESSION }
                selectedPcIdOrNull()?.let { scopedPcId -> store.setCameraLiveMode(scopedPcId, activeCameraLiveModeOption.modeId) }
                updateCameraControls()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.cameraMirrorSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCameraMirrorCallback) {
                return@setOnCheckedChangeListener
            }

            selectedPcIdOrNull()?.let { scopedPcId -> store.setCameraMirrorEnabled(scopedPcId, isChecked) }
            updateCameraPreview()
        }

        binding.refreshCameraListButton.setOnClickListener { refreshCameraList(showFeedback = true) }
        binding.cameraSnapshotButton.setOnClickListener { requestCameraSnapshot() }
        binding.startCameraPreviewButton.setOnClickListener { startCameraPreview() }
        binding.stopCameraPreviewButton.setOnClickListener { stopCameraPreview() }
        binding.saveCameraPreviewButton.setOnClickListener { saveCurrentCameraPreview() }
        binding.cameraPreviewImage.setOnImageTapListener { _, _ -> openCameraPreviewDialog() }
    }

    private fun setupButtons() {
        binding.copyLogButton.setOnClickListener {
            copyCurrentLogToClipboard()
        }
        binding.shortcutReorderButton.setOnClickListener {
            isShortcutReorderMode = !isShortcutReorderMode
            shortcutDropHandled = false
            clearShortcutDragState(refreshGrid = false)
            renderShortcutGrid()
            showToast(
                if (isShortcutReorderMode) {
                    "Siralama modu acildi. Karti basili tutup surukleyebilirsin."
                } else {
                    "Siralama modu kapatildi."
                },
            )
        }
        binding.shortcutGrid.setOnDragListener { _, event -> handleShortcutGridDrag(event) }
        binding.saveConfigButton.setOnClickListener {
            persistLocalConfig()
            appendLog("Yerel ayarlar kaydedildi.")
            refreshWorkerCapabilities(showFeedback = true)
        }
        binding.requestBackgroundPermissionButton.setOnClickListener {
            requestBackgroundPermission()
        }
        binding.checkBackgroundPermissionButton.setOnClickListener {
            refreshBackgroundPermissionState(promptIfDue = false, forceTimestampUpdate = true)
        }
        binding.backgroundAdvancedSettingsButton.setOnClickListener {
            openAdditionalBackgroundSettings()
        }
        binding.autoStartServiceSwitch.isChecked = store.autoStartServiceEnabled
        binding.autoStartServiceSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAutoStartServiceCallback) {
                return@setOnCheckedChangeListener
            }
            store.autoStartServiceEnabled = isChecked
            if (isChecked) {
                RemoteBackgroundService.start(applicationContext)
                showToast("Acilis sonrasi bildirim isleri etkinlestirildi.")
                if (!BackgroundPermissionMonitorWorker.isBackgroundPermissionGranted(this)) {
                    showToast("Ipucu: Guvenilirlik icin pil optimizasyonundan muaf tut ('Izni iste').")
                }
            } else {
                RemoteBackgroundService.stop(applicationContext)
                showToast("Acilis sonrasi otomatik baslatma kapatildi.")
            }
        }
        binding.agentHiddenModeSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAgentVisibilityCallback) {
                return@setOnCheckedChangeListener
            }
            setAgentVisibility(isChecked)
        }

        binding.pairButton.setOnClickListener {
            persistLocalConfig()
            val pairingCode = binding.pairingCodeInput.text.toString().trim()
            runInBackground {
                ensureFcmTokenReady()

                val result = api.pairDevice(
                    workerUrl = store.workerUrl,
                    deviceName = store.deviceName,
                    pairingCode = pairingCode,
                    fcmToken = store.fcmToken,
                    existingOwnerToken = store.ownerToken.takeIf { it.isNotBlank() },
                )

                store.ownerToken = result.ownerToken
                store.pairedPcId = result.pcId
                store.pairedPcName = result.pcName

                runOnUiThread {
                    updateSelectedPcDisplay(result.pcName, result.status)
                    binding.unpairButton.isEnabled = true
                    binding.statusText.text = "Paired: ${result.pcName} (${result.status})"
                    appendLog("Telefon eslesti: ${result.pcName}")
                    refreshPcState()
                    refreshAgentVisibility(showFeedback = false)
                    refreshUsageSummary()
                    updateSettingsTabBadge()
                }

                registerTokenIfPossible()
            }
        }

        binding.refreshStatusButton.setOnClickListener {
            refreshPcState()
            refreshWorkerCapabilities(showFeedback = false)
            refreshAgentVisibility(showFeedback = false)
        }
        binding.selectPcButton.setOnClickListener { showPcSelectionDialog() }
        binding.loadNotificationSettingsButton.setOnClickListener { loadNotificationSettings() }
        binding.saveNotificationSettingsButton.setOnClickListener { saveNotificationSettings() }
        binding.refreshNotificationCenterButton.setOnClickListener { loadNotificationCenter() }
        binding.markAllNotificationsReadButton.setOnClickListener { markAllNotificationsRead() }

        binding.manageNotificationButtonsButton.setOnClickListener { openNotificationMacroEditor() }
        refreshNotificationMacroSummary()

        binding.lockButton.setOnClickListener { sendAwaitedCommand("Ekran kilitle", "lock") }
        binding.shutdownButton.setOnClickListener { sendAwaitedCommand("Bilgisayari zorla kapat", "shutdown") }
        binding.restartButton.setOnClickListener { sendAwaitedCommand("Zorla yeniden baslat", "restart") }
        binding.logoffButton.setOnClickListener { sendAwaitedCommand("Oturumu kapat", "logoff") }
        binding.unpairButton.setOnClickListener { unpairCurrentPc() }

        binding.playPauseButton.setOnClickListener {
            sendAwaitedCommand("Play/Pause", "media", JSONObject().put("action", "play-pause"))
        }
        binding.stopButton.setOnClickListener {
            sendAwaitedCommand("Stop", "media", JSONObject().put("action", "stop"))
        }
        binding.nextTrackButton.setOnClickListener {
            sendAwaitedCommand("Sonraki", "media", JSONObject().put("action", "next"))
        }
        binding.previousTrackButton.setOnClickListener {
            sendAwaitedCommand("Onceki", "media", JSONObject().put("action", "previous"))
        }
        binding.refreshAudioDevicesButton.setOnClickListener {
            refreshAudioDevices(showFeedback = true)
        }
        binding.audioOutputSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAudioDeviceCallbacks) {
                    return
                }
                availableAudioOutputDevices.getOrNull(position)?.let { device ->
                    if (device.id != store.selectedWindowsAudioOutputId) {
                        setDefaultAudioOutput(device)
                    }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.volumeSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressVolumeCallback) {
                    return
                }
                currentVolumeLevel = progress.coerceIn(0, 100)
                updateVolumeLevelText()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (!suppressVolumeCallback) {
                    setWindowsVolume((seekBar?.progress ?: currentVolumeLevel).coerceIn(0, 100))
                }
            }
        })
        binding.muteButton.setOnClickListener {
            sendAwaitedCommand(
                "Mute",
                "volume",
                JSONObject().put("action", "mute"),
                onSuccess = { payload -> applyAudioState(payload.optJSONObject("audio") ?: payload) },
            )
        }

        binding.launchChromeButton.setOnClickListener { launchPresetApp("Chrome", "chrome") }
        binding.launchOperaButton.setOnClickListener { launchPresetApp("Opera", "opera") }
        binding.launchSpotifyButton.setOnClickListener { launchPresetApp("Spotify", "spotify") }
        binding.launchDiscordButton.setOnClickListener { launchPresetApp("Discord", "discord") }
        binding.launchCoreAppsButton.setOnClickListener {
            val applications = JSONArray()
                .put(JSONObject().put("path", "chrome"))
                .put(JSONObject().put("path", "spotify"))
                .put(JSONObject().put("path", "discord"))

            sendAwaitedCommand(
                label = "Chrome + Spotify + Discord",
                type = "macro-run",
                payload = JSONObject().put("applications", applications),
            )
        }
        binding.launchCustomAppButton.setOnClickListener {
            val path = binding.customAppPathInput.text.toString().trim()
            if (path.isBlank()) {
                showToast("Once custom uygulama yolu sec.")
                return@setOnClickListener
            }

            sendAwaitedCommand(
                label = "Custom uygulama",
                type = "app-launch",
                payload = JSONObject()
                    .put("path", path)
                    .put("arguments", binding.customAppArgumentsInput.text.toString().trim()),
            )
        }

        binding.loadForegroundProcessesButton.setOnClickListener { loadProcessList("foreground") }
        binding.loadAllProcessesButton.setOnClickListener { loadProcessList("all") }
        binding.reloadProcessIconsButton.setOnClickListener { reloadVisibleProcessIcons() }
        binding.killSelectedProcessButton.setOnClickListener { killSelectedProcess() }
        binding.processSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(processSearchRenderRunnable)
                mainHandler.postDelayed(processSearchRenderRunnable, PROCESS_SEARCH_DEBOUNCE_MS)
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.refreshSystemInfoButton.setOnClickListener { loadSystemInfo() }
        binding.startLiveSystemInfoButton.setOnClickListener { startLiveSystemInfo() }
        binding.stopLiveSystemInfoButton.setOnClickListener { stopLiveSystemInfo() }

        binding.clipboardSetButton.setOnClickListener {
            sendAwaitedCommand(
                label = "Clipboard gonder",
                type = "clipboard-set",
                payload = JSONObject().put("text", binding.clipboardInput.text.toString()),
            )
        }
        binding.clipboardGetButton.setOnClickListener {
            sendAwaitedCommand("Clipboard oku", "clipboard-get") { payload ->
                val text = payload.optString("text", "")
                binding.clipboardInput.setText(text)
                binding.resultText.text = if (text.isBlank()) "Clipboard bos." else "Clipboard: $text"
            }
        }
        binding.clipboardClearButton.setOnClickListener {
            binding.clipboardInput.setText("")
            sendAwaitedCommand(
                label = "Clipboard temizle",
                type = "clipboard-set",
                payload = JSONObject().put("text", ""),
            )
        }
        binding.clipboardSyncSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressClipboardSwitchCallback) {
                return@setOnCheckedChangeListener
            }

            val scopedPcId = selectedPcIdOrNull()
            if (scopedPcId == null) {
                setClipboardSyncSwitchChecked(false)
                stopClipboardSync()
                showToast("Clipboard sync icin once bir PC sec.")
                return@setOnCheckedChangeListener
            }

            store.setClipboardSyncEnabled(scopedPcId, isChecked)
            if (enabledClipboardSyncPcIds().isNotEmpty()) {
                startClipboardSync()
            } else {
                stopClipboardSync()
            }
        }
        binding.backgroundClipboardMonitoringSwitch.setOnCheckedChangeListener { _, _ ->
            if (suppressBackgroundClipboardSwitchCallback) {
                return@setOnCheckedChangeListener
            }

            store.backgroundClipboardMonitoringEnabled = false
            setBackgroundClipboardMonitoringSwitchChecked(false)
            showToast("Deneysel arka plan pano takibi bu surumde kapali. Normal pano senkronu uygulama acikken calisir.")
        }
        binding.sendKeyboardButton.setOnClickListener {
            val text = binding.keyboardInput.text.toString()
            if (text.isBlank()) {
                showToast("Klavye metni bos olamaz.")
                return@setOnClickListener
            }

            sendAwaitedCommand(
                label = "Klavye metni gonder",
                type = "input-keyboard",
                payload = JSONObject()
                    .put("text", text)
                    .put("mode", "unicode"),
            )
        }
        binding.sendEnterButton.setOnClickListener { sendKeyboardShortcut("Enter", "{ENTER}") }
        binding.sendBackspaceButton.setOnClickListener { sendKeyboardShortcut("Backspace", "{BACKSPACE}") }
        binding.sendTabButton.setOnClickListener { sendKeyboardShortcut("Tab", "{TAB}") }
        binding.sendEscButton.setOnClickListener { sendKeyboardShortcut("Esc", "{ESC}") }
        binding.ctrlAButton.setOnClickListener { sendKeyboardShortcut("Ctrl+A", "^a") }
        binding.ctrlCButton.setOnClickListener { sendKeyboardShortcut("Ctrl+C", "^c") }
        binding.ctrlVButton.setOnClickListener { sendKeyboardShortcut("Ctrl+V", "^v") }
        binding.ctrlXButton.setOnClickListener { sendKeyboardShortcut("Ctrl+X", "^x") }

        binding.dragModeButton.setOnClickListener {
            isDragModeEnabled = !isDragModeEnabled
            updateDragButton()
        }
        binding.middleClickButton.setOnClickListener {
            sendAwaitedCommand("Orta tik", "input-mouse", JSONObject().put("action", "middle-click"))
        }
        binding.mouseUpButton.setOnClickListener { sendMouseMove("Yukari", 0, -80) }
        binding.mouseDownButton.setOnClickListener { sendMouseMove("Asagi", 0, 80) }
        binding.mouseLeftButton.setOnClickListener { sendMouseMove("Sola", -80, 0) }
        binding.mouseRightButton.setOnClickListener { sendMouseMove("Saga", 80, 0) }
        binding.leftClickButton.setOnClickListener {
            sendAwaitedCommand("Sol tik", "input-mouse", JSONObject().put("action", "left-click"))
        }
        binding.rightClickButton.setOnClickListener {
            sendAwaitedCommand("Sag tik", "input-mouse", JSONObject().put("action", "right-click"))
        }
        binding.scrollUpButton.setOnClickListener {
            sendAwaitedCommand("Scroll yukari", "input-mouse", JSONObject().put("action", "scroll").put("delta", 240))
        }
        binding.scrollDownButton.setOnClickListener {
            sendAwaitedCommand("Scroll asagi", "input-mouse", JSONObject().put("action", "scroll").put("delta", -240))
        }
        binding.touchpadView.setOnTouchListener { _, event -> handleTouchpadEvent(event) }

        binding.listRootsButton.setOnClickListener {
            binding.filesPathInput.setText("")
            listRemoteFiles("")
        }
        binding.listFilesButton.setOnClickListener {
            listRemoteFiles(binding.filesPathInput.text.toString().trim())
        }
        binding.goUpButton.setOnClickListener {
            listRemoteFiles(currentRemoteParentPath.orEmpty())
        }
        binding.createFolderButton.setOnClickListener { createRemoteFolder() }
        binding.pickUploadFileButton.setOnClickListener {
            val targetDirectory = binding.filesPathInput.text.toString().trim()
            if (targetDirectory.isBlank()) {
                showToast("Yukleme icin once bir klasor ac.")
                return@setOnClickListener
            }

            uploadFileLauncher.launch("*/*")
        }
        binding.pickImageUploadButton.setOnClickListener {
            val targetDirectory = binding.filesPathInput.text.toString().trim()
            if (targetDirectory.isBlank()) {
                showToast("Resim yuklemek icin once bir klasor ac.")
                return@setOnClickListener
            }

            uploadImageLauncher.launch("image/*")
        }
        binding.launchSelectedFileButton.setOnClickListener {
            val path = selectedRemoteFilePath ?: binding.customAppPathInput.text.toString().trim()
            if (path.isBlank()) {
                showToast("Once listeden bir dosya sec.")
                return@setOnClickListener
            }

            sendAwaitedCommand(
                label = "Secili dosyayi calistir",
                type = "app-launch",
                payload = JSONObject()
                    .put("path", path)
                    .put("arguments", binding.customAppArgumentsInput.text.toString().trim()),
            )
        }
        binding.downloadSelectedFileButton.setOnClickListener {
            downloadSelectedRemoteFiles()
        }
        binding.previewSelectedFileButton.setOnClickListener { previewSelectedRemoteFile() }
        binding.clearFileSelectionButton.setOnClickListener { clearRemoteSelection() }
        binding.renameSelectedFileButton.setOnClickListener { renameSelectedRemoteEntry() }
        binding.deleteSelectedFileButton.setOnClickListener { deleteSelectedRemoteEntry() }
        binding.deleteMultiSelectedFilesButton.setOnClickListener { deleteMultiSelectedRemoteEntries() }

        binding.screenshotButton.setOnClickListener { requestScreenshot() }
        binding.openScreenshotButton.setOnClickListener { openScreenshotDialog() }
        binding.saveScreenshotButton.setOnClickListener { saveCurrentScreenshot() }
        binding.toggleScreenshotClickModeButton.setOnClickListener {
            isScreenshotClickModeEnabled = !isScreenshotClickModeEnabled
            updateScreenshotActions()
            showToast(if (isScreenshotClickModeEnabled) "Tiklama modu acildi." else "Tiklama modu kapandi.")
        }
        binding.screenshotPreview.setOnImageTapListener { x, y -> handleScreenshotPreviewTap(x, y) }
        binding.screenshotLeftClickButton.setOnClickListener {
            sendAwaitedCommand("Screenshot sol tik", "input-mouse", JSONObject().put("action", "left-click"))
        }
        binding.screenshotRightClickButton.setOnClickListener {
            sendAwaitedCommand("Screenshot sag tik", "input-mouse", JSONObject().put("action", "right-click"))
        }
        binding.startLivePreviewButton.setOnClickListener { startLivePreview(LIVE_PREVIEW_PROFILE_ORIGINAL) }
        binding.startHdLivePreviewButton.setOnClickListener { startLivePreview(LIVE_PREVIEW_PROFILE_HD_1080) }
        binding.stopLivePreviewButton.setOnClickListener { stopLivePreview() }
    }

    private fun persistLocalConfig() {
        val previousWorkerUrl = store.workerUrl
        val normalizedWorkerUrl = normalizeWorkerUrl(binding.workerUrlInput.text.toString())
        if (normalizedWorkerUrl != previousWorkerUrl) {
            val hadExistingSession = store.ownerToken.isNotBlank() || store.pairedPcId.isNotBlank()
            setWorkerCapabilityState(null)
            clearPairingState(resetLogs = false)
            if (hadExistingSession) {
                appendLog("Worker URL degisti. Eski eslesme ve oturum bilgileri temizlendi.")
            }
        }
        store.workerUrl = normalizedWorkerUrl
        store.deviceName = binding.deviceNameInput.text.toString().ifBlank { Build.MODEL ?: "Android" }
        updateWorkerCapabilityStatusViews()
    }

    private fun registerTokenIfPossible() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || store.fcmToken.isBlank()) {
            return
        }

        runInBackground {
            runCatching {
                api.registerToken(store.workerUrl, store.ownerToken, store.deviceName, store.fcmToken)
            }.onSuccess { sent ->
                if (sent) runOnUiThread { appendLog("Token worker'a bildirildi.") }
            }.onFailure { error ->
                runOnUiThread {
                    val (message, detail) = describeUiError(error, "Token guncellenemedi.")
                    appendLog("Token guncellenemedi: $message")
                    detail?.let { raw -> appendLog("Detay: $raw") }
                }
            }
        }
    }

    private fun refreshPcState(showErrors: Boolean = true, logSuccess: Boolean = true) {
        if (isPcRefreshInFlight) {
            if (showErrors) {
                appendLog("PC durumu zaten yenileniyor; yeni istek beklemeye alinmadi.")
            }
            return
        }

        isPcRefreshInFlight = true
        persistLocalConfig()
        runInBackground(
            logErrors = showErrors,
            afterFailure = { mainHandler.post { isPcRefreshInFlight = false } },
        ) {
            ensureOwnerTokenReady()
            val pcsJson = api.listPcs(store.workerUrl, store.ownerToken)
            val pcs = buildList {
                for (index in 0 until pcsJson.length()) {
                    val pc = pcsJson.optJSONObject(index) ?: continue
                    add(
                        RemotePcSummary(
                            id = pc.optString("id"),
                            name = pc.optString("name", "PC"),
                            status = pc.optString("status", "unknown"),
                            lastEventType = pc.optString("lastEventType", "-"),
                            lastSeenAt = pc.optLong("lastSeenAt", 0L),
                            platform = pc.optString("platform", "windows"),
                        ),
                    )
                }
            }

            if (pcs.isEmpty()) {
                runOnUiThread {
                    isPcRefreshInFlight = false
                    clearPairingState(resetLogs = false)
                    binding.statusText.text = "Eslestirilmis PC bulunamadi."
                    renderUsageSummaryPlaceholder()
                    renderPcSummary(emptyList())
                    appendLog("Hesaba bagli PC bulunamadi.")
                }
                return@runInBackground
            }

            val selectedPc = findPreferredPc(pcs)
            availablePcs = pcs
            store.pairedPcId = selectedPc.id
            store.pairedPcName = selectedPc.name

            runOnUiThread {
                isPcRefreshInFlight = false
                renderPcSummary(pcs)
                updateSelectedPcDisplay(selectedPc.name, selectedPc.status)
                val scopeChanged = appliedPcScopeId != selectedPc.id
                applySelectedPcScopedState(restoreLivePreview = true)
                if (scopeChanged && isActivityResumed) startOwnerEvents()
                binding.statusText.text = buildString {
                    append("${selectedPc.name} -> ${selectedPc.status}")
                    append(" | son olay: ${selectedPc.lastEventType}")
                    if (selectedPc.lastSeenAt > 0L) {
                        append('\n')
                        append("Son gorulme: ")
                        append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(selectedPc.lastSeenAt))
                    }
                }
                refreshUsageSummary()
                loadNotificationSettings()
                loadNotificationCenter()
                val now = System.currentTimeMillis()
                if (logSuccess && now - lastPcStatusLogAt > 10_000L) {
                    appendLog("PC durumu guncellendi.")
                    lastPcStatusLogAt = now
                }
            }
        }
    }

    private fun renderPcSummary(pcs: List<RemotePcSummary>) {
        availablePcs = pcs
        binding.pcListSummaryText.text = if (pcs.isEmpty()) {
            "Hesaba bagli PC bulunmuyor."
        } else {
            pcs.joinToString(separator = "\n") { pc ->
                val selectedLabel = if (pc.id == store.pairedPcId) " [SECILI]" else ""
                "${pc.name} • ${pc.status} • ${pc.lastEventType}$selectedLabel"
            }
        }
        binding.selectPcButton.isEnabled = pcs.size > 1
        binding.unpairButton.isEnabled = store.pairedPcId.isNotBlank()
    }

    private fun updateSelectedPcDisplay(name: String?, status: String?) {
        binding.selectedPcText.text = if (name.isNullOrBlank()) {
            "Secili PC: -"
        } else {
            "Secili PC: $name"
        }
        renderSelectedPcStatusBadge(status)
    }

    private fun renderSelectedPcStatusBadge(status: String?) {
        if (status.isNullOrBlank()) {
            binding.selectedPcStatusBadge.visibility = View.GONE
            return
        }

            val normalized = status.trim().lowercase(Locale.ROOT)
        val (label, colorRes) = when {
            normalized.contains("online") || normalized.contains("connected") -> "Cevrim ici" to R.color.success_green
            normalized.contains("sleep") || normalized.contains("away") -> "Uykuda" to R.color.warning_amber
            normalized.contains("offline") || normalized.contains("disconnected") -> "Cevrim disi" to R.color.status_offline
            normalized.contains("starting") || normalized.contains("busy") -> "Hazirlaniyor" to R.color.warning_amber
            else -> status.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } to R.color.surface_outline
        }

        val accentColor = ContextCompat.getColor(this, colorRes)
        binding.selectedPcStatusBadge.visibility = View.VISIBLE
        binding.selectedPcStatusBadge.text = label
        binding.selectedPcStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        binding.selectedPcStatusBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(999).toFloat()
            setColor(ColorUtils.setAlphaComponent(accentColor, 52))
            setStroke(dpToPx(1), accentColor)
        }
    }

    private fun showPcSelectionDialog() {
        if (availablePcs.isEmpty()) {
            showToast("Secilecek PC bulunamadi. Once durum yenile.")
            return
        }

        val labels = availablePcs.map { pc ->
            buildString {
                append(pc.name)
                append(" • ")
                append(pc.status)
                append(" • ")
                append(pc.lastEventType)
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Secili PC'yi degistir")
            .setItems(labels) { _, index ->
                val selected = availablePcs[index]
                store.pairedPcId = selected.id
                store.pairedPcName = selected.name
                updateSelectedPcDisplay(selected.name, selected.status)
                applySelectedPcScopedState(restoreLivePreview = true)
                renderPcSummary(availablePcs)
                appendLog("PC secildi: ${selected.name}")
                loadNotificationCenter()
                refreshUsageSummary()
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun loadNotificationSettings() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) {
            return
        }

        binding.notificationDisplayLimitInput.setText(currentNotificationDisplayLimit().toString())
        updateNotificationLimitLabels()
        runInBackground {
            val settings = api.getNotificationSettings(store.workerUrl, store.ownerToken)
            runOnUiThread {
                binding.startupNotificationSwitch.isChecked = settings.optBoolean("startupEnabled", true)
                binding.shutdownNotificationSwitch.isChecked = settings.optBoolean("shutdownEnabled", true)
                binding.agentStopNotificationSwitch.isChecked = settings.optBoolean("agentStopEnabled", true)
                binding.sleepNotificationSwitch.isChecked = settings.optBoolean("sleepEnabled", true)
                binding.wakeNotificationSwitch.isChecked = settings.optBoolean("wakeEnabled", true)
                binding.offlineNotificationSwitch.isChecked = settings.optBoolean("offlineEnabled", true)
                binding.commandFailedNotificationSwitch.isChecked = settings.optBoolean("commandFailedEnabled", true)
                binding.notificationSettingsText.text = "Bildirim ayarlari yuklendi."
            }
        }
    }

    private fun saveNotificationSettings() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) {
            showToast("Once PC ile esles.")
            return
        }

        val displayLimit = parseNotificationDisplayLimit() ?: return
        store.notificationDisplayLimit = displayLimit
        updateNotificationLimitLabels()

        val settings = JSONObject()
            .put("startupEnabled", binding.startupNotificationSwitch.isChecked)
            .put("shutdownEnabled", binding.shutdownNotificationSwitch.isChecked)
            .put("agentStopEnabled", binding.agentStopNotificationSwitch.isChecked)
            .put("sleepEnabled", binding.sleepNotificationSwitch.isChecked)
            .put("wakeEnabled", binding.wakeNotificationSwitch.isChecked)
            .put("offlineEnabled", binding.offlineNotificationSwitch.isChecked)
            .put("commandFailedEnabled", binding.commandFailedNotificationSwitch.isChecked)

        runInBackground {
            api.updateNotificationSettings(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                settings = settings,
            )

            runOnUiThread {
                binding.notificationSettingsText.text = "Bildirim ayarlari kaydedildi."
                appendLog("Bildirim ayarlari guncellendi.")
                loadNotificationCenter()
            }
        }
    }

    private fun loadNotificationCenter() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) {
            lastRenderedNotifications = emptyList()
            updateNotificationsTabBadge(0)
            updateNotificationLimitLabels()
            return
        }

        val displayLimit = currentNotificationDisplayLimit()
        runInBackground {
            val response = api.getNotificationCenter(store.workerUrl, store.ownerToken, limit = displayLimit)
            val unreadCount = response.optInt("unreadCount", 0)
            val notificationsJson = response.optJSONArray("notifications") ?: JSONArray()
            val notifications = buildList {
                for (index in 0 until notificationsJson.length()) {
                    val item = notificationsJson.optJSONObject(index) ?: continue
                    add(
                        RemoteNotificationItem(
                            id = item.optString("id"),
                            pcId = item.optString("pcId"),
                            type = item.optString("type", "system"),
                            title = item.optString("title"),
                            body = item.optString("body"),
                            isRead = item.optBoolean("isRead"),
                            createdAt = item.optLong("createdAt", 0L),
                        ),
                    )
                }
            }

            runOnUiThread {
                binding.notificationStatusText.text = "Son $displayLimit bildirim • okunmamis: $unreadCount"
                renderNotificationCenter(notifications.take(displayLimit), unreadCount)
            }
        }
    }

    private fun renderNotificationCenter(notifications: List<RemoteNotificationItem>, unreadCount: Int) {
        lastRenderedNotifications = notifications
        binding.notificationCenterContainer.removeAllViews()
        updateNotificationsTabBadge(unreadCount)
        updateNotificationLimitLabels()
        if (notifications.isEmpty()) {
            binding.notificationCenterContainer.addView(
                TextView(this).apply {
                    text = "Son bildirim yok."
                    setTextColor(getColor(R.color.text_secondary))
                },
            )
            return
        }

        notifications.forEach { notification ->
            val itemView = TextView(this).apply {
                setBackgroundResource(R.drawable.bg_section_outline)
                setPadding(24, 20, 24, 20)
                setTextColor(getColor(R.color.text_primary))
                text = buildString {
                    append(if (notification.isRead) "• " else "• YENI ")
                    append(notification.title)
                    append('\n')
                    append(notification.body)
                    if (notification.createdAt > 0L) {
                        append('\n')
                        append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(notification.createdAt))
                    }
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = 8
                }
                setOnClickListener {
                    if (!notification.isRead) {
                        markNotificationRead(notification.id)
                    }
                }
            }
            binding.notificationCenterContainer.addView(itemView)
        }

        if (unreadCount > 0) {
            appendLog("Okunmamis bildirim sayisi: $unreadCount")
        }
    }

    private fun markNotificationRead(notificationId: String) {
        runInBackground {
            api.markNotificationRead(store.workerUrl, store.ownerToken, notificationId)
            runOnUiThread {
                loadNotificationCenter()
            }
        }
    }

    private fun markAllNotificationsRead() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) {
            return
        }

        runInBackground {
            api.markAllNotificationsRead(store.workerUrl, store.ownerToken)
            runOnUiThread {
                binding.notificationStatusText.text = "Tum bildirimler okundu yapildi."
                loadNotificationCenter()
            }
        }
    }

    private fun unpairCurrentPc() {
        if (store.ownerToken.isBlank() || store.pairedPcId.isBlank()) {
            showToast("Kaldirilacak eslesme bulunamadi.")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Eslesmeyi kaldir")
            .setMessage("${store.pairedPcName.ifBlank { "Bu PC" }} ile telefon eslesmesini kaldirmak istiyor musun?")
            .setPositiveButton("Kaldir") { _, _ ->
                persistLocalConfig()
                runInBackground {
                    val pc = api.unpairPc(store.workerUrl, store.ownerToken, store.pairedPcId)
                    runOnUiThread {
                        appendLog("${pc.optString("name", "PC")} eslesmesi telefondan kaldirildi.")
                        binding.statusText.text = "${pc.optString("name", "PC")} kaldirildi. Kalan cihazlar yenileniyor."
                        refreshPcState()
                        refreshUsageSummary()
                    }
                }
            }
            .setNegativeButton("Iptal", null)
            .show()
    }

    private fun loadProcessList(scope: String) {
        sendAwaitedCommand(
            label = if (scope == "all") "Tum islemleri listele" else "Acik uygulamalari listele",
            type = "process-list",
            payload = JSONObject()
                .put("scope", scope)
                .put("includeIcons", scope != "all"),
        ) { payload ->
            val processesJson = payload.optJSONArray("processes") ?: JSONArray()
            val processes = buildList {
                for (index in 0 until processesJson.length()) {
                    val item = processesJson.optJSONObject(index) ?: continue
                    add(
                        RemoteProcessEntry(
                            processId = item.optInt("processId"),
                            processName = item.optString("processName"),
                            displayName = item.optString("displayName").ifBlank { item.optString("processName") },
                            windowTitle = item.optString("windowTitle"),
                            isForeground = item.optBoolean("isForeground"),
                            memoryMb = item.optDouble("memoryMb"),
                            publisher = item.optString("publisher").ifBlank { null },
                            iconBase64 = item.optString("iconBase64").ifBlank { null },
                        ),
                    )
                }
            }

            lastProcessEntries = processes
            lastProcessScope = scope
            processIconLoadGeneration += 1
            processIconRequestsInFlight.clear()
            processIconUnavailableIds.clear()
            processIconCache.clear()
            mainHandler.removeCallbacks(processSearchRenderRunnable)
            mainHandler.removeCallbacks(processIconFollowupRunnable)
            clearProcessSelection()
            val generation = processIconLoadGeneration
            renderProcessEntries(processes, scope, requestMissingIcons = false)
            mainHandler.post {
                if (generation == processIconLoadGeneration) {
                    requestMissingProcessIcons(currentRenderedProcessEntries(), trigger = "liste", logIfSkipped = true)
                }
            }
            if (scope == "all" && processes.isNotEmpty()) {
                binding.resultText.text = "Tum islemler listelendi: ${processes.size}. Ikonlar arka planda parca parca yukleniyor."
            }
            if (processes.isEmpty()) {
                binding.resultText.text = if (scope == "all") {
                    "Listelenecek islem bulunamadi."
                } else {
                    "Acik uygulama bulunamadi."
                }
            }
        }
    }

    private fun reloadVisibleProcessIcons() {
        if (lastProcessEntries.isEmpty()) {
            showToast("Once process listesini yukle.")
            appendLog("Process ikonlari yenilenemedi: process listesi bos.")
            return
        }

        processIconLoadGeneration += 1
        processIconRequestsInFlight.clear()
        processIconUnavailableIds.clear()
        processIconCache.clear()
        mainHandler.removeCallbacks(processIconFollowupRunnable)
        lastProcessEntries = lastProcessEntries.map { process -> process.copy(iconBase64 = null) }
        renderProcessEntries(lastProcessEntries, lastProcessScope, requestMissingIcons = false)
        val visibleProcesses = currentRenderedProcessEntries()
        appendLog("Process ikonlari yeniden istenecek: ${visibleProcesses.size}.")
        requestMissingProcessIcons(visibleProcesses, trigger = "manuel", logIfSkipped = true)
    }

    private fun renderProcessEntries(
        processes: List<RemoteProcessEntry>,
        scope: String,
        requestMissingIcons: Boolean = true,
    ) {
        mainHandler.removeCallbacks(processIconFollowupRunnable)
        binding.processListContainer.removeAllViews()
        val query = currentProcessQuery()
        val matchingProcesses = filteredProcessEntries(processes, query)
        val visibleProcesses = if (query.isBlank()) {
            matchingProcesses
        } else {
            matchingProcesses.take(PROCESS_SEARCH_RENDER_LIMIT)
        }

        if (processes.isEmpty()) {
            return
        }

        val header = Button(this).apply {
            isAllCaps = false
            isEnabled = false
            text = if (scope == "all") {
                buildProcessHeaderText("Tum islemler", visibleProcesses.size, matchingProcesses.size, processes.size, query)
            } else {
                buildProcessHeaderText("Acik / gorunen uygulamalar", visibleProcesses.size, matchingProcesses.size, processes.size, query)
            }
        }
        binding.processListContainer.addView(header)

        if (query.isNotBlank() && visibleProcesses.size < matchingProcesses.size) {
            binding.processListContainer.addView(
                TextView(this).apply {
                    text = "Cok fazla eslesme var; ilk ${visibleProcesses.size} sonuc gosteriliyor. Daha dar arama yazarsan liste hizlanir."
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    setPadding(0, 8, 0, 4)
                },
            )
        }

        if (visibleProcesses.isEmpty()) {
            binding.processListContainer.addView(
                TextView(this).apply {
                    text = "Aramaya uyan process bulunamadi."
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                },
            )
            return
        }

        visibleProcesses.forEach { process ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = 8
                }
            }

            row.addView(createProcessIconView(process))

            row.addView(
                androidx.appcompat.widget.AppCompatCheckBox(this).apply {
                    isChecked = process.processId in selectedProcessIds
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            selectedProcessIds += process.processId
                            selectedProcessName = process.processName
                            selectedProcessId = process.processId
                        } else {
                            selectedProcessIds -= process.processId
                            if (selectedProcessId == process.processId) {
                                selectedProcessName = null
                                selectedProcessId = null
                            }
                        }
                        updateProcessSelectionSummary()
                    }
                },
            )

            val selectButton = Button(this).apply {
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                text = buildString {
                    append(process.displayName.ifBlank { process.processName })
                    append(" | ")
                    append(process.processName)
                    append(" | PID ")
                    append(process.processId)
                    append(" | ")
                    append(String.format(Locale.getDefault(), "%.1f MB", process.memoryMb))
                    if (!process.publisher.isNullOrBlank()) {
                        append(" | ")
                        append(process.publisher)
                    }
                    if (process.isForeground) {
                        append(" | ON PLAN")
                    }
                    if (process.windowTitle.isNotBlank() && process.windowTitle != process.displayName) {
                        append('\n')
                        append(process.windowTitle)
                    }
                }
                setOnClickListener {
                    updateSelectedProcess(process)
                    focusProcessWindow(process)
                }
            }
            row.addView(selectButton)

            row.addView(
                Button(this).apply {
                    isAllCaps = false
                    text = "Kapat"
                    setOnClickListener {
                        updateSelectedProcess(process)
                        killSelectedProcess()
                    }
                },
            )

            binding.processListContainer.addView(row)
        }

        if (requestMissingIcons) {
            requestMissingProcessIcons(visibleProcesses, trigger = "render")
        }
    }

    private fun focusProcessWindow(process: RemoteProcessEntry) {
        appendLog("Process one aliniyor: ${process.processName} (${process.processId})")
        sendAwaitedCommand(
            label = "Process one al",
            type = "app-focus",
            payload = JSONObject().put("processId", process.processId),
            showProgress = false,
            logDispatch = false,
            showErrorToast = false,
            onFailure = { message -> appendLog("Process one alinamadi: $message") },
            onSuccess = { appendLog("Process one alindi: ${process.processName}") },
        )
    }

    private fun currentProcessQuery(): String {
        return binding.processSearchInput.text.toString().trim()
    }

    private fun filteredProcessEntries(processes: List<RemoteProcessEntry>, query: String): List<RemoteProcessEntry> {
        if (query.isBlank()) {
            return processes
        }

        return processes.filter { process -> processMatchesQuery(process, query) }
    }

    private fun currentRenderedProcessEntries(): List<RemoteProcessEntry> {
        val query = currentProcessQuery()
        val matchingProcesses = filteredProcessEntries(lastProcessEntries, query)
        return if (query.isBlank()) {
            matchingProcesses
        } else {
            matchingProcesses.take(PROCESS_SEARCH_RENDER_LIMIT)
        }
    }

    private fun buildProcessHeaderText(
        title: String,
        visibleCount: Int,
        matchingCount: Int,
        totalCount: Int,
        query: String,
    ): String {
        return if (query.isBlank() || visibleCount == matchingCount) {
            "$title ($matchingCount/$totalCount)"
        } else {
            "$title ($visibleCount gosteriliyor / $matchingCount eslesme / $totalCount toplam)"
        }
    }

    private fun requestMissingProcessIcons(
        processes: List<RemoteProcessEntry>,
        trigger: String = "render",
        logIfSkipped: Boolean = false,
    ) {
        if (processes.isEmpty()) {
            if (logIfSkipped) {
                appendLog("Process ikon istegi atlandi ($trigger): gorunen process yok.")
            }
            return
        }
        if (store.pairedPcId.isBlank()) {
            if (logIfSkipped) {
                appendLog("Process ikon istegi atlandi ($trigger): eslesmis PC yok.")
            }
            return
        }

        val generation = processIconLoadGeneration
        val missingIconCandidates = processes.asSequence()
            .filter { process -> process.iconBase64.isNullOrBlank() && processIconCache[process.processId].isNullOrBlank() }
            .map { process -> process.processId }
            .filter { processId -> processId > 0 }
            .distinct()
            .toList()
        val requestedIds = processes.asSequence()
            .filter { process -> process.iconBase64.isNullOrBlank() && processIconCache[process.processId].isNullOrBlank() }
            .map { process -> process.processId }
            .filter { processId -> processId > 0 }
            .filterNot { processId -> processId in processIconRequestsInFlight || processId in processIconUnavailableIds }
            .distinct()
            .take(PROCESS_ICON_BATCH_SIZE)
            .toList()
        if (requestedIds.isEmpty()) {
            if (logIfSkipped) {
                val inFlightCount = missingIconCandidates.count { processId -> processId in processIconRequestsInFlight }
                val unavailableCount = missingIconCandidates.count { processId -> processId in processIconUnavailableIds }
                appendLog(
                    "Process ikon istegi atlandi ($trigger): eksik=${missingIconCandidates.size}, " +
                        "bekleyen=$inFlightCount, bos-isaretli=$unavailableCount, cache=${processIconCache.size}.",
                )
            }
            return
        }

        processIconRequestsInFlight.addAll(requestedIds)
        val preferP2p = store.effectiveP2p(P2pFeature.ProcessIcons)
        appendLog("Process ikonlari ${if (preferP2p) "P2P" else "Worker"} ile isteniyor ($trigger): ${requestedIds.size}.")
        if (preferP2p) {
            runInBackground(logErrors = false, afterFailure = { error ->
                runOnUiThread {
                    if (generation != processIconLoadGeneration) {
                        return@runOnUiThread
                    }
                    appendLog("P2P process ikonlari alinamadi, Worker deneniyor: ${friendlyErrorMessage(error.message.orEmpty(), "P2P ikon hatasi.")}")
                    requestProcessIconsViaWorker(requestedIds, generation)
                }
            }) {
                val icons = p2pClient.fetchProcessIcons(requestedIds)
                runOnUiThread {
                    processIconRequestsInFlight.removeAll(requestedIds.toSet())
                    if (generation != processIconLoadGeneration) {
                        return@runOnUiThread
                    }
                    applyProcessIconResults(icons, requestedIds, generation, source = "P2P")
                }
            }
            return
        }

        requestProcessIconsViaWorker(requestedIds, generation)
    }

    private fun requestProcessIconsViaWorker(requestedIds: List<Int>, generation: Int) {
        processIconRequestsInFlight.addAll(requestedIds)
        val processIdsJson = JSONArray().apply {
            requestedIds.forEach { processId -> put(processId) }
        }
        sendAwaitedCommand(
            label = "Process ikonlari",
            type = "process-icons",
            payload = JSONObject().put("processIds", processIdsJson),
            showProgress = false,
            logDispatch = false,
            showErrorToast = false,
            onFailure = { message ->
                processIconRequestsInFlight.removeAll(requestedIds.toSet())
                processIconUnavailableIds.addAll(requestedIds)
                appendLog("Process ikonlari alinamadi: $message")
            },
        ) { payload ->
            processIconRequestsInFlight.removeAll(requestedIds.toSet())
            if (generation != processIconLoadGeneration) {
                return@sendAwaitedCommand
            }
            applyProcessIconResults(payload.optJSONArray("icons") ?: JSONArray(), requestedIds, generation, source = "Worker")
        }
    }

    private fun applyProcessIconResults(
        iconsJson: JSONArray,
        requestedIds: List<Int>,
        generation: Int,
        source: String,
    ) {
        if (generation != processIconLoadGeneration) {
            return
        }

        val receivedIds = linkedSetOf<Int>()
        val iconsByProcessId = linkedMapOf<Int, String>()
        var blankIconCount = 0
        var invalidIconCount = 0
        for (index in 0 until iconsJson.length()) {
            val item = iconsJson.optJSONObject(index) ?: continue
            val processId = item.optInt("processId")
            if (processId <= 0) {
                continue
            }

            receivedIds += processId
            val iconBase64 = item.optString("iconBase64").trim().ifBlank { null }
            when {
                iconBase64.isNullOrBlank() -> {
                    blankIconCount += 1
                }
                isDecodableProcessIconBase64(iconBase64) -> {
                    processIconCache[processId] = iconBase64
                    iconsByProcessId[processId] = iconBase64
                }
                else -> {
                    invalidIconCount += 1
                }
            }
        }

        val unresolvedIds = requestedIds.filter { processId -> processId !in iconsByProcessId }
        val missingCount = requestedIds.count { processId -> processId !in receivedIds }
        appendLog(
            "Process ikonlari $source sonucu: ${iconsByProcessId.size}/${requestedIds.size} yuklendi, " +
                "$blankIconCount bos, $invalidIconCount bozuk, $missingCount eksik.",
        )

        if (iconsByProcessId.isNotEmpty()) {
            lastProcessEntries = lastProcessEntries.map { process ->
                iconsByProcessId[process.processId]?.let { iconBase64 ->
                    process.copy(iconBase64 = iconBase64)
                } ?: process
            }
            renderProcessEntries(lastProcessEntries, lastProcessScope, requestMissingIcons = false)
        }

        if (source == "P2P" && unresolvedIds.isNotEmpty()) {
            appendLog("P2P process ikon sonucu eksik kaldigi icin Worker ile tamamlanacak: ${unresolvedIds.size}.")
            requestProcessIconsViaWorker(unresolvedIds, generation)
            return
        }

        processIconUnavailableIds.addAll(unresolvedIds)

        mainHandler.removeCallbacks(processIconFollowupRunnable)
        mainHandler.postDelayed(processIconFollowupRunnable, PROCESS_ICON_FOLLOWUP_DELAY_MS)
    }

    private fun killSelectedProcess() {
        val rawInput = binding.killProcessInput.text.toString().trim()
        val selectedIds = selectedProcessIds.toList()
        val typedIds = parseProcessIds(rawInput)
        val processIds = when {
            selectedIds.isNotEmpty() -> selectedIds
            typedIds.isNotEmpty() -> typedIds
            selectedProcessId != null -> listOf(selectedProcessId!!)
            else -> emptyList()
        }
        val processName = rawInput.ifBlank { selectedProcessName.orEmpty() }

        if (processIds.isEmpty() && processName.isBlank()) {
            showToast("Once listeden bir process sec.")
            return
        }

        val payload = JSONObject()
        val label = if (processIds.isNotEmpty()) {
            payload.put("processIds", JSONArray(processIds))
            "Secili processleri kapat"
        } else {
            payload.put("processName", processName)
            "Uygulamayi kapat"
        }

        sendAwaitedCommand(
            label = label,
            type = "app-kill",
            payload = payload,
        ) {
            selectedProcessIds.clear()
            updateSelectedProcess(null)
            if (lastProcessEntries.isNotEmpty()) {
                loadProcessList(lastProcessScope)
            }
        }
    }

    private fun loadSystemInfo() {
        sendAwaitedCommand("Sistem bilgisi", "system-info") { payload ->
            renderSystemInfo(payload, live = false)
        }
    }

    private fun startLiveSystemInfo() {
        if (!store.effectiveP2p(P2pFeature.SystemMonitor)) {
            showToast("Canli sistem izleme icin P2P ana ayarini ve alt ayari ac.")
            binding.p2pSystemStatusText.text = "Canli sistem izleme sadece P2P ile calisir."
            return
        }

        stopLiveSystemInfo()
        val generation = systemSessionGeneration
        binding.systemInfoText.text = "Canli sistem izleme baglantisi kuruluyor..."
        appendP2pLog("Canli sistem izleme oturumu baslatiliyor.")
        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    if (generation != systemSessionGeneration || !isActivityResumed) return@post
                    activeSystemP2pSession = null
                    binding.systemInfoText.text = describeUiError(error, "Canli sistem izleme baslatilamadi.").first
                    updateP2pControls()
                }
            },
        ) {
            val session = p2pClient.startSession(
                feature = "system-monitor",
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            appendP2pLog("Sistem: $status")
                            binding.p2pSystemStatusText.text = status
                        }
                    },
                    onSystemInfo = { payload ->
                        runOnUiThread {
                            if (generation != systemSessionGeneration || !isActivityResumed) return@runOnUiThread
                            renderSystemInfo(payload, live = true)
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            appendP2pLog("Sistem izleme hatasi: $message")
                            binding.systemInfoText.text = "P2P sistem izleme hatasi: $message"
                            stopLiveSystemInfo()
                        }
                    },
                ),
            )
            runOnUiThread {
                if (generation != systemSessionGeneration || !isActivityResumed || isDestroyed) {
                    session.close()
                    return@runOnUiThread
                }
                activeSystemP2pSession = session
                binding.p2pSystemStatusText.text = "Canli sistem izleme acik."
                updateP2pControls()
            }
        }
    }

    private fun stopLiveSystemInfo() {
        systemSessionGeneration++
        activeSystemP2pSession?.close()
        activeSystemP2pSession = null
        updateP2pControls()
    }

    private fun renderSystemInfo(payload: JSONObject, live: Boolean) {
        val memory = payload.optJSONObject("memory") ?: JSONObject()
        val drives = payload.optJSONArray("drives") ?: JSONArray()
        val networks = payload.optJSONArray("networkAddresses") ?: JSONArray()
        val networkInterfaces = payload.optJSONArray("networkInterfaces") ?: JSONArray()
        val screens = payload.optJSONArray("screens") ?: JSONArray()
        val localIps = if (networks.length() == 0) "-" else (0 until networks.length()).joinToString { networks.optString(it) }
        val externalIp = payload.optString("externalIpAddress", "").ifBlank { "-" }
        val osName = payload.optString("osName", payload.optString("osDescription", "-"))
        val osVersion = payload.optString("osVersion", "").ifBlank { payload.optString("osBuild", "") }
        val cpu = payload.optJSONObject("cpu") ?: JSONObject()
        val processes = payload.optJSONObject("processes") ?: JSONObject()
        val updatedAt = payload.optLong("currentTime", System.currentTimeMillis())
        binding.systemInfoText.text = buildString {
            append(if (live) "Canli sistem izleme\n" else "Sistem bilgisi\n")
            append("Guncelleme: ${formatDateTime(updatedAt)}\n")
            append("Makine: ${payload.optString("machineName", "-")}\n")
            append("Kullanici: ${payload.optString("domainName", "")}\\${payload.optString("userName", "-")}\n")
            append("OS: $osName\n")
            if (osVersion.isNotBlank()) {
                append("OS surumu: $osVersion\n")
            }
            append("Agent: ${payload.optString("appVersion", "-")}\n")
            append("Uptime: ${formatDurationSeconds(payload.optLong("uptimeSeconds", 0))}\n")
            val cpuPercent = cpu.optDouble("totalUsagePercent", Double.NaN)
            append("CPU: ${payload.optInt("processorCount", 0)} cekirdek")
            if (!cpuPercent.isNaN()) {
                append(" • ${String.format(Locale.getDefault(), "%.1f", cpuPercent)}%")
            }
            val processorName = cpu.optString("name", "").ifBlank { payload.optString("processorName", "") }
            if (processorName.isNotBlank()) {
                append(" • $processorName")
            }
            append("\n")
            append("RAM: ${formatExactAndRoundedBytes(memory.optLong("usedBytes"))} / ${formatExactAndRoundedBytes(memory.optLong("totalBytes"))}")
            append(" (${memory.optInt("memoryLoadPercent", 0)}%)\n")
            append("Surecler: toplam ${processes.optInt("total", 0)}, gorunen ${processes.optInt("visible", 0)}\n")
            append("Yerel IP'ler: $localIps\n")
            append("Dis IP: $externalIp\n")
            append("Ekranlar:\n")
            if (screens.length() == 0) {
                val screen = payload.optJSONObject("screen")
                if (screen != null) {
                    append("• ${screen.optInt("width")} x ${screen.optInt("height")}\n")
                } else {
                    append("• Bilgi yok\n")
                }
            } else {
                for (index in 0 until screens.length()) {
                    val screen = screens.optJSONObject(index) ?: continue
                    append("• ${screen.optString("deviceName", "Ekran ${index + 1}")}: ${screen.optInt("width")} x ${screen.optInt("height")}")
                    if (screen.optBoolean("primary", false)) append(" (ana)")
                    append("\n")
                }
            }
            append("Diskler:\n")
            for (index in 0 until drives.length()) {
                val drive = drives.optJSONObject(index) ?: continue
                val used = drive.optLong("usedBytes")
                val total = drive.optLong("totalBytes")
                val free = drive.optLong("freeBytes")
                append("• ${drive.optString("name")} ${drive.optString("label", "")}: ")
                append("${formatExactAndRoundedBytes(used)} / ${formatExactAndRoundedBytes(total)}")
                append(" • bos ${formatExactAndRoundedBytes(free)}")
                val usedPercent = drive.optDouble("usedPercent", Double.NaN)
                if (!usedPercent.isNaN()) {
                    append(" • ${String.format(Locale.getDefault(), "%.1f", usedPercent)}%")
                }
                append("\n")
            }
            if (networkInterfaces.length() > 0) {
                append("Ag:\n")
                for (index in 0 until networkInterfaces.length()) {
                    val network = networkInterfaces.optJSONObject(index) ?: continue
                    append("• ${network.optString("name", "-")} ${network.optString("type", "")}")
                    val speed = network.optLong("speedBitsPerSecond", 0)
                    if (speed > 0) {
                        append(" • ${formatBitRate(speed)}")
                    }
                    append(" • in ${formatExactAndRoundedBytes(network.optLong("bytesReceived"))}")
                    append(" / out ${formatExactAndRoundedBytes(network.optLong("bytesSent"))}\n")
                }
            }
        }.trim()
    }

    private fun readStoredShortcutItems(pcId: String? = selectedPcIdOrNull()): List<ShortcutItem> {
        return runCatching {
            val shortcuts = mutableListOf<ShortcutItem>()
            val json = JSONArray(store.getShortcutItemsJson(pcId))
            for (index in 0 until json.length()) {
                val item = json.optJSONObject(index) ?: continue
                val hotkeyKeysJson = item.optJSONArray("hotkeyKeys") ?: JSONArray()
                val hotkeyKeys = mutableListOf<String>()
                for (hotkeyIndex in 0 until hotkeyKeysJson.length()) {
                    hotkeyKeys += hotkeyKeysJson.optString(hotkeyIndex, "")
                }
                val normalizedHotkeyKeys = normalizedHotkeyKeys(hotkeyKeys)
                val target = item.optString("target", "")
                val type = normalizeStoredShortcutType(
                    type = item.optString("type", "application"),
                    target = target,
                    hotkeyKeys = normalizedHotkeyKeys,
                )
                shortcuts += ShortcutItem(
                    id = item.optString("id", "shortcut-$index"),
                    title = item.optString("title", "Kisayol"),
                    type = type,
                    target = target,
                    arguments = item.optString("arguments", ""),
                    iconBase64 = item.optString("iconBase64", "").ifBlank { null },
                    iconKind = item.optString("iconKind", "").ifBlank { defaultShortcutIconKind(type) },
                    accentId = item.optString("accentId", defaultShortcutAccentId(type))
                        .ifBlank { defaultShortcutAccentId(type) },
                    hotkeyKeys = normalizedHotkeyKeys,
                )
            }
            shortcuts
        }.getOrDefault(emptyList())
    }

    private fun persistShortcutItems(pcId: String? = selectedPcIdOrNull()) {
        val json = JSONArray()
        shortcutItems.forEach { item ->
            val effectiveType = effectiveShortcutType(item)
            json.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("type", effectiveType)
                    .put("target", item.target)
                    .put("arguments", item.arguments)
                    .put("iconBase64", item.iconBase64 ?: "")
                    .put("iconKind", item.iconKind ?: defaultShortcutIconKind(effectiveType))
                    .put("accentId", item.accentId)
                    .put("hotkeyKeys", JSONArray(item.hotkeyKeys))
            )
        }
        store.setShortcutItemsJson(pcId, json.toString())
    }

    private fun renderShortcutGrid() {
        if (binding.shortcutGrid.width <= 0) {
            binding.shortcutGrid.post { renderShortcutGrid() }
            return
        }

        updateShortcutReorderUi()
        val tileSize = resolveShortcutTileSize()
        binding.shortcutGrid.removeAllViews()
        binding.shortcutGrid.columnCount = 3
        shortcutItems.forEach { item ->
            binding.shortcutGrid.addView(createShortcutTile(item, tileSize))
        }
        binding.shortcutGrid.addView(createShortcutAddTile(tileSize))
        binding.shortcutsEmptyText.visibility = if (shortcutItems.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun createShortcutTile(item: ShortcutItem, tileSize: Int): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = createShortcutTileBackground(item.accentId, item.id == activeShortcutId)
            layoutParams = createShortcutTileLayoutParams(tileSize)
            minimumHeight = tileSize
            minimumWidth = tileSize
            setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
            isClickable = true
            isFocusable = true
            contentDescription = item.title
            attachShortcutTouchFeedback(this)
            setOnClickListener {
                if (isShortcutReorderMode) {
                    showToast("Siralama modunda karti basili tutup tasiyabilirsin.")
                } else {
                    runShortcutItem(item)
                }
            }
            setOnLongClickListener {
                if (isShortcutReorderMode) {
                    startShortcutDrag(this, item)
                } else {
                    showShortcutActions(item)
                    true
                }
            }
            setOnDragListener { view, event -> handleShortcutTileDrag(view, event, item) }

            addView(
                ImageView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dpToPx(SHORTCUT_ICON_SIZE_DP), dpToPx(SHORTCUT_ICON_SIZE_DP))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(createShortcutIconDrawable(item.iconBase64, resolveEffectiveShortcutIconKind(item)))
                },
            )

            addView(
                TextView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dpToPx(10)
                    }
                    gravity = Gravity.CENTER
                    maxLines = 2
                    text = item.title
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                },
            )
        }
    }

    private fun createShortcutAddTile(tileSize: Int): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = if (isShortcutReorderMode) {
                createShortcutReorderButtonBackground(isActive = true)
            } else {
                AppCompatResources.getDrawable(this@MainActivity, R.drawable.bg_touchpad_surface)
            }
            layoutParams = createShortcutTileLayoutParams(tileSize)
            minimumHeight = tileSize
            minimumWidth = tileSize
            setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
            isClickable = true
            isFocusable = true
            contentDescription = if (isShortcutReorderMode) "Kisayolu sona tasi" else "Yeni kisayol ekle"
            attachShortcutTouchFeedback(this)
            setOnClickListener {
                if (isShortcutReorderMode) {
                    showToast("Bir karti bu alana birakirsan listenin sonuna tasinir.")
                } else {
                    showShortcutEditor()
                }
            }
            setOnDragListener { view, event -> handleShortcutAddTileDrag(view, event) }

            addView(
                ImageView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dpToPx(SHORTCUT_ICON_SIZE_DP), dpToPx(SHORTCUT_ICON_SIZE_DP))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(AppCompatResources.getDrawable(this@MainActivity, R.drawable.ic_shortcut_add))
                },
            )

            addView(
                TextView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dpToPx(10)
                    }
                    gravity = Gravity.CENTER
                    text = if (isShortcutReorderMode) "Sona tasi" else "Ekle"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                },
            )
        }
    }

    private fun createShortcutTileLayoutParams(tileSize: Int): GridLayout.LayoutParams {
        return GridLayout.LayoutParams().apply {
            width = tileSize
            height = tileSize
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED)
            setMargins(
                dpToPx(SHORTCUT_TILE_MARGIN_DP),
                dpToPx(SHORTCUT_TILE_MARGIN_DP),
                dpToPx(SHORTCUT_TILE_MARGIN_DP),
                dpToPx(SHORTCUT_TILE_MARGIN_DP),
            )
        }
    }

    private fun createShortcutTileBackground(accentId: String, isActive: Boolean): Drawable {
        val accent = resolveShortcutAccentOption(accentId)
        val fillColor = ContextCompat.getColor(this, accent.fillColorRes)
        val strokeColor = ContextCompat.getColor(this, accent.strokeColorRes)
        val startColor = ColorUtils.blendARGB(fillColor, Color.WHITE, if (isActive) 0.12f else 0.04f)
        val endColor = ColorUtils.blendARGB(fillColor, ContextCompat.getColor(this, R.color.surface_background), if (isActive) 0.18f else 0.34f)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(startColor, endColor),
        ).apply {
            cornerRadius = dpToPx(22).toFloat()
            setStroke(dpToPx(if (isActive) 2 else 1), strokeColor)
        }
    }

    private fun createShortcutReorderButtonBackground(isActive: Boolean): Drawable {
        val fillColor = ContextCompat.getColor(this, R.color.shortcut_accent_violet_fill)
        val strokeColor = ContextCompat.getColor(this, R.color.shortcut_accent_violet_stroke)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.blendARGB(fillColor, Color.WHITE, if (isActive) 0.14f else 0.06f),
                ColorUtils.blendARGB(fillColor, ContextCompat.getColor(this, R.color.surface_background), if (isActive) 0.26f else 0.34f),
            ),
        ).apply {
            cornerRadius = dpToPx(18).toFloat()
            setStroke(dpToPx(if (isActive) 2 else 1), strokeColor)
        }
    }

    private fun createShortcutAccentSwatchBackground(accent: ShortcutAccentOption, isSelected: Boolean): Drawable {
        val fillColor = ContextCompat.getColor(this, accent.fillColorRes)
        val strokeColor = ContextCompat.getColor(this, accent.strokeColorRes)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.blendARGB(fillColor, Color.WHITE, 0.08f),
                ColorUtils.blendARGB(fillColor, ContextCompat.getColor(this, R.color.surface_background), 0.28f),
            ),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(16).toFloat()
            setStroke(dpToPx(if (isSelected) 2 else 1), strokeColor)
        }
    }

    private fun resolveShortcutAccentOption(accentId: String?): ShortcutAccentOption {
        return shortcutAccentOptions.firstOrNull { it.id == accentId } ?: shortcutAccentOptions.first()
    }

    private fun resolveShortcutTileSize(): Int {
        val totalWidth = binding.shortcutGrid.width.takeIf { it > 0 } ?: binding.contentRootLayout.width
        val marginPerTile = dpToPx(SHORTCUT_TILE_MARGIN_DP) * 2
        val availableWidth = (totalWidth - (marginPerTile * 3)).coerceAtLeast(dpToPx(78))
        return (availableWidth / 3f).roundToInt()
    }

    private fun updateShortcutReorderUi() {
        binding.shortcutReorderButton.background = createShortcutReorderButtonBackground(isShortcutReorderMode)
        binding.shortcutReorderButton.text = if (isShortcutReorderMode) "Siralama acik" else "Sirala"
        binding.shortcutsModeHintText.text = if (isShortcutReorderMode) {
            "Siralama modu acik. Bir karti basili tutup surukleyerek yerini degistir. Sona tasimak icin arti kartina birakabilirsin."
        } else {
            "Kartlara dokununca secili PC uzerinde calisir. Linkler varsayilan tarayicida, protokol linkleri destekleyen uygulamada acilir."
        }
    }

    private fun startShortcutDrag(view: View, item: ShortcutItem): Boolean {
        draggingShortcutId = item.id
        shortcutDropHandled = false
        view.animate().scaleX(0.92f).scaleY(0.92f).alpha(0.45f).setDuration(90L).start()
        val dragData = ClipData.newPlainText("shortcut-id", item.id)
        val started = view.startDragAndDrop(dragData, View.DragShadowBuilder(view), item.id, 0)
        if (!started) {
            clearShortcutDragState(refreshGrid = true)
            showToast("Kisayol surukleme baslatilamadi.")
        }
        return started
    }

    private fun handleShortcutTileDrag(view: View, event: DragEvent, targetItem: ShortcutItem): Boolean {
        if (!isShortcutReorderMode) {
            return false
        }

        val draggedId = (event.localState as? String) ?: draggingShortcutId ?: return false
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> true
            DragEvent.ACTION_DRAG_ENTERED -> {
                if (draggedId != targetItem.id) {
                    applyShortcutDropTargetState(view, highlighted = true)
                }
                true
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                applyShortcutDropTargetState(view, highlighted = false)
                true
            }
            DragEvent.ACTION_DROP -> {
                applyShortcutDropTargetState(view, highlighted = false)
                if (draggedId == targetItem.id) {
                    clearShortcutDragState(refreshGrid = true)
                    shortcutDropHandled = true
                    true
                } else {
                    val moved = moveShortcutItemBefore(draggedId, targetItem.id)
                    shortcutDropHandled = moved
                    clearShortcutDragState(refreshGrid = true)
                    if (moved) {
                        showToast("Kisayol sirasi guncellendi.")
                    }
                    moved
                }
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                applyShortcutDropTargetState(view, highlighted = false)
                true
            }
            else -> true
        }
    }

    private fun handleShortcutAddTileDrag(view: View, event: DragEvent): Boolean {
        if (!isShortcutReorderMode) {
            return false
        }

        val draggedId = (event.localState as? String) ?: draggingShortcutId ?: return false
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> true
            DragEvent.ACTION_DRAG_ENTERED -> {
                applyShortcutDropTargetState(view, highlighted = true)
                true
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                applyShortcutDropTargetState(view, highlighted = false)
                true
            }
            DragEvent.ACTION_DROP -> {
                applyShortcutDropTargetState(view, highlighted = false)
                val moved = moveShortcutItemToEnd(draggedId)
                shortcutDropHandled = moved
                clearShortcutDragState(refreshGrid = true)
                if (moved) {
                    showToast("Kisayol listenin sonuna tasindi.")
                }
                moved
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                applyShortcutDropTargetState(view, highlighted = false)
                true
            }
            else -> true
        }
    }

    private fun handleShortcutGridDrag(event: DragEvent): Boolean {
        if (!isShortcutReorderMode) {
            return false
        }

        val draggedId = (event.localState as? String) ?: draggingShortcutId ?: return false
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> true
            DragEvent.ACTION_DROP -> {
                if (shortcutDropHandled) {
                    true
                } else {
                    val moved = moveShortcutItemToEnd(draggedId)
                    shortcutDropHandled = moved
                    clearShortcutDragState(refreshGrid = true)
                    if (moved) {
                        showToast("Kisayol listenin sonuna tasindi.")
                    }
                    moved
                }
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                val shouldRefresh = draggingShortcutId != null
                shortcutDropHandled = false
                if (shouldRefresh) {
                    clearShortcutDragState(refreshGrid = true)
                }
                true
            }
            else -> true
        }
    }

    private fun applyShortcutDropTargetState(view: View, highlighted: Boolean) {
        view.animate()
            .scaleX(if (highlighted) 1.04f else 1f)
            .scaleY(if (highlighted) 1.04f else 1f)
            .alpha(if (highlighted) 0.92f else 1f)
            .setDuration(100L)
            .start()
    }

    private fun moveShortcutItemBefore(draggedId: String, targetId: String): Boolean {
        val sourceIndex = shortcutItems.indexOfFirst { it.id == draggedId }
        val targetIndex = shortcutItems.indexOfFirst { it.id == targetId }
        if (sourceIndex == -1 || targetIndex == -1 || sourceIndex == targetIndex) {
            return false
        }

        val movedItem = shortcutItems.removeAt(sourceIndex)
        val insertIndex = if (sourceIndex < targetIndex) targetIndex - 1 else targetIndex
        shortcutItems.add(insertIndex.coerceIn(0, shortcutItems.size), movedItem)
        persistShortcutItems()
        appendLog("Kisayol sirasi guncellendi: ${movedItem.title}")
        return true
    }

    private fun moveShortcutItemToEnd(draggedId: String): Boolean {
        val sourceIndex = shortcutItems.indexOfFirst { it.id == draggedId }
        if (sourceIndex == -1 || sourceIndex == shortcutItems.lastIndex) {
            return false
        }

        val movedItem = shortcutItems.removeAt(sourceIndex)
        shortcutItems.add(movedItem)
        persistShortcutItems()
        appendLog("Kisayol sona tasindi: ${movedItem.title}")
        return true
    }

    private fun clearShortcutDragState(refreshGrid: Boolean) {
        draggingShortcutId = null
        if (refreshGrid) {
            renderShortcutGrid()
        }
    }

    private fun attachShortcutTouchFeedback(view: View) {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.96f).scaleY(0.96f).alpha(0.84f).setDuration(90L).start()
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120L).start()
                }
            }
            false
        }
    }

    private fun createShortcutIconDrawable(iconBase64: String?, iconKind: String?): Drawable? {
        val iconSize = dpToPx(SHORTCUT_ICON_SIZE_DP)
        val drawable = runCatching {
            if (iconBase64.isNullOrBlank()) {
                AppCompatResources.getDrawable(this, resolveShortcutIconResId(iconKind))
            } else {
                val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                BitmapDrawable(resources, bitmap)
            }
        }.getOrNull() ?: AppCompatResources.getDrawable(this, resolveShortcutIconResId(iconKind))

        drawable?.setBounds(0, 0, iconSize, iconSize)
        return drawable
    }

    private fun resolveEffectiveShortcutIconKind(item: ShortcutItem): String {
        if (!item.iconBase64.isNullOrBlank()) {
            return item.iconKind ?: "app"
        }

        return when (effectiveShortcutType(item)) {
            "folder" -> if (isDriveLikePath(item.target)) "drive" else "folder"
            "url" -> "link"
            "cmd", "powershell" -> "terminal"
            "run" -> "run"
            "hotkey" -> "hotkey"
            else -> item.iconKind ?: "app"
        }
    }

    private fun isDriveLikePath(path: String): Boolean {
        val trimmed = path.trim().trim('"').replace('/', '\\')
        return trimmed.matches(Regex("^[A-Za-z]:\\\\?$"))
    }

    private fun resolveShortcutIconResId(iconKind: String?): Int {
        return when (iconKind?.lowercase(Locale.ROOT)) {
            "drive" -> R.drawable.ic_shortcut_drive
            "folder" -> R.drawable.ic_shortcut_folder
            "link" -> R.drawable.ic_shortcut_link
            "terminal" -> R.drawable.ic_shortcut_terminal
            "run" -> R.drawable.ic_shortcut_run
            "hotkey" -> R.drawable.ic_shortcut_hotkey
            else -> R.drawable.ic_shortcut_app
        }
    }

    private fun showShortcutActions(item: ShortcutItem) {
        val padding = dpToPx(18)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AppCompatResources.getDrawable(this@MainActivity, R.drawable.bg_section_outline)
            setPadding(padding, padding, padding, padding)
        }
        val titleText = TextView(this).apply {
            text = item.title
            textSize = 18f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val itemType = effectiveShortcutType(item)
        val subtitleText = TextView(this).apply {
            text = buildString {
                append(shortcutTypeOptions.firstOrNull { it.id == itemType }?.label ?: itemType)
                val detail = describeShortcutTarget(item)
                if (detail.isNotBlank()) {
                    append('\n')
                    append(detail)
                }
            }
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setLineSpacing(0f, 1.1f)
        }
        container.addView(titleText)
        container.addView(subtitleText)

        val rowOne = createShortcutActionRow()
        val rowTwo = createShortcutActionRow()
        container.addView(rowOne)
        container.addView(rowTwo)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setNegativeButton("Kapat", null)
            .create()

        rowOne.addView(createShortcutActionButton("Calistir") {
            dialog.dismiss()
            runShortcutItem(item)
        })
        rowOne.addView(createShortcutActionButton("Duzenle", withMarginStart = true) {
            dialog.dismiss()
            showShortcutEditor(item)
        })
        rowTwo.addView(createShortcutActionButton("Ikonu yenile") {
            dialog.dismiss()
            refreshShortcutIcon(item)
        })
        rowTwo.addView(createShortcutActionButton("Sil", withMarginStart = true) {
            dialog.dismiss()
            confirmShortcutDeletion(item)
        })

        dialog.show()
    }

    private fun createShortcutActionRow(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpToPx(12)
            }
        }
    }

    private fun createShortcutActionButton(
        text: String,
        withMarginStart: Boolean = false,
        onClick: () -> Unit,
    ): Button {
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            background = AppCompatResources.getDrawable(this@MainActivity, R.drawable.bg_touchpad_surface)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (withMarginStart) {
                    marginStart = dpToPx(10)
                }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun showShortcutEditor(existing: ShortcutItem? = null) {
        val padding = dpToPx(18)
        val dialogLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        val titleInput = EditText(this).apply {
            hint = "Kisayol adi"
            setText(existing?.title.orEmpty())
        }
        val typeSpinner = Spinner(this)
        val helperText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        }
        val targetInput = EditText(this)
        val argumentsInput = EditText(this).apply {
            hint = "Opsiyonel argumanlar"
        }
        val hotkeyModifierHeading = TextView(this).apply {
            text = "Modifier tuslari"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val hotkeyModifierContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val hotkeyPrimaryHeading = TextView(this).apply {
            text = "Ana tuslar"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val hotkeyPrimarySpinner = Spinner(this)
        val hotkeyPrimaryAddButton = Button(this).apply {
            text = "Tusu ekle"
            isAllCaps = false
        }
        val hotkeyPrimaryListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val hotkeyPreviewText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        }
        val existingEffectiveType = existing?.let(::effectiveShortcutType) ?: shortcutTypeOptions.first().id
        var selectedAccentId = existing?.accentId ?: defaultShortcutAccentId(existingEffectiveType)
        val existingHotkeyKeys = normalizedHotkeyKeys(existing?.hotkeyKeys.orEmpty())
        val selectedHotkeyModifiers = existingHotkeyKeys.filterTo(linkedSetOf()) { it in hotkeyModifierIdSet }
        val selectedHotkeyPrimaries = existingHotkeyKeys.filterTo(mutableListOf()) { it !in hotkeyModifierIdSet }
        var pendingHotkeyPrimary = ""
        val accentHeading = TextView(this).apply {
            text = "Kart rengi"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val accentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val accentHint = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        }
        val browseButton = Button(this).apply {
            text = "PC'den sec"
        }

        val inputLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dpToPx(12)
        }

        dialogLayout.addView(titleInput)
        dialogLayout.addView(typeSpinner, inputLp)
        dialogLayout.addView(helperText, inputLp)
        dialogLayout.addView(hotkeyModifierHeading, inputLp)
        dialogLayout.addView(hotkeyModifierContainer, inputLp)
        dialogLayout.addView(hotkeyPrimaryHeading, inputLp)
        dialogLayout.addView(hotkeyPrimarySpinner, inputLp)
        dialogLayout.addView(hotkeyPrimaryAddButton, inputLp)
        dialogLayout.addView(hotkeyPrimaryListContainer, inputLp)
        dialogLayout.addView(hotkeyPreviewText, inputLp)
        dialogLayout.addView(targetInput, inputLp)
        dialogLayout.addView(argumentsInput, inputLp)
        dialogLayout.addView(accentHeading, inputLp)
        dialogLayout.addView(accentRow, inputLp)
        dialogLayout.addView(accentHint, inputLp)
        dialogLayout.addView(browseButton, inputLp)

        val scrollView = ScrollView(this).apply {
            addView(
                dialogLayout,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            shortcutTypeOptions.map { it.label },
        )
        typeSpinner.adapter = adapter
        hotkeyPrimarySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Ana tus sec") + hotkeyPrimaryOptions.map { it.label },
        )

        fun currentHotkeyKeys(): List<String> {
            val keys = mutableListOf<String>()
            hotkeyModifierOptions.forEach { option ->
                if (option.id in selectedHotkeyModifiers) {
                    keys += option.id
                }
            }
            keys += selectedHotkeyPrimaries
            return normalizedHotkeyKeys(keys)
        }

        lateinit var refreshHotkeyPreview: () -> Unit

        fun renderHotkeyPrimaryList() {
            hotkeyPrimaryListContainer.removeAllViews()
            selectedHotkeyPrimaries.forEach { keyId ->
                hotkeyPrimaryListContainer.addView(
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = dpToPx(6)
                        }

                        addView(
                            TextView(this@MainActivity).apply {
                                text = hotkeyOptionMap[keyId]?.label ?: keyId
                                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            },
                        )
                        addView(
                            Button(this@MainActivity).apply {
                                isAllCaps = false
                                text = "Sil"
                                setOnClickListener {
                                    selectedHotkeyPrimaries.remove(keyId)
                                    refreshHotkeyPreview()
                                }
                            },
                        )
                    },
                )
            }
        }

        fun updateHotkeyPreview() {
            val keys = currentHotkeyKeys()
            val blocked = isBlockedHotkeyCombination(keys)
            renderHotkeyPrimaryList()
            hotkeyPreviewText.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (blocked) R.color.warning_amber else R.color.text_secondary,
                ),
            )
            hotkeyPreviewText.text = when {
                keys.isEmpty() -> "Bir kombinasyon sec. Ornek: Left Ctrl + Right Alt + Q"
                blocked -> "Bu kombinasyon desteklenmez: ${formatHotkeyDisplayName(keys)}"
                else -> "Secili kombinasyon: ${formatHotkeyDisplayName(keys)}"
            }
        }
        refreshHotkeyPreview = { updateHotkeyPreview() }

        hotkeyModifierOptions.chunked(2).forEach { rowOptions ->
            hotkeyModifierContainer.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    rowOptions.forEachIndexed { index, option ->
                        addView(
                            androidx.appcompat.widget.AppCompatCheckBox(this@MainActivity).apply {
                                text = option.label
                                isChecked = option.id in selectedHotkeyModifiers
                                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    if (index > 0) {
                                        marginStart = dpToPx(8)
                                    }
                                    topMargin = dpToPx(8)
                                }
                                setOnCheckedChangeListener { _, isChecked ->
                                    if (isChecked) {
                                        selectedHotkeyModifiers += option.id
                                    } else {
                                        selectedHotkeyModifiers -= option.id
                                    }
                                    updateHotkeyPreview()
                                }
                            },
                        )
                    }
                },
            )
        }

        fun applyShortcutType(option: ShortcutTypeOption) {
            helperText.text = option.helperText
            targetInput.hint = option.targetHint
            targetInput.inputType = when (option.id) {
                "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT
            }
            val isHotkey = option.id == "hotkey"
            hotkeyModifierHeading.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyModifierContainer.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyPrimaryHeading.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyPrimarySpinner.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyPrimaryAddButton.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyPrimaryListContainer.visibility = if (isHotkey) View.VISIBLE else View.GONE
            hotkeyPreviewText.visibility = if (isHotkey) View.VISIBLE else View.GONE
            targetInput.visibility = if (isHotkey) View.GONE else View.VISIBLE
            argumentsInput.visibility = if (option.supportsArguments && !isHotkey) View.VISIBLE else View.GONE
            browseButton.visibility = if (option.pickerMode == null) View.GONE else View.VISIBLE
            browseButton.text = when (option.pickerMode) {
                ShortcutPickerMode.APPLICATION -> "PC'den EXE / kisayol sec"
                ShortcutPickerMode.INSTALLED_APP -> "Windows uygulamalarindan sec"
                ShortcutPickerMode.FOLDER -> "PC'den klasor sec"
                null -> "PC'den sec"
            }
            updateHotkeyPreview()
        }

        fun renderAccentPicker() {
            accentRow.removeAllViews()
            shortcutAccentOptions.forEachIndexed { index, accent ->
                accentRow.addView(
                    TextView(this).apply {
                        gravity = Gravity.CENTER
                        minHeight = dpToPx(42)
                        text = if (accent.id == selectedAccentId) "✓" else ""
                        textSize = 14f
                        setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                        background = createShortcutAccentSwatchBackground(accent, accent.id == selectedAccentId)
                        layoutParams = LinearLayout.LayoutParams(0, dpToPx(42), 1f).apply {
                            if (index > 0) {
                                marginStart = dpToPx(8)
                            }
                            topMargin = dpToPx(10)
                        }
                        setOnClickListener {
                            selectedAccentId = accent.id
                            renderAccentPicker()
                        }
                    },
                )
            }

            accentHint.text = "Secili renk: ${resolveShortcutAccentOption(selectedAccentId).label}"
        }

        val updateTitleHint = {
            val targetText = targetInput.text.toString().trim()
            val option = shortcutTypeOptions.getOrElse(typeSpinner.selectedItemPosition) { shortcutTypeOptions.first() }
            val suggestion = suggestShortcutTitle(option.id, targetText)
            titleInput.hint = "Kisayol adi (Varsayilan: $suggestion)"
        }

        targetInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateTitleHint()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val initialIndex = shortcutTypeOptions.indexOfFirst { it.id == existingEffectiveType }.takeIf { it >= 0 } ?: 0
        typeSpinner.setSelection(initialIndex)
        targetInput.setText(existing?.target.orEmpty())
        argumentsInput.setText(existing?.arguments.orEmpty())
        hotkeyPrimarySpinner.setSelection(0)
        applyShortcutType(shortcutTypeOptions[initialIndex])
        renderAccentPicker()
        updateHotkeyPreview()
        updateTitleHint()

        typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                applyShortcutType(shortcutTypeOptions[position])
                updateTitleHint()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        hotkeyPrimarySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                pendingHotkeyPrimary = if (position <= 0) {
                    ""
                } else {
                    hotkeyPrimaryOptions[position - 1].id
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        hotkeyPrimaryAddButton.setOnClickListener {
            val keyId = pendingHotkeyPrimary
            if (keyId.isBlank()) {
                showToast("Eklenecek ana tusu sec.")
                return@setOnClickListener
            }
            if (keyId !in selectedHotkeyPrimaries) {
                selectedHotkeyPrimaries += keyId
            }
            hotkeyPrimarySpinner.setSelection(0)
            updateHotkeyPreview()
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Kisayol ekle" else "Kisayolu duzenle")
            .setView(scrollView)
            .setNegativeButton("Iptal", null)
            .setPositiveButton(if (existing == null) "Kaydet" else "Guncelle", null)
            .create()

        browseButton.setOnClickListener {
            val option = shortcutTypeOptions.getOrElse(typeSpinner.selectedItemPosition) { shortcutTypeOptions.first() }
            val pickerMode = option.pickerMode ?: return@setOnClickListener
            if (pickerMode == ShortcutPickerMode.INSTALLED_APP) {
                openInstalledAppPicker { selectedApp ->
                    val selectedTypeIndex = shortcutTypeOptions.indexOfFirst { it.id == selectedApp.shortcutType }
                    if (selectedTypeIndex >= 0 && selectedTypeIndex != typeSpinner.selectedItemPosition) {
                        typeSpinner.setSelection(selectedTypeIndex)
                    }
                    targetInput.setText(selectedApp.target)
                    if (titleInput.text.toString().trim().isBlank()) {
                        titleInput.setText(selectedApp.name)
                    }
                }
            } else {
                openRemotePathPicker(pickerMode) { selectedPath ->
                    targetInput.setText(selectedPath)
                    if (titleInput.text.toString().trim().isBlank()) {
                        titleInput.setText(suggestShortcutTitle(option.id, selectedPath))
                    }
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { positiveView ->
                val option = shortcutTypeOptions.getOrElse(typeSpinner.selectedItemPosition) { shortcutTypeOptions.first() }
                val hotkeyKeys = if (option.id == "hotkey") currentHotkeyKeys() else emptyList()
                if (option.id == "hotkey" && hotkeyKeys.none { it !in hotkeyModifierIdSet }) {
                    showToast("Hotkey icin bir ana tus sec.")
                    return@setOnClickListener
                }
                if (option.id == "hotkey" && isBlockedHotkeyCombination(hotkeyKeys)) {
                    showToast("Ctrl + Alt + Delete desteklenmiyor.")
                    return@setOnClickListener
                }

                val target = if (option.id == "hotkey") "" else targetInput.text.toString().trim()
                if (option.id != "hotkey" && target.isBlank()) {
                    showToast("Kisayol hedefi bos olamaz.")
                    return@setOnClickListener
                }

                val shortcutType = normalizeStoredShortcutType(option.id, target, hotkeyKeys)
                val shortcut = ShortcutItem(
                    id = existing?.id ?: "shortcut-${System.currentTimeMillis()}",
                    title = titleInput.text.toString().trim().ifBlank { suggestShortcutTitle(shortcutType, target, hotkeyKeys) },
                    type = shortcutType,
                    target = target,
                    arguments = if (option.supportsArguments && option.id != "hotkey") argumentsInput.text.toString().trim() else "",
                    iconBase64 = if (shortcutType == "hotkey") null else existing?.iconBase64,
                    iconKind = if (shortcutType == "hotkey") defaultShortcutIconKind(shortcutType) else existing?.iconKind ?: defaultShortcutIconKind(shortcutType),
                    accentId = selectedAccentId,
                    hotkeyKeys = hotkeyKeys,
                )

                positiveView.isEnabled = false
                val isTitleBlank = titleInput.text.toString().trim().isBlank()
                saveShortcutItem(shortcut, dialog, positiveView, isTitleBlank)
            }
        }

        dialog.show()
    }

    private fun saveShortcutItem(shortcut: ShortcutItem, dialog: AlertDialog? = null, triggerView: View? = null, isTitleBlank: Boolean = false) {
        val shortcutType = effectiveShortcutType(shortcut)
        if (!canUseShortcutCommands(showFeedback = false)) {
            upsertShortcutItem(shortcut.copy(type = shortcutType, hotkeyKeys = normalizedHotkeyKeys(shortcut.hotkeyKeys)))
            dialog?.dismiss()
            triggerView?.isEnabled = true
            return
        }

        executor.execute {
            val inspectedResult = runCatching {
                val command = api.sendCommandAndAwaitResult(
                    workerUrl = store.workerUrl,
                    ownerToken = store.ownerToken,
                    pcId = requirePcId(),
                    type = "shortcut-inspect",
                    payload = JSONObject()
                        .put("shortcutType", shortcutType)
                        .put("target", shortcut.target)
                        .put("hotkeyKeys", JSONArray(shortcut.hotkeyKeys)),
                )
                parseCommandResult(command)
            }.getOrNull()

            val updatedShortcut = if (inspectedResult?.success == true) {
                val resolvedType = normalizeStoredShortcutType(
                    type = inspectedResult.payload.optString("shortcutType", shortcut.type).ifBlank { shortcut.type },
                    target = shortcut.target,
                    hotkeyKeys = shortcut.hotkeyKeys,
                )
                val resolvedTitle = if (isTitleBlank) {
                    inspectedResult.payload.optString("displayName", shortcut.title).ifBlank { shortcut.title }
                } else {
                    shortcut.title
                }
                shortcut.copy(
                    title = resolvedTitle,
                    type = resolvedType,
                    iconBase64 = inspectedResult.payload.optString("iconBase64", "").ifBlank { null },
                    iconKind = inspectedResult.payload.optString("iconKind", defaultShortcutIconKind(resolvedType))
                        .ifBlank { defaultShortcutIconKind(resolvedType) },
                    hotkeyKeys = normalizedHotkeyKeys(shortcut.hotkeyKeys),
                )
            } else {
                shortcut.copy(
                    type = shortcutType,
                    iconBase64 = null,
                    iconKind = defaultShortcutIconKind(shortcutType),
                    hotkeyKeys = normalizedHotkeyKeys(shortcut.hotkeyKeys),
                )
            }

            runOnUiThread {
                upsertShortcutItem(updatedShortcut)
                dialog?.dismiss()
                triggerView?.isEnabled = true
                if (inspectedResult?.success == false) {
                    appendLog(
                        "Kisayol kaydedildi ama ikon bilgisi alinamadi: ${
                            friendlyErrorMessage(inspectedResult.error, "bilinmeyen hata")
                        }",
                    )
                }
            }
        }
    }

    private fun upsertShortcutItem(shortcut: ShortcutItem) {
        val existingIndex = shortcutItems.indexOfFirst { it.id == shortcut.id }
        if (existingIndex >= 0) {
            shortcutItems[existingIndex] = shortcut
        } else {
            shortcutItems.add(shortcut)
        }

        persistShortcutItems()
        renderShortcutGrid()
        appendLog("Kisayol hazir: ${shortcut.title}")
    }

    private fun confirmShortcutDeletion(item: ShortcutItem) {
        AlertDialog.Builder(this)
            .setTitle("Kisayolu sil")
            .setMessage("${item.title} kaldirilsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                val removed = shortcutItems.removeAll { it.id == item.id }
                activeShortcutId = activeShortcutId.takeUnless { it == item.id }
                if (!removed) {
                    showToast("Kisayol listede bulunamadi.")
                    return@setPositiveButton
                }

                persistShortcutItems()
                renderShortcutGrid()
                appendLog("Kisayol silindi: ${item.title}")
                showToast("${item.title} kaldirildi.")
            }
            .setNegativeButton("Iptal", null)
            .show()
    }

    private fun refreshShortcutIcon(item: ShortcutItem) {
        if (!canUseShortcutCommands(showFeedback = true)) {
            return
        }

        executor.execute {
            val inspected = runCatching {
                val command = api.sendCommandAndAwaitResult(
                    workerUrl = store.workerUrl,
                    ownerToken = store.ownerToken,
                    pcId = requirePcId(),
                    type = "shortcut-inspect",
                    payload = JSONObject()
                        .put("shortcutType", effectiveShortcutType(item))
                        .put("target", item.target)
                        .put("hotkeyKeys", JSONArray(item.hotkeyKeys)),
                )
                parseCommandResult(command)
            }.getOrElse { error ->
                runOnUiThread {
                    showToast(friendlyErrorMessage(error.message, "Kisayol ikonu yenilenemedi."))
                }
                return@execute
            }

            runOnUiThread {
                if (!inspected.success) {
                    showToast(friendlyErrorMessage(inspected.error, "Kisayol ikonu yenilenemedi."))
                    return@runOnUiThread
                }

                val itemType = effectiveShortcutType(item)
                upsertShortcutItem(
                    item.copy(
                        title = item.title,
                        type = normalizeStoredShortcutType(
                            type = inspected.payload.optString("shortcutType", item.type).ifBlank { item.type },
                            target = item.target,
                            hotkeyKeys = item.hotkeyKeys,
                        ),
                        iconBase64 = inspected.payload.optString("iconBase64", "").ifBlank { null },
                        iconKind = inspected.payload.optString("iconKind", defaultShortcutIconKind(itemType))
                            .ifBlank { defaultShortcutIconKind(itemType) },
                        hotkeyKeys = normalizedHotkeyKeys(item.hotkeyKeys),
                    ),
                )
            }
        }
    }

    private fun runShortcutItem(item: ShortcutItem) {
        if (!canUseShortcutCommands(showFeedback = true)) {
            return
        }

        activeShortcutId = item.id
        renderShortcutGrid()
        binding.resultText.text = "${item.title} -> gonderiliyor..."
        showToast("${item.title} gonderiliyor")

        // Sonucu bekle: kisayol gercekten calisti mi, yoksa PC'de hata mi verdi acikca goster.
        sendAwaitedCommand(
            label = item.title,
            type = "shortcut-run",
            payload = JSONObject()
                .put("shortcutType", effectiveShortcutType(item))
                .put("target", item.target)
                .put("arguments", item.arguments)
                .put("title", item.title)
                .put("hotkeyKeys", JSONArray(item.hotkeyKeys)),
            showProgress = false,
            onSuccess = {
                if (activeShortcutId == item.id) {
                    activeShortcutId = null
                    renderShortcutGrid()
                }
                binding.resultText.text = "${item.title} -> calistirildi."
            },
            onFailure = { error ->
                if (activeShortcutId == item.id) {
                    activeShortcutId = null
                    renderShortcutGrid()
                }
                binding.resultText.text = "${item.title} -> calismadi: $error"
            },
        )
    }

    private fun openInstalledAppPicker(onSelected: (RemoteInstalledApp) -> Unit) {
        if (!canUseShortcutCommands(showFeedback = true)) {
            return
        }

        val padding = dpToPx(16)
        val dialogLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val searchInput = EditText(this).apply {
            hint = "Uygulama ara"
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 1
        }
        val statusText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            text = "Yukleniyor..."
        }
        val entriesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        dialogLayout.addView(searchInput)
        dialogLayout.addView(statusText)
        dialogLayout.addView(
            ScrollView(this).apply {
                addView(
                    entriesContainer,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle("Windows uygulamasi sec")
            .setView(dialogLayout)
            .setNegativeButton("Kapat", null)
            .create()

        var applications: List<RemoteInstalledApp> = emptyList()

        fun renderApplications() {
            val query = searchInput.text.toString().trim().lowercase(Locale.getDefault())
            val visibleApps = applications.filter { app ->
                query.isBlank()
                    || app.name.lowercase(Locale.getDefault()).contains(query)
                    || app.target.lowercase(Locale.getDefault()).contains(query)
                    || app.appId.lowercase(Locale.getDefault()).contains(query)
                    || app.publisher.orEmpty().lowercase(Locale.getDefault()).contains(query)
            }

            entriesContainer.removeAllViews()
            statusText.text = if (applications.isEmpty()) {
                "Uygulama bulunamadi."
            } else {
                "${visibleApps.size}/${applications.size} uygulama"
            }

            if (visibleApps.isEmpty()) {
                entriesContainer.addView(
                    TextView(this).apply {
                        text = "Aramaya uyan uygulama yok."
                        setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    },
                )
                return
            }

            visibleApps.forEach { app ->
                entriesContainer.addView(
                    Button(this).apply {
                        isAllCaps = false
                        text = buildString {
                            append(app.name)
                            append(" | ")
                            append(if (app.shortcutType == "store-app") "Windows/Store" else "Start menu")
                            if (!app.publisher.isNullOrBlank()) {
                                append(" | ")
                                append(app.publisher)
                            }
                        }
                        setOnClickListener {
                            onSelected(app)
                            dialog.dismiss()
                        }
                    },
                )
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderApplications()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        dialog.setOnShowListener {
            executor.execute {
                val result = runCatching {
                    val command = api.sendCommandAndAwaitResult(
                        workerUrl = store.workerUrl,
                        ownerToken = store.ownerToken,
                        pcId = requirePcId(),
                        type = "installed-apps-list",
                        payload = JSONObject(),
                        timeoutMs = 20_000,
                        pollIntervalMs = 350,
                    )
                    parseCommandResult(command)
                }.getOrElse { error ->
                    runOnUiThread {
                        if (dialog.isShowing) {
                            statusText.text = friendlyErrorMessage(error.message, "Uygulama listesi alinamadi.")
                        }
                    }
                    return@execute
                }

                runOnUiThread {
                    if (!dialog.isShowing) {
                        return@runOnUiThread
                    }
                    if (!result.success) {
                        statusText.text = friendlyErrorMessage(result.error, "Uygulama listesi alinamadi.")
                        return@runOnUiThread
                    }

                    val items = result.payload.optJSONArray("applications") ?: JSONArray()
                    applications = buildList {
                        for (index in 0 until items.length()) {
                            val item = items.optJSONObject(index) ?: continue
                            add(
                                RemoteInstalledApp(
                                    appId = item.optString("id"),
                                    name = item.optString("name", "Uygulama"),
                                    target = item.optString("target"),
                                    shortcutType = item.optString("shortcutType", "store-app"),
                                    source = item.optString("source", ""),
                                    publisher = item.optString("publisher").ifBlank { null },
                                    iconBase64 = item.optString("iconBase64").ifBlank { null },
                                ),
                            )
                        }
                    }
                    renderApplications()
                }
            }
        }

        dialog.show()
    }

    private fun openRemotePathPicker(mode: ShortcutPickerMode, onSelected: (String) -> Unit) {
        if (!canUseShortcutCommands(showFeedback = true)) {
            return
        }

        val padding = dpToPx(16)
        val dialogLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val pathText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val statusText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        }
        val entriesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val rootsButton = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            text = "Kokler"
        }
        val upButton = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dpToPx(8)
            }
            text = "Ust"
        }
        val chooseCurrentButton = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dpToPx(8)
            }
            text = "Bu klasoru sec"
            visibility = if (mode == ShortcutPickerMode.FOLDER) View.VISIBLE else View.GONE
        }
        actionsRow.addView(rootsButton)
        actionsRow.addView(upButton)
        actionsRow.addView(chooseCurrentButton)

        dialogLayout.addView(pathText)
        dialogLayout.addView(statusText)
        dialogLayout.addView(actionsRow)
        dialogLayout.addView(
            ScrollView(this).apply {
                addView(
                    entriesContainer,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (mode == ShortcutPickerMode.APPLICATION) "PC'den uygulama veya kisayol sec" else "PC'den klasor sec")
            .setView(dialogLayout)
            .setNegativeButton("Kapat", null)
            .create()

        var currentPath = currentRemotePath.ifBlank { binding.filesPathInput.text.toString().trim() }
        var currentParentPath: String? = null

        fun loadPath(path: String) {
            pathText.text = if (path.isBlank()) "Konum: Kokler" else "Konum: $path"
            statusText.text = "Yukleniyor..."
            entriesContainer.removeAllViews()
            rootsButton.isEnabled = false
            upButton.isEnabled = false
            chooseCurrentButton.isEnabled = false

            executor.execute {
                val result = runCatching {
                    val command = api.sendCommandAndAwaitResult(
                        workerUrl = store.workerUrl,
                        ownerToken = store.ownerToken,
                        pcId = requirePcId(),
                        type = "files-list",
                        payload = JSONObject().put("path", path),
                    )
                    parseCommandResult(command)
                }.getOrElse { error ->
                    runOnUiThread {
                        if (!dialog.isShowing) {
                            return@runOnUiThread
                        }
                        statusText.text = friendlyErrorMessage(error.message, "Yol okunamadi.")
                        rootsButton.isEnabled = true
                        upButton.isEnabled = true
                        chooseCurrentButton.isEnabled = mode == ShortcutPickerMode.FOLDER && currentPath.isNotBlank()
                    }
                    return@execute
                }

                runOnUiThread {
                    if (!dialog.isShowing) {
                        return@runOnUiThread
                    }
                    if (!result.success) {
                        statusText.text = friendlyErrorMessage(result.error, "Yol okunamadi.")
                        rootsButton.isEnabled = true
                        upButton.isEnabled = true
                        chooseCurrentButton.isEnabled = mode == ShortcutPickerMode.FOLDER && currentPath.isNotBlank()
                        return@runOnUiThread
                    }

                    currentPath = result.payload.optString("path", "")
                    currentParentPath = result.payload.optString("parentPath", "").ifBlank { null }
                    val entries = mutableListOf<RemoteEntry>()
                    val entriesJson = result.payload.optJSONArray("entries") ?: JSONArray()
                    for (index in 0 until entriesJson.length()) {
                        val entry = entriesJson.optJSONObject(index) ?: continue
                        entries += RemoteEntry(
                            name = entry.optString("name", "Isimsiz"),
                            fullPath = entry.optString("fullPath", ""),
                            isDirectory = entry.optBoolean("isDirectory", false),
                            size = entry.optLong("size", 0L),
                            modifiedAt = entry.optLong("modifiedAt", 0L),
                            iconBase64 = entry.optString("iconBase64", "").ifBlank { null },
                            iconKind = entry.optString("iconKind", "").ifBlank { null },
                        )
                    }

                    pathText.text = if (currentPath.isBlank()) "Konum: Kokler" else "Konum: $currentPath"
                    rootsButton.isEnabled = true
                    upButton.isEnabled = currentParentPath != null || currentPath.isNotBlank()
                    chooseCurrentButton.isEnabled = mode == ShortcutPickerMode.FOLDER && currentPath.isNotBlank()
                    entriesContainer.removeAllViews()

                    val visibleEntries = entries.filter { entry ->
                        when (mode) {
                            ShortcutPickerMode.APPLICATION -> entry.isDirectory || isLaunchableFile(entry.fullPath)
                            ShortcutPickerMode.INSTALLED_APP -> false
                            ShortcutPickerMode.FOLDER -> entry.isDirectory
                        }
                    }

                    if (visibleEntries.isEmpty()) {
                        statusText.text = "Secilebilir oge bulunamadi."
                        return@runOnUiThread
                    }

                    statusText.text = "${visibleEntries.size} oge bulundu."
                    visibleEntries.forEach { entry ->
                        if (mode == ShortcutPickerMode.FOLDER && entry.isDirectory) {
                            entriesContainer.addView(
                                LinearLayout(this).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    layoutParams = LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ).apply {
                                        topMargin = dpToPx(8)
                                    }

                                    addView(
                                        ImageView(this@MainActivity).apply {
                                            layoutParams = LinearLayout.LayoutParams(dpToPx(22), dpToPx(22)).apply {
                                                marginEnd = dpToPx(8)
                                            }
                                            scaleType = ImageView.ScaleType.FIT_CENTER
                                            setImageDrawable(
                                                AppCompatResources.getDrawable(
                                                    this@MainActivity,
                                                    if (isDriveLikePath(entry.fullPath)) R.drawable.ic_shortcut_drive else R.drawable.ic_shortcut_folder,
                                                ),
                                            )
                                        },
                                    )

                                    addView(
                                        Button(this@MainActivity).apply {
                                            isAllCaps = false
                                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                            text = "[Klasor] ${entry.name}"
                                            setOnClickListener { loadPath(entry.fullPath) }
                                        },
                                    )
                                    addView(
                                        Button(this@MainActivity).apply {
                                            isAllCaps = false
                                            layoutParams = LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                            ).apply {
                                                marginStart = dpToPx(8)
                                            }
                                            text = "Sec"
                                            setOnClickListener {
                                                onSelected(entry.fullPath)
                                                dialog.dismiss()
                                            }
                                        },
                                    )
                                },
                            )
                        } else {
                            entriesContainer.addView(
                                Button(this).apply {
                                    isAllCaps = false
                                    text = if (entry.isDirectory) "[Klasor] ${entry.name}" else entry.name
                                    setOnClickListener {
                                        if (entry.isDirectory) {
                                            loadPath(entry.fullPath)
                                        } else {
                                            onSelected(entry.fullPath)
                                            dialog.dismiss()
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        rootsButton.setOnClickListener { loadPath("") }
        upButton.setOnClickListener { loadPath(currentParentPath.orEmpty()) }
        chooseCurrentButton.setOnClickListener {
            if (currentPath.isBlank()) {
                showToast("Once bir klasor ac.")
                return@setOnClickListener
            }
            onSelected(currentPath)
            dialog.dismiss()
        }

        dialog.show()
        loadPath(currentPath)
    }

    private fun suggestShortcutTitle(type: String, target: String, hotkeyKeys: List<String> = emptyList()): String {
        if (type == "hotkey") {
            return formatHotkeyDisplayName(hotkeyKeys).ifBlank { "Tus kombinasyonu" }
        }

        if (target.isBlank()) {
            return "Kisayol"
        }

        return when (type) {
            "auto" -> {
                if (target.contains("://") || target.contains("www.") || (target.contains(".") && !target.contains("\\") && !target.contains("/"))) {
                    suggestShortcutTitle("url", target, hotkeyKeys)
                } else if (target.contains("\\") || target.contains("/")) {
                    suggestShortcutTitle("application", target, hotkeyKeys)
                } else {
                    target
                }
            }
            "application" -> target.substringAfterLast('\\').substringAfterLast('/').substringBeforeLast('.').ifBlank { target }
            "store-app" -> target.substringAfterLast('\\').substringAfterLast('!').ifBlank { "Windows uygulamasi" }
            "folder" -> target.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/').ifBlank { target }
            "url" -> {
                val urlToParse = if (!target.startsWith("http://", ignoreCase = true) && !target.startsWith("https://", ignoreCase = true)) {
                    "http://$target"
                } else {
                    target
                }
                runCatching { Uri.parse(urlToParse).host }.getOrNull()?.removePrefix("www.")?.ifBlank { "Link" } ?: "Link"
            }
            "cmd" -> "CMD komutu"
            "powershell" -> "PowerShell komutu"
            "run" -> "Calistir"
            "hotkey" -> formatHotkeyDisplayName(hotkeyKeys).ifBlank { "Tus kombinasyonu" }
            else -> "Kisayol"
        }
    }

    private fun defaultShortcutIconKind(type: String): String {
        return when (type) {
            "store-app" -> "app"
            "folder" -> "folder"
            "url" -> "link"
            "cmd", "powershell" -> "terminal"
            "run" -> "run"
            "hotkey" -> "hotkey"
            else -> "app"
        }
    }

    private fun defaultShortcutAccentId(type: String): String {
        return when (type) {
            "store-app" -> "aqua"
            "folder" -> "emerald"
            "url" -> "aqua"
            "cmd", "powershell" -> "amber"
            "run" -> "coral"
            "hotkey" -> "slate"
            else -> DEFAULT_SHORTCUT_ACCENT_ID
        }
    }

    private fun normalizedHotkeyKeys(keys: Iterable<String>): List<String> {
        val seen = linkedSetOf<String>()
        keys.forEach { rawKey ->
        val normalized = rawKey.trim().uppercase(Locale.ROOT)
            if (normalized in hotkeyOptionMap.keys) {
                seen += normalized
            }
        }

        val ordered = mutableListOf<String>()
        hotkeyModifierOptions.forEach { option ->
            if (option.id in seen) {
                ordered += option.id
            }
        }
        hotkeyPrimaryOptions.forEach { option ->
            if (option.id in seen) {
                ordered += option.id
            }
        }
        return ordered
    }

    private fun normalizeStoredShortcutType(type: String, target: String, hotkeyKeys: List<String>): String {
        val normalizedType = type.trim().lowercase(Locale.ROOT).ifBlank { "application" }
        return if (normalizedHotkeyKeys(hotkeyKeys).isNotEmpty() && target.isBlank()) {
            "hotkey"
        } else {
            when {
                normalizedType in setOf("store-app", "uwp", "installed-app", "start-app") -> "store-app"
                target.startsWith("shell:AppsFolder", ignoreCase = true) -> "store-app"
                normalizedType in setOf("auto", "application", "folder", "url", "cmd", "powershell", "run", "hotkey") -> normalizedType
                else -> "application"
            }
        }
    }

    private fun effectiveShortcutType(item: ShortcutItem): String {
        return normalizeStoredShortcutType(item.type, item.target, item.hotkeyKeys)
    }

    private fun formatHotkeyDisplayName(keys: List<String>): String {
        return normalizedHotkeyKeys(keys)
            .map { hotkeyOptionMap[it]?.label ?: it }
            .joinToString(" + ")
    }

    private fun isBlockedHotkeyCombination(keys: List<String>): Boolean {
        val normalized = normalizedHotkeyKeys(keys).toSet()
        val hasCtrl = "LCTRL" in normalized || "RCTRL" in normalized
        val hasAlt = "LALT" in normalized || "RALT" in normalized
        return hasCtrl && hasAlt && "DELETE" in normalized
    }

    private fun describeShortcutTarget(item: ShortcutItem): String {
        return when (effectiveShortcutType(item)) {
            "hotkey" -> formatHotkeyDisplayName(item.hotkeyKeys)
            "store-app" -> "Windows uygulamasi"
            else -> item.target
        }
    }

    private fun canUseShortcutCommands(showFeedback: Boolean): Boolean {
        val ready = store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()
        if (!ready && showFeedback) {
            showToast("Kisayollar icin once Worker ayarini girip bir PC sec.")
        }
        return ready
    }

    private fun dpToPx(valueDp: Int): Int = (resources.displayMetrics.density * valueDp).roundToInt()

    private fun setupMediaFileTools() {
        val settings = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
        }
        settings.addView(TextView(this).apply { text = "Dosya kaydetme konumu"; textSize = 16f })
        destinationLabel = TextView(this).apply { textSize = 12f; setPadding(0, dpToPx(6), 0, dpToPx(6)) }
        settings.addView(destinationLabel)
        settings.addView(Button(this).apply { text = "Kayit klasoru sec / degistir"; setOnClickListener {
            if (!folderPickerOpen) { folderPickerOpen = true; chooseSaveFolder.launch(downloadDestination.selectedUri) }
        } })
        settings.addView(TextView(this).apply { text = "Indirmeler, screenshot ve ekran/kamera kayitlari bu klasore kaydedilir."; textSize = 12f })
        settings.addView(Button(this).apply { text = "Bekleyen videolari kaydet"; setOnClickListener { retryPendingRecordings() } })
        binding.settingsSection.addView(settings, binding.settingsSection.indexOfChild(binding.p2pOptionsContainer) + 1)
        updateDestinationLabel()

        fun mediaTools(status: TextView, camera: Boolean): Pair<TextView, Button> {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val fps = TextView(this).apply {
                text = "— FPS"; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.purple_secondary))
            }
            row.addView(fps, LinearLayout.LayoutParams(dpToPx(92), dpToPx(48)))
            val record = Button(this).apply {
                text = "Kaydi baslat"; textSize = 12f; isAllCaps = false
                setOnClickListener { togglePreviewRecording(camera) }
            }
            row.addView(record, LinearLayout.LayoutParams(0, dpToPx(48), 1f))
            val parent = status.parent as LinearLayout
            parent.addView(row, parent.indexOfChild(status) + 1)
            return fps to record
        }
        mediaTools(binding.livePreviewStatusText, false).let { screenFpsLabel = it.first; screenRecordButton = it.second }
        mediaTools(binding.cameraStatusText, true).let { cameraFpsLabel = it.first; cameraRecordButton = it.second }
        binding.screenshotVideoRenderer.onFramePresented = { displayPreviewFps(false) }
        binding.cameraVideoRenderer.onFramePresented = { displayPreviewFps(true) }

        compactFileAdapter = CompactFileList(this, open = { path ->
            val entry = lastRemoteEntries.firstOrNull { it.fullPath == path }
            if (entry != null) {
                if (entry.isDirectory && selectedRemoteEntries.isEmpty()) listRemoteFiles(path)
                else { updateSelectedRemoteFile(path, entry); toggleRemoteEntrySelection(entry) }
            }
        }, select = { path -> lastRemoteEntries.firstOrNull { it.fullPath == path }?.let { toggleRemoteEntrySelection(it) } },
            actions = { showRemoteFileActions(it) })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tool(label: String, action: () -> Unit) { bar.addView(Button(this).apply {
            text = label; textSize = 11f; isAllCaps = false; minWidth = 0
            setPadding(dpToPx(4), 0, dpToPx(4), 0); setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, dpToPx(48), 1f)) }
        tool("Diskler") { listRemoteFiles("") }
        tool("Yukari") { listRemoteFiles(currentRemoteParentPath.orEmpty()) }
        tool("Yenile") { listRemoteFiles(currentRemotePath) }
        val advancedIds = listOf(R.id.filesPathInput, R.id.listRootsButton, R.id.goUpButton,
            R.id.selectedRemoteEntryText, R.id.fileSelectionSummaryText, R.id.newFolderNameInput,
            R.id.createFolderButton, R.id.renameTargetInput, R.id.launchSelectedFileButton,
            R.id.previewSelectedFileButton, R.id.renameSelectedFileButton, R.id.deleteMultiSelectedFilesButton)
        val advancedViews = advancedIds.mapNotNull { id -> binding.root.findViewById<View>(id) }.map { view ->
            var root = view
            while (root.parent is View && root.parent !== binding.filesSection) root = root.parent as View
            root
        }.distinct()
        advancedViews.forEach { it.visibility = View.GONE }
        tool("Islemler") { advancedViews.forEach { it.visibility = if (it.visibility == View.VISIBLE) View.GONE else View.VISIBLE } }
        controls.addView(bar)
        fileCurrentPathLabel = TextView(this).apply {
            text = "Bu bilgisayar"; textSize = 12f; maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dpToPx(4), dpToPx(8), dpToPx(4), dpToPx(8))
        }
        controls.addView(fileCurrentPathLabel)
        val scroller = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        fileFavoriteStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scroller.addView(fileFavoriteStrip); controls.addView(scroller)
        controls.addView(EditText(this).apply {
            hint = "Bu sayfadaki dosyalarda ara"; textSize = 13f; maxLines = 1; setSingleLine(true)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { fileQuery = s.toString(); renderRemoteEntries(lastRemoteEntries) }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        })
        binding.filesSection.addView(controls, 1)
        binding.filesHintText.text = "Klasore dokunarak ac. Dosyaya uzun basarak sec; ⋮ ile islemleri gor."
        val list = android.widget.ListView(this).apply {
            adapter = compactFileAdapter; dividerHeight = dpToPx(1); isVerticalScrollBarEnabled = true
            setOnTouchListener { view, event ->
                view.parent?.requestDisallowInterceptTouchEvent(event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL)
                false
            }
        }
        binding.remoteFilesContainer.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(440)))
        filePageStatus = TextView(this).apply { text = "Diskleri listeleyerek basla."; textSize = 12f; setPadding(0, dpToPx(8), 0, dpToPx(8)) }
        binding.remoteFilesContainer.addView(filePageStatus)
        val pages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filePreviousPageButton = Button(this).apply { text = "Onceki"; isEnabled = false; setOnClickListener {
            if (!fileListLoading && filePreviousCursors.isNotEmpty()) listRemoteFiles(currentRemotePath, filePreviousCursors.last(), filePreviousCursors.dropLast(1))
        } }
        fileNextPageButton = Button(this).apply { text = "Sonraki"; isEnabled = false; setOnClickListener {
            if (!fileListLoading && fileNextCursor.isNotBlank()) listRemoteFiles(currentRemotePath, fileNextCursor, filePreviousCursors + filePageCursor)
        } }
        pages.addView(filePreviousPageButton, LinearLayout.LayoutParams(0, dpToPx(48), 1f))
        pages.addView(fileNextPageButton, LinearLayout.LayoutParams(0, dpToPx(48), 1f))
        binding.remoteFilesContainer.addView(pages)
        renderFileFavorites()
    }

    private fun renderFileFavorites() {
        if (!::fileFavoriteStrip.isInitialized) return
        fileFavoriteStrip.removeAllViews()
        store.getFileFavorites(selectedPcIdOrNull()).forEach { (name, path) ->
            fileFavoriteStrip.addView(Button(this).apply {
                text = name; textSize = 12f; isAllCaps = false
                setOnClickListener { listRemoteFiles(path) }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("Konum kaldirilsin mi?").setMessage(name)
                        .setPositiveButton("Kaldir") { _, _ ->
                            store.setFileFavorites(selectedPcIdOrNull(), store.getFileFavorites(selectedPcIdOrNull()).filter { it.second != path }); renderFileFavorites()
                        }.setNegativeButton("Vazgec", null).show(); true
                }
            })
        }
        fileFavoriteStrip.addView(Button(this).apply { text = "+ Konum"; textSize = 12f; isAllCaps = false; setOnClickListener {
            val fields = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dpToPx(20), 0, dpToPx(20), 0) }
            val name = EditText(this@MainActivity).apply { hint = "Konum adi"; setSingleLine(true) }
            val path = EditText(this@MainActivity).apply { hint = "PC klasor yolu"; setSingleLine(true); setText(currentRemotePath) }
            fields.addView(name); fields.addView(path)
            val dialog = AlertDialog.Builder(this@MainActivity).setTitle("Favori konum ekle").setView(fields)
                .setPositiveButton("Kaydet", null).setNegativeButton("Vazgec", null).create()
            dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (name.text.isBlank()) name.error = "Konum adi gerekli"
                else if (path.text.isBlank()) path.error = "Klasor yolu gerekli"
                else {
                    store.setFileFavorites(selectedPcIdOrNull(), store.getFileFavorites(selectedPcIdOrNull()) + (name.text.toString().trim() to path.text.toString().trim()))
                    renderFileFavorites(); dialog.dismiss()
                }
            } }; dialog.show()
        } })
    }

    private fun displayPreviewFps(camera: Boolean) {
        val fps = (if (camera) cameraFpsMeter else screenFpsMeter).frame() ?: return
        val label = if (camera) cameraFpsLabel else screenFpsLabel
        if (::screenFpsLabel.isInitialized) label.text = String.format(Locale.ROOT, "%.1f FPS", fps)
    }

    private fun capturePreviewBitmap(camera: Boolean): android.graphics.Bitmap? = runCatching {
        val track = if (camera) activeCameraVideoTrack else activeScreenVideoTrack
        if (track != null) (if (camera) cameraVideoRenderer else screenVideoRenderer).captureBitmap()
        else {
            val view = if (camera) binding.cameraPreviewImage else binding.screenshotPreview
            (view.drawable as? BitmapDrawable)?.bitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        }
    }.getOrNull()

    private fun togglePreviewRecording(camera: Boolean) {
        if (if (camera) cameraRecordingFinalizing else screenRecordingFinalizing) return
        if ((if (camera) cameraRecorder else screenRecorder) != null) { stopPreviewRecording(camera); return }
        if (!(if (camera) isCameraPreviewRunning else isLivePreviewRunning)) { showToast("Once canli goruntuyu baslat."); return }
        withSaveFolder(if (camera) "camera-recording" else "screen-recording") {
            if ((if (camera) cameraRecorder else screenRecorder) != null ||
                (if (camera) cameraRecordingFinalizing else screenRecordingFinalizing)) return@withSaveFolder
            if (!(if (camera) isCameraPreviewRunning else isLivePreviewRunning)) { showToast("Once canli goruntuyu baslat."); return@withSaveFolder }
            val first = capturePreviewBitmap(camera)
            if (first == null) { showToast("Goruntu hazir degil; ilk kareyi bekle."); return@withSaveFolder }
            val folder = java.io.File(filesDir, "pending-recordings").apply { mkdirs() }
            val file = java.io.File(folder, "${if (camera) "kamera" else "ekran"}-${System.currentTimeMillis()}.mp4")
            val button = if (camera) cameraRecordButton else screenRecordButton
            button.text = "● Kaydi durdur"
            LocalSaveJobs.recordingFiles.add(file.absolutePath)
            val recorder = PreviewVideoRecorder(file) { completed, error ->
                LocalSaveJobs.recordingFiles.remove(file.absolutePath)
                if (camera && cameraRecorder?.isRecording == false) cameraRecorder = null
                if (!camera && screenRecorder?.isRecording == false) screenRecorder = null
                if (camera) cameraRecordingFinalizing = false else screenRecordingFinalizing = false
                stopPreviewPlaybackIfIdle()
                if (!isDestroyed) { button.text = "Kaydi baslat"; button.isEnabled = true }
                if (completed != null && error == null) {
                    val ready = java.io.File(completed.parentFile, completed.name.removeSuffix(".mp4") + ".ready.mp4")
                    if (completed.renameTo(ready)) saveRecordingFile(ready)
                    else saveRecordingFile(completed)
                } else {
                    file.renameTo(java.io.File(file.parentFile, file.name + ".incomplete"))
                    if (!isDestroyed) { showToast("Kayit tamamlanamadi: ${error?.message}"); appendLog("Video kaydi hatasi: ${error?.message}") }
                }
            }
            if (camera) cameraRecorder = recorder else screenRecorder = recorder
            val sink = RecordingFrameSink(onBitmap = { recorder.submitBitmap(it) }, onError = { error ->
                mainHandler.post {
                    if ((if (camera) cameraRecorder else screenRecorder) === recorder) {
                        appendLog("Kayit karesi alinamadi: ${error.message}")
                        stopPreviewRecording(camera)
                    }
                }
            })
            if (camera) cameraRecordingSink = sink else screenRecordingSink = sink
            val size = if (camera) cameraContentSize else screenContentSize
            sink.setContentSize(size.first, size.second)
            val track = if (camera) activeCameraVideoTrack else activeScreenVideoTrack
            if (track != null) {
                // Record source frames, never the zoomed/cropped UI or a disappearing SurfaceTexture.
                first.recycle()
                attachRecordingTrack(camera, track)
            } else recorder.submitBitmap(first)
            appendLog("${if (camera) "Kamera" else "Ekran"} MP4 kaydi basladi.")
        }
    }

    private fun stopPreviewRecording(camera: Boolean) {
        val recorder = (if (camera) cameraRecorder else screenRecorder) ?: return
        attachRecordingTrack(camera, null)
        (if (camera) cameraRecordingSink else screenRecordingSink)?.close()
        if (camera) cameraRecordingSink = null else screenRecordingSink = null
        if (camera) cameraRecorder = null else screenRecorder = null
        if (camera) cameraRecordingFinalizing = true else screenRecordingFinalizing = true
        recorder.stop()
        if (::screenRecordButton.isInitialized) (if (camera) cameraRecordButton else screenRecordButton).apply { text = "Kayit bitiriliyor…"; isEnabled = false }
    }

    private fun attachRecordingTrack(camera: Boolean, track: VideoTrack?) {
        val sink = (if (camera) cameraRecordingSink else screenRecordingSink) ?: return
        val previous = if (camera) cameraRecordingTrack else screenRecordingTrack
        if (previous === track) return
        previous?.let { runCatching { it.removeSink(sink) } }
        if (camera) cameraRecordingTrack = track else screenRecordingTrack = track
        track?.addSink(sink)
    }

    private val recordingExportState by lazy { applicationContext.getSharedPreferences("recording-export-state", Context.MODE_PRIVATE) }

    private fun saveRecordingFile(file: java.io.File, retryUncertain: Boolean = false) {
        val state = recordingExportState.getString(file.name, "").orEmpty()
        if (state.startsWith("saved:")) { saveExecutor.execute { file.delete() }; return }
        if (state == "exporting" && !retryUncertain) {
            if (!isDestroyed) AlertDialog.Builder(this).setTitle("Once hedef klasoru kontrol et")
                .setMessage("${file.name}: onceki aktarimin tamamlanip tamamlanmadigi bilinmiyor. Yeniden kaydetmek ikinci bir kopya olusturabilir.")
                .setPositiveButton("Yine de tekrar kaydet") { _, _ -> saveRecordingFile(file, true) }
                .setNegativeButton("Vazgec", null).show()
            return
        }
        if (!LocalSaveJobs.savingVideos.add(file.absolutePath)) return
        saveExecutor.execute {
            var copied = false
            try {
                check(recordingExportState.edit().putString(file.name, "exporting").commit()) { "Aktarim durumu telefona yazilamadi." }
                val uri = downloadDestination.writeFile(file.name.removeSuffix(".ready.mp4").removeSuffix(".mp4") + ".mp4", "video/mp4", file)
                copied = true
                check(recordingExportState.edit().putString(file.name, "saved:$uri").commit()) { "Video hedefe kopyalandi fakat yerel onay kaydedilemedi. Hedef klasoru kontrol et." }
                // A failed deletion leaves a durable saved receipt, so recovery cannot export it twice.
                val cleaned = file.delete()
                runOnUiThread { if (!isDestroyed) {
                    appendLog("Video kaydedildi: ${file.name}${if (!cleaned) " (yerel kopya temizligi bekliyor)" else ""}")
                    showToast("Video secilen klasore kaydedildi."); binding.resultText.text = "Video kaydedildi: $uri"
                } }
            } catch (error: Throwable) {
                if (!copied) recordingExportState.edit().remove(file.name).commit()
                runOnUiThread { if (!isDestroyed) {
                    AlertDialog.Builder(this).setTitle("Video aktarimi tamamlanamadi")
                        .setMessage("${error.message}\nKayit telefonda korunuyor. Ayarlar > Bekleyen videolari kaydet ile tekrar deneyebilirsin.")
                        .setPositiveButton("Tekrar dene") { _, _ -> saveRecordingFile(file) }.setNegativeButton("Kapat", null).show()
                } }
            } finally { LocalSaveJobs.savingVideos.remove(file.absolutePath) }
        }
    }

    private fun retryPendingRecordings() {
        if (downloadDestination.selectedUri == null) { showToast("Once kayit klasoru sec."); return }
        saveExecutor.execute {
            val pending = java.io.File(filesDir, "pending-recordings").listFiles { file -> file.name.endsWith(".mp4") }?.filter { file ->
                if (recordingExportState.getString(file.name, "").orEmpty().startsWith("saved:")) { file.delete(); false }
                else if (LocalSaveJobs.savingVideos.contains(file.absolutePath) || LocalSaveJobs.recordingFiles.contains(file.absolutePath)) false
                else {
                    // Also recovers a finalized plain .mp4 if its ready-marker rename failed.
                    // An interrupted muxer normally has no readable track/sample and is skipped.
                    val extractor = android.media.MediaExtractor()
                    try {
                        extractor.setDataSource(file.absolutePath)
                        if (extractor.trackCount != 1) false else {
                            extractor.selectTrack(0)
                            extractor.getTrackFormat(0).getString(android.media.MediaFormat.KEY_MIME) == "video/avc" && extractor.sampleTime >= 0
                        }
                    } catch (_: Exception) { false } finally { extractor.release() }
                }
            }.orEmpty()
            runOnUiThread { if (!isDestroyed) {
                if (pending.isEmpty()) showToast("Bekleyen video yok.")
                else pending.forEach { saveRecordingFile(it) }
            } }
        }
    }
    private fun updateDestinationLabel() {
        if (::destinationLabel.isInitialized) destinationLabel.text = if (downloadDestination.selectedUri == null)
            "Henuz secilmedi. Bir kez klasor sec; sonraki kayitlar otomatik kaydedilir." else downloadDestination.label
    }

    private fun withSaveFolder(key: String? = null, action: () -> Unit) {
        if (downloadDestination.selectedUri != null) { action(); return }
        if (key != null && key in waitingSaveKeys) {
            if (!folderPickerOpen) { folderPickerOpen = true; chooseSaveFolder.launch(null) }
            return
        }
        if (waitingSaves.size >= 5) { showToast("Once bekleyen dosyalar icin kayit klasoru sec."); return }
        if (key != null) waitingSaveKeys.add(key)
        waitingSaves.addLast { if (key != null) waitingSaveKeys.remove(key); action() }
        if (!folderPickerOpen) { folderPickerOpen = true; chooseSaveFolder.launch(null) }
    }

    private fun saveBytesToDestination(name: String, bytes: ByteArray, objectKey: String? = null) {
        val worker = store.workerUrl; val token = store.ownerToken
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: "application/octet-stream"
        withSaveFolder { saveExecutor.execute {
            runCatching { downloadDestination.writeBytes(name, mime, bytes) }.onSuccess { uri ->
                if (!objectKey.isNullOrBlank()) runCatching { api.deleteReservedFile(worker, token, objectKey) }
                runOnUiThread { if (!isDestroyed) { renderTransferComplete("Kaydedildi: $name"); appendLog("Kaydedildi: $name"); binding.resultText.text = "Kaydedildi: $name\n$uri" } }
            }.onFailure { error -> runOnUiThread { if (!isDestroyed) {
                AlertDialog.Builder(this).setTitle("Dosya kaydedilemedi").setMessage("$name\n${error.message}\nAyarlar'dan klasor iznini kontrol et.")
                    .setPositiveButton("Tekrar dene") { _, _ -> saveBytesToDestination(name, bytes, objectKey) }
                    .setNegativeButton("Kapat", null).show()
            } } }
        } }
    }

    private fun listRemoteFiles(path: String, cursor: String = "", historyAfterSuccess: List<String> = emptyList()) {
        val generation = ++fileListGeneration
        val pcId = selectedPcIdOrNull()
        fileListLoading = true
        if (::filePageStatus.isInitialized) { filePageStatus.text = "Klasor okunuyor…"; fileNextPageButton.isEnabled = false; filePreviousPageButton.isEnabled = false }
        val payload = JSONObject().put("path", path).put("pageSize", 100)
        if (cursor.isNotBlank()) payload.put("cursor", cursor)
        sendAwaitedCommand("Dosya listesi", "files-list", payload, showProgress = false,
            onFailure = { error ->
                if (generation == fileListGeneration && pcId == selectedPcIdOrNull()) {
                    fileListLoading = false
                    filePageStatus.text = "Liste alinamadi: $error. Yenile ile tekrar dene."
                    fileNextPageButton.isEnabled = fileNextCursor.isNotBlank()
                    filePreviousPageButton.isEnabled = filePreviousCursors.isNotEmpty()
                }
            }) { result ->
            if (generation != fileListGeneration || pcId != selectedPcIdOrNull()) return@sendAwaitedCommand
            fileListLoading = false
            filePreviousCursors.clear(); filePreviousCursors.addAll(historyAfterSuccess)
            currentRemotePath = result.optString("path", "")
            currentRemoteParentPath = result.optString("parentPath", "").ifBlank { null }
            filePageCursor = cursor
            fileNextCursor = result.optString("nextCursor", "")
            store.setRemotePath(pcId, currentRemotePath)
            binding.filesPathInput.setText(currentRemotePath)
            fileCurrentPathLabel.text = currentRemotePath.ifBlank { "Bu bilgisayar" }
            clearRemoteSelection(resetPreview = false, rerender = false)
            updateSelectedRemoteFile(null)
            val array = result.optJSONArray("entries") ?: JSONArray()
            lastRemoteEntries = (0 until array.length()).mapNotNull { index ->
                val entry = array.optJSONObject(index) ?: return@mapNotNull null
                RemoteEntry(entry.optString("name", "Isimsiz"), entry.optString("fullPath"),
                    entry.optBoolean("isDirectory"), entry.optLong("size"), entry.optLong("modifiedAt"),
                    entry.optString("iconBase64").ifBlank { null }, entry.optString("iconKind").ifBlank { null })
            }
            renderRemoteEntries(lastRemoteEntries)
            fileNextPageButton.isEnabled = fileNextCursor.isNotBlank()
            filePreviousPageButton.isEnabled = filePreviousCursors.isNotEmpty()
            filePageStatus.text = when {
                result.optBoolean("truncated") -> "Buyuk klasor: tarama sinirina ulasildi. ${result.optInt("snapshotCount")} oge listelenebilir; daha dar bir klasor ac."
                lastRemoteEntries.isEmpty() -> "Bu klasor bos."
                result.has("hasMore") -> "Sayfa ${filePreviousCursors.size + 1} · ${lastRemoteEntries.size} oge${if (fileNextCursor.isNotBlank()) " · devamı var" else ""}"
                currentRemotePath.isBlank() -> "Diskler ve hizli konumlar"
                else -> "${lastRemoteEntries.size} oge · Eski ajan: liste sinirli olabilir. PC ajanini guncelle."
            }
            renderFileFavorites()
        }
    }

    private fun renderRemoteEntries(entries: List<RemoteEntry>) {
        if (!::compactFileAdapter.isInitialized) return
        compactFileAdapter.submit(entries.filter { fileQuery.isBlank() || it.name.contains(fileQuery, ignoreCase = true) }.map { entry ->
            CompactFileItem(entry.fullPath, entry.name,
                (if (entry.isDirectory) "Klasor" else formatFileSize(entry.size)) +
                    if (entry.modifiedAt > 0) " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(entry.modifiedAt) else "",
                entry.isDirectory, createRemoteFileIconDrawable(entry))
        }, selectedRemoteEntries.keys)
    }

    private fun showRemoteFileActions(path: String) {
        val entry = lastRemoteEntries.firstOrNull { it.fullPath == path } ?: return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (entry.isDirectory) actions += "Ac" to { listRemoteFiles(path) }
        else {
            actions += "Indir" to { downloadRemoteFile(path) }
            if (isPreviewableFile(path)) actions += "Onizle" to { previewRemoteFile(entry) }
            if (isLaunchableFile(path)) actions += "Calistir" to { binding.customAppPathInput.setText(path); binding.launchSelectedFileButton.performClick() }
        }
        actions += "Sec / secimi kaldir" to { toggleRemoteEntrySelection(entry) }
        actions += "Yeniden adlandir" to { renameSelectedRemoteEntry() }
        actions += "Sil" to { deleteSelectedRemoteEntry() }
        updateSelectedRemoteFile(path, entry)
        AlertDialog.Builder(this).setTitle(entry.name).setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }.show()
    }
    private fun downloadRemoteFile(path: String) {
        persistLocalConfig()
        runInBackground {
            val entry = lastRemoteEntries.firstOrNull { it.fullPath == path }
            val legacyOnly = workerSupportsR2 == false
            if (store.effectiveP2p(P2pFeature.FileTransfer)) {
                try {
                    downloadRemoteFileViaP2p(path)
                    return@runInBackground
                } catch (error: Exception) {
                    appendLog("P2P dosya indirme basarisiz, R2/legacy fallback deneniyor: ${error.message}")
                }
            }

            if (legacyOnly || !shouldTryR2Transfers()) {
                if (entry != null && entry.size > MAX_LEGACY_FILE_BYTES) {
                    throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda tek dosya limiti 256 KB.")
                }
                downloadRemoteFileLegacy(path)
                return@runInBackground
            }

            try {
                downloadRemoteFileViaR2(path)
            } catch (error: IllegalStateException) {
                if (!isR2UnsupportedError(error.message)) {
                    throw error
                }

                markWorkerAsLegacy()
                if (entry != null && entry.size > MAX_LEGACY_FILE_BYTES) {
                    throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda tek dosya limiti 256 KB.")
                }
                downloadRemoteFileLegacy(path)
            }
        }
    }

    private fun downloadSelectedRemoteFiles() {
        val selectedFiles = selectedRemoteEntries.values
            .filter { !it.isDirectory }
            .ifEmpty {
                selectedRemoteEntry?.takeIf { !it.isDirectory }?.let { listOf(it) } ?: emptyList()
            }

        when (selectedFiles.size) {
            0 -> {
                showToast("Once listeden dosya sec.")
                return
            }
            1 -> {
                downloadRemoteFile(selectedFiles.first().fullPath)
                return
            }
        }

        persistLocalConfig()
        runInBackground {
            val zipBytes = ByteArrayOutputStream()
            val usedNames = mutableSetOf<String>()
            ZipOutputStream(zipBytes).use { zip ->
                selectedFiles.forEachIndexed { index, entry ->
                    updateTransferProgress(
                        "Toplu indir",
                        ((index / selectedFiles.size.toFloat()) * 80).roundToInt().coerceAtLeast(5),
                        "${entry.name} indiriliyor",
                    )

                    val downloaded = fetchRemoteFileBytes(entry)
                    zip.putNextEntry(ZipEntry(uniqueZipEntryName(entry, usedNames)))
                    zip.write(downloaded.bytes)
                    zip.closeEntry()

                    if (zipBytes.size() > MAX_MULTI_DOWNLOAD_ZIP_BYTES) {
                        throw IllegalStateException("Toplu ZIP ${formatFileSize(MAX_MULTI_DOWNLOAD_ZIP_BYTES.toLong())} sinirini asiyor.")
                    }
                }
            }

            val bytes = zipBytes.toByteArray()
            val name = "uzaktanbildirim-indirme-${System.currentTimeMillis()}.zip"

            runOnUiThread {
                renderTransferComplete("${selectedFiles.size} dosya ZIP olarak hazir. Secilen klasore kaydediliyor.")
                appendLog("${selectedFiles.size} dosya ZIP olarak indirildi.")
                refreshUsageSummary()
                saveBytesToDestination(name, bytes)
            }
        }
    }

    private fun fetchRemoteFileBytes(entry: RemoteEntry): DownloadedRemoteFile {
        if (store.effectiveP2p(P2pFeature.FileTransfer)) {
            try {
                return fetchRemoteFileBytesP2p(entry)
            } catch (error: Exception) {
                appendLog("P2P dosya indirme fallback: ${entry.name} -> ${error.message}")
            }
        }

        val legacyOnly = workerSupportsR2 == false
        return if (legacyOnly || !shouldTryR2Transfers()) {
            if (entry.size > MAX_LEGACY_FILE_BYTES) {
                throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda tek dosya limiti 256 KB.")
            }
            fetchRemoteFileBytesLegacy(entry)
        } else {
            try {
                fetchRemoteFileBytesViaR2(entry)
            } catch (error: IllegalStateException) {
                if (!isR2UnsupportedError(error.message)) {
                    throw error
                }

                markWorkerAsLegacy()
                if (entry.size > MAX_LEGACY_FILE_BYTES) {
                    throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda tek dosya limiti 256 KB.")
                }
                fetchRemoteFileBytesLegacy(entry)
            }
        }
    }

    private fun fetchRemoteFileBytesP2p(entry: RemoteEntry): DownloadedRemoteFile {
        val downloaded = p2pClient.downloadFile(entry.fullPath) { transferred, total ->
            updateTransferStageProgress(
                title = "P2P dosya indir",
                stageStart = 10,
                stageEnd = 95,
                transferred = transferred,
                total = total,
                detail = "${entry.name} P2P ile aliniyor",
            )
        }
        return DownloadedRemoteFile(downloaded.fileName, downloaded.bytes)
    }

    private fun downloadRemoteFileViaP2p(path: String) {
        updateTransferProgress("P2P dosya indir", 5, "P2P baglantisi hazirlaniyor")
        val downloaded = p2pClient.downloadFile(path) { transferred, total ->
            updateTransferStageProgress(
                title = "P2P dosya indir",
                stageStart = 10,
                stageEnd = 95,
                transferred = transferred,
                total = total,
                detail = "${extractRemoteName(path)} P2P ile aliniyor",
            )
        }

        runOnUiThread {
            renderTransferComplete("P2P dosya hazir. Secilen klasore kaydediliyor.")
            appendLog("Dosya P2P ile indirildi, telefona kaydetmeye hazir.")
            saveBytesToDestination(downloaded.fileName.ifBlank { extractRemoteName(path) }, downloaded.bytes)
        }
    }

    private fun fetchRemoteFileBytesViaR2(entry: RemoteEntry): DownloadedRemoteFile {
        val reservation = api.reserveFile(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            direction = "pc-download",
            fileName = extractRemoteName(entry.fullPath),
        )
        setWorkerCapabilityState(true)

        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download-r2",
            payload = JSONObject()
                .put("path", entry.fullPath)
                .put("objectKey", reservation.objectKey),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "${entry.name} indirilemedi."))
        }

        val downloaded = api.downloadReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey)
        runCatching { api.deleteReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey) }
        return DownloadedRemoteFile(
            fileName = result.payload.optString("fileName", entry.name).ifBlank { entry.name },
            bytes = downloaded.bytes,
        )
    }

    private fun fetchRemoteFileBytesLegacy(entry: RemoteEntry): DownloadedRemoteFile {
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download",
            payload = JSONObject().put("path", entry.fullPath),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "${entry.name} indirilemedi."))
        }

        val base64 = result.payload.optString("base64Content", "")
        if (base64.isBlank()) {
            throw IllegalStateException("${entry.name} icerigi alinamadi.")
        }

        return DownloadedRemoteFile(
            fileName = result.payload.optString("fileName", entry.name).ifBlank { entry.name },
            bytes = Base64.decode(base64, Base64.DEFAULT),
        )
    }

    private fun uniqueZipEntryName(entry: RemoteEntry, usedNames: MutableSet<String>): String {
        val baseName = entry.name.ifBlank { extractRemoteName(entry.fullPath) }
            .replace('\\', '_')
            .replace('/', '_')
            .ifBlank { "dosya" }
        if (usedNames.add(baseName)) {
            return baseName
        }

        val stem = baseName.substringBeforeLast('.', baseName)
        val extension = baseName.substringAfterLast('.', "").takeIf { it != baseName }
        var index = 2
        while (true) {
            val candidate = if (extension.isNullOrBlank()) "$stem-$index" else "$stem-$index.$extension"
            if (usedNames.add(candidate)) {
                return candidate
            }
            index++
        }
    }

    private fun downloadRemoteFileViaR2(path: String) {
        updateTransferProgress("Dosya indir", 5, "R2 alani hazirlaniyor")
        val reservation = api.reserveFile(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            direction = "pc-download",
            fileName = extractRemoteName(path),
        )
        setWorkerCapabilityState(true)

        updateTransferProgress("Dosya indir", 20, "PC dosyayi hazirliyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download-r2",
            payload = JSONObject()
                .put("path", path)
                .put("objectKey", reservation.objectKey),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "Dosya indirilemedi."))
        }

        val downloaded = api.downloadReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey) { transferred, total ->
            updateTransferStageProgress(
                title = "Dosya indir",
                stageStart = 30,
                stageEnd = 95,
                transferred = transferred,
                total = total,
                detail = "${extractRemoteName(path)} telefona aliniyor",
            )
        }

        runOnUiThread {
            renderCommandSummary("Dosya indir", result)
            renderTransferComplete("Dosya hazir. Secilen klasore kaydediliyor.")
            appendLog("Dosya indirildi, telefona kaydetmeye hazir.")
            refreshUsageSummary()
            saveBytesToDestination(result.payload.optString("fileName", extractRemoteName(path)), downloaded.bytes, reservation.objectKey)
        }
    }

    private fun downloadRemoteFileLegacy(path: String) {
        updateTransferProgress("Dosya indir", 10, "Legacy dosya modu ile hazirlaniyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download",
            payload = JSONObject().put("path", path),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "Dosya indirilemedi."))
        }

        val base64 = result.payload.optString("base64Content", "")
        if (base64.isBlank()) {
            throw IllegalStateException("Dosya icerigi alinamadi.")
        }

        val downloadedBytes = Base64.decode(base64, Base64.DEFAULT)

        runOnUiThread {
            renderCommandSummary("Dosya indir", result)
            renderTransferComplete("Legacy dosya hazir. Secilen klasore kaydediliyor.")
            appendLog("Dosya legacy modda indirildi, telefona kaydetmeye hazir.")
            refreshUsageSummary()
            saveBytesToDestination(result.payload.optString("fileName", extractRemoteName(path)), downloadedBytes)
        }
    }

    private fun createRemoteFolder() {
        val folderName = binding.newFolderNameInput.text.toString().trim()
        val parentPath = binding.filesPathInput.text.toString().trim()
        if (folderName.isBlank() || parentPath.isBlank()) {
            showToast("Yeni klasor icin mevcut klasor ve ad gerekli.")
            return
        }

        val fullPath = combineRemotePath(parentPath, folderName)
        sendAwaitedCommand(
            label = "Klasor olustur",
            type = "file-manage",
            payload = JSONObject()
                .put("action", "create-folder")
                .put("path", fullPath),
        ) {
            binding.newFolderNameInput.setText("")
            listRemoteFiles(parentPath)
        }
    }

    private fun renameSelectedRemoteEntry() {
        val entry = selectedRemoteEntry
        val newName = binding.renameTargetInput.text.toString().trim()
        if (entry == null || newName.isBlank()) {
            showToast("Yeniden adlandirmak icin oge secip yeni ad gir.")
            return
        }

        sendAwaitedCommand(
            label = "Yeniden adlandir",
            type = "file-manage",
            payload = JSONObject()
                .put("action", "rename")
                .put("path", entry.fullPath)
                .put("newName", newName),
        ) {
            binding.renameTargetInput.setText("")
            listRemoteFiles(currentRemotePath.ifBlank { binding.filesPathInput.text.toString().trim() })
        }
    }

    private fun deleteSelectedRemoteEntry() {
        val entry = selectedRemoteEntry
        if (entry == null) {
            showToast("Silmek icin once bir oge sec.")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Secili ogeyi sil")
            .setMessage("${entry.name} kalici olarak silinsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                sendAwaitedCommand(
                    label = "Oge sil",
                    type = "file-manage",
                    payload = JSONObject()
                        .put("action", "delete")
                        .put("path", entry.fullPath)
                        .put("recursive", true),
                ) {
                    updateSelectedRemoteFile(null)
                    binding.renameTargetInput.setText("")
                    listRemoteFiles(currentRemotePath.ifBlank { binding.filesPathInput.text.toString().trim() })
                }
            }
            .setNegativeButton("Iptal", null)
            .show()
    }

    private fun deleteMultiSelectedRemoteEntries() {
        val entries = selectedRemoteEntries.values.toList().ifEmpty {
            selectedRemoteEntry?.let { listOf(it) } ?: emptyList()
        }
        if (entries.isEmpty()) {
            showToast("Toplu silme icin once ogeleri sec.")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Secilenleri sil")
            .setMessage("${entries.size} oge silinsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                persistLocalConfig()
                runInBackground {
                    entries.forEachIndexed { index, entry ->
                        updateTransferProgress(
                            "Toplu silme",
                            (((index + 1) / entries.size.toFloat()) * 100).roundToInt(),
                            "${entry.name} siliniyor",
                        )
                        val command = api.sendCommandAndAwaitResult(
                            workerUrl = store.workerUrl,
                            ownerToken = store.ownerToken,
                            pcId = requirePcId(),
                            type = "file-manage",
                            payload = JSONObject()
                                .put("action", "delete")
                                .put("path", entry.fullPath)
                                .put("recursive", true),
                        )
                        val result = parseCommandResult(command)
                        if (!result.success) {
                            throw IllegalStateException(friendlyErrorMessage(result.error, "${entry.name} silinemedi."))
                        }
                    }

                    runOnUiThread {
                        renderTransferComplete("Toplu silme tamamlandi.")
                        clearRemoteSelection()
                        listRemoteFiles(currentRemotePath.ifBlank { binding.filesPathInput.text.toString().trim() })
                    }
                }
            }
            .setNegativeButton("Iptal", null)
            .show()
    }

    private fun uploadSelectedPhoneFile(uri: Uri) {
        val targetDirectory = binding.filesPathInput.text.toString().trim()
        runInBackground {
            if (targetDirectory.isBlank()) {
                throw IllegalStateException("Yukleme icin once bir klasor ac.")
            }

            updateTransferProgress("Dosya yukle", 5, "Telefon dosyasi okunuyor")
            val bytes = contentResolver.openInputStream(uri)?.use { input -> input.readBytes() }
                ?: throw IllegalStateException("Secilen dosya okunamadi.")
            val fileName = resolveDisplayName(uri)
            val remotePath = combineRemotePath(targetDirectory, fileName)
            val contentType = contentResolver.getType(uri) ?: "application/octet-stream"
            if (store.effectiveP2p(P2pFeature.FileTransfer)) {
                try {
                    uploadPhoneFileViaP2p(bytes, fileName, remotePath, contentType, targetDirectory)
                    return@runInBackground
                } catch (error: Exception) {
                    appendLog("P2P dosya yukleme basarisiz, R2/legacy fallback deneniyor: ${error.message}")
                }
            }

            if (shouldTryR2Transfers()) {
                try {
                    uploadPhoneFileViaR2(bytes, fileName, remotePath, contentType, targetDirectory)
                    return@runInBackground
                } catch (error: IllegalStateException) {
                    if (!isR2UnsupportedError(error.message)) {
                        throw error
                    }

                    markWorkerAsLegacy()
                }
            }

            if (bytes.size > MAX_LEGACY_FILE_BYTES) {
                throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda tek dosya limiti 256 KB.")
            }
            uploadPhoneFileLegacy(bytes, fileName, remotePath, targetDirectory)
        }
    }

    private fun uploadPhoneFileViaP2p(
        bytes: ByteArray,
        fileName: String,
        remotePath: String,
        contentType: String,
        targetDirectory: String,
    ) {
        updateTransferProgress("P2P dosya yukle", 10, "P2P baglantisi hazirlaniyor")
        val result = p2pClient.uploadFile(remotePath, bytes, fileName, contentType) { transferred, total ->
            updateTransferStageProgress(
                title = "P2P dosya yukle",
                stageStart = 15,
                stageEnd = 95,
                transferred = transferred,
                total = total,
                detail = "$fileName P2P ile yukleniyor",
            )
        }

        runOnUiThread {
            if (result.optBoolean("success", true)) {
                renderTransferComplete("Dosya P2P ile yuklendi: $fileName")
                appendLog("Telefon dosyasi P2P ile yuklendi: $fileName")
                listRemoteFiles(targetDirectory)
            } else {
                val message = result.optString("error", "P2P dosya yuklenemedi.")
                renderTransferError(message)
                showToast(message)
            }
        }
    }

    private fun uploadPhoneFileViaR2(
        bytes: ByteArray,
        fileName: String,
        remotePath: String,
        contentType: String,
        targetDirectory: String,
    ) {
        if (bytes.size > MAX_R2_UPLOAD_BYTES) {
            throw IllegalStateException("Secilen dosya 25 MB sinirini asiyor.")
        }

        val reservation = api.reserveFile(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            direction = "mobile-upload",
            fileName = fileName,
        )
        setWorkerCapabilityState(true)

        updateTransferProgress("Dosya yukle", 15, "R2'ye yukleme basladi")
        api.uploadReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey, bytes, contentType) { transferred, total ->
            updateTransferStageProgress(
                title = "Dosya yukle",
                stageStart = 15,
                stageEnd = 78,
                transferred = transferred,
                total = total,
                detail = "$fileName yukleniyor",
            )
        }

        updateTransferProgress("Dosya yukle", 84, "PC hedef klasore yaziyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-upload-r2",
            payload = JSONObject()
                .put("path", remotePath)
                .put("objectKey", reservation.objectKey),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            runCatching {
                api.deleteReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey)
            }
        }

        runOnUiThread {
            renderCommandSummary("Dosya yukle", result)
            refreshUsageSummary()
            if (result.success) {
                renderTransferComplete("Dosya yuklendi: $fileName")
                appendLog("Telefon dosyasi yuklendi: $fileName")
                listRemoteFiles(targetDirectory)
            } else {
                val message = friendlyErrorMessage(result.error, "Dosya yuklenemedi.")
                renderTransferError(message)
                showToast(message)
            }
        }
    }

    private fun uploadPhoneFileLegacy(
        bytes: ByteArray,
        fileName: String,
        remotePath: String,
        targetDirectory: String,
    ) {
        updateTransferProgress("Dosya yukle", 20, "Legacy dosya modu ile gonderiliyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-upload",
            payload = JSONObject()
                .put("path", remotePath)
                .put("base64Content", Base64.encodeToString(bytes, Base64.NO_WRAP)),
        )
        val result = parseCommandResult(command)

        runOnUiThread {
            renderCommandSummary("Dosya yukle", result)
            refreshUsageSummary()
            if (result.success) {
                renderTransferComplete("Dosya yuklendi: $fileName")
                appendLog("Telefon dosyasi legacy modda yuklendi: $fileName")
                listRemoteFiles(targetDirectory)
            } else {
                val message = friendlyErrorMessage(result.error, "Dosya yuklenemedi.")
                renderTransferError(message)
                showToast(message)
            }
        }
    }

    private fun setAgentHiddenModeSwitchChecked(hidden: Boolean) {
        suppressAgentVisibilityCallback = true
        binding.agentHiddenModeSwitch.isChecked = hidden
        suppressAgentVisibilityCallback = false
    }

    private fun scheduleAgentVisibilityRefreshIfNeeded() {
        mainHandler.removeCallbacks(agentVisibilityRefreshRunnable)
    }

    private fun startOwnerEvents() {
        val generation = ++ownerEventGeneration
        mainHandler.removeCallbacks(ownerEventRetryRunnable)
        ownerEventSubscription?.close()
        ownerEventSubscription = null
        val pcId = selectedPcIdOrNull() ?: return
        if (!isActivityResumed || store.ownerToken.isBlank() || store.workerUrl.isBlank()) return
        val cancellation = activityNetworkCancellation
        val unavailable = {
            runOnUiThread {
                if (generation == ownerEventGeneration && isActivityResumed && selectedPcIdOrNull() == pcId) {
                    mainHandler.removeCallbacks(ownerEventRetryRunnable)
                    mainHandler.postDelayed(ownerEventRetryRunnable, 60_000L)
                }
            }
        }
        runInBackground(logErrors = false, afterFailure = { unavailable() }) {
            val subscription = api.openOwnerEvents(store.workerUrl, store.ownerToken, pcId, cancellation,
                onEvent = { event ->
                    if (event.type == "pc-state") runOnUiThread {
                        if (!isActivityResumed || selectedPcIdOrNull() != pcId) return@runOnUiThread
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastOwnerEventRefreshAt >= 2_000L) {
                            lastOwnerEventRefreshAt = now
                            refreshPcState(showErrors = false, logSuccess = false)
                        }
                    }
                }, onUnavailable = { unavailable() })
            if (subscription == null) unavailable()
            runOnUiThread {
                if (generation != ownerEventGeneration || !isActivityResumed || selectedPcIdOrNull() != pcId || cancellation !== activityNetworkCancellation)
                    subscription?.close()
                else ownerEventSubscription = subscription
            }
        }
    }

    private fun refreshAgentVisibility(showFeedback: Boolean = false) {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || selectedPcIdOrNull().isNullOrBlank()) {
            binding.agentVisibilityStatusText.text = "Gorunmez mod icin once bir PC sec."
            return
        }
        if (isAgentVisibilityRefreshInFlight) {
            return
        }
        val visibilityPcId = selectedPcIdOrNull()
        if (!showFeedback && lastVisibilityPcId == visibilityPcId &&
            android.os.SystemClock.elapsedRealtime() - lastVisibilityReadAt < 60_000L) return
        isAgentVisibilityRefreshInFlight = true

        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    isAgentVisibilityRefreshInFlight = false
                    val message = describeUiError(error, "Gorunmez mod durumu okunamadi.").first
                    binding.agentVisibilityStatusText.text = message
                    if (showFeedback) {
                        showToast(message)
                    }
                }
            },
        ) {
            try {
                val command = api.sendCommandAndAwaitResult(
                    workerUrl = store.workerUrl,
                    ownerToken = store.ownerToken,
                    pcId = requirePcId(),
                    type = "agent-visibility-get",
                    payload = JSONObject(),
                    timeoutMs = 10_000,
                    pollIntervalMs = 250,
                )
                val result = parseCommandResult(command)
                runOnUiThread {
                    isAgentVisibilityRefreshInFlight = false
                    if (result.success) {
                        lastVisibilityPcId = visibilityPcId
                        lastVisibilityReadAt = android.os.SystemClock.elapsedRealtime()
                        val hidden = result.payload.optBoolean("hidden", store.agentHiddenModeDesired)
                        store.agentHiddenModeDesired = hidden
                        setAgentHiddenModeSwitchChecked(hidden)
                        binding.agentVisibilityStatusText.text = if (hidden) {
                            "PC ajani gorunmez modda calisiyor."
                        } else {
                            "PC ajani normal/tray modunda."
                        }
                        if (showFeedback) {
                            showToast("Gorunmez mod durumu guncellendi.")
                        }
                    } else {
                        binding.agentVisibilityStatusText.text = friendlyErrorMessage(result.error, "Gorunmez mod durumu okunamadi.")
                    }
                }
            } catch (error: Throwable) {
                mainHandler.post { isAgentVisibilityRefreshInFlight = false }
                throw error
            }
        }
    }

    private fun setAgentVisibility(hidden: Boolean) {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || selectedPcIdOrNull().isNullOrBlank()) {
            showToast("Gorunmez mod icin once bir PC sec.")
            setAgentHiddenModeSwitchChecked(store.agentHiddenModeDesired)
            return
        }

        binding.agentHiddenModeSwitch.isEnabled = false
        binding.agentVisibilityStatusText.text = if (hidden) {
            "PC ajanina gorunmez mod komutu gonderiliyor..."
        } else {
            "PC ajanina gorunmez modu kapatma komutu gonderiliyor..."
        }

        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    binding.agentHiddenModeSwitch.isEnabled = true
                    setAgentHiddenModeSwitchChecked(store.agentHiddenModeDesired)
                    val message = describeUiError(error, "Gorunmez mod degistirilemedi.").first
                    binding.agentVisibilityStatusText.text = message
                    appendLog("Gorunmez mod degistirilemedi: $message")
                }
            },
        ) {
            val command = api.sendCommandAndAwaitResult(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = requirePcId(),
                type = "agent-visibility-set",
                payload = JSONObject().put("hidden", hidden),
                timeoutMs = 12_000,
                pollIntervalMs = 250,
            )
            val result = parseCommandResult(command)
            runOnUiThread {
                binding.agentHiddenModeSwitch.isEnabled = true
                if (result.success) {
                    val effectiveHidden = result.payload.optBoolean("hidden", hidden)
                    store.agentHiddenModeDesired = effectiveHidden
                    setAgentHiddenModeSwitchChecked(effectiveHidden)
                    binding.agentVisibilityStatusText.text = if (effectiveHidden) {
                        "PC ajani gorunmez moda alindi."
                    } else {
                        "PC ajani gorunmez moddan cikarildi."
                    }
                    appendLog(binding.agentVisibilityStatusText.text.toString())
                } else {
                    setAgentHiddenModeSwitchChecked(store.agentHiddenModeDesired)
                    binding.agentVisibilityStatusText.text = friendlyErrorMessage(result.error, "Gorunmez mod degistirilemedi.")
                }
            }
        }
    }

    private fun refreshAudioDevices(showFeedback: Boolean = false) {
        sendAwaitedCommand(
            label = "Ses cihazlarini yenile",
            type = "audio-devices",
            showProgress = showFeedback,
            logDispatch = showFeedback,
            showErrorToast = showFeedback,
            onSuccess = { payload ->
                applyAudioState(payload)
                if (showFeedback) {
                    appendLog("Ses cihazlari yenilendi.")
                }
            },
        )
    }

    private fun setDefaultAudioOutput(device: RemoteAudioDevice) {
        store.selectedWindowsAudioOutputId = device.id
        sendAwaitedCommand(
            label = "Windows ses cikisi",
            type = "audio-default-output",
            payload = JSONObject().put("deviceId", device.id),
            onFailure = { renderAudioDeviceSelectors() },
            onSuccess = { payload ->
                applyAudioState(payload)
                appendLog("Windows ses cikisi secildi: ${device.name}")
            },
        )
    }

    private fun setWindowsVolume(level: Int) {
        val normalized = level.coerceIn(0, 100)
        sendAwaitedCommand(
            label = "Ses seviyesi $normalized",
            type = "volume",
            payload = JSONObject()
                .put("action", "set")
                .put("level", normalized),
            showProgress = false,
            logDispatch = false,
            onFailure = { renderAudioDeviceSelectors() },
            onSuccess = { payload -> applyAudioState(payload.optJSONObject("audio") ?: payload) },
        )
    }

    private fun applyAudioState(payload: JSONObject) {
        availableAudioOutputDevices = parseAudioDevices(payload.optJSONArray("outputDevices"))
        availableAudioInputDevices = parseAudioDevices(payload.optJSONArray("inputDevices"))
        val defaultOutputId = payload.optString("defaultOutputId", "")
        if (defaultOutputId.isNotBlank()) {
            store.selectedWindowsAudioOutputId = defaultOutputId
        }
        if (store.selectedPhoneMicOutputId.isBlank()) {
            store.selectedPhoneMicOutputId = defaultOutputId
        }
        val defaultInputDevice = availableAudioInputDevices.firstOrNull { it.isDefault } ?: availableAudioInputDevices.firstOrNull()
        if (store.selectedP2pMicrophoneDeviceNumber < 0) {
            store.selectedP2pMicrophoneDeviceNumber = defaultInputDevice?.deviceNumber ?: -1
        }
        currentVolumeLevel = payload.optInt("volumeLevel", currentVolumeLevel).coerceIn(0, 100)
        renderAudioDeviceSelectors()
        updateVolumeLevelText(payload.optBoolean("muted", false))
    }

    private fun parseAudioDevices(array: JSONArray?): List<RemoteAudioDevice> {
        if (array == null) {
            return emptyList()
        }
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    RemoteAudioDevice(
                        id = item.optString("id"),
                        name = item.optString("name").ifBlank { item.optString("id") },
                        isDefault = item.optBoolean("isDefault", false),
                        deviceNumber = if (item.isNull("deviceNumber")) null else item.optInt("deviceNumber"),
                    ),
                )
            }
        }
    }

    private fun renderAudioDeviceSelectors() {
        suppressAudioDeviceCallbacks = true
        renderAudioSpinner(
            spinner = binding.audioOutputSpinner,
            devices = availableAudioOutputDevices,
            emptyLabel = "Cikis cihazi yok",
            selectedId = store.selectedWindowsAudioOutputId,
            fallbackToDefault = true,
            onResolvedSelection = { device -> store.selectedWindowsAudioOutputId = device.id },
        )
        renderAudioSpinner(
            spinner = binding.p2pPhoneMicOutputSpinner,
            devices = availableAudioOutputDevices,
            emptyLabel = "Cikis cihazi yok",
            selectedId = store.selectedPhoneMicOutputId,
            fallbackToDefault = true,
            onResolvedSelection = { device -> store.selectedPhoneMicOutputId = device.id },
        )
        renderAudioSpinner(
            spinner = binding.p2pMicrophoneInputSpinner,
            devices = availableAudioInputDevices,
            emptyLabel = "Mikrofon bulunamadi",
            selectedId = availableAudioInputDevices
                .firstOrNull { it.deviceNumber == store.selectedP2pMicrophoneDeviceNumber }
                ?.id
                .orEmpty(),
            fallbackToDefault = true,
            onResolvedSelection = { device -> store.selectedP2pMicrophoneDeviceNumber = device.deviceNumber ?: -1 },
        )
        suppressAudioDeviceCallbacks = false

        suppressVolumeCallback = true
        binding.volumeSeekBar.progress = currentVolumeLevel
        suppressVolumeCallback = false
    }

    private fun renderAudioSpinner(
        spinner: Spinner,
        devices: List<RemoteAudioDevice>,
        emptyLabel: String,
        selectedId: String,
        fallbackToDefault: Boolean,
        onResolvedSelection: (RemoteAudioDevice) -> Unit,
    ) {
        val labels = if (devices.isEmpty()) {
            listOf(emptyLabel)
        } else {
            devices.map { device ->
                if (device.isDefault) "${device.name} (varsayilan)" else device.name
            }
        }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.isEnabled = devices.isNotEmpty()
        if (devices.isEmpty()) {
            return
        }
        val exactIndex = devices.indexOfFirst { it.id == selectedId }
        val defaultIndex = if (fallbackToDefault) devices.indexOfFirst { it.isDefault } else -1
        val selectedIndex = when {
            exactIndex >= 0 -> exactIndex
            defaultIndex >= 0 -> defaultIndex
            else -> 0
        }
        spinner.setSelection(selectedIndex)
        onResolvedSelection(devices[selectedIndex])
    }

    private fun updateVolumeLevelText(muted: Boolean = false) {
        binding.volumeLevelText.text = if (muted) {
            "Ses: $currentVolumeLevel / 100 (sessiz)"
        } else {
            "Ses: $currentVolumeLevel / 100"
        }
    }

    private fun launchPresetApp(label: String, alias: String) {
        sendAwaitedCommand(
            label = "$label ac",
            type = "app-launch",
            payload = JSONObject().put("path", alias),
        )
    }

    private fun sendMouseMove(label: String, dx: Int, dy: Int) {
        sendAwaitedCommand(
            label = "Mouse $label",
            type = "input-mouse",
            payload = JSONObject()
                .put("action", "move-relative")
                .put("dx", dx)
                .put("dy", dy),
        )
    }

    private fun sendKeyboardShortcut(label: String, text: String) {
        sendAwaitedCommand(
            label = label,
            type = "input-keyboard",
            payload = JSONObject()
                .put("text", text)
                .put("mode", "sendkeys"),
        )
    }

    private fun sendQueuedCommand(
        label: String,
        type: String,
        payload: JSONObject = JSONObject(),
        logDispatch: Boolean = true,
    ) {
        persistLocalConfig()
        CommandDispatchWorker.enqueue(
            context = this,
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = store.pairedPcId,
            type = type,
            payload = payload,
            label = label,
            awaitResult = false,
        )
        if (logDispatch) {
            appendLog("$label kuyruga alindi. Uygulama kapansa da gonderim denenecek.")
        }
    }

    private fun sendAwaitedCommand(
        label: String,
        type: String,
        payload: JSONObject = JSONObject(),
        showProgress: Boolean = true,
        logDispatch: Boolean = true,
        showErrorToast: Boolean = true,
        onFailure: (String) -> Unit = {},
        onSuccess: (JSONObject) -> Unit = {},
    ) {
        persistLocalConfig()
        val shouldTryP2pInput = type == "input-mouse" || type == "input-keyboard"
        if (shouldTryP2pInput && sendP2pInputIfPossible(type, payload)) {
            if (showProgress) {
                binding.resultText.text = "$label -> P2P gonderim sirasina alindi."
            }
            if (logDispatch) {
                appendLog("$label P2P ile gonderildi.")
            }
            onSuccess(JSONObject().put("p2p", true))
            return
        }

        val handle = CommandDispatchWorker.enqueue(
            context = this,
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = store.pairedPcId,
            type = type,
            payload = payload,
            label = label,
            awaitResult = true,
        )
        if (showProgress) {
            binding.resultText.text = "$label -> komut kuyruga alindi. Uygulama kapansa da gonderim denenecek."
        }
        if (logDispatch) {
            appendLog("$label kuyruga alindi.")
        }
        observeDurableCommand(handle, label, showProgress, logDispatch, showErrorToast, onFailure, onSuccess)
    }

    private fun observeDurableCommand(
        handle: CommandDispatchWorker.Handle,
        label: String,
        showSummary: Boolean = true,
        logResult: Boolean = true,
        showErrorToast: Boolean = true,
        onFailure: (String) -> Unit = {},
        onSuccess: (JSONObject) -> Unit = {},
    ) {
        val liveData = WorkManager.getInstance(applicationContext).getWorkInfoByIdLiveData(handle.workId)
        liveData.observe(this) { workInfo ->
            if (workInfo == null || !workInfo.state.isFinished) {
                return@observe
            }

            liveData.removeObservers(this)
            val stored = store.consumeDurableCommandResult(handle.localId)
            val command = stored?.optJSONObject("command") ?: JSONObject()
                .put("type", label)
                .put("status", "failed")
                .put(
                    "result",
                    JSONObject()
                        .put("success", false)
                        .put("error", "Komut sonucu yerel kuyruktan okunamadi.")
                        .put("payload", JSONObject()),
                )
            val result = parseCommandResult(command)
            if (showSummary) {
                renderCommandSummary(label, result)
                refreshUsageSummary()
            }
            if (result.success) {
                if (logResult) {
                    appendLog("$label basarili.")
                }
                onSuccess(result.payload)
            } else {
                val message = friendlyErrorMessage(result.error, "$label basarisiz.")
                if (logResult) {
                    appendLog("$label hatasi: $message")
                }
                if (showErrorToast) {
                    showToast(message)
                }
                onFailure(message)
            }
        }
    }

    private fun renderRecoveredDurableCommandResults() {
        store.consumeRecentDurableCommandResults().forEach { stored ->
            val label = stored.optString("label", "Komut")
            val command = stored.optJSONObject("command") ?: return@forEach
            val result = parseCommandResult(command)
            if (result.success) {
                appendLog("$label arka planda tamamlandi.")
            } else {
                appendLog("$label arka plan hatasi: ${friendlyErrorMessage(result.error, "$label basarisiz.")}")
            }
        }
    }

    private fun parseCommandResult(command: JSONObject): RemoteCommandResult {
        val result = command.optJSONObject("result") ?: JSONObject()
        return RemoteCommandResult(
            commandType = command.optString("type", "-"),
            status = command.optString("status", "unknown"),
            success = result.optBoolean("success", false),
            error = result.optString("error", "").ifBlank { null },
            payload = result.optJSONObject("payload") ?: JSONObject(),
        )
    }

    private fun renderCommandSummary(label: String, result: RemoteCommandResult) {
        val payloadSummary = summarizePayload(result.payload)
        binding.resultText.text = buildString {
            append(label)
            append(" -> ")
            append(if (result.success) "basarili" else "basarisiz")
            append('\n')
            append("Komut: ${result.commandType} | Durum: ${result.status}")
            if (!result.error.isNullOrBlank()) {
                append('\n')
                append("Hata: ${friendlyErrorMessage(result.error)}")
            }
            if (payloadSummary.isNotBlank()) {
                append('\n')
                append(payloadSummary)
            }
        }
    }

    private fun summarizePayload(payload: JSONObject): String {
        if (payload.length() == 0) {
            return ""
        }

        return when {
            payload.has("entries") -> "Listelenen oge sayisi: ${payload.optJSONArray("entries")?.length() ?: 0}"
            payload.has("processes") -> "Listelenen process sayisi: ${payload.optJSONArray("processes")?.length() ?: 0}"
            payload.has("imageBase64") -> "Screenshot hazir: ${payload.optInt("width")} x ${payload.optInt("height")}"
            payload.has("base64Content") -> "Indirilecek dosya: ${payload.optString("fileName")} (${formatFileSize(payload.optLong("size"))})"
            payload.has("text") -> "Metin: ${payload.optString("text")}"
            payload.has("launchedAs") -> "Acilan hedef: ${payload.optString("launchedAs")}"
            else -> payload.toString(2)
        }
    }

    private fun findPreferredPc(pcs: List<RemotePcSummary>): RemotePcSummary {
        return pcs.firstOrNull { it.id == store.pairedPcId } ?: pcs.first()
    }

    private fun updateSelectedRemoteFile(path: String?, entry: RemoteEntry? = null) {
        selectedRemoteEntry = entry
        selectedRemoteFilePath = path?.takeIf { it.isNotBlank() && entry?.isDirectory != true }
        binding.selectedRemoteEntryText.text = entry?.let {
            "Odak oge: ${it.fullPath}"
        } ?: "Secili dosya: -"
        binding.renameTargetInput.setText(entry?.name.orEmpty())
        val fileEnabled = !selectedRemoteFilePath.isNullOrBlank()
        val entryEnabled = selectedRemoteEntry != null
        val multiSelectionCount = selectedRemoteEntries.size
        val selectedFileCount = selectedRemoteEntries.values.count { !it.isDirectory }
        binding.launchSelectedFileButton.isEnabled = fileEnabled
        binding.downloadSelectedFileButton.isEnabled = fileEnabled || selectedFileCount > 0
        binding.downloadSelectedFileButton.text = if (selectedFileCount > 1) {
            "Secilenleri ZIP indir"
        } else {
            "Secili dosyayi indir"
        }
        binding.previewSelectedFileButton.isEnabled = fileEnabled && entry?.let { isPreviewableFile(it.fullPath) } == true
        binding.renameSelectedFileButton.isEnabled = entryEnabled
        binding.deleteSelectedFileButton.isEnabled = entryEnabled
        binding.deleteMultiSelectedFilesButton.isEnabled = multiSelectionCount > 0
        binding.clearFileSelectionButton.isEnabled = multiSelectionCount > 0
        binding.fileSelectionSummaryText.text = if (multiSelectionCount == 0) {
            "Coklu secim kapali."
        } else {
            "Secilen oge sayisi: $multiSelectionCount"
        }
        updateFilesTabBadge()
    }

    private fun toggleRemoteEntrySelection(entry: RemoteEntry, forcedState: Boolean? = null) {
        val shouldSelect = forcedState ?: !selectedRemoteEntries.containsKey(entry.fullPath)
        if (shouldSelect) {
            selectedRemoteEntries[entry.fullPath] = entry
            updateSelectedRemoteFile(entry.fullPath, entry)
        } else {
            selectedRemoteEntries.remove(entry.fullPath)
            val nextFocused = selectedRemoteEntries.values.lastOrNull()
            updateSelectedRemoteFile(nextFocused?.fullPath, nextFocused)
        }
        renderRemoteEntries(lastRemoteEntries)
    }

    private fun clearRemoteSelection(resetPreview: Boolean = true, rerender: Boolean = true) {
        selectedRemoteEntries.clear()
        updateSelectedRemoteFile(null)
        if (resetPreview) {
            renderFilePreviewPlaceholder()
        }
        if (rerender && lastRemoteEntries.isNotEmpty()) {
            renderRemoteEntries(lastRemoteEntries)
        }
    }

    private fun previewSelectedRemoteFile() {
        val target = selectedRemoteEntry?.takeIf { !it.isDirectory }
            ?: selectedRemoteEntries.values.singleOrNull()?.takeIf { !it.isDirectory }
        if (target == null) {
            showToast("Onizleme icin tek bir dosya sec.")
            return
        }

        previewRemoteFile(target)
    }

    private fun previewRemoteFile(entry: RemoteEntry) {
        if (entry.size > MAX_PREVIEW_BYTES) {
            renderFilePreviewText(
                title = entry.name,
                text = "Bu dosya ${formatFileSize(entry.size)} boyutunda. Onizleme siniri ${formatFileSize(MAX_PREVIEW_BYTES.toLong())}.",
            )
            return
        }

        persistLocalConfig()
        runInBackground {
            if (workerSupportsR2 == false || !shouldTryR2Transfers()) {
                if (entry.size > MAX_LEGACY_FILE_BYTES) {
                    throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda onizleme 256 KB ile sinirli.")
                }
                previewRemoteFileLegacy(entry)
                return@runInBackground
            }

            try {
                previewRemoteFileViaR2(entry)
            } catch (error: IllegalStateException) {
                if (!isR2UnsupportedError(error.message)) {
                    throw error
                }

                markWorkerAsLegacy()
                if (entry.size > MAX_LEGACY_FILE_BYTES) {
                    throw IllegalStateException("Bu Worker R2 desteklemedigi icin legacy modda onizleme 256 KB ile sinirli.")
                }
                previewRemoteFileLegacy(entry)
            }
        }
    }

    private fun previewRemoteFileViaR2(entry: RemoteEntry) {
        updateTransferProgress("Dosya onizleme", 5, "Onizleme dosyasi hazirlaniyor")
        val reservation = api.reserveFile(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            direction = "pc-download",
            fileName = extractRemoteName(entry.fullPath),
        )
        setWorkerCapabilityState(true)

        updateTransferProgress("Dosya onizleme", 20, "PC onizleme dosyasini okuyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download-r2",
            payload = JSONObject()
                .put("path", entry.fullPath)
                .put("objectKey", reservation.objectKey),
        )

        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "Onizleme hazirlanamadi."))
        }

        val downloaded = api.downloadReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey) { transferred, total ->
            updateTransferStageProgress(
                title = "Dosya onizleme",
                stageStart = 30,
                stageEnd = 95,
                transferred = transferred,
                total = total,
                detail = "${entry.name} indiriliyor",
            )
        }
        runCatching {
            api.deleteReservedFile(store.workerUrl, store.ownerToken, reservation.objectKey)
        }

        runOnUiThread {
            renderTransferComplete("Dosya onizlemesi hazir.")
            renderRemotePreview(entry, downloaded)
        }
    }

    private fun previewRemoteFileLegacy(entry: RemoteEntry) {
        updateTransferProgress("Dosya onizleme", 15, "Legacy dosya modu ile hazirlaniyor")
        val command = api.sendCommandAndAwaitResult(
            workerUrl = store.workerUrl,
            ownerToken = store.ownerToken,
            pcId = requirePcId(),
            type = "file-download",
            payload = JSONObject().put("path", entry.fullPath),
        )
        val result = parseCommandResult(command)
        if (!result.success) {
            throw IllegalStateException(friendlyErrorMessage(result.error, "Onizleme hazirlanamadi."))
        }

        val base64 = result.payload.optString("base64Content", "")
        if (base64.isBlank()) {
            throw IllegalStateException("Onizleme dosyasi bos dondu.")
        }

        val downloaded = WorkerApi.DownloadedObject(
            bytes = Base64.decode(base64, Base64.DEFAULT),
            contentType = "application/octet-stream",
        )
        runOnUiThread {
            renderTransferComplete("Legacy dosya onizlemesi hazir.")
            renderRemotePreview(entry, downloaded)
        }
    }

    private fun renderRemotePreview(entry: RemoteEntry, downloaded: WorkerApi.DownloadedObject) {
            val lowerName = entry.name.lowercase(Locale.ROOT)
            val contentType = downloaded.contentType.lowercase(Locale.ROOT)
        when {
            contentType.startsWith("image/") || lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".webp") || lowerName.endsWith(".gif") -> {
                val bitmap = BitmapFactory.decodeByteArray(downloaded.bytes, 0, downloaded.bytes.size)
                if (bitmap != null) {
                    binding.filePreviewImage.visibility = View.VISIBLE
                    binding.filePreviewImage.setImageBitmap(bitmap)
                    binding.filePreviewText.text = "Boyut: ${formatFileSize(entry.size)}"
                    binding.filePreviewTitleText.text = "Onizleme: ${entry.name}"
                    return
                }
            }

            contentType.startsWith("text/") || lowerName.endsWith(".txt") || lowerName.endsWith(".json") || lowerName.endsWith(".log") || lowerName.endsWith(".xml") || lowerName.endsWith(".ini") || lowerName.endsWith(".md") -> {
                val previewText = downloaded.bytes.toString(Charsets.UTF_8)
                    .take(6000)
                    .ifBlank { "(bos dosya)" }
                renderFilePreviewText(entry.name, previewText)
                return
            }
        }

        renderFilePreviewText(
            title = entry.name,
            text = "Bu dosya turu icin yerlesik onizleme yok.\nTur: ${downloaded.contentType}\nBoyut: ${formatFileSize(entry.size)}",
        )
    }

    private fun renderFilePreviewText(title: String, text: String) {
        binding.filePreviewTitleText.text = "Onizleme: $title"
        binding.filePreviewImage.visibility = View.GONE
        binding.filePreviewImage.setImageDrawable(null)
        binding.filePreviewText.text = text
    }

    private fun renderFilePreviewPlaceholder() {
        binding.filePreviewTitleText.text = "Dosya onizleme"
        binding.filePreviewImage.visibility = View.GONE
        binding.filePreviewImage.setImageDrawable(null)
        binding.filePreviewText.text = "Secili dosyanin hizli onizlemesi burada gosterilir."
    }

    private fun renderTransferIdleState() {
        binding.transferProgressBar.progress = 0
        binding.transferStatusText.text = "Aktarim bekleniyor."
    }

    private fun updateTransferProgress(title: String, progress: Int, detail: String) {
        runOnUiThread {
            binding.transferProgressBar.progress = progress.coerceIn(0, 100)
            binding.transferStatusText.text = "$title • $detail"
        }
    }

    private fun updateTransferStageProgress(
        title: String,
        stageStart: Int,
        stageEnd: Int,
        transferred: Long,
        total: Long,
        detail: String,
    ) {
        val stageProgress = if (total <= 0L) {
            stageStart
        } else {
            val ratio = (transferred.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
            (stageStart + ((stageEnd - stageStart) * ratio)).roundToInt()
        }
        val suffix = if (total > 0L) {
            " (${formatFileSize(transferred)} / ${formatFileSize(total)})"
        } else {
            ""
        }
        updateTransferProgress(title, stageProgress, detail + suffix)
    }

    private fun renderTransferComplete(message: String) {
        binding.transferProgressBar.progress = 100
        binding.transferStatusText.text = message
    }

    private fun renderTransferError(message: String) {
        binding.transferProgressBar.progress = 0
        binding.transferStatusText.text = friendlyErrorMessage(message, "Dosya aktariminda hata olustu.")
    }

    private fun updateSelectedProcess(process: RemoteProcessEntry?) {
        selectedProcessName = process?.processName
        selectedProcessId = process?.processId
        if (process == null) {
            binding.killProcessInput.setText("")
        } else if (selectedProcessIds.isEmpty()) {
            binding.killProcessInput.setText(process.processName)
        }
        updateProcessSelectionSummary()
    }

    private fun clearProcessSelection() {
        selectedProcessName = null
        selectedProcessId = null
        selectedProcessIds.clear()
        binding.killProcessInput.setText("")
        updateProcessSelectionSummary()
    }

    private fun updateProcessSelectionSummary() {
        if (selectedProcessIds.isNotEmpty()) {
            binding.killProcessInput.setText(selectedProcessIds.joinToString(","))
            binding.killSelectedProcessButton.text = "Secili ${selectedProcessIds.size} process'i kapat"
        } else {
            binding.killSelectedProcessButton.text = "Secili process'i kapat"
        }
    }

    private fun parseProcessIds(text: String): List<Int> {
        if (text.isBlank()) {
            return emptyList()
        }

        val parts = text.split(',', ';', ' ', '\n', '\t')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.any { it.toIntOrNull() == null }) {
            return emptyList()
        }

        return parts.mapNotNull { it.toIntOrNull() }.distinct()
    }

    private fun processMatchesQuery(process: RemoteProcessEntry, query: String): Boolean {
        if (query.isBlank()) {
            return true
        }

        val normalized = query.lowercase(Locale.getDefault())
        return process.processId.toString().contains(normalized)
            || process.processName.lowercase(Locale.getDefault()).contains(normalized)
            || process.displayName.lowercase(Locale.getDefault()).contains(normalized)
            || process.windowTitle.lowercase(Locale.getDefault()).contains(normalized)
            || process.publisher.orEmpty().lowercase(Locale.getDefault()).contains(normalized)
    }

    private fun createProcessIconView(process: RemoteProcessEntry): View {
        val iconSize = dpToPx(PROCESS_ICON_SIZE_DP)
        val iconPadding = dpToPx(2)
        val iconBase64 = process.iconBase64 ?: processIconCache[process.processId]
        val decodedIcon = createProcessIconDrawable(iconBase64)
        return FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginEnd = 10
            }
            background = AppCompatResources.getDrawable(this@MainActivity, R.drawable.ic_process_generic)
            if (decodedIcon != null) {
                addView(
                    ImageView(this@MainActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
                        setImageDrawable(decodedIcon)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                )
            }
        }
    }

    private fun createProcessIconDrawable(iconBase64: String?): Drawable? {
        return runCatching {
            if (iconBase64.isNullOrBlank()) {
                return null
            }

            val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return null
            BitmapDrawable(resources, bitmap)
        }.getOrNull()
    }

    private fun isDecodableProcessIconBase64(iconBase64: String): Boolean {
        return runCatching {
            val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
            bytes.isNotEmpty() && BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null
        }.getOrDefault(false)
    }

    private fun createRemoteFileIconDrawable(entry: RemoteEntry): Drawable? {
        val iconSize = dpToPx(24)
        val iconKind = entry.iconKind ?: when {
            entry.isDirectory && isDriveLikePath(entry.fullPath) -> "drive"
            entry.isDirectory -> "folder"
            else -> "app"
        }
        val drawable = runCatching {
            if (entry.iconBase64.isNullOrBlank()) {
                AppCompatResources.getDrawable(this, resolveShortcutIconResId(iconKind))
            } else {
                val bytes = Base64.decode(entry.iconBase64, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                BitmapDrawable(resources, bitmap)
            }
        }.getOrNull() ?: AppCompatResources.getDrawable(this, resolveShortcutIconResId(iconKind))

        drawable?.setBounds(0, 0, iconSize, iconSize)
        return drawable
    }

    private fun updateScreenshotActions() {
        val hasScreenshot = lastScreenshotBytes != null
        // Canli onizleme (video track / JPEG) aktifken tap DAIMA fareyi hareket ettirir; bu durumda sol/sag
        // tik butonlari da acik olmali ki kullanici tikla-tasima + tikla yapabilsin — screenshot almasa bile.
        val liveActive = isLivePreviewRunning
        val clickControlsAvailable = hasScreenshot || liveActive

        binding.openScreenshotButton.isEnabled = hasScreenshot || liveActive
        binding.saveScreenshotButton.isEnabled = hasScreenshot || liveActive
        binding.toggleScreenshotClickModeButton.isEnabled = clickControlsAvailable
        binding.toggleScreenshotClickModeButton.text = when {
            liveActive -> "Tiklama: canli izlemede daima acik"
            isScreenshotClickModeEnabled -> "Screenshot tiklama modunu kapat"
            else -> "Screenshot tiklama modunu ac"
        }

        // Canli izleme aktifse tik satiri her zaman gorunur; degilse eski davranis (screenshot + click mode).
        val showClickRow = liveActive || (hasScreenshot && isScreenshotClickModeEnabled)
        binding.screenshotClickActionsRow.visibility = if (showClickRow) View.VISIBLE else View.GONE
        binding.screenshotLeftClickButton.isEnabled = showClickRow
        binding.screenshotRightClickButton.isEnabled = showClickRow

        // Korumali pencereler hakkinda bir kez bilgilendir (UAC / yonetici onay pencereleri).
        if (showClickRow && !protectedWindowNoticeShown) {
            protectedWindowNoticeShown = true
            showToast("Not: UAC ve bazi yonetici onay pencereleri ( or. AnyDesk servis onayi) Windows guvenligi geregi uzaktan tiklanamayabilir.")
        }
    }

    private fun handleScreenshotPreviewTap(x: Float, y: Float) {
        if (!isScreenshotClickModeEnabled && !isLivePreviewRunning) {
            openScreenshotDialog()
            return
        }

        val normalizedPoint = binding.screenshotPreview.imagePointToNormalized(x, y)
        if (normalizedPoint == null) {
            showToast("Goruntunun icine tikla.")
            return
        }

        sendAwaitedCommand(
            label = "Mouse konumlandir",
            type = "input-mouse",
            payload = JSONObject()
                .put("action", "move-normalized")
                .put("xRatio", normalizedPoint.first)
                .put("yRatio", normalizedPoint.second),
        )
    }

    private fun updateLivePreviewButtons() {
        val p2pScreen = store.effectiveP2p(P2pFeature.ScreenLive)
        binding.startLivePreviewButton.text = if (p2pScreen) {
            "P2P ekran canlı izle"
        } else {
            "Orijinal canli onizleme"
        }
        binding.startHdLivePreviewButton.visibility = if (p2pScreen) View.GONE else View.VISIBLE
        binding.startLivePreviewButton.isEnabled = !isLivePreviewRunning
        binding.startHdLivePreviewButton.isEnabled = !isLivePreviewRunning
        binding.stopLivePreviewButton.isEnabled = isLivePreviewRunning
        // Canli onizleme baslayinca/bitince tik kontrollerinin gorunurlugu degisir.
        updateScreenshotActions()
    }

    private fun setCameraMirrorSwitchChecked(isChecked: Boolean) {
        suppressCameraMirrorCallback = true
        binding.cameraMirrorSwitch.isChecked = isChecked
        suppressCameraMirrorCallback = false
    }

    private fun updateCameraSelectionViews() {
        val cameraNames = if (availableCameraDevices.isEmpty()) {
            listOf("Kamera bulunamadi")
        } else {
            availableCameraDevices.map { it.name }
        }
        binding.cameraSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            cameraNames,
        )

        suppressCameraSelectionCallback = true
        if (availableCameraDevices.isEmpty()) {
            binding.cameraSpinner.setSelection(0, false)
            selectedCameraId = ""
        } else {
            val resolvedCameraId = selectedCameraId.takeIf { currentId -> availableCameraDevices.any { it.id == currentId } }
                ?: availableCameraDevices.first().id
            selectedCameraId = resolvedCameraId
            val selectedIndex = availableCameraDevices.indexOfFirst { it.id == resolvedCameraId }.coerceAtLeast(0)
            binding.cameraSpinner.setSelection(selectedIndex, false)
            selectedPcIdOrNull()?.let { scopedPcId -> store.setSelectedCameraId(scopedPcId, resolvedCameraId) }
        }
        suppressCameraSelectionCallback = false

        suppressCameraQualityCallback = true
        binding.cameraQualitySpinner.setSelection(cameraQualityOptions.indexOfFirst { it.modeId == activeCameraQualityProfile.modeId }.coerceAtLeast(0), false)
        suppressCameraQualityCallback = false

        suppressCameraLiveModeCallback = true
        binding.cameraLiveModeSpinner.setSelection(cameraLiveModeOptions.indexOfFirst { it.modeId == activeCameraLiveModeOption.modeId }.coerceAtLeast(0), false)
        suppressCameraLiveModeCallback = false
    }

    private fun updateCameraControls() {
        val hasPc = selectedPcIdOrNull() != null
        val hasCamera = availableCameraDevices.isNotEmpty() && selectedCameraId.isNotBlank()
        val p2pCamera = store.effectiveP2p(P2pFeature.CameraLive)
        binding.cameraHintText.text = when {
            isCameraPreviewRunning -> "Ayar degistirmek icin once kamerayi durdur. Kalite ve canli mod yayin sirasinda kilitlidir."
            p2pCamera -> "P2P kamera kalitesi: ${activeP2pCameraQualityProfile.label}, ${activeP2pCameraFps} FPS. Ayarlar > P2P bolumunden degistirebilirsin. Asagidaki kalite ve canli mod secimleri yalniz Worker/R2 icindir."
            else -> "Secili PC'nin kamerasini, kalitesini ve canli modunu sec. Kamera LED'i donanim/surucu tarafindan yonetilir."
        }
        binding.cameraSpinner.isEnabled = hasPc && !isCameraPreviewRunning && availableCameraDevices.isNotEmpty()
        binding.refreshCameraListButton.isEnabled = hasPc && !isCameraPreviewRunning
        binding.cameraQualitySpinner.isEnabled = hasPc && !isCameraPreviewRunning && !p2pCamera
        binding.cameraLiveModeSpinner.isEnabled = hasPc && !isCameraPreviewRunning && !p2pCamera
        binding.cameraMirrorSwitch.isEnabled = hasPc
        binding.cameraSnapshotButton.isEnabled = hasPc && hasCamera && !isCameraPreviewRunning
        binding.startCameraPreviewButton.text = if (p2pCamera) {
            "P2P canlı kamera izle"
        } else {
            "Canli kamera izle"
        }
        binding.startCameraPreviewButton.isEnabled = hasPc && hasCamera && !isCameraPreviewRunning
        binding.stopCameraPreviewButton.isEnabled = isCameraPreviewRunning
        binding.saveCameraPreviewButton.isEnabled = lastCameraPreviewBytes != null
    }

    private fun updateCameraPreview() {
        if (!isActivityResumed && isCameraPreviewRunning) return
        val bytes = lastCameraPreviewBytes
        if (bytes == null) {
            binding.cameraPreviewImage.setImageDrawable(null)
            binding.cameraPreviewImage.scaleX = 1f
            binding.cameraPreviewImage.resetZoom()
            updateCameraControls()
            return
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) {
            binding.cameraPreviewImage.setImageDrawable(null)
            lastCameraPreviewBytes = null
            binding.cameraPreviewImage.scaleX = 1f
            binding.cameraPreviewImage.resetZoom()
        } else {
            binding.cameraPreviewImage.setImageBitmap(bitmap)
            if (isCameraPreviewRunning && activeCameraVideoTrack == null) displayPreviewFps(true)
            binding.cameraPreviewImage.scaleX = if (binding.cameraMirrorSwitch.isChecked) -1f else 1f
            if (!isCameraPreviewRunning) {
                binding.cameraPreviewImage.post { binding.cameraPreviewImage.resetZoom() }
            }
        }
        updateCameraControls()
    }

    private fun refreshCameraList(showFeedback: Boolean) {
        val scopedPcId = selectedPcIdOrNull()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || scopedPcId == null) {
            binding.cameraStatusText.text = "Kamera icin once bir PC sec."
            availableCameraDevices = emptyList()
            selectedCameraId = ""
            updateCameraSelectionViews()
            updateCameraControls()
            if (showFeedback) {
                showToast("Kamera listesi icin once bir PC sec.")
            }
            return
        }

        binding.cameraStatusText.text = "Kamera listesi aliniyor..."
        updateCameraControls()
        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    availableCameraDevices = emptyList()
                    selectedCameraId = ""
                    updateCameraSelectionViews()
                    binding.cameraStatusText.text = describeUiError(error, "Kamera listesi alinamadi.").first
                    updateCameraControls()
                }
            },
        ) {
            val command = api.sendCommandAndAwaitResult(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = scopedPcId,
                type = "camera-list",
                timeoutMs = 18_000,
                pollIntervalMs = 250,
            )
            val result = parseCommandResult(command)

            runOnUiThread {
                if (result.success) {
                    availableCameraDevices = result.payload.optJSONArray("cameras")
                        ?.let { camerasJson ->
                            buildList {
                                for (index in 0 until camerasJson.length()) {
                                    val item = camerasJson.optJSONObject(index) ?: continue
                                    add(
                                        RemoteCameraDevice(
                                            id = item.optString("id"),
                                            name = item.optString("name").ifBlank { "Kamera ${index + 1}" },
                                        ),
                                    )
                                }
                            }
                        }
                        .orEmpty()
                    updateCameraSelectionViews()
                    binding.cameraStatusText.text = if (availableCameraDevices.isEmpty()) {
                        "Bu PC'de kullanilabilir kamera bulunamadi."
                    } else {
                        "Kamera listesi hazir. ${availableCameraDevices.size} kamera bulundu."
                    }
                    if (showFeedback) {
                        appendLog(binding.cameraStatusText.text.toString())
                    }
                } else {
                    availableCameraDevices = emptyList()
                    selectedCameraId = ""
                    updateCameraSelectionViews()
                    binding.cameraStatusText.text = friendlyErrorMessage(result.error, "Kamera listesi alinamadi.")
                }
                updateCameraControls()
            }
        }
    }

    private fun requestCameraSnapshot() {
        val scopedPcId = selectedPcIdOrNull()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || scopedPcId == null) {
            showToast("Tek kare icin once bir PC sec.")
            return
        }
        if (selectedCameraId.isBlank()) {
            showToast("Once listeden bir kamera sec.")
            return
        }

        binding.cameraStatusText.text = "Kameradan tek kare aliniyor..."
        updateCameraControls()
        runInBackground(
            afterFailure = { error ->
                mainHandler.post {
                    binding.cameraStatusText.text = describeUiError(error, "Kamera tek kare hatasi.").first
                    updateCameraControls()
                }
            },
        ) {
            val command = api.sendCommandAndAwaitResult(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = scopedPcId,
                type = "camera-snapshot",
                payload = buildCameraPayload(includeImageDelivery = true, filePrefix = "pc-camera"),
                timeoutMs = 20_000,
                pollIntervalMs = 250,
            )
            val result = parseCommandResult(command)
            val bytes = if (result.success) readImageBytesFromPayload(result.payload) else ByteArray(0)

            runOnUiThread {
                if (result.success) {
                    applyCameraPreviewResult(
                        payload = result.payload,
                        imageBytes = bytes,
                        activeLabel = "Tek kare hazir",
                        filePrefix = "pc-camera",
                    )
                } else {
                    binding.cameraStatusText.text = friendlyErrorMessage(result.error, "Kamera tek kare hatasi.")
                }
                updateCameraControls()
            }
        }
    }

    private fun startP2pCameraPreview(forceTransportMode: String? = null) {
        val generation = ++cameraPreviewGeneration
        val profile = activeP2pCameraQualityProfile
        val fps = activeP2pCameraFps
        val transportMode = resolveP2pVideoTransportMode(forceTransportMode ?: activeP2pVideoTransportMode)
        val isVideoTrack = transportMode == P2P_VIDEO_TRANSPORT_WEBRTC_TRACK
        val feature = if (isVideoTrack) "camera-video-track" else "camera-live"
        val transportLabel = if (isVideoTrack) "WebRTC video track" else "DataChannel JPEG"
        closeP2pCameraSession()
        cameraP2pRequested = true
        cameraPreviewCancellation = NetworkCancellation()
        isCameraPreviewRunning = true
        if (isActivityResumed) PreviewPlaybackService.start(applicationContext)
        if (!isCameraPreviewRunning) return
        isCameraPreviewInFlight = false
        activeCameraPreviewPcId = selectedPcIdOrNull()
        binding.cameraStatusText.text = "P2P kamera baglantisi kuruluyor ($transportLabel, ${profile.label}, ${fps} FPS)."
        appendP2pLog("Kamera canlı izleme oturumu başlatılıyor: $transportLabel, ${profile.label}, ${fps} FPS.")
        updateCameraControls()
        val firstFrameReceived = AtomicBoolean(false)

        runInBackground(
            networkCancellation = cameraPreviewCancellation,
            afterFailure = { error ->
                mainHandler.post {
                    if (!isCameraPreviewGenerationActive(generation)) {
                        return@post
                    }
                    activeCameraP2pSession = null
                    binding.cameraStatusText.text = describeUiError(error, "P2P kamera baglantisi kurulamadi.").first
                    fallbackP2pCameraPreview(isVideoTrack, "baglanti kurulamadı", generation)
                }
            },
        ) {
            val session = p2pClient.startSession(
                feature = feature,
                options = JSONObject()
                    .put("cameraId", selectedCameraId)
                    .put("maxWidth", profile.maxWidth)
                    .put("maxHeight", profile.maxHeight)
                    .put("quality", profile.quality)
                    .put("fps", fps),
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            if (!isCameraPreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            appendP2pLog("Kamera: $status")
                            if (!firstFrameReceived.get() && !isPreviewTelemetry(status)) {
                                binding.cameraStatusText.text = status
                            }
                        }
                    },
                    onFrame = { bytes, metadata ->
                        runOnUiThread {
                            if (!isCameraPreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            if (firstFrameReceived.compareAndSet(false, true)) {
                                appendP2pLog(
                                    "Kamera ilk frame geldi ($transportLabel): ${metadata.optInt("width")}x${metadata.optInt("height")}, ${bytes.size} byte.",
                                )
                            }
                            cameraRecordingSink?.submitJpeg(bytes, metadata.optInt("width"), metadata.optInt("height"))
                            lastCameraPreviewBytes = bytes
                            lastCameraPreviewFileName = "pc-p2p-camera-${System.currentTimeMillis()}.jpg"
                            updateCameraPreview()
                            binding.cameraStatusText.text =
                                "P2P kamera acik • $transportLabel • ${profile.label} ${fps} FPS • ${metadata.optString("cameraName", resolveSelectedCameraName())} • ${metadata.optInt("width")} x ${metadata.optInt("height")}"
                        }
                    },
                    onVideoGeometry = { geometry ->
                        runOnUiThread {
                            if (isCameraPreviewGenerationActive(generation)) {
                                cameraContentSize = geometry.optInt("contentWidth") to geometry.optInt("contentHeight")
                                cameraRecordingSink?.setContentSize(cameraContentSize.first, cameraContentSize.second)
                                binding.cameraVideoRenderer.setContentGeometry(
                                    geometry.optInt("contentWidth"), geometry.optInt("contentHeight"),
                                    geometry.optInt("encodedWidth"), geometry.optInt("encodedHeight"),
                                )
                            }
                        }
                    },
                    onVideoTrack = onVideoTrack@ { track ->
                        if (!isCameraPreviewGenerationActive(generation)) {
                            return@onVideoTrack
                        }
                        runOnUiThread {
                            if (!isCameraPreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            activeCameraVideoTrack = track
                            attachRecordingTrack(true, track)
                            runCatching {
                                cameraVideoRenderer.attach(track) {
                                    if (!isCameraPreviewGenerationActive(generation)) {
                                        return@attach
                                    }
                                    if (firstFrameReceived.compareAndSet(false, true)) {
                                        appendP2pLog("Kamera ilk video karesi TextureView yuzeyine cizildi.")
                                    }
                                    binding.cameraStatusText.text =
                                        "P2P kamera acik • WebRTC video track (donanim render) • ${profile.label} ${fps} FPS"
                                }
                            }.onFailure { error ->
                                appendP2pLog("Kamera video render baslatilamadi: ${error.message ?: error.javaClass.simpleName}")
                                fallbackP2pCameraPreview(fromVideoTrack = true, reason = "render baslatilamadi", generation)
                            }
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            if (!isCameraPreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            appendP2pLog("Kamera hatası: $message")
                            if (isCameraPreviewRunning && activeCameraP2pSession != null) {
                                val sessionToClose = activeCameraP2pSession
                                activeCameraP2pSession = null
                                sessionToClose?.close()
                                binding.cameraStatusText.text = "P2P kamera hatasi: $message"
                                fallbackP2pCameraPreview(isVideoTrack, message, generation)
                            } else {
                                binding.cameraStatusText.text = "P2P kamera hatasi: $message"
                            }
                        }
                    },
                ),
            )

            runOnUiThread {
                if (!isCameraPreviewGenerationActive(generation)) {
                    session.close()
                    return@runOnUiThread
                }
                activeCameraP2pSession = session
                binding.cameraStatusText.text = "P2P kamera baglandi; ilk frame bekleniyor ($transportLabel, ${profile.label}, ${fps} FPS)."
                updateCameraControls()
                monitorPreviewFirstFrame({ isCameraPreviewGenerationActive(generation) && activeCameraP2pSession === session }, firstFrameReceived) {
                    if (isCameraPreviewGenerationActive(generation) && activeCameraP2pSession === session && !firstFrameReceived.get()) {
                        appendP2pLog("Kamera ilk frame ${P2P_FIRST_FRAME_TIMEOUT_MS / 1000} sn icinde gelmedi; fallback.")
                        activeCameraP2pSession = null
                        session.close()
                        binding.cameraStatusText.text = "P2P kamera verisi gelmedi."
                        fallbackP2pCameraPreview(isVideoTrack, "ilk frame gelmedi", generation)
                    }
                }
            }
        }
    }

    private fun fallbackP2pCameraPreview(fromVideoTrack: Boolean, reason: String, generation: Int = cameraPreviewGeneration) {
        if (!isCameraPreviewGenerationActive(generation)) {
            return
        }

        if (fromVideoTrack) {
            appendP2pLog("Kamera WebRTC video track basarisiz: $reason. JPEG P2P/DataChannel moduna dusuldu.")
            binding.cameraStatusText.text = "WebRTC video track basarisiz; JPEG P2P/DataChannel moduna dusuldu."
            closeP2pCameraSession()
            startP2pCameraPreview(forceTransportMode = P2P_VIDEO_TRANSPORT_DATA_CHANNEL)
            return
        }

        appendP2pLog("Kamera P2P fallback: $reason. Worker/R2 kamera yoluna geciliyor.")
        closeP2pCameraSession()
        stopPreviewPlaybackIfIdle()

        binding.cameraStatusText.text = "P2P kamera calismadi; eski kamera yoluna geciliyor."
        startCameraPreview(persistPreference = false, forceLegacy = true)
    }

    private fun startCameraPreview(persistPreference: Boolean = true, forceLegacy: Boolean = false) {
        val scopedPcId = selectedPcIdOrNull()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || scopedPcId == null) {
            showToast("Canli kamera icin once bir PC sec.")
            return
        }
        if (selectedCameraId.isBlank()) {
            showToast("Once listeden bir kamera sec.")
            return
        }

        previewResume.camera = true

        if (persistPreference) {
            store.setCameraQualityMode(scopedPcId, activeCameraQualityProfile.modeId)
            store.setCameraLiveMode(scopedPcId, activeCameraLiveModeOption.modeId)
            store.setSelectedCameraId(scopedPcId, selectedCameraId)
        }

        if (!forceLegacy && store.effectiveP2p(P2pFeature.CameraLive)) {
            startP2pCameraPreview()
            return
        }

        cameraPreviewCancellation.cancel()
        cameraPreviewCancellation = NetworkCancellation()
        cameraPreviewGeneration += 1
        val generation = cameraPreviewGeneration
        isCameraPreviewRunning = true
        isCameraPreviewInFlight = false
        activeCameraPreviewPcId = scopedPcId
        if (isActivityResumed) PreviewPlaybackService.start(applicationContext)
        if (!isCameraPreviewRunning) return
        binding.cameraStatusText.text = "Kamera canli izleme baslatiliyor (${activeCameraQualityProfile.label}, ${activeCameraLiveModeOption.label})."
        updateCameraControls()
        runInBackground(
            networkCancellation = cameraPreviewCancellation,
            afterFailure = { error ->
                mainHandler.post {
                    if (!isCameraPreviewGenerationActive(generation)) return@post
                    isCameraPreviewRunning = false
                    isCameraPreviewInFlight = false
                    activeCameraPreviewPcId = null
                    stopPreviewPlaybackIfIdle()
                    binding.cameraStatusText.text = describeUiError(error, "Kamera canli izleme baslatilamadi.").first
                    updateCameraControls()
                }
            },
        ) {
            val command = api.sendCommandAndAwaitResult(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = scopedPcId,
                type = "camera-live-start",
                payload = buildCameraPayload(),
                timeoutMs = 20_000,
                pollIntervalMs = 250,
            )
            val result = parseCommandResult(command)

            runOnUiThread {
                if (!isCameraPreviewGenerationActive(generation)) return@runOnUiThread
                if (result.success) {
                    binding.cameraStatusText.text =
                        "Kamera canli izleme acik • ${result.payload.optString("cameraName", resolveSelectedCameraName())} • ${activeCameraQualityProfile.label} • ${activeCameraLiveModeOption.label}"
                    mainHandler.removeCallbacks(cameraPreviewRunnable)
                    mainHandler.post(cameraPreviewRunnable)
                } else {
                    isCameraPreviewRunning = false
                    isCameraPreviewInFlight = false
                    activeCameraPreviewPcId = null
                    stopPreviewPlaybackIfIdle()
                    if (persistPreference && scopedPcId == selectedPcIdOrNull()) {
                        store.setCameraPreviewEnabled(scopedPcId, false)
                    }
                    binding.cameraStatusText.text = friendlyErrorMessage(result.error, "Kamera canli izleme baslatilamadi.")
                    updateCameraControls()
                }
            }
        }
    }

    private fun pollCameraPreview() {
        if (!isCameraPreviewRunning || store.workerUrl.isBlank() || store.ownerToken.isBlank() || activeCameraPreviewPcId.isNullOrBlank()) {
            return
        }

        if (isCameraPreviewInFlight) {
            mainHandler.postDelayed(cameraPreviewRunnable, activeCameraQualityProfile.intervalMs.coerceAtLeast(1000L))
            return
        }

        isCameraPreviewInFlight = true
        val generation = cameraPreviewGeneration
        val previewPcId = activeCameraPreviewPcId.orEmpty()
        runInBackground(
            networkCancellation = cameraPreviewCancellation,
            afterFailure = { error ->
                mainHandler.post {
                    if (!isCameraPreviewGenerationActive(generation)) return@post
                    isCameraPreviewInFlight = false
                    binding.cameraStatusText.text = describeUiError(error, "Kamera canli izleme hatasi.").first
                    updateCameraControls()
                    if (isCameraPreviewRunning) {
                        mainHandler.postDelayed(cameraPreviewRunnable, activeCameraQualityProfile.intervalMs.coerceAtLeast(1000L))
                    }
                }
            },
        ) {
            if (!isCameraPreviewGenerationActive(generation)) return@runInBackground
            val command = api.sendCommandAndAwaitResult(
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = previewPcId,
                type = "camera-live-frame",
                payload = buildCameraPayload(includeImageDelivery = true, filePrefix = "pc-camera-live"),
                timeoutMs = 20_000,
                pollIntervalMs = 250,
            )
            val result = parseCommandResult(command)
            val bytes = if (result.success) readImageBytesFromPayload(result.payload) else ByteArray(0)

            runOnUiThread {
                if (!isCameraPreviewGenerationActive(generation)) return@runOnUiThread
                isCameraPreviewInFlight = false
                if (result.success) {
                    applyCameraPreviewResult(
                        payload = result.payload,
                        imageBytes = bytes,
                        activeLabel = "Kamera canli izleme acik",
                        filePrefix = "pc-camera-live",
                    )
                } else {
                    binding.cameraStatusText.text = friendlyErrorMessage(result.error, "Kamera canli izleme hatasi.")
                }

                if (isCameraPreviewRunning) {
                    mainHandler.postDelayed(cameraPreviewRunnable, activeCameraQualityProfile.intervalMs.coerceAtLeast(1000L))
                }
            }
        }
    }

    private fun stopCameraPreview(updateStoredPreference: Boolean = true, requestRemoteStop: Boolean = true) {
        if (updateStoredPreference) previewResume.stopCamera()
        stopPreviewRecording(true)
        cameraFpsMeter.reset()
        if (::cameraFpsLabel.isInitialized) cameraFpsLabel.text = "— FPS"
        val livePcId = activeCameraPreviewPcId
        val currentPcId = selectedPcIdOrNull()
        if (updateStoredPreference && currentPcId != null) {
            store.setCameraPreviewEnabled(currentPcId, false)
        }

        isCameraPreviewRunning = false
        cameraPreviewGeneration += 1
        isCameraPreviewInFlight = false
        activeCameraPreviewPcId = null
        mainHandler.removeCallbacks(cameraPreviewRunnable)
        closeP2pCameraSession()
        stopPreviewPlaybackIfIdle()
        binding.cameraStatusText.text = "Kamera kapali."
        updateCameraControls()

        if (requestRemoteStop && livePcId != null && store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()) {
            CommandDispatchWorker.enqueue(context = this, workerUrl = store.workerUrl,
                ownerToken = store.ownerToken, pcId = livePcId, type = "camera-live-stop", payload = JSONObject(), label = "Kamera durdur")
        }
    }

    private fun buildCameraPayload(includeImageDelivery: Boolean = false, filePrefix: String = "pc-camera"): JSONObject {
        val payload = JSONObject()
            .put("cameraId", selectedCameraId)
            .put("maxWidth", activeCameraQualityProfile.maxWidth)
            .put("maxHeight", activeCameraQualityProfile.maxHeight)
            .put("quality", activeCameraQualityProfile.jpegQuality)
            .put("liveMode", activeCameraLiveModeOption.modeId)

        return if (includeImageDelivery) {
            attachR2ImageDelivery(payload, filePrefix)
        } else {
            payload
        }
    }

    private fun applyCameraPreviewResult(payload: JSONObject, imageBytes: ByteArray, activeLabel: String, filePrefix: String) {
        if (imageBytes.isEmpty()) {
            binding.cameraStatusText.text = "Kamera karesi alinamadi."
            return
        }

        if (isCameraPreviewRunning) cameraRecordingSink?.submitJpeg(imageBytes, payload.optInt("width"), payload.optInt("height"))
        lastCameraPreviewBytes = imageBytes
        lastCameraPreviewFileName = "$filePrefix-${System.currentTimeMillis()}.jpg"
        updateCameraPreview()
        val cameraName = payload.optString("cameraName", resolveSelectedCameraName())
        binding.cameraStatusText.text =
            "$activeLabel • $cameraName • ${payload.optInt("width")} x ${payload.optInt("height")} • ${activeCameraQualityProfile.label}${if (binding.cameraMirrorSwitch.isChecked) " • Ayna" else ""}"
    }

    private fun resolveSelectedCameraName(): String {
        return availableCameraDevices.firstOrNull { it.id == selectedCameraId }?.name ?: "Secili kamera"
    }

    private fun renderUsageSummaryPlaceholder() {
        binding.usageSummaryText.text =
            "HTTP istekleri, WebSocket mesajlari ve D1 islemleri farkli olculerdir. Hesabin kesin kalan kotasi Cloudflare panelindedir."
    }

    @Suppress("DEPRECATION")
    private fun updateAppVersionText() {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            packageManager.getPackageInfo(packageName, 0)
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            packageInfo.versionCode.toLong()
        }
        binding.appVersionText.text = "Mobil surum: ${packageInfo.versionName} / $versionCode"
    }

    private fun refreshUsageSummary() {
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) {
            renderUsageSummaryPlaceholder()
            return
        }

        runInBackground {
            val usage = api.getUsageSummary(store.workerUrl, store.ownerToken)
            val transferredBytes = usage.optLong("approxTransferredBytes", 0L)
            val observed = usage.optJSONObject("observed")
            val note = usage.optString("note")

            runOnUiThread {
                binding.usageSummaryText.text = buildString {
                    val local = api.networkSnapshot()
                    append("Bu uygulama surecinde HTTP denemesi: ${local.requests}; yeniden deneme: ${local.retries}\n")
                    append("Olay WebSocket mesaji: ${local.socketMessages}; baglanti: ${local.socketConnections}\n")
                    append("Kesin kalan HTTP/D1 kotasi: Cloudflare paneli\n")
                    if (observed != null) {
                        append("Worker'in bu calisan orneginde HTTP: ${observed.optLong("httpRequests")}, WS: ${observed.optLong("webSocketMessages")}\n")
                        append("Olculen D1 satiri okuma/yazma: ${observed.optLong("d1RowsRead")} / ${observed.optLong("d1RowsWritten")}\n")
                        append("Bu sayaclar ornek yeniden baslatilinca sifirlanir; hesap toplami degildir.\n")
                    }
                    append("Kayitlardan tahmini aktarilan veri (son 24 saat): ")
                    append(formatFileSize(transferredBytes))
                    if (note.isNotBlank()) {
                        append('\n')
                        append(note)
                    }
                }
            }
        }
    }

    private fun updateDragButton() {
        binding.dragModeButton.text = if (isDragModeEnabled) {
            "Drag modu acik"
        } else {
            "Drag modu kapali"
        }
    }

    private fun openCameraPreviewDialog() {
        if (activeCameraVideoTrack != null) captureRenderedImage(binding.cameraVideoRenderer)?.let {
            lastCameraPreviewBytes = it
            lastCameraPreviewFileName = "pc-camera-${System.currentTimeMillis()}.png"
        }
        openImageDialog(
            bytes = lastCameraPreviewBytes,
            emptyMessage = "Once kamera goruntusu al.",
            decodeErrorMessage = "Kamera goruntusu acilamadi.",
            dialogTitle = "PC Camera",
            mirrorHorizontally = binding.cameraMirrorSwitch.isChecked,
            onSave = ::saveCurrentCameraPreview,
        )
    }

    private fun openScreenshotDialog() {
        captureCurrentScreenVideo()
        openImageDialog(
            bytes = lastScreenshotBytes,
            emptyMessage = "Once screenshot al.",
            decodeErrorMessage = "Screenshot acilamadi.",
            dialogTitle = "PC Screenshot",
            onSave = ::saveCurrentScreenshot,
        )
    }

    private fun saveCurrentScreenshot() {
        captureCurrentScreenVideo()
        saveImageBytes(
            bytes = lastScreenshotBytes,
            fileName = lastScreenshotFileName,
            emptyMessage = "Once screenshot al.",
        )
    }

    private fun saveCurrentCameraPreview() {
        if (activeCameraVideoTrack != null) captureRenderedImage(binding.cameraVideoRenderer)?.let {
            lastCameraPreviewBytes = it
            lastCameraPreviewFileName = "pc-camera-${System.currentTimeMillis()}.png"
        }
        saveImageBytes(
            bytes = lastCameraPreviewBytes,
            fileName = lastCameraPreviewFileName,
            emptyMessage = "Once kamera goruntusu al.",
        )
    }

    private fun saveImageBytes(bytes: ByteArray?, fileName: String, emptyMessage: String) {
        if (bytes == null) {
            showToast(emptyMessage)
            return
        }

        saveBytesToDestination(fileName, bytes)
    }

    private fun captureRenderedImage(renderer: WebRtcTextureRenderer): ByteArray? {
        val bitmap = renderer.bitmap ?: return null
        return try {
            ByteArrayOutputStream().use { output ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    private fun captureCurrentScreenVideo() {
        if (activeScreenVideoTrack == null) return
        captureRenderedImage(binding.screenshotVideoRenderer)?.let {
            lastScreenshotBytes = it
            lastScreenshotFileName = "pc-live-${System.currentTimeMillis()}.png"
        }
    }

    private fun openImageDialog(
        bytes: ByteArray?,
        emptyMessage: String,
        decodeErrorMessage: String,
        dialogTitle: String,
        mirrorHorizontally: Boolean = false,
        onSave: () -> Unit,
    ) {
        if (bytes == null) {
            showToast(emptyMessage)
            return
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: run {
            showToast(decodeErrorMessage)
            return
        }

        val imageView = ZoomableImageView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.72f).roundToInt(),
            )
            setBackgroundColor(Color.parseColor("#140E26"))
            setImageBitmap(bitmap)
            scaleX = if (mirrorHorizontally) -1f else 1f
            setPadding(12, 12, 12, 12)
        }

        AlertDialog.Builder(this)
            .setTitle(dialogTitle)
            .setView(imageView)
            .setPositiveButton("Kapat", null)
            .setNeutralButton("Kaydet") { _, _ -> onSave() }
            .show()
    }

    private fun pollLivePreview() {
        if (!isLivePreviewRunning || store.workerUrl.isBlank() || store.ownerToken.isBlank() || store.pairedPcId.isBlank()) {
            return
        }

        if (isLivePreviewInFlight) {
            mainHandler.postDelayed(livePreviewRunnable, activeLivePreviewProfile.intervalMs)
            return
        }

        isLivePreviewInFlight = true
        val generation = livePreviewGeneration
        runInBackground(networkCancellation = screenPreviewCancellation) {
            if (!isLivePreviewGenerationActive(generation)) return@runInBackground
            val frame = runCatching {
                val commandPayload = buildScreenshotCommandPayload(
                    filePrefix = "pc-live",
                    quality = activeLivePreviewProfile.quality,
                    maxWidth = activeLivePreviewProfile.maxWidth,
                    maxHeight = activeLivePreviewProfile.maxHeight,
                )
                val command = api.sendCommandAndAwaitResult(
                    workerUrl = store.workerUrl,
                    ownerToken = store.ownerToken,
                    pcId = requirePcId(),
                    type = "screenshot",
                    payload = commandPayload,
                    timeoutMs = 18_000,
                    pollIntervalMs = 250,
                )
                val result = parseCommandResult(command)
                val bytes = if (result.success) readImageBytesFromPayload(result.payload) else ByteArray(0)
                result to bytes
            }

            runOnUiThread {
                if (!isLivePreviewGenerationActive(generation)) {
                    return@runOnUiThread
                }
                isLivePreviewInFlight = false
                frame.fold(
                    onSuccess = { (result, bytes) ->
                        if (result.success && bytes.isNotEmpty()) {
                            screenRecordingSink?.submitJpeg(bytes, result.payload.optInt("width"), result.payload.optInt("height"))
                            lastScreenshotBytes = bytes
                            lastScreenshotWidth = result.payload.optInt("width", 0)
                            lastScreenshotHeight = result.payload.optInt("height", 0)
                            lastScreenshotFileName = "pc-live-${System.currentTimeMillis()}.jpg"
                            renderCurrentScreenshotPreview()
                            binding.livePreviewStatusText.text =
                                "Canli onizleme acik • ${activeLivePreviewProfile.label} • ${result.payload.optInt("width")} x ${result.payload.optInt("height")}"
                        } else if (!result.success) {
                            binding.livePreviewStatusText.text = friendlyErrorMessage(result.error, "Canli onizleme hatasi.")
                        } else {
                            binding.livePreviewStatusText.text = "Canli onizleme sonucu bos dondu."
                        }
                    },
                    onFailure = { error ->
                        val (message, detail) = describeUiError(error, "Canli onizleme hatasi.")
                        binding.livePreviewStatusText.text = message
                        detail?.let { appendLog("Canli onizleme detay: $it") }
                    },
                )

                if (isLivePreviewRunning) {
                    mainHandler.postDelayed(livePreviewRunnable, activeLivePreviewProfile.intervalMs.coerceAtLeast(1000L))
                }
            }
        }
    }

    private fun startP2pScreenPreview(forceTransportMode: String? = null) {
        val generation = ++livePreviewGeneration
        val profile = activeP2pScreenQualityProfile
        val fps = activeP2pScreenFps
        val transportMode = resolveP2pVideoTransportMode(forceTransportMode ?: activeP2pVideoTransportMode)
        val isVideoTrack = transportMode == P2P_VIDEO_TRANSPORT_WEBRTC_TRACK
        val feature = if (isVideoTrack) "screen-video-track" else "screen-live"
        val transportLabel = if (isVideoTrack) "WebRTC video track" else "DataChannel JPEG"
        closeP2pScreenSession()
        screenP2pRequested = true
        screenPreviewCancellation = NetworkCancellation()
        isLivePreviewRunning = true
        if (isActivityResumed) PreviewPlaybackService.start(applicationContext)
        if (!isLivePreviewRunning) return
        isLivePreviewInFlight = false
        binding.livePreviewStatusText.text = "P2P ekran baglantisi kuruluyor ($transportLabel, ${profile.label}, ${fps} FPS)."
        appendP2pLog("Ekran canlı izleme oturumu başlatılıyor: $transportLabel, ${profile.label}, ${fps} FPS.")
        updateLivePreviewButtons()
        val firstFrameReceived = AtomicBoolean(false)

        runInBackground(
            networkCancellation = screenPreviewCancellation,
            afterFailure = { error ->
                mainHandler.post {
                    if (!isLivePreviewGenerationActive(generation)) {
                        return@post
                    }
                    activeScreenP2pSession = null
                    binding.livePreviewStatusText.text = describeUiError(error, "P2P ekran baglantisi kurulamadi.").first
                    fallbackP2pScreenPreview(isVideoTrack, "baglanti kurulamadı", generation)
                }
            },
        ) {
            val session = p2pClient.startSession(
                feature = feature,
                options = JSONObject()
                    .put("maxWidth", profile.maxWidth)
                    .put("maxHeight", profile.maxHeight)
                    .put("quality", profile.quality)
                    .put("fps", fps),
                callbacks = P2pSession.Callbacks(
                    onStatus = { status ->
                        runOnUiThread {
                            if (!isLivePreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            appendP2pLog("Ekran: $status")
                            if (!firstFrameReceived.get() && !isPreviewTelemetry(status)) {
                                binding.livePreviewStatusText.text = status
                            }
                        }
                    },
                    onFrame = { bytes, metadata ->
                        runOnUiThread {
                            if (!isLivePreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            if (firstFrameReceived.compareAndSet(false, true)) {
                                appendP2pLog(
                                    "Ekran ilk frame geldi ($transportLabel): ${metadata.optInt("width")}x${metadata.optInt("height")}, ${bytes.size} byte.",
                                )
                            }
                            screenRecordingSink?.submitJpeg(bytes, metadata.optInt("width"), metadata.optInt("height"))
                            lastScreenshotBytes = bytes
                            lastScreenshotWidth = metadata.optInt("width", 0)
                            lastScreenshotHeight = metadata.optInt("height", 0)
                            lastScreenshotFileName = "pc-p2p-live-${System.currentTimeMillis()}.jpg"
                            renderCurrentScreenshotPreview()
                            binding.livePreviewStatusText.text =
                                "P2P ekran acik • $transportLabel • ${profile.label} ${fps} FPS • ${lastScreenshotWidth} x ${lastScreenshotHeight}"
                        }
                    },
                    onVideoGeometry = { geometry ->
                        runOnUiThread {
                            if (isLivePreviewGenerationActive(generation)) {
                                screenContentSize = geometry.optInt("contentWidth") to geometry.optInt("contentHeight")
                                screenRecordingSink?.setContentSize(screenContentSize.first, screenContentSize.second)
                                binding.screenshotVideoRenderer.setContentGeometry(
                                    geometry.optInt("contentWidth"), geometry.optInt("contentHeight"),
                                    geometry.optInt("encodedWidth"), geometry.optInt("encodedHeight"),
                                )
                                lastScreenshotWidth = geometry.optInt("sourceWidth")
                                lastScreenshotHeight = geometry.optInt("sourceHeight")
                            }
                        }
                    },
                    onVideoTrack = onVideoTrack@ { track ->
                        if (!isLivePreviewGenerationActive(generation)) {
                            return@onVideoTrack
                        }
                        runOnUiThread {
                            if (!isLivePreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            activeScreenVideoTrack = track
                            attachRecordingTrack(false, track)
                            runCatching {
                                screenVideoRenderer.attach(track) {
                                    if (!isLivePreviewGenerationActive(generation)) {
                                        return@attach
                                    }
                                    if (firstFrameReceived.compareAndSet(false, true)) {
                                        appendP2pLog("Ekran ilk video karesi TextureView yuzeyine cizildi.")
                                    }
                                    binding.livePreviewStatusText.text =
                                        "P2P ekran acik • WebRTC video track (donanim render) • ${profile.label} ${fps} FPS"
                                }
                            }.onFailure { error ->
                                appendP2pLog("Ekran video render baslatilamadi: ${error.message ?: error.javaClass.simpleName}")
                                fallbackP2pScreenPreview(fromVideoTrack = true, reason = "render baslatilamadi", generation)
                            }
                        }
                    },
                    onError = { message ->
                        runOnUiThread {
                            if (!isLivePreviewGenerationActive(generation)) {
                                return@runOnUiThread
                            }
                            appendP2pLog("Ekran hatası: $message")
                            if (isLivePreviewRunning && activeScreenP2pSession != null) {
                                val sessionToClose = activeScreenP2pSession
                                activeScreenP2pSession = null
                                sessionToClose?.close()
                                binding.livePreviewStatusText.text = "P2P ekran hatasi: $message"
                                fallbackP2pScreenPreview(isVideoTrack, message, generation)
                            } else {
                                binding.livePreviewStatusText.text = "P2P ekran hatasi: $message"
                            }
                        }
                    },
                ),
            )

            runOnUiThread {
                if (!isLivePreviewGenerationActive(generation)) {
                    session.close()
                    return@runOnUiThread
                }
                activeScreenP2pSession = session
                binding.livePreviewStatusText.text = "P2P ekran baglandi; ilk frame bekleniyor ($transportLabel, ${profile.label}, ${fps} FPS)."
                updateLivePreviewButtons()
                monitorPreviewFirstFrame({ isLivePreviewGenerationActive(generation) && activeScreenP2pSession === session }, firstFrameReceived) {
                    if (isLivePreviewGenerationActive(generation) && activeScreenP2pSession === session && !firstFrameReceived.get()) {
                        appendP2pLog("Ekran ilk frame ${P2P_FIRST_FRAME_TIMEOUT_MS / 1000} sn icinde gelmedi; fallback.")
                        activeScreenP2pSession = null
                        session.close()
                        binding.livePreviewStatusText.text = "P2P ekran verisi gelmedi."
                        fallbackP2pScreenPreview(isVideoTrack, "ilk frame gelmedi", generation)
                    }
                }
            }
        }
    }

    private fun fallbackP2pScreenPreview(fromVideoTrack: Boolean, reason: String, generation: Int = livePreviewGeneration) {
        if (!isLivePreviewGenerationActive(generation)) {
            return
        }

        if (fromVideoTrack) {
            appendP2pLog("Ekran WebRTC video track basarisiz: $reason. JPEG P2P/DataChannel moduna dusuldu.")
            binding.livePreviewStatusText.text = "WebRTC video track basarisiz; JPEG P2P/DataChannel moduna dusuldu."
            startP2pScreenPreview(forceTransportMode = P2P_VIDEO_TRANSPORT_DATA_CHANNEL)
            return
        }

        appendP2pLog("Ekran P2P fallback: $reason. Worker/R2 canli onizlemeye geciliyor.")
        closeP2pScreenSession()
        stopPreviewPlaybackIfIdle()
        screenPreviewCancellation = NetworkCancellation()
        binding.livePreviewStatusText.text = "P2P ekran calismadi; eski Worker/R2 canli onizlemeye geciliyor."
        mainHandler.removeCallbacks(livePreviewRunnable)
        mainHandler.post(livePreviewRunnable)
    }

    private fun startLivePreview(profile: LivePreviewProfile = activeLivePreviewProfile, persistPreference: Boolean = true) {
        val scopedPcId = selectedPcIdOrNull()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || scopedPcId == null) {
            showToast("Canli onizleme icin once bir PC sec.")
            return
        }

        activeLivePreviewProfile = profile
        previewResume.screen = true
        livePreviewGeneration += 1
        if (persistPreference) {
            store.setLivePreviewMode(scopedPcId, profile.modeId)
        }
        isLivePreviewRunning = true
        if (store.effectiveP2p(P2pFeature.ScreenLive)) {
            startP2pScreenPreview()
            return
        }

        screenPreviewCancellation.cancel()
        screenPreviewCancellation = NetworkCancellation()
        if (isActivityResumed) PreviewPlaybackService.start(applicationContext)
        if (!isLivePreviewRunning) return
        binding.livePreviewStatusText.text = "Canli ekran onizlemesi baslatildi (${profile.label})."
        updateLivePreviewButtons()
        mainHandler.removeCallbacks(livePreviewRunnable)
        mainHandler.post(livePreviewRunnable)
    }

    private fun stopLivePreview(updateStoredPreference: Boolean = true) {
        if (updateStoredPreference) previewResume.stopScreen()
        stopPreviewRecording(false)
        screenFpsMeter.reset()
        if (::screenFpsLabel.isInitialized) screenFpsLabel.text = "— FPS"
        val scopedPcId = selectedPcIdOrNull()
        if (updateStoredPreference && scopedPcId != null) {
            store.setLivePreviewEnabled(scopedPcId, false)
        }
        livePreviewGeneration += 1
        isLivePreviewRunning = false
        isLivePreviewInFlight = false
        closeP2pScreenSession()
        stopPreviewPlaybackIfIdle()
        mainHandler.removeCallbacks(livePreviewRunnable)
        binding.livePreviewStatusText.text = "Canli ekran onizlemesi kapali."
        updateLivePreviewButtons()
    }

    private fun closeP2pScreenSession() {
        screenP2pRequested = false
        screenPreviewCancellation.cancel()
        attachRecordingTrack(false, null)
        screenContentSize = 0 to 0
        screenRecordingSink?.setContentSize(0, 0)
        activeScreenVideoSink?.let { sink ->
            activeScreenVideoTrack?.removeSink(sink)
            sink.close()
        }
        runOnUiThread { screenVideoRenderer.detach() }
        activeScreenVideoSink = null
        activeScreenVideoTrack = null
        activeScreenP2pSession?.close()
        activeScreenP2pSession = null
    }

    private fun isLivePreviewGenerationActive(generation: Int): Boolean {
        return isLivePreviewRunning && generation == livePreviewGeneration
    }

    private fun closeP2pCameraSession() {
        cameraP2pRequested = false
        cameraPreviewCancellation.cancel()
        attachRecordingTrack(true, null)
        cameraContentSize = 0 to 0
        cameraRecordingSink?.setContentSize(0, 0)
        activeCameraVideoSink?.let { sink ->
            activeCameraVideoTrack?.removeSink(sink)
            sink.close()
        }
        runOnUiThread { cameraVideoRenderer.detach() }
        activeCameraVideoSink = null
        activeCameraVideoTrack = null
        activeCameraP2pSession?.close()
        activeCameraP2pSession = null
    }

    private fun isCameraPreviewGenerationActive(generation: Int): Boolean {
        return isCameraPreviewRunning && generation == cameraPreviewGeneration
    }

    private fun closeP2pLiveSessions() {
        closeP2pScreenSession()
        closeP2pCameraSession()
    }

    private fun startClipboardSync() {
        val enabledPcIds = enabledClipboardSyncPcIds()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank() || enabledPcIds.isEmpty()) {
            setClipboardSyncSwitchChecked(false)
            showToast("Clipboard sync icin once bir PC sec.")
            return
        }

        refreshClipboardMonitoringState(processImmediately = true)
        binding.clipboardSyncStatusText.text = buildClipboardSyncActiveStatus(enabledPcIds)
    }

    private fun stopClipboardSync() {
        pauseClipboardMonitoring()
        binding.clipboardSyncStatusText.text = "Clipboard senkronizasyonu kapali."
    }

    private fun refreshClipboardMonitoringState(processImmediately: Boolean) {
        pauseClipboardMonitoring()
        if (!shouldClipboardMonitoringBeActive()) {
            return
        }

        clipboardManager.addPrimaryClipChangedListener(clipboardChangedListener)
        if (processImmediately) {
            processLocalClipboardChange()
        }
        mainHandler.postDelayed(clipboardPollRunnable, currentClipboardPollIntervalMs())
    }

    private fun pauseClipboardMonitoring() {
        clipboardManager.removePrimaryClipChangedListener(clipboardChangedListener)
        mainHandler.removeCallbacks(clipboardPollRunnable)
        mainHandler.removeCallbacks(clipboardRetryRunnable)
    }

    private fun shouldClipboardMonitoringBeActive(): Boolean {
        val enabledPcIds = enabledClipboardSyncPcIds()
        return store.workerUrl.isNotBlank() &&
            store.ownerToken.isNotBlank() &&
            enabledPcIds.isNotEmpty() &&
            isActivityResumed
    }

    private fun currentClipboardPollIntervalMs(): Long {
        return if (isActivityResumed) {
            CLIPBOARD_FOREGROUND_POLL_INTERVAL_MS
        } else {
            CLIPBOARD_BACKGROUND_POLL_INTERVAL_MS
        }
    }

    private fun scheduleClipboardRetry(delayMs: Long = CLIPBOARD_RETRY_DELAY_MS) {
        mainHandler.removeCallbacks(clipboardRetryRunnable)
        if (shouldClipboardMonitoringBeActive()) {
            mainHandler.postDelayed(clipboardRetryRunnable, delayMs)
        }
    }

    private fun readLocalClipboardTextSafely(): String? {
        return runCatching {
            clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        }.onSuccess {
            lastClipboardReadErrorMessage = null
        }.getOrElse { error ->
            val message = friendlyErrorMessage(error.message, "Yerel clipboard okunamadi.")
            if (message != lastClipboardReadErrorMessage) {
                lastClipboardReadErrorMessage = message
                appendLog(message)
            }
            enabledClipboardSyncPcIds().forEach { pcId ->
                store.setClipboardLastErrorAt(pcId, System.currentTimeMillis())
            }
            binding.clipboardSyncStatusText.text =
                "Yerel clipboard su anda okunamiyor. Android veya cihaz kisiti arka plan erisimini engelliyor olabilir."
            null
        }
    }

    private fun enabledClipboardSyncPcIds(): Set<String> = store.getEnabledClipboardSyncPcIds()

    private fun processLocalClipboardChange() {
        val enabledPcIds = enabledClipboardSyncPcIds()
        if (enabledPcIds.isEmpty()) {
            return
        }

        val clipText = readLocalClipboardTextSafely() ?: return
        val clipSignature = clipboardSignature(clipText)
        val suppressedPcIds = enabledPcIds.filter { store.shouldSuppressClipboardEcho(it, clipText) }
        if (suppressedPcIds.isNotEmpty()) {
            lastLocalClipboardSignature = clipSignature
            store.lastLocalClipboardSignature = clipSignature
            suppressedPcIds.forEach {
                store.clearIncomingClipboardMarker(it)
                store.setClipboardLastReceivedAt(it, System.currentTimeMillis())
            }
            binding.clipboardInput.setText(clipText)
            binding.clipboardSyncStatusText.text = "PC clipboard'u telefona alindi.${buildClipboardTimingSuffix(enabledPcIds)}"
            return
        }

        if (clipText.isBlank() || clipSignature == lastLocalClipboardSignature) {
            return
        }

        dispatchClipboardToPcs(enabledPcIds, clipText, clipSignature)
    }

    private fun buildClipboardSyncActiveStatus(enabledPcIds: Set<String>): String {
        val timing = buildClipboardTimingSuffix(enabledPcIds)
        return when (enabledPcIds.size) {
            0 -> "Clipboard senkronizasyonu kapali."
            1 -> "Clipboard senkronizasyonu acik. Telefonda kopyaladigin yazi ${resolvePcDisplayName(enabledPcIds.first())} cihazina gonderilir. Yeni PC kopyalamalari otomatik gelir.${buildBackgroundClipboardModeSuffix()}$timing"
            else -> "Clipboard senkronizasyonu acik. Telefonda kopyaladigin yazi ${enabledPcIds.size} etkin PC'ye gonderilir. Yeni PC kopyalamalari otomatik gelir.${buildBackgroundClipboardModeSuffix()}$timing"
        }
    }

    private fun buildClipboardDispatchStatus(enabledPcIds: Set<String>): String {
        val timing = buildClipboardTimingSuffix(enabledPcIds)
        return when (enabledPcIds.size) {
            0 -> "Clipboard senkronizasyonu kapali."
            1 -> "Yerel clipboard ${resolvePcDisplayName(enabledPcIds.first())} cihazina gonderildi.$timing"
            else -> "Yerel clipboard ${enabledPcIds.size} etkin PC'ye gonderildi.$timing"
        }
    }

    private fun buildBackgroundClipboardModeSuffix(): String {
        return " Uygulama arka plandayken telefon -> PC takibi durur."
    }

    private fun buildClipboardTimingSuffix(enabledPcIds: Set<String>): String {
        val pcId = enabledPcIds.singleOrNull() ?: selectedPcIdOrNull()
        if (pcId.isNullOrBlank()) {
            return ""
        }
        val sentAt = store.getClipboardLastSentAt(pcId)
        val receivedAt = store.getClipboardLastReceivedAt(pcId)
        val errorAt = store.getClipboardLastErrorAt(pcId)
        return " Son gonderim: ${formatTimeOrDash(sentAt)}. Son alma: ${formatTimeOrDash(receivedAt)}. Son hata: ${formatTimeOrDash(errorAt)}."
    }

    private fun dispatchClipboardToPcs(
        enabledPcIds: Set<String>,
        clipText: String,
        clipSignature: String,
    ) {
        if (isClipboardDispatchInFlight) {
            scheduleClipboardRetry(delayMs = 500L)
            return
        }

        isClipboardDispatchInFlight = true
        persistLocalConfig()
        enabledPcIds.forEach { pcId ->
            CommandDispatchWorker.enqueue(
                context = this,
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = pcId,
                type = "clipboard-set",
                payload = JSONObject().put("text", clipText),
                label = "Clipboard",
                awaitResult = false,
            )
        }
        isClipboardDispatchInFlight = false
        lastLocalClipboardSignature = clipSignature
        store.lastLocalClipboardSignature = clipSignature
        val sentAt = System.currentTimeMillis()
        enabledPcIds.forEach { pcId -> store.setClipboardLastSentAt(pcId, sentAt) }
        binding.clipboardSyncStatusText.text = buildClipboardDispatchStatus(enabledPcIds)
        if (shouldClipboardMonitoringBeActive()) {
            mainHandler.postDelayed(clipboardRetryRunnable, 350L)
        }
    }

    private fun clipboardSignature(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString(separator = "") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    private fun isMiuiFamilyDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
        val brand = Build.BRAND.orEmpty().lowercase(Locale.ROOT)
        return manufacturer.contains("xiaomi")
            || manufacturer.contains("redmi")
            || manufacturer.contains("poco")
            || brand.contains("xiaomi")
            || brand.contains("redmi")
            || brand.contains("poco")
    }

    private fun resolvePcDisplayName(pcId: String): String {
        return availablePcs.firstOrNull { it.id == pcId }?.name
            ?: if (store.pairedPcId == pcId && store.pairedPcName.isNotBlank()) {
                store.pairedPcName
            } else {
                "hedef PC"
            }
    }

    private fun sendQueuedCommandToPcs(
        pcIds: Collection<String>,
        label: String,
        type: String,
        payload: JSONObject = JSONObject(),
        logDispatch: Boolean = true,
    ) {
        val uniquePcIds = pcIds.filter { it.isNotBlank() }.distinct()
        if (uniquePcIds.isEmpty()) {
            return
        }

        persistLocalConfig()
        uniquePcIds.forEach { pcId ->
            CommandDispatchWorker.enqueue(
                context = this,
                workerUrl = store.workerUrl,
                ownerToken = store.ownerToken,
                pcId = pcId,
                type = type,
                payload = JSONObject(payload.toString()),
                label = label,
                awaitResult = false,
            )
        }
        if (logDispatch) {
            appendLog("$label kuyruga alindi. Uygulama kapansa da gonderim denenecek.")
        }
    }

    private fun sendTouchpadQueuedCommand(payload: JSONObject, onComplete: (() -> Unit)? = null) {
        if (store.effectiveP2p(P2pFeature.RemoteControl)) {
            if (sendP2pInputIfPossible(
                    type = "input-mouse",
                    payload = payload,
                    allowScreenSessionFallback = false,
                )
            ) {
                onComplete?.invoke()
                return
            }

            ensureInputP2pSession("touchpad")
            onComplete?.invoke()
            return
        }

        runInBackground(inputExecutor) {
            runCatching {
                api.sendCommand(
                    workerUrl = store.workerUrl,
                    ownerToken = store.ownerToken,
                    pcId = requirePcId(),
                    type = "input-mouse",
                    payload = payload,
                )
            }

            mainHandler.post {
                onComplete?.invoke()
            }
        }
    }

    private fun dispatchTouchpadMoveIfNeeded(force: Boolean = false) {
        if (touchpadPendingDx == 0 && touchpadPendingDy == 0) {
            dispatchPendingTouchpadReleaseIfNeeded()
            return
        }

        val useP2pInput = store.effectiveP2p(P2pFeature.RemoteControl)
        if (isTouchpadCommandInFlight && !useP2pInput) {
            return
        }

        val now = System.currentTimeMillis()
        val sendIntervalMs = if (useP2pInput) {
            P2P_TOUCHPAD_SEND_INTERVAL_MS
        } else {
            TOUCHPAD_SEND_INTERVAL_MS
        }
        if (!force && now - touchpadLastSentAt < sendIntervalMs) {
            return
        }

        val dx = touchpadPendingDx
        val dy = touchpadPendingDy
        touchpadPendingDx = 0
        touchpadPendingDy = 0
        touchpadLastSentAt = now
        isTouchpadCommandInFlight = !useP2pInput

        sendTouchpadQueuedCommand(
            payload = JSONObject()
                .put("action", "move-relative")
                .put("dx", dx)
                .put("dy", dy),
        ) {
            isTouchpadCommandInFlight = false
            if (touchpadPendingDx != 0 || touchpadPendingDy != 0) {
                dispatchTouchpadMoveIfNeeded(force = true)
            } else {
                dispatchPendingTouchpadReleaseIfNeeded()
            }
        }
    }

    private fun dispatchPendingTouchpadReleaseIfNeeded() {
        if (!pendingTouchpadRelease || isTouchpadCommandInFlight) {
            return
        }

        pendingTouchpadRelease = false
        sendTouchpadQueuedCommand(JSONObject().put("action", "left-up"))
    }

    private fun handleTouchpadEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                binding.touchpadView.parent?.requestDisallowInterceptTouchEvent(true)
                touchpadLastX = event.x
                touchpadLastY = event.y
                touchpadLastSentAt = 0L
                touchpadPendingDx = 0
                touchpadPendingDy = 0
                pendingTouchpadRelease = false
                if (isDragModeEnabled && !isTouchpadDragging) {
                    isTouchpadDragging = true
                    sendTouchpadQueuedCommand(JSONObject().put("action", "left-down"))
                }
            }

            MotionEvent.ACTION_MOVE -> {
                binding.touchpadView.parent?.requestDisallowInterceptTouchEvent(true)
                touchpadPendingDx += ((event.x - touchpadLastX) * TOUCHPAD_MOVE_SCALE).roundToInt()
                touchpadPendingDy += ((event.y - touchpadLastY) * TOUCHPAD_MOVE_SCALE).roundToInt()
                touchpadLastX = event.x
                touchpadLastY = event.y
                dispatchTouchpadMoveIfNeeded()
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                binding.touchpadView.parent?.requestDisallowInterceptTouchEvent(false)
                dispatchTouchpadMoveIfNeeded(force = true)
                if (isTouchpadDragging) {
                    isTouchpadDragging = false
                    pendingTouchpadRelease = true
                }
                dispatchPendingTouchpadReleaseIfNeeded()
            }
        }

        return true
    }

    private fun clearPairingState(resetLogs: Boolean = false) {
        previewResume.clear()
        store.ownerToken = ""
        store.pairedPcId = ""
        store.pairedPcName = ""
        unreadNotificationCount = 0
        lastRenderedNotifications = emptyList()
        updateSelectedPcDisplay(null, null)
        binding.unpairButton.isEnabled = false
        binding.notificationSettingsText.text = "Bildirim tercihlerini buradan yonetebilirsin."
        updateNotificationLimitLabels()
        renderPcSummary(emptyList())
        binding.processListContainer.removeAllViews()
        fileListGeneration++; fileListLoading = false; fileNextCursor = ""; filePreviousCursors.clear()
        renderRemoteEntries(emptyList())
        binding.notificationCenterContainer.removeAllViews()
        renderFileFavorites()
        binding.systemInfoText.text = "Sistem bilgileri burada gorunecek."
        lastRemoteEntries = emptyList()
        selectedRemoteEntries.clear()
        updateSelectedProcess(null)
        updateSelectedRemoteFile(null)
        renderTransferIdleState()
        renderFilePreviewPlaceholder()
        stopLivePreview(updateStoredPreference = false)
        stopCameraPreview(updateStoredPreference = false)
        stopClipboardSync()
        setClipboardSyncSwitchChecked(false)
        store.agentHiddenModeDesired = false
        setAgentHiddenModeSwitchChecked(false)
        binding.agentVisibilityStatusText.text = "Gorunmez mod icin once bir PC sec."
        availableCameraDevices = emptyList()
        selectedCameraId = ""
        lastCameraPreviewBytes = null
        updateCameraSelectionViews()
        updateCameraPreview()
        shortcutItems.clear()
        activeShortcutId = null
        clearShortcutDragState(refreshGrid = false)
        renderShortcutGrid()
        updateFilesTabBadge()
        updateNotificationsTabBadge(0)
        updateSettingsTabBadge()
        if (resetLogs) {
            binding.resultText.text = "Son komut sonucu burada gorunecek."
        }
    }

    private fun ensureOwnerTokenReady() {
        if (store.workerUrl.isBlank()) {
            throw IllegalStateException("Worker URL gir.")
        }
        if (store.ownerToken.isBlank()) {
            throw IllegalStateException("Once PC ile esles.")
        }
    }

    private fun ensureFcmTokenReady() {
        if (store.fcmToken.isBlank()) {
            throw IllegalStateException("FCM token henuz hazir degil, biraz bekleyip tekrar dene.")
        }
    }

    private fun requirePcId(): String {
        ensureOwnerTokenReady()
        if (store.pairedPcId.isBlank()) {
            val pcs = loadPcsForCommand()
            if (pcs.isEmpty()) {
                throw IllegalStateException("Secili PC bulunamadi. Once durum yenile.")
            }

            val selectedPc = findPreferredPc(pcs)
            availablePcs = pcs
            store.pairedPcId = selectedPc.id
            store.pairedPcName = selectedPc.name
            mainHandler.post {
                renderPcSummary(pcs)
                updateSelectedPcDisplay(selectedPc.name, selectedPc.status)
                binding.statusText.text = "${selectedPc.name} -> ${selectedPc.status}"
            }
        }

        return store.pairedPcId
    }

    private fun loadPcsForCommand(): List<RemotePcSummary> {
        val pcsJson = api.listPcs(store.workerUrl, store.ownerToken)
        return buildList {
            for (index in 0 until pcsJson.length()) {
                val pc = pcsJson.optJSONObject(index) ?: continue
                add(
                    RemotePcSummary(
                        id = pc.optString("id"),
                        name = pc.optString("name", "PC"),
                        status = pc.optString("status", "unknown"),
                        lastEventType = pc.optString("lastEventType", "-"),
                        lastSeenAt = pc.optLong("lastSeenAt", 0L),
                        platform = pc.optString("platform", "windows"),
                    ),
                )
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (columnIndex >= 0) {
                    return cursor.getString(columnIndex)
                }
            }
        }

        return uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
    }

    private fun isLaunchableFile(path: String): Boolean {
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return extension in setOf("exe", "bat", "cmd", "lnk", "com")
    }

    private fun isPreviewableFile(path: String): Boolean {
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return extension in setOf("png", "jpg", "jpeg", "gif", "webp", "txt", "json", "log", "xml", "ini", "md")
    }

    private fun formatFileSize(size: Long): String {
        return formatRoundedBytes(size)
    }

    private fun formatExactAndRoundedBytes(size: Long): String {
        return "$size B (${formatRoundedBytes(size)})"
    }

    private fun formatRoundedBytes(size: Long): String {
        val absSize = kotlin.math.abs(size.toDouble())
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var value = size.toDouble()
        var unitIndex = 0
        while (kotlin.math.abs(value) >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex += 1
        }
        return if (unitIndex == 0 || absSize < 1024.0) {
            "$size B"
        } else {
            String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
        }
    }

    private fun formatBitRate(bitsPerSecond: Long): String {
        val units = listOf("bps", "Kbps", "Mbps", "Gbps")
        var value = bitsPerSecond.toDouble()
        var unitIndex = 0
        while (kotlin.math.abs(value) >= 1000.0 && unitIndex < units.lastIndex) {
            value /= 1000.0
            unitIndex += 1
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
    }

    private fun formatDurationSeconds(seconds: Long): String {
        val days = seconds / 86_400
        val hours = (seconds % 86_400) / 3_600
        val minutes = (seconds % 3_600) / 60
        val remainingSeconds = seconds % 60
        return buildString {
            if (days > 0) append("${days}g ")
            if (hours > 0 || days > 0) append("${hours}s ")
            if (minutes > 0 || hours > 0 || days > 0) append("${minutes}dk ")
            append("${remainingSeconds}sn")
        }.trim()
    }

    private fun formatDateTime(timestampMillis: Long): String {
        if (timestampMillis <= 0) {
            return "-"
        }
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM, Locale.getDefault())
            .format(java.util.Date(timestampMillis))
    }

    private fun formatTimeOrDash(timestampMillis: Long): String {
        if (timestampMillis <= 0) {
            return "-"
        }
        return DateFormat.getTimeInstance(DateFormat.MEDIUM, Locale.getDefault())
            .format(java.util.Date(timestampMillis))
    }

    private fun combineRemotePath(directory: String, fileName: String): String {
        val separator = if (directory.contains('\\')) "\\" else "/"
        return if (directory.endsWith("\\") || directory.endsWith("/")) {
            "$directory$fileName"
        } else {
            "$directory$separator$fileName"
        }
    }

    private fun extractRemoteName(path: String): String {
        return path.substringAfterLast('\\').substringAfterLast('/').ifBlank { "download.bin" }
    }

    private fun runInBackground(
        executorService: java.util.concurrent.ExecutorService = executor,
        logErrors: Boolean = true,
        afterFailure: ((Throwable) -> Unit)? = null,
        networkCancellation: NetworkCancellation = activityNetworkCancellation,
        block: () -> Unit,
    ) {
        if (executorService.isShutdown || isDestroyed) return
        val cancellation = networkCancellation
        executorService.execute {
            runCatching {
                api.withNetworkOperation(25_000, cancellation, block)
            }.onFailure { error ->
                if (error is NetworkCancelled || isDestroyed) return@onFailure
                afterFailure?.invoke(error)
                if (!logErrors) {
                    return@onFailure
                }
                runOnUiThread {
                    val (message, detail) = describeUiError(error)
                    appendLog(message)
                    detail?.let { raw -> appendLog("Detay: $raw") }
                    showToast(message)
                }
            }
        }
    }

    private fun describeUiError(error: Throwable, fallback: String = "Beklenmeyen hata"): Pair<String, String?> {
        val raw = buildRawErrorMessage(error)
        val message = friendlyErrorMessage(raw, fallback)
        val detail = raw.takeIf { it.isNotBlank() && !it.equals(message, ignoreCase = false) }
        return message to detail
    }

    private fun buildRawErrorMessage(error: Throwable?): String {
        if (error == null) {
            return ""
        }

        val segments = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 5) {
            val typeName = current.javaClass.simpleName.ifBlank { "Hata" }
            val causeMessage = current.message?.trim().orEmpty()
            val segment = when {
                causeMessage.isBlank() -> typeName
                causeMessage.startsWith(typeName) -> causeMessage
                else -> "$typeName: $causeMessage"
            }
            if (segment.isNotBlank() && !segments.contains(segment)) {
                segments += segment
            }
            current = current.cause
            depth += 1
        }

        return segments.joinToString(" <- ")
    }

    private fun friendlyErrorMessage(message: String?, fallback: String = "Beklenmeyen hata"): String {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isBlank()) {
            return fallback
        }

        val normalized = trimmed.replace(Regex("\\s+"), " ").trim()
        val lower = normalized.lowercase(Locale.ROOT)

        return when {
            lower.contains("\"error_code\":1101")
                || lower.contains("error code: 1101")
                || lower.contains("worker threw exception") ->
                "Worker hatasi (1101): backend kurulumunda eksik adim olabilir. d1-tablolari-onar-yardimcisi.bat calistirip Worker'i yeniden deploy et."

            lower.contains("no such host is known")
                || lower.contains("err_name_not_resolved")
                || lower.contains("name_not_resolved")
                || lower.contains("name or service not known")
                || lower.contains("bilinen böyle bir ana bilgisayar yok")
                || lower.contains("bilinen boyle bir ana bilgisayar yok") ->
                "DNS cozumleme hatasi: telefon bu Worker alan adini bulamiyor. Private DNS/reklam engelleyici/operator DNS etkiliyor olabilir; uygulama DNS-over-HTTPS fallback dener, olmazsa ayni Worker'in workers.dev adresini veya farkli DNS/WARP'i dene."

            lower.contains("unable to parse tls packet header")
                || lower.contains("wrong version number")
                || lower.contains("ssl protocol")
                || lower.contains("unexpected end of stream on")
                || lower.contains("connection reset") ->
                "TLS/protokol baglantisi kesildi. Worker URL dogruysa Private DNS, VPN, reklam engelleyici, operatör proxy/APN veya IPv4/IPv6 uyumsuzlugu soruna neden oluyor olabilir. workers.dev bazi aglarda kararsizsa custom domain daha stabil olabilir."

            lower.contains("\"status\":401")
                || lower.contains("\"status\":403")
                || lower.contains("401 unauthorized")
                || lower.contains("403 forbidden") ->
                "Yetki hatasi: oturum bilgisi gecersiz olabilir. PC ile yeniden esles."

            lower.contains("\"status\":404")
                || lower.contains("404 not found") ->
                "Kaynak bulunamadi: Worker URL, secili PC veya ilgili veri eksik olabilir."

            lower.contains("timeout")
                || lower.contains("timed out")
                || lower.contains("zaman asimina ugradi") ->
                "Istek zaman asimina ugradi. Baglantiyi ve Worker durumunu kontrol edip tekrar dene."

            lower.contains("camera is in use")
                || lower.contains("device in use")
                || lower.contains("0xa00f4243")
                || lower.contains("kamera kullanimda")
                || lower.contains("kamera baska bir uygulama tarafindan kullaniliyor") ->
                "Kamera baska bir uygulama tarafindan kullaniliyor olabilir."

            lower.contains("camera access was denied")
                || lower.contains("access denied")
                || lower.contains("kamera erisimi reddedildi") ->
                "Kameraya erisim reddedildi. Windows gizlilik ayarlarini kontrol et."

            normalized.startsWith("{") || normalized.startsWith("[") -> fallback
            else -> normalized
        }
    }

    private fun appendLog(message: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { appendLog(message) }
            return
        }
        binding.logText.append("• $message\n")
    }

    private fun copyCurrentLogToClipboard() {
        val currentLog = binding.logText.text?.toString().orEmpty().trim()
        if (currentLog.isBlank()) {
            showToast("Kopyalanacak log yok.")
            return
        }

        clipboardManager.setPrimaryClip(ClipData.newPlainText("Uzaktan Bildirim Log", currentLog))
        appendLog("Log kopyalandi.")
        showToast("Log kopyalandi.")
    }

    private fun appendP2pLog(message: String) {
        appendLog("P2P: $message")
    }

    private fun showToast(message: String) {
        Toast.makeText(this, UiTextLocalizer.translate(message), Toast.LENGTH_SHORT).show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun normalizeWorkerUrl(value: String): String {
        var normalized = value.trim()
        if (normalized.isBlank()) {
            return ""
        }

        normalized = stripOuterQuotes(normalized)

        normalized = when {
            normalized.startsWith("wss://", ignoreCase = true) ->
                "https://${normalized.substring(6)}"

            normalized.startsWith("ws://", ignoreCase = true) ->
                "http://${normalized.substring(5)}"

            normalized.startsWith("http://", ignoreCase = true)
                || normalized.startsWith("https://", ignoreCase = true) -> normalized

            else -> "https://$normalized"
        }

        return runCatching {
            val parsed = Uri.parse(normalized)
            val host = parsed.host?.trim().orEmpty()
            if (host.isBlank()) {
                return@runCatching normalized.removeSuffix("/")
            }

            val scheme = if (parsed.scheme.equals("http", ignoreCase = true)) "http" else "https"
            val port = parsed.port
            val authority = if (port in 1..65535 && !isDefaultPort(scheme, port)) "$host:$port" else host
            val path = parsed.encodedPath.orEmpty()

            val builder = Uri.Builder()
                .scheme(scheme)
                .encodedAuthority(authority)

            if (!shouldCollapseWorkerPath(path)) {
                val normalizedPath = path.removeSuffix("/")
                if (normalizedPath.isNotBlank()) {
                    builder.encodedPath(normalizedPath)
                }
            }

            builder.build().toString().removeSuffix("/")
        }.getOrElse {
            normalized.removeSuffix("/")
        }
    }

    private fun stripOuterQuotes(value: String): String {
        if (value.length >= 2) {
            val first = value.first()
            val last = value.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length - 1).trim()
            }
        }

        return value
    }

    private fun shouldCollapseWorkerPath(path: String): Boolean {
        return path.equals("/health", ignoreCase = true)
            || path.equals("/api", ignoreCase = true)
            || path.equals("/internal", ignoreCase = true)
            || path.startsWith("/api/", ignoreCase = true)
            || path.startsWith("/internal/", ignoreCase = true)
    }

    private fun isDefaultPort(scheme: String, port: Int): Boolean {
        return (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
    }

    private data class RemoteEntry(
        val name: String,
        val fullPath: String,
        val isDirectory: Boolean,
        val size: Long,
        val modifiedAt: Long,
        val iconBase64: String? = null,
        val iconKind: String? = null,
    )

    private data class DownloadedRemoteFile(
        val fileName: String,
        val bytes: ByteArray,
    )

    private data class SectionSpec(
        val title: String,
        val container: LinearLayout,
        val anchorIds: List<Int>,
    )

    private data class RemotePcSummary(
        val id: String,
        val name: String,
        val status: String,
        val lastEventType: String,
        val lastSeenAt: Long,
        val platform: String,
    )

    private data class RemoteCameraDevice(
        val id: String,
        val name: String,
    )

    private data class RemoteAudioDevice(
        val id: String,
        val name: String,
        val isDefault: Boolean,
        val deviceNumber: Int?,
    )

    private data class RetainedUiState(
        val selectedTabIndex: Int,
        val screenshotBytes: ByteArray?,
        val screenshotFileName: String,
        val screenshotWidth: Int,
        val screenshotHeight: Int,
        val screenshotClickModeEnabled: Boolean,
        val cameraPreviewBytes: ByteArray?,
        val cameraPreviewFileName: String,
        val notifications: List<RemoteNotificationItem>,
        val unreadNotificationCount: Int,
        val availablePcs: List<RemotePcSummary>,
        val availableCameraDevices: List<RemoteCameraDevice>,
        val livePreviewWasRunning: Boolean,
        val livePreviewMode: String,
        val cameraPreviewWasRunning: Boolean,
        val cameraQualityMode: String,
        val cameraLiveMode: String,
        val selectedCameraId: String,
        val statusText: String,
        val resultText: String,
        val logText: String,
    )

    private data class RemoteNotificationItem(
        val id: String,
        val pcId: String,
        val type: String,
        val title: String,
        val body: String,
        val isRead: Boolean,
        val createdAt: Long,
    )

    private data class RemoteProcessEntry(
        val processId: Int,
        val processName: String,
        val displayName: String,
        val windowTitle: String,
        val isForeground: Boolean,
        val memoryMb: Double,
        val publisher: String?,
        val iconBase64: String?,
    )

    private data class RemoteInstalledApp(
        val appId: String,
        val name: String,
        val target: String,
        val shortcutType: String,
        val source: String,
        val publisher: String?,
        val iconBase64: String?,
    )

    // region WebRTC dogrudan video render (SurfaceViewRenderer)

    /**
     * WebRTC video track'i dogrudan [SurfaceViewRenderer] uzerinde donanim decode + GPU render ile gosterir.
     * Bu, eski VP8 -> I420 -> NV21 -> JPEG -> ImageView donusum zincirini tamamen atlar; 1080p/2K'da
     * CPU/GC yukunu neredeyse sifirlar ve gercek dusuk gecikme saglar. JPEG modunda [imageView] gorunur,
     * video track modunda [renderer] gorunur.
     */
    /**
     * Her attach basina taze olusturulan basit bir VideoSink; sadece ilk frame'i sayar.
     * SurfaceViewRenderer.onFirstFrameRendered renderer omru boyunca YALNIZCA BIR KEZ tetiklenir,
     * ikinci track baglandiginda tekrar cagirilmaz. Bu wrapper her attach'ta ilk frame'i garantili bildirir.
     */
    private class FirstFrameProbeSink(private val onFirstFrame: () -> Unit) : VideoSink {
        @Volatile private var fired = false
        override fun onFrame(frame: VideoFrame) {
            if (!fired) {
                fired = true
                runCatching { onFirstFrame() }
            }
        }
    }

    private fun isPreviewTelemetry(status: String): Boolean =
        status.startsWith("Video alim:") || status.startsWith("P2P video akis:") ||
            status.startsWith("P2P JPEG gonderim hizi:")

    private fun stopPreviewPlaybackIfIdle() {
        if (!isLivePreviewRunning && !isCameraPreviewRunning && !audioRequested &&
            !screenRecordingFinalizing && !cameraRecordingFinalizing)
            PreviewPlaybackService.stop(applicationContext)
    }

    private fun monitorPreviewFirstFrame(active: () -> Boolean, received: AtomicBoolean, onTimeout: () -> Unit) {
        var visibleWaitMs = 0L
        mainHandler.postDelayed(object : Runnable {
            override fun run() {
                if (isDestroyed || !active() || received.get()) return
                if (isActivityResumed) visibleWaitMs += 1000L
                if (visibleWaitMs >= P2P_FIRST_FRAME_TIMEOUT_MS) onTimeout()
                else mainHandler.postDelayed(this, 1000L)
            }
        }, 1000L)
    }

    private inner class VideoRendererController(
        private val renderer: WebRtcTextureRenderer,
        private val imageView: View,
        private val onTap: ((Float, Float) -> Unit)? = null,
    ) {
        private var initialized = false
        private var attached = false
        private var boundTrack: VideoTrack? = null
        private var nativeFrameWidth = 0
        private var nativeFrameHeight = 0

        fun captureBitmap(): android.graphics.Bitmap? =
            if (attached && nativeFrameWidth > 0 && nativeFrameHeight > 0 && renderer.isAvailable)
                renderer.getBitmap(nativeFrameWidth, nativeFrameHeight) else null
        private var firstFrameProbe: FirstFrameProbeSink? = null

        // Renderer'i saran clipChildren'li FrameLayout. Bos 220dp'lik bosluk olusmamasi icin bu wrapper
        // sadece video track aktifken gorunur; degilse GONE (ImageView yerine yer kaplamaz).
        private val container: View?
            get() = renderer.parent as? View

        // Gestures use the stationary clipped viewport. Only the texture is transformed;
        // taps explicitly invert that transform before mapping into the fitted image.
        private var currentScale = 1f
        private val minScale = 1f
        private val maxScale = PreviewGeometry.MAX_ZOOM
        private var tx = 0f
        private var ty = 0f
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var gestureMoved = false

        private val scaleDetector = android.view.ScaleGestureDetector(
            this@MainActivity,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    val next = PreviewGeometry.zoomAt(PreviewGeometry.Transform(currentScale, tx, ty),
                        detector.scaleFactor, detector.focusX - renderer.left - renderer.width / 2f,
                        detector.focusY - renderer.top - renderer.height / 2f)
                    currentScale = next.scale
                    tx = next.x
                    ty = next.y
                    gestureMoved = true
                    constrainTranslation()
                    applyTransform()
                    return true
                }
            },
        )

        private val gestureDetector = android.view.GestureDetector(
            this@MainActivity,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                    if (!gestureMoved && onTap != null && attached) {
                        val x = (e.x - renderer.left - renderer.width / 2f - tx) / currentScale + renderer.width / 2f
                        val y = (e.y - renderer.top - renderer.height / 2f - ty) / currentScale + renderer.height / 2f
                        val point = renderer.imagePointToNormalized(x, y) ?: return false
                        onTap.invoke(point.first.toFloat(), point.second.toFloat())
                        return true
                    }
                    return false
                }

                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                    gestureMoved = true
                    if (currentScale > 1.05f) {
                        currentScale = 1f; tx = 0f; ty = 0f
                    } else {
                        val next = PreviewGeometry.zoomAt(PreviewGeometry.Transform(currentScale, tx, ty),
                            2.5f, e.x - renderer.left - renderer.width / 2f,
                            e.y - renderer.top - renderer.height / 2f)
                        currentScale = next.scale; tx = next.x; ty = next.y
                    }
                    constrainTranslation()
                    applyTransform()
                    return true
                }
            },
        )

        init {
            // Feed detectors from the stationary viewport, not the view being scaled.
            // Otherwise every zoom changes the next event's inverse-transformed span.
            renderer.isClickable = false
            val touchSurface = container ?: renderer
            touchSurface.isClickable = true
            scaleDetector.isQuickScaleEnabled = false
            renderer.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val oldWidth = oldRight - oldLeft
                val oldHeight = oldBottom - oldTop
                if (oldWidth > 0) tx *= (right - left).toFloat() / oldWidth
                if (oldHeight > 0) ty *= (bottom - top).toFloat() / oldHeight
                renderer.pivotX = renderer.width / 2f
                renderer.pivotY = renderer.height / 2f
                constrainTranslation()
                applyTransform()
            }
            touchSurface.setOnTouchListener { view, event ->
                // Merkez pivot: view boyutu degistiginde (measure) guncel tutulur.
                renderer.pivotX = renderer.width / 2f
                renderer.pivotY = renderer.height / 2f
                scaleDetector.onTouchEvent(event)
                gestureDetector.onTouchEvent(event)
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        lastRawX = event.x
                        lastRawY = event.y
                        gestureMoved = false
                    }
                    android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_POINTER_UP -> {
                        gestureMoved = true
                        val survivor = if (event.actionMasked == android.view.MotionEvent.ACTION_POINTER_UP && event.actionIndex == 0) 1 else 0
                        if (survivor < event.pointerCount) {
                            lastRawX = event.getX(survivor)
                            lastRawY = event.getY(survivor)
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (!scaleDetector.isInProgress && currentScale > 1f && event.pointerCount == 1) {
                            // Stable viewport coordinates are also translation coordinates.
                            val dx = event.x - lastRawX
                            val dy = event.y - lastRawY
                            if (dx != 0f || dy != 0f) {
                                tx += dx
                                ty += dy
                                constrainTranslation()
                                applyTransform()
                                if (kotlin.math.abs(dx) > 4f || kotlin.math.abs(dy) > 4f) gestureMoved = true
                            }
                        }
                        lastRawX = event.x
                        lastRawY = event.y
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        view.performClick()
                    }
                }
                true
            }
        }

        private fun applyTransform() {
            renderer.scaleX = currentScale
            renderer.scaleY = currentScale
            renderer.translationX = tx
            renderer.translationY = ty
        }

        private fun constrainTranslation() {
            // Merkez pivotlu scale ile buyuyen icerik yarim-tasma kadar kaydirilabilir; kenarin otesine gecilmez.
            val w = renderer.width.toFloat()
            val h = renderer.height.toFloat()
            if (w <= 0f || h <= 0f) return
            val maxTx = (w * (currentScale - 1f) / 2f).coerceAtLeast(0f)
            val maxTy = (h * (currentScale - 1f) / 2f).coerceAtLeast(0f)
            tx = tx.coerceIn(-maxTx, maxTx)
            ty = ty.coerceIn(-maxTy, maxTy)
        }

        fun resetZoom() {
            currentScale = 1f
            tx = 0f
            ty = 0f
            applyTransform()
        }

        fun attach(track: VideoTrack, onFirstFrame: () -> Unit) {
            detach()

            if (!initialized) {
                try {
                    renderer.init(
                        P2pClient.eglBaseContext(applicationContext),
                        object : RendererCommon.RendererEvents {
                            override fun onFirstFrameRendered() = Unit
                            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                                nativeFrameWidth = if (rotation % 180 == 0) videoWidth else videoHeight
                                nativeFrameHeight = if (rotation % 180 == 0) videoHeight else videoWidth
                                appendP2pLog("Renderer cozunurluk: ${videoWidth}x${videoHeight} rot=$rotation")
                            }
                        },
                    )
                    renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                    initialized = true
                    appendP2pLog("Renderer init tamam (TextureView, eglContext hazir).")
                } catch (e: Exception) {
                    appendP2pLog("Renderer init HATASI: ${e.message ?: e.javaClass.simpleName}")
                    throw e
                }
            }

            container?.visibility = View.VISIBLE
            renderer.visibility = View.VISIBLE
            imageView.visibility = View.GONE

            // Track'i etkinlestir ve renderer'i sink olarak ekle. Ayrica taze bir probe sink ekle;
            // renderer.onFirstFrameRendered ikinci attach'ta tetiklenmiyor, probe her sefer garantili tetikler.
            track.setEnabled(true)
            renderer.resetSession(onFirstFrame)
            track.addSink(renderer)
            val probe = FirstFrameProbeSink { runOnUiThread { appendP2pLog("Video decoder ilk kareyi uretti; yuzeye cizim bekleniyor.") } }
            track.addSink(probe)
            firstFrameProbe = probe
            boundTrack = track
            attached = true
            appendP2pLog("Video sink baglandi (renderer + probe). Track state=${track.state()}, enabled=${track.enabled()}.")
        }

        fun detach() {
            nativeFrameWidth = 0
            nativeFrameHeight = 0
            if (attached) {
                runCatching { boundTrack?.removeSink(renderer) }
                firstFrameProbe?.let { probe -> runCatching { boundTrack?.removeSink(probe) } }
                firstFrameProbe = null
                runCatching { renderer.clearImage() }
                attached = false
            }
            boundTrack = null
            renderer.visibility = View.GONE
            container?.visibility = View.GONE
            imageView.visibility = View.VISIBLE
            // Ayni kaynagin kalite/transport degisiminde zoom korunur. PC degisimi resetZoom cagirir.
        }

        fun release() {
            detach()
            if (initialized) {
                runCatching { renderer.release() }
                initialized = false
            }
        }
    }

    // endregion

    // region Bildirim butonlari (makro) editoru

    private data class MacroCommandPreset(
        val id: String,
        val label: String,
        val commandType: String,
        val needsShortcut: Boolean = false,
        val isCustom: Boolean = false,
        val payloadFactory: (() -> JSONObject)? = null,
    )

    private val macroCommandPresets: List<MacroCommandPreset> by lazy {
        listOf(
            MacroCommandPreset("shortcut", "Kisayol calistir", "shortcut-run", needsShortcut = true),
            MacroCommandPreset("lock", "Ekrani kilitle", "lock"),
            MacroCommandPreset("shutdown", "Bilgisayari kapat", "shutdown"),
            MacroCommandPreset("restart", "Yeniden baslat", "restart"),
            MacroCommandPreset("logoff", "Oturumu kapat", "logoff"),
            MacroCommandPreset("volume-up", "Sesi ac", "volume", payloadFactory = { JSONObject().put("action", "up").put("steps", 2) }),
            MacroCommandPreset("volume-down", "Sesi kis", "volume", payloadFactory = { JSONObject().put("action", "down").put("steps", 2) }),
            MacroCommandPreset("volume-mute", "Sessize al / ac", "volume", payloadFactory = { JSONObject().put("action", "mute") }),
            MacroCommandPreset("media-play", "Medya oynat/duraklat", "media", payloadFactory = { JSONObject().put("action", "play-pause") }),
            MacroCommandPreset("media-next", "Sonraki parca", "media", payloadFactory = { JSONObject().put("action", "next") }),
            MacroCommandPreset("media-prev", "Onceki parca", "media", payloadFactory = { JSONObject().put("action", "previous") }),
            MacroCommandPreset("screenshot", "Ekran goruntusu al", "screenshot", payloadFactory = { JSONObject() }),
            MacroCommandPreset("custom", "Ozel komut (JSON)", "", isCustom = true),
        )
    }

    /** Tek bir makro adiminin editordeki gorsel satirini yonetir; kaydederken [read] ile adima donusur. */
    private inner class MacroStepEditor(
        val container: LinearLayout,
        private val presetSpinner: Spinner,
        private val shortcutSpinner: Spinner,
        private val customTypeInput: EditText,
        private val customPayloadInput: EditText,
        private val delayInput: EditText,
        private val shortcutRow: View,
        private val customRow: View,
        val shortcuts: List<ShortcutItem>,
    ) {
        fun bindVisibilityToggling() {
            presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val preset = macroCommandPresets.getOrNull(position) ?: return
                    shortcutRow.visibility = if (preset.needsShortcut) View.VISIBLE else View.GONE
                    customRow.visibility = if (preset.isCustom) View.VISIBLE else View.GONE
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        fun preselect(step: NotificationMacroStep) {
            val presetIndex = matchPresetIndex(step)
            presetSpinner.setSelection(presetIndex)
            val preset = macroCommandPresets.getOrNull(presetIndex)
            if (preset?.needsShortcut == true) {
                val payload = step.payloadObject()
                val targetTitle = payload.optString("title")
                val matchIndex = shortcuts.indexOfFirst { it.title == targetTitle }
                if (matchIndex >= 0) {
                    shortcutSpinner.setSelection(matchIndex)
                }
            } else if (preset?.isCustom == true) {
                customTypeInput.setText(step.commandType)
                customPayloadInput.setText(step.payloadJson)
            }
            delayInput.setText((step.delayAfterMs / 1000L).toString())
        }

        fun read(): NotificationMacroStep? {
            val preset = macroCommandPresets.getOrNull(presetSpinner.selectedItemPosition) ?: return null
            val delaySeconds = delayInput.text.toString().trim().toLongOrNull()?.coerceIn(0L, 300L) ?: 0L
            val delayMs = delaySeconds * 1000L

            return when {
                preset.needsShortcut -> {
                    val shortcut = shortcuts.getOrNull(shortcutSpinner.selectedItemPosition) ?: return null
                    val payload = JSONObject()
                        .put("shortcutType", effectiveShortcutType(shortcut))
                        .put("target", shortcut.target)
                        .put("arguments", shortcut.arguments)
                        .put("title", shortcut.title)
                        .put("hotkeyKeys", JSONArray(shortcut.hotkeyKeys))
                    NotificationMacroStep("shortcut-run", payload.toString(), shortcut.title, delayMs)
                }

                preset.isCustom -> {
                    val type = customTypeInput.text.toString().trim()
                    if (type.isBlank()) return null
                    val payloadText = customPayloadInput.text.toString().trim().ifBlank { "{}" }
                    val payloadJson = runCatching { JSONObject(payloadText).toString() }.getOrNull() ?: return null
                    NotificationMacroStep(type, payloadJson, type, delayMs)
                }

                else -> {
                    val payloadJson = (preset.payloadFactory?.invoke() ?: JSONObject()).toString()
                    NotificationMacroStep(preset.commandType, payloadJson, preset.label, delayMs)
                }
            }
        }
    }

    private fun matchPresetIndex(step: NotificationMacroStep): Int {
        if (step.commandType == "shortcut-run") {
            return macroCommandPresets.indexOfFirst { it.needsShortcut }.coerceAtLeast(0)
        }
        val payload = step.payloadObject()
        val action = payload.optString("action")
        val exact = macroCommandPresets.indexOfFirst { preset ->
            !preset.isCustom && !preset.needsShortcut && preset.commandType == step.commandType &&
                run {
                    val presetAction = preset.payloadFactory?.invoke()?.optString("action") ?: ""
                    presetAction.isBlank() || presetAction == action
                }
        }
        if (exact >= 0) {
            return exact
        }
        return macroCommandPresets.indexOfFirst { it.isCustom }.coerceAtLeast(0)
    }

    private fun openNotificationMacroEditor() {
        val shortcuts = readStoredShortcutItems()
        val macros = NotificationMacroStore.load(store).toMutableList()
        val presetLabels = macroCommandPresets.map { it.label }
        val shortcutLabels = shortcuts.map { it.title }.ifEmpty { listOf("(Once kisayol ekle)") }

        val outerPadding = dpToPx(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(outerPadding, outerPadding, outerPadding, outerPadding)
        }

        val labelInputs = mutableListOf<EditText>()
        val slotStepEditors = mutableListOf<MutableList<MacroStepEditor>>()

        fun buildStepRow(stepsContainer: LinearLayout, editors: MutableList<MacroStepEditor>, existing: NotificationMacroStep?) {
            val rowPadding = dpToPx(8)
            val rowContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(rowPadding, rowPadding, rowPadding, rowPadding)
            }

            val presetSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presetLabels)
            }
            val shortcutSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, shortcutLabels)
            }
            val shortcutRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                addView(TextView(this@MainActivity).apply { text = "Kisayol sec" })
                addView(shortcutSpinner)
            }
            val customTypeInput = EditText(this).apply {
                hint = "Komut tipi (orn: volume)"
                inputType = InputType.TYPE_CLASS_TEXT
                maxLines = 1
            }
            val customPayloadInput = EditText(this).apply {
                hint = "Payload JSON (orn: {\"action\":\"up\"})"
                inputType = InputType.TYPE_CLASS_TEXT
                maxLines = 2
            }
            val customRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                addView(TextView(this@MainActivity).apply { text = "Ozel komut" })
                addView(customTypeInput)
                addView(customPayloadInput)
            }
            val delayInput = EditText(this).apply {
                hint = "Sonra bekle (saniye)"
                inputType = InputType.TYPE_CLASS_NUMBER
                maxLines = 1
                setText("0")
            }
            val removeButton = Button(this).apply { text = "Adimi sil" }

            rowContainer.addView(presetSpinner)
            rowContainer.addView(shortcutRow)
            rowContainer.addView(customRow)
            rowContainer.addView(delayInput)
            rowContainer.addView(removeButton)
            stepsContainer.addView(rowContainer)

            val editor = MacroStepEditor(
                container = rowContainer,
                presetSpinner = presetSpinner,
                shortcutSpinner = shortcutSpinner,
                customTypeInput = customTypeInput,
                customPayloadInput = customPayloadInput,
                delayInput = delayInput,
                shortcutRow = shortcutRow,
                customRow = customRow,
                shortcuts = shortcuts,
            )
            editor.bindVisibilityToggling()
            editors.add(editor)
            if (existing != null) {
                editor.preselect(existing)
            }
            removeButton.setOnClickListener {
                stepsContainer.removeView(rowContainer)
                editors.remove(editor)
            }
        }

        for (slotIndex in 0 until NotificationMacroStore.SLOT_COUNT) {
            val macro = macros.getOrNull(slotIndex)
            val editors = mutableListOf<MacroStepEditor>()
            slotStepEditors.add(editors)

            root.addView(TextView(this).apply {
                text = "${slotIndex + 1}. Buton"
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dpToPx(12), 0, dpToPx(4))
            })

            val labelInput = EditText(this).apply {
                hint = "Buton adi (orn: Oyun modu)"
                inputType = InputType.TYPE_CLASS_TEXT
                maxLines = 1
                setText(macro?.label ?: "")
            }
            labelInputs.add(labelInput)
            root.addView(labelInput)

            val stepsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            root.addView(stepsContainer)

            macro?.steps?.forEach { step -> buildStepRow(stepsContainer, editors, step) }

            root.addView(Button(this).apply {
                text = "Adim ekle"
                setOnClickListener { buildStepRow(stepsContainer, editors, null) }
            })
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Bildirim butonlari")
            .setView(ScrollView(this).apply { addView(root) })
            .setPositiveButton("Kaydet", null)
            .setNegativeButton("Vazgec", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                // Once dogrula: adim eklenmis ama ismi bos birakilmis slot varsa uyar, kaydetme.
                for (slotIndex in 0 until NotificationMacroStore.SLOT_COUNT) {
                    val label = labelInputs[slotIndex].text.toString().trim()
                    val steps = slotStepEditors[slotIndex].mapNotNull { it.read() }
                    if (steps.isNotEmpty() && label.isBlank()) {
                        showToast("${slotIndex + 1}. buton icin bir isim gir (adimlar tanimli ama isim bos).")
                        labelInputs[slotIndex].requestFocus()
                        return@setOnClickListener
                    }
                    if (label.isNotBlank() && steps.isEmpty()) {
                        showToast("${slotIndex + 1}. butona en az bir adim ekle (isim var ama adim yok).")
                        return@setOnClickListener
                    }
                }

                val newMacros = mutableListOf<NotificationMacro?>()
                for (slotIndex in 0 until NotificationMacroStore.SLOT_COUNT) {
                    val label = labelInputs[slotIndex].text.toString().trim()
                    val steps = slotStepEditors[slotIndex].mapNotNull { it.read() }
                    if (label.isNotBlank() && steps.isNotEmpty()) {
                        newMacros.add(NotificationMacro(label, steps))
                    } else {
                        newMacros.add(null)
                    }
                }
                NotificationMacroStore.save(store, newMacros)
                refreshNotificationMacroSummary()
                showToast("Bildirim butonlari kaydedildi.")
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun refreshNotificationMacroSummary() {
        val macros = NotificationMacroStore.load(store)
        val configured = macros.filterNotNull().filter { it.isUsable }
        binding.notificationButtonsSummaryText.text = if (configured.isEmpty()) {
            "Henuz ozel buton tanimlanmadi."
        } else {
            configured.joinToString("\n") { macro ->
                "• ${macro.label}: ${macro.steps.count { it.commandType.isNotBlank() }} adim"
            }
        }
    }

    // endregion

    private data class ShortcutItem(
        val id: String,
        val title: String,
        val type: String,
        val target: String,
        val arguments: String,
        val iconBase64: String?,
        val iconKind: String?,
        val accentId: String,
        val hotkeyKeys: List<String>,
    )

    private data class ShortcutAccentOption(
        val id: String,
        val label: String,
        val fillColorRes: Int,
        val strokeColorRes: Int,
    )

    private data class HotkeyKeyOption(
        val id: String,
        val label: String,
        val isModifier: Boolean = false,
    )

    private data class ShortcutTypeOption(
        val id: String,
        val label: String,
        val targetHint: String,
        val helperText: String,
        val supportsArguments: Boolean,
        val pickerMode: ShortcutPickerMode?,
    )

    private enum class ShortcutPickerMode {
        APPLICATION,
        INSTALLED_APP,
        FOLDER,
    }

    private data class RemoteCommandResult(
        val commandType: String,
        val status: String,
        val success: Boolean,
        val error: String?,
        val payload: JSONObject,
    )
}




