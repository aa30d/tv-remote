package ir.smartremote.app;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ir.smartremote.app.ir.IrManager;

@OptIn(markerClass = UnstableApi.class)
public class MainActivity extends AppCompatActivity implements ChannelAdapter.Listener {
    private static final String TAG = "MainActivity";
    private static final String PREFS_NAME = "smart_remote_native_prefs";
    private static final String KEY_CHANNEL_CODES = "channel_codes_json";
    private static final String KEY_DEFAULT_QUALITY = "default_stream_quality";
    private static final String KEY_TV_FOCUS_MODE = "tv_focus_mode"; // auto | on | off
    private static final String KEY_FRAME_SOURCE = "frame_source"; // telewebion | sepehr | sepehr_preview
    private static final String KEY_EPG_SOURCE = "epg_source"; // iribtv | sepehr
    private static final String KEY_EPG_MIN_DURATION_MIN = "epg_min_duration_min"; // 0,5,10,15,30,60
    private static final String KEY_FOLLOW_MIN_DURATION_MIN = "follow_min_duration_min"; // default 5
    private static final String KEY_SHOW_NEXT_PROGRAM = "show_next_program";
    private static final String KEY_EPG_SHOW_ENDED = "epg_show_ended"; // default: hide ended programs
    private static final String KEY_FOLLOW_SHOW_ENDED = "follow_show_ended"; // default: hide ended airings
    private static final String KEY_REMOTE_SIDE = "remote_bar_side"; // right | left
    private static final String KEY_REMOTE_DOCK = "remote_bar_edge"; // L | R | T | B
    private static final String KEY_REMOTE_ALONG = "remote_bar_along";

    public static final String QUALITY_ADAPTIVE = "adaptive";
    public static final String QUALITY_HIGHEST = "highest";
    public static final String QUALITY_LOWEST = "lowest";

    private static final String STREAM_UA = "Mozilla/5.0 (Android 12; Mobile; rv:161.0) Gecko/161.0 Firefox/161.0";
    private static final long EPG_TICK_INTERVAL_MS = 5_000L;
    private static final long IMAGE_EXPIRY_CHECK_INTERVAL_MS = 60_000L;
    private long lastImageExpiryCheckMs = 0L;

    private SharedPreferences prefs;
    private IrManager irManager;
    private SepehrApiClient sepehrApi;
    private ImageCacheManager imageCache;
    private FrameExtractor frameExtractor;
    private EpgManager epgManager;
    private FollowedProgramManager followedPrograms;
    private static final String TOAST_TAG = "sheet_toast_chip";
    private final java.util.List<java.lang.ref.WeakReference<BottomSheetDialog>> openSheets =
            new java.util.ArrayList<>();
    private final ExecutorService bgPool = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // Channel state (keyed by Sepehr UID)
    private final List<ChannelItem> channels = new ArrayList<>();
    private final Map<String, String> savedCodes = new HashMap<>();
    private ChannelAdapter channelAdapter;
    private boolean isRefreshing = false;
    private boolean isCapturingFrames = false;
    private boolean isFetchingAllEpg = false;
    private String frameProgressText = null;
    private String epgBatchProgressText = null;
    private String frameSource = ImageCacheManager.MODE_TELEWEBION;
    private String epgSource = EpgManager.SOURCE_IRIB;
    private int epgMinDurationMinutes = 0;
    private int followMinDurationMinutes = 5;
    private boolean showNextProgram = true;
    private boolean epgShowEnded = false;
    private boolean followShowEnded = false;
    private int remoteBarEdge = CornerDraggableBar.EDGE_RIGHT;
    private boolean remoteBarHorizontal = false;
    private float remoteBarAlongFraction = 0.78f; // 0..1 along the chosen edge

    // Followed-programs section inside the settings sheet (null while sheet is closed)
    private LinearLayout containerFollowedAirings;
    private LinearLayout containerFollowedRules;
    private TextView txtFollowedAiringsEmpty;
    private TextView txtFollowedRulesEmpty;

    // Header UI
    private ImageButton btnRefresh;
    private ImageButton btnCaptureFrames;
    private View btnHeaderSettings;
    private ImageButton btnFetchAllEpg;
    private TextView txtHeaderProgress;
    private ObjectAnimator refreshSpinAnimator;

    // Player UI & ExoPlayer state
    private FrameLayout stickyPlayerSlot;
    private FrameLayout playerAspectBox;
    private FrameLayout fullscreenContainer;
    private PlayerView exoPlayerView;
    private View playerLoadingOverlay;
    private View playerErrorOverlay;
    private TextView txtPlayerError;
    private TextView txtPlayerTitle;
    private ImageButton btnPlayerCenterPlay;
    private ImageButton btnPlayerPlayPause;
    private ImageButton btnPlayerMute;
    private ImageButton btnPlayerFullscreen;
    private TextView btnPlayerQuality;
    private View playerControlsBar;

    private ExoPlayer exoPlayer;
    private DefaultTrackSelector trackSelector;
    private boolean isPlayerOpen = false;
    private boolean isFullscreen = false;
    private boolean isMuted = false;
    private boolean controlsVisible = true;
    private int currentChannelIndex = -1;
    private String currentStreamSource = "telewebion";
    private String currentStreamUrl = "";
    private String defaultQualityMode = QUALITY_ADAPTIVE;
    private boolean appliedDefaultQualityForCurrentStream = false;
    private String manualQualityLabel = null; // null = using default / adaptive

    // Remote Overlay UI (vertical corner bar + expandable side panel)
    private CornerDraggableBar remoteBottomBar;
    private View remotePanelWrapper;
    private ViewPager2 remoteViewPager;
    private View dotPage1;
    private View dotPage2;
    private View dotPage3;
    private View dotPage4;
    private View irLedDot;
    private boolean isRemotePanelOpen = false;
    private boolean reopenPanelAfterDrag = false;

    // Toast UI
    private View toastChip;
    private ImageView toastIcon;
    private TextView toastText;
    private Runnable hideToastRunnable;
    private Runnable hideControlsRunnable;

    private final Runnable epgTickRunnable = new Runnable() {
        @Override
        public void run() {
            applyEpgToMainList(true);
            mainHandler.postDelayed(this, EPG_TICK_INTERVAL_MS);
        }
    };

    // File import/export launchers (SAF) & notification permission launcher
    private String pendingExportJson = null;
    private EditCodesCallback activeEditCodesCallback = null;
    private Runnable pendingReminderAction = null;

    private interface EditCodesCallback {
        void onCodesImported(Map<String, String> imported);
    }

    private interface EpgDisplayCallback {
        void show(ChannelSchedule schedule);
    }

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted && pendingReminderAction != null) {
                    pendingReminderAction.run();
                } else if (!granted) {
                    showToast("برای یادآوری پخش، مجوز نمایش اعلان لازم است", false);
                }
                pendingReminderAction = null;
            });

    private final ActivityResultLauncher<Intent> exportLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && pendingExportJson != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) {
                                os.write(pendingExportJson.getBytes(StandardCharsets.UTF_8));
                                showToast("فایل کد کانال‌ها با موفقیت ذخیره شد", true);
                            }
                        } catch (Exception e) {
                            showToast("خطا در ذخیره فایل", false);
                        }
                    }
                }
                pendingExportJson = null;
            });

    private final ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        try (InputStream is = getContentResolver().openInputStream(uri)) {
                            if (is != null) {
                                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                byte[] buf = new byte[4096];
                                int n;
                                while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
                                JSONObject obj = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                                Map<String, String> imported = new HashMap<>();
                                Iterator<String> keys = obj.keys();
                                while (keys.hasNext()) {
                                    String k = keys.next();
                                    imported.put(k, obj.optString(k, ""));
                                }
                                if (activeEditCodesCallback != null) {
                                    activeEditCodesCallback.onCodesImported(imported);
                                }
                                showToast("کدها از فایل وارد شدند (برای ثبت ذخیره کنید)", true);
                            }
                        } catch (Exception e) {
                            showToast("فرمت فایل انتخابی معتبر نیست", false);
                        }
                    }
                }
            });

    /** Ringtone picker result for the reminder notification sound. */
    private final ActivityResultLauncher<Intent> notifySoundLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) return;
                Uri picked = result.getData().getParcelableExtra(
                        android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                if (picked == null) {
                    EpgReminderManager.setSoundUri(this, EpgReminderManager.SOUND_SILENT);
                } else if (picked.equals(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)) {
                    EpgReminderManager.setSoundUri(this, EpgReminderManager.SOUND_DEFAULT);
                } else {
                    EpgReminderManager.setSoundUri(this, picked.toString());
                }
                EpgReminderReceiver.ensureNotificationChannel(this);
                showToast("صدای اعلان به‌روزرسانی شد", true);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        defaultQualityMode = prefs.getString(KEY_DEFAULT_QUALITY, QUALITY_ADAPTIVE);
        frameSource = prefs.getString(KEY_FRAME_SOURCE, ImageCacheManager.MODE_TELEWEBION);
        epgSource = prefs.getString(KEY_EPG_SOURCE, EpgManager.SOURCE_IRIB);
        epgMinDurationMinutes = prefs.getInt(KEY_EPG_MIN_DURATION_MIN, 0);
        followMinDurationMinutes = prefs.getInt(KEY_FOLLOW_MIN_DURATION_MIN, 5);
        showNextProgram = prefs.getBoolean(KEY_SHOW_NEXT_PROGRAM, true);
        epgShowEnded = prefs.getBoolean(KEY_EPG_SHOW_ENDED, false);
        followShowEnded = prefs.getBoolean(KEY_FOLLOW_SHOW_ENDED, false);
        remoteBarEdge = parseEdge(prefs.getString(KEY_REMOTE_DOCK, "R"));
        remoteBarHorizontal = remoteBarEdge == CornerDraggableBar.EDGE_TOP
                || remoteBarEdge == CornerDraggableBar.EDGE_BOTTOM;
        remoteBarAlongFraction = prefs.getFloat(KEY_REMOTE_ALONG, 0.78f);
        loadSavedCodes();

        EpgReminderReceiver.ensureNotificationChannel(this);
        EpgReminderManager.rescheduleAllPending(this);

        irManager = new IrManager(this);
        sepehrApi = new SepehrApiClient(this);
        imageCache = new ImageCacheManager(this);
        imageCache.setImageMode(frameSource);
        frameExtractor = new FrameExtractor(this, imageCache);
        epgManager = new EpgManager(this, sepehrApi);
        followedPrograms = new FollowedProgramManager(this);

        bindViews();
        setupHeaderButtons();
        setupIrCallbacks();
        setupRemoteOverlay();
        setupPlayer();
        setupChannelsGrid();
        applyTvFocusMode();

        // Load cached/seed channels immediately, apply any valid cached schedules, then refresh in background
        String cachedJson = sepehrApi.getCachedOrSeedChannelsJson();
        List<ChannelItem> initial = SepehrApiClient.parseChannels(cachedJson, savedCodes, false);
        channels.clear();
        channels.addAll(initial);
        epgManager.applySchedulesToChannels(channels, epgMinDurationMinutes);
        channelAdapter.setShowNextProgram(showNextProgram);
        channelAdapter.setChannels(channels);
        syncHeaderState();

        refreshChannelsFromApi(false, true);

        // TV (D-Pad): start with focus inside the channels grid so arrow keys
        // navigate immediately without any touch.
        if (resolveTvFocusEnabled()) {
            getWindow().getDecorView().post(() -> {
                View rv = findViewById(R.id.channelsRecycler);
                if (rv != null) rv.requestFocus();
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyEpgToMainList(true);
        scheduleFollowedReminders();
        mainHandler.removeCallbacks(epgTickRunnable);
        mainHandler.postDelayed(epgTickRunnable, EPG_TICK_INTERVAL_MS);
        handleOpenChannelIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenChannelIntent(intent);
    }

    /** Opens the channel requested by a reminder notification tap. */
    private void handleOpenChannelIntent(Intent intent) {
        if (intent == null) return;
        String uid = intent.getStringExtra(EpgReminderReceiver.EXTRA_OPEN_CHANNEL_UID);
        if (uid == null || uid.isEmpty()) return;
        intent.removeExtra(EpgReminderReceiver.EXTRA_OPEN_CHANNEL_UID);
        int index = -1;
        for (int i = 0; i < channels.size(); i++) {
            if (uid.equals(channels.get(i).uid)) {
                index = i;
                break;
            }
        }
        if (index < 0) return;
        ChannelItem channel = channels.get(index);
        RecyclerView rv = findViewById(R.id.channelsRecycler);
        if (rv != null && rv.getLayoutManager() instanceof GridLayoutManager) {
            ((GridLayoutManager) rv.getLayoutManager()).scrollToPositionWithOffset(index, dp(8));
        }
        openEpgSheet(channel);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(epgTickRunnable);
    }

    private void bindViews() {
        btnRefresh = findViewById(R.id.btnRefresh);
        btnCaptureFrames = findViewById(R.id.btnCaptureFrames);
        btnHeaderSettings = findViewById(R.id.btnHeaderSettings);
        btnFetchAllEpg = findViewById(R.id.btnFetchAllEpg);
        txtHeaderProgress = findViewById(R.id.txtHeaderProgress);

        stickyPlayerSlot = findViewById(R.id.stickyPlayerSlot);
        playerAspectBox = findViewById(R.id.playerAspectBox);
        fullscreenContainer = findViewById(R.id.fullscreenContainer);
        exoPlayerView = findViewById(R.id.exoPlayerView);
        playerLoadingOverlay = findViewById(R.id.playerLoadingOverlay);
        playerErrorOverlay = findViewById(R.id.playerErrorOverlay);
        txtPlayerError = findViewById(R.id.txtPlayerError);
        txtPlayerTitle = findViewById(R.id.txtPlayerTitle);
        btnPlayerCenterPlay = findViewById(R.id.btnPlayerCenterPlay);
        btnPlayerPlayPause = findViewById(R.id.btnPlayerPlayPause);
        btnPlayerMute = findViewById(R.id.btnPlayerMute);
        btnPlayerFullscreen = findViewById(R.id.btnPlayerFullscreen);
        btnPlayerQuality = findViewById(R.id.btnPlayerQuality);
        playerControlsBar = findViewById(R.id.playerControlsBar);

        remoteBottomBar = findViewById(R.id.remoteBottomBar);
        remotePanelWrapper = findViewById(R.id.remotePanelWrapper);
        remoteViewPager = findViewById(R.id.remoteViewPager);
        dotPage1 = findViewById(R.id.dotPage1);
        dotPage2 = findViewById(R.id.dotPage2);
        dotPage3 = findViewById(R.id.dotPage3);
        dotPage4 = findViewById(R.id.dotPage4);
        irLedDot = findViewById(R.id.irLedDot);

        toastChip = findViewById(R.id.toastChip);
        toastIcon = findViewById(R.id.toastIcon);
        toastText = findViewById(R.id.toastText);

        // Make portrait player box true 16:9 height based on screen width
        playerAspectBox.post(() -> {
            if (!isFullscreen) {
                int w = getResources().getDisplayMetrics().widthPixels;
                int h = Math.round(w * 9f / 16f);
                ViewGroup.LayoutParams lp = playerAspectBox.getLayoutParams();
                if (lp.height != h) {
                    lp.height = h;
                    playerAspectBox.setLayoutParams(lp);
                }
            }
        });
    }

    private void setupHeaderButtons() {

        findViewById(R.id.btnHeaderFollowed).setOnClickListener(v -> openFollowedProgramsSheet());
        TooltipCompat.setTooltipText(findViewById(R.id.btnHeaderFollowed), "برنامه‌های دنبال‌شده");
        btnRefresh.setOnClickListener(v -> onRefreshClicked());
        btnCaptureFrames.setOnClickListener(v -> onCaptureFramesClicked());
        btnHeaderSettings.setOnClickListener(v -> openSettingsSheet());
        btnFetchAllEpg.setOnClickListener(v -> onFetchAllEpgClicked());
        TooltipCompat.setTooltipText(btnFetchAllEpg, "دریافت جدول پخش همه شبکه‌ها");

        TooltipCompat.setTooltipText(btnRefresh, "به روز رسانی");
        TooltipCompat.setTooltipText(btnHeaderSettings, "تنظیمات");
    }

    private void configureDialogFocus(View view) {
        stripTouchFocusMode(view);
        if (!resolveTvFocusEnabled()) clearFocusRings(view);
    }

    /**
     * Ensures buttons/chips inside dialogs never steal the first touch as focus acquisition
     * (fixing two-tap bugs) while leaving EditText touch-focus intact.
     */
    static void stripTouchFocusMode(View view) {
        if (!(view instanceof EditText) && view.isFocusableInTouchMode()) {
            view.setFocusableInTouchMode(false);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                stripTouchFocusMode(group.getChildAt(i));
            }
        }
    }

    static void clearFocusRings(View view) {
        if (view.getId() == R.id.dialArea) {
            view.setBackgroundResource(android.R.color.transparent);
        } else if (view.isFocusable()) {
            view.setForeground(null);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                clearFocusRings(group.getChildAt(i));
            }
        }
    }

    // ==================== TV FOCUS MODE (D-PAD) ====================

    private boolean isTvDevice() {
        try {
            if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true;
        } catch (Exception ignored) {
        }
        try {
            int modeType = getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK;
            if (modeType == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean resolveTvFocusEnabled() {
        if (!isTvDevice()) return false;
        String mode = prefs.getString(KEY_TV_FOCUS_MODE, "auto");
        if ("on".equals(mode)) return true;
        if ("off".equals(mode)) return false;
        return true;
    }

    private void applyTvFocusMode() {
        boolean enabled = resolveTvFocusEnabled();
        View root = findViewById(R.id.rootContainer);
        if (root instanceof ViewGroup) {
            ((ViewGroup) root).setDescendantFocusability(enabled
                    ? ViewGroup.FOCUS_AFTER_DESCENDANTS
                    : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            stripTouchFocusMode(root);
            if (!isTvDevice()) clearFocusRings(root);
        }
        if (!enabled && getCurrentFocus() != null) {
            getCurrentFocus().clearFocus();
        }
    }

    private void setTvFocusMode(String mode) {
        prefs.edit().putString(KEY_TV_FOCUS_MODE, mode).apply();
        applyTvFocusMode();
    }

    // ==================== IMAGE SOURCE & EPG SETTINGS ====================

    private void setFrameSource(String source) {
        frameSource = source;
        prefs.edit().putString(KEY_FRAME_SOURCE, source).apply();
        imageCache.setImageMode(source);
        syncHeaderState();
        if (channelAdapter != null) {
            channelAdapter.notifyDataSetChanged();
        }

        String label;
        if (ImageCacheManager.MODE_SEPEHR.equals(source)) {
            label = "فریم اول سپهر";
        } else if (ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(source)) {
            label = "تصویر پیش‌نمایش سپهر";
        } else {
            label = "فریم اول تلوبیون";
        }
        showToast("منبع تصویر شبکه‌ها: " + label, true);
    }

    private void setEpgSource(String source) {
        epgSource = EpgManager.SOURCE_SEPEHR.equals(source) ? EpgManager.SOURCE_SEPEHR : EpgManager.SOURCE_IRIB;
        prefs.edit().putString(KEY_EPG_SOURCE, epgSource).apply();
        showToast("منبع جدول پخش: " + (EpgManager.SOURCE_SEPEHR.equals(epgSource) ? "سپهر" : "پایگاه صداوسیما"), true);
    }

    private void applyOptionButtonStyle(TextView btn, boolean selected) {
        btn.setBackgroundResource(selected ? R.drawable.bg_sheet_btn_cyan : R.drawable.bg_sheet_btn_white);
        btn.setTextColor(selected ? 0xFFFFFFFF : 0xFF1F2937);
    }

    private void setShowNextProgram(boolean show) {
        showNextProgram = show;
        prefs.edit().putBoolean(KEY_SHOW_NEXT_PROGRAM, show).apply();
        if (channelAdapter != null) {
            channelAdapter.setShowNextProgram(show);
        }
    }

    private void setEpgMinDuration(int minutes) {
        epgMinDurationMinutes = minutes;
        prefs.edit().putInt(KEY_EPG_MIN_DURATION_MIN, minutes).apply();
        applyEpgToMainList(true);
        syncHeaderState();
    }

    private String getEpgMinDurationLabel() {
        if (epgMinDurationMinutes <= 0) return "غیرفعال (نمایش همه)";
        return "حذف کوتاه‌تر از " + epgMinDurationMinutes + " دقیقه";
    }

    private void applyEpgToMainList(boolean notifyAdapter) {
        if (epgManager == null) return;
        boolean purged = epgManager.purgeExpired();
        boolean changed = epgManager.applySchedulesToChannels(channels, epgMinDurationMinutes);
        if (notifyAdapter && (changed || purged) && channelAdapter != null) {
            channelAdapter.notifyEpgUpdated();
        }
        maybeExpireImages(purged);
    }

    /** Runs the image-cache expiry at most once a minute, driven by the EPG tick. */
    private void maybeExpireImages(boolean schedulePurged) {
        long now = System.currentTimeMillis();
        if (!schedulePurged && now - lastImageExpiryCheckMs < IMAGE_EXPIRY_CHECK_INTERVAL_MS) {
            return;
        }
        lastImageExpiryCheckMs = now;
        if (imageCache == null) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (ChannelItem ch : channels) {
            ChannelSchedule sched = epgManager.getValidSchedule(ch.uid);
            if (sched == null) continue;
            long lastEnd = sched.getLastProgramEndMs();
            if (lastEnd > 0 && now > lastEnd) {
                // Every program of that schedule has finished: the captured
                // frame is out of date, drop it so it is re-fetched.
                imageCache.expireChannelImages(ch.uid);
            } else {
                keep.add(ch.uid);
            }
        }
        // No schedule at all -> images older than one hour are discarded.
        imageCache.expireStaleImages(keep);
    }

    // ==================== FOLLOWED PROGRAMS SHEET (separate drawer) ====================

    private void openFollowedProgramsSheet() {
        final BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_follow_manage, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        View scroll = view.findViewById(R.id.followManageScroll);
        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.60f);
        ViewGroup.LayoutParams scrollLp = scroll.getLayoutParams();
        scrollLp.height = maxH;
        scroll.setLayoutParams(scrollLp);

        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet == null) return;
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
            behavior.setSkipCollapsed(true);
            behavior.setFitToContents(true);
            behavior.setDraggable(false);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        });

        containerFollowedAirings = view.findViewById(R.id.containerFollowedAirings);
        txtFollowedAiringsEmpty = view.findViewById(R.id.txtFollowedAiringsEmpty);

        TextView subtitle = view.findViewById(R.id.txtFollowManageSubtitle);
        subtitle.setText("حداقل مدت: " + (followMinDurationMinutes == 0
                ? "بدون محدودیت" : followMinDurationMinutes + " دقیقه")
                + " • تکرارهای زیر ۳۰ دقیقه ادغام می‌شوند");

        view.findViewById(R.id.btnCloseFollowManage).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btnFollowManageAdd).setOnClickListener(v ->
                openFollowProgramDialog(null, null));
        view.findViewById(R.id.btnFollowManageRules).setOnClickListener(v -> {
            dialog.dismiss();
            openFollowedRulesSheet();
        });

        // «تمام‌شده‌ها» — today's ended airings are hidden unless toggled on.
        final TextView btnShowEnded = view.findViewById(R.id.btnFollowShowEnded);
        styleFilterChip(btnShowEnded, followShowEnded);
        btnShowEnded.setOnClickListener(v -> {
            followShowEnded = !followShowEnded;
            prefs.edit().putBoolean(KEY_FOLLOW_SHOW_ENDED, followShowEnded).apply();
            styleFilterChip(btnShowEnded, followShowEnded);
            renderFollowedAirings();
        });

        refreshFollowedSections();
        dialog.setOnDismissListener(d -> {
            containerFollowedAirings = null;
            txtFollowedAiringsEmpty = null;
        });
        dialog.show();
    }

    /** Rules live in their own drawer (the airings drawer only lists today's broadcasts). */
    private void openFollowedRulesSheet() {
        final BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_follow_rules, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        View scroll = view.findViewById(R.id.followRulesScroll);
        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.60f);
        ViewGroup.LayoutParams scrollLp = scroll.getLayoutParams();
        scrollLp.height = maxH;
        scroll.setLayoutParams(scrollLp);

        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet == null) return;
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
            behavior.setSkipCollapsed(true);
            behavior.setFitToContents(true);
            behavior.setDraggable(false);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        });

        containerFollowedRules = view.findViewById(R.id.containerFollowedRules);
        txtFollowedRulesEmpty = view.findViewById(R.id.txtFollowedRulesEmpty);

        view.findViewById(R.id.btnCloseFollowRules).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btnFollowRulesAdd).setOnClickListener(v ->
                openFollowProgramDialog(null, null));

        refreshFollowedSections();
        dialog.setOnDismissListener(d -> {
            containerFollowedRules = null;
            txtFollowedRulesEmpty = null;
        });
        dialog.show();
    }

    // ==================== DEDICATED SETTINGS BOTTOM SHEET ====================

    private void openSettingsSheet() {
        final BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_settings, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        // Keep the sheet anchored at the bottom: cap the scroll area before it is shown
        // so the dialog never grows to a full-screen panel that looks like it opened at the top.
        View scrollView = view.findViewById(R.id.settingsScrollView);
        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
        ViewGroup.LayoutParams scrollLp = scrollView.getLayoutParams();
        scrollLp.height = maxH;
        scrollView.setLayoutParams(scrollLp);

        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet == null) return;
            // Leave a gap above the sheet so it clearly slides up from the bottom.
            ViewGroup.LayoutParams lp = bottomSheet.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            bottomSheet.setLayoutParams(lp);
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
            behavior.setSkipCollapsed(true);
            behavior.setFitToContents(true);
            behavior.setDraggable(false);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        });

        view.findViewById(R.id.btnCloseSettingsSheet).setOnClickListener(v -> dialog.dismiss());

        // ---- Followed programs are managed from the bookmark button on the floating bar ----
        view.findViewById(R.id.btnSettingsBattery).setOnClickListener(v -> openBatteryOptimizationSettings());

        TextView btnEditCodes = view.findViewById(R.id.btnSettingsEditCodes);
        TextView btnTvModel = view.findViewById(R.id.btnSettingsTvModel);
        TextView btnDefQuality = view.findViewById(R.id.btnSettingsDefaultQuality);

        TextView btnFrameTw = view.findViewById(R.id.btnSettingsFrameTelewebion);
        TextView btnFrameSp = view.findViewById(R.id.btnSettingsFrameSepehr);
        TextView btnFrameSpPrev = view.findViewById(R.id.btnSettingsFrameSepehrPreview);

        TextView btnEpgIrib = view.findViewById(R.id.btnSettingsEpgIrib);
        TextView btnEpgSepehr = view.findViewById(R.id.btnSettingsEpgSepehr);

        TextView followDur0 = view.findViewById(R.id.chipFollowDur0);
        TextView followDur2 = view.findViewById(R.id.chipFollowDur2);
        TextView followDur5 = view.findViewById(R.id.chipFollowDur5);
        TextView followDur10 = view.findViewById(R.id.chipFollowDur10);

        TextView chipLead0 = view.findViewById(R.id.chipLead0);
        TextView chipLead1 = view.findViewById(R.id.chipLead1);
        TextView chipLead5 = view.findViewById(R.id.chipLead5);
        TextView chipLead10 = view.findViewById(R.id.chipLead10);
        TextView btnNotifySound = view.findViewById(R.id.btnSettingsNotifySound);
        CheckBox chkNotifyTts = view.findViewById(R.id.chkSettingsNotifyTts);

        TextView chip0 = view.findViewById(R.id.chipSettingsDur0);
        TextView chip5 = view.findViewById(R.id.chipSettingsDur5);
        TextView chip10 = view.findViewById(R.id.chipSettingsDur10);
        TextView chip15 = view.findViewById(R.id.chipSettingsDur15);
        TextView chip30 = view.findViewById(R.id.chipSettingsDur30);
        TextView chip60 = view.findViewById(R.id.chipSettingsDur60);

        CheckBox chkNext = view.findViewById(R.id.chkSettingsShowNextProgram);
        CheckBox chkTvFocus = view.findViewById(R.id.chkSettingsTvFocus);

        final Runnable syncSheet = () -> {
            btnTvModel.setText("مدل تلویزیون: " + irManager.getSelectedBrand());
            btnDefQuality.setText("کیفیت پیش‌فرض پخش: " + getDefaultQualityDisplayName());

            applyOptionButtonStyle(btnFrameTw, ImageCacheManager.MODE_TELEWEBION.equals(frameSource));
            applyOptionButtonStyle(btnFrameSp, ImageCacheManager.MODE_SEPEHR.equals(frameSource));
            applyOptionButtonStyle(btnFrameSpPrev, ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(frameSource));

            boolean irib = EpgManager.SOURCE_IRIB.equals(epgSource);
            applyOptionButtonStyle(btnEpgIrib, irib);
            applyOptionButtonStyle(btnEpgSepehr, !irib);

            styleFilterChip(chip0, epgMinDurationMinutes == 0);
            styleFilterChip(chip5, epgMinDurationMinutes == 5);
            styleFilterChip(chip10, epgMinDurationMinutes == 10);
            styleFilterChip(chip15, epgMinDurationMinutes == 15);
            styleFilterChip(chip30, epgMinDurationMinutes == 30);
            styleFilterChip(chip60, epgMinDurationMinutes == 60);

            styleFilterChip(followDur0, followMinDurationMinutes == 0);
            styleFilterChip(followDur2, followMinDurationMinutes == 2);
            styleFilterChip(followDur5, followMinDurationMinutes == 5);
            styleFilterChip(followDur10, followMinDurationMinutes == 10);

            int lead = EpgReminderManager.getLeadMinutes(this);
            styleFilterChip(chipLead0, lead == 0);
            styleFilterChip(chipLead1, lead == 1);
            styleFilterChip(chipLead5, lead == 5);
            styleFilterChip(chipLead10, lead == 10);

            String sound = EpgReminderManager.getSoundUri(this);
            String soundLabel;
            if (EpgReminderManager.SOUND_SILENT.equals(sound)) {
                soundLabel = "بی‌صدا";
            } else if (EpgReminderManager.SOUND_DEFAULT.equals(sound)) {
                soundLabel = "پیش‌فرض";
            } else {
                soundLabel = "انتخاب‌شده";
            }
            btnNotifySound.setText("صدای اعلان: " + soundLabel);
            chkNotifyTts.setChecked(EpgReminderManager.isTtsEnabled(this));

            chkNext.setChecked(showNextProgram);
            chkTvFocus.setVisibility(isTvDevice() ? View.VISIBLE : View.GONE);
            chkTvFocus.setChecked(resolveTvFocusEnabled());
        };

        btnEditCodes.setOnClickListener(v -> {
            dialog.dismiss();
            openEditCodesSheet();
        });
        btnTvModel.setOnClickListener(v -> {
            dialog.dismiss();
            openTvModelSheet();
        });
        btnDefQuality.setOnClickListener(v -> {
            dialog.dismiss();
            openDefaultQualitySheet();
        });

        btnFrameTw.setOnClickListener(v -> {
            setFrameSource(ImageCacheManager.MODE_TELEWEBION);
            syncSheet.run();
        });
        btnFrameSp.setOnClickListener(v -> {
            setFrameSource(ImageCacheManager.MODE_SEPEHR);
            syncSheet.run();
        });
        btnFrameSpPrev.setOnClickListener(v -> {
            setFrameSource(ImageCacheManager.MODE_SEPEHR_PREVIEW);
            syncSheet.run();
        });

        btnEpgIrib.setOnClickListener(v -> {
            setEpgSource(EpgManager.SOURCE_IRIB);
            syncSheet.run();
        });
        btnEpgSepehr.setOnClickListener(v -> {
            setEpgSource(EpgManager.SOURCE_SEPEHR);
            syncSheet.run();
        });

        View.OnClickListener leadClick = v -> {
            int minutes = 0;
            int id = v.getId();
            if (id == R.id.chipLead1) minutes = 1;
            else if (id == R.id.chipLead5) minutes = 5;
            else if (id == R.id.chipLead10) minutes = 10;
            EpgReminderManager.setLeadMinutes(this, minutes);
            EpgReminderManager.rescheduleAllPending(this);
            scheduleFollowedReminders();
            syncSheet.run();
        };
        chipLead0.setOnClickListener(leadClick);
        chipLead1.setOnClickListener(leadClick);
        chipLead5.setOnClickListener(leadClick);
        chipLead10.setOnClickListener(leadClick);

        btnNotifySound.setOnClickListener(v -> openNotificationSoundPicker());
        chkNotifyTts.setOnCheckedChangeListener((buttonView, isChecked) -> {
            EpgReminderManager.setTtsEnabled(this, isChecked);
            EpgReminderReceiver.ensureNotificationChannel(this);
            scheduleFollowedReminders();
            syncSheet.run();
            showToast(isChecked ? "نام برنامه با TTS خوانده می‌شود" : "خواندن نام برنامه غیرفعال شد", true);
        });

        View.OnClickListener followDurClick = v -> {
            int mins = 5;
            int id = v.getId();
            if (id == R.id.chipFollowDur0) mins = 0;
            else if (id == R.id.chipFollowDur2) mins = 2;
            else if (id == R.id.chipFollowDur5) mins = 5;
            else if (id == R.id.chipFollowDur10) mins = 10;
            followMinDurationMinutes = mins;
            prefs.edit().putInt(KEY_FOLLOW_MIN_DURATION_MIN, mins).apply();
            syncSheet.run();
            scheduleFollowedReminders();
        };
        followDur0.setOnClickListener(followDurClick);
        followDur2.setOnClickListener(followDurClick);
        followDur5.setOnClickListener(followDurClick);
        followDur10.setOnClickListener(followDurClick);

        View.OnClickListener durClick = v -> {
            int mins = 0;
            int id = v.getId();
            if (id == R.id.chipSettingsDur5) mins = 5;
            else if (id == R.id.chipSettingsDur10) mins = 10;
            else if (id == R.id.chipSettingsDur15) mins = 15;
            else if (id == R.id.chipSettingsDur30) mins = 30;
            else if (id == R.id.chipSettingsDur60) mins = 60;
            setEpgMinDuration(mins);
            syncSheet.run();
            showToast("فیلتر جدول پخش: " + getEpgMinDurationLabel(), true);
        };
        chip0.setOnClickListener(durClick);
        chip5.setOnClickListener(durClick);
        chip10.setOnClickListener(durClick);
        chip15.setOnClickListener(durClick);
        chip30.setOnClickListener(durClick);
        chip60.setOnClickListener(durClick);

        chkNext.setOnCheckedChangeListener((buttonView, isChecked) -> setShowNextProgram(isChecked));
        chkTvFocus.setOnCheckedChangeListener((buttonView, isChecked) ->
                setTvFocusMode(isChecked ? "on" : "off"));

        syncSheet.run();
        dialog.show();
        if (resolveTvFocusEnabled()) {
            btnEditCodes.post(btnEditCodes::requestFocus);
        }
    }

    // ==================== IR & VERTICAL CORNER REMOTE BAR ====================

    private void setupIrCallbacks() {
        irManager.setFeedbackListener(new IrManager.IrFeedbackListener() {
            @Override
            public void onIrTransmitted() {
                mainHandler.post(() -> flashIrLed());
            }

            @Override
            public void onIrError(String message) {
                mainHandler.post(() -> showToast(message, false));
            }
        });
    }

    private void flashIrLed() {
        irLedDot.animate().cancel();
        irLedDot.setAlpha(1f);
        irLedDot.animate().alpha(0f).setDuration(240).start();
    }

    private void setupRemoteOverlay() {
        ImageButton btnMenu = findViewById(R.id.btnRemoteMenu);
        ImageButton btnVolDown = findViewById(R.id.btnRemoteVolDown);
        ImageButton btnVolUp = findViewById(R.id.btnRemoteVolUp);
        ImageButton btnPower = findViewById(R.id.btnRemotePower);
        ImageButton btnMute = findViewById(R.id.btnRemoteMute);
        ImageButton btnChUp = findViewById(R.id.btnRemoteChUp);
        ImageButton btnChDown = findViewById(R.id.btnRemoteChDown);

        btnMenu.setOnClickListener(v -> toggleRemotePanel());
        btnVolDown.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_VOL_DOWN, true));
        btnVolUp.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_VOL_UP, true));
        btnPower.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_POWER, false));
        btnVolDown.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_VOL_DOWN));
        btnVolUp.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_VOL_UP));
        btnPower.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_POWER));

        btnMute.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_MUTE, false));
        btnMute.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_MUTE));

        btnChUp.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_CH_UP, true));
        btnChDown.setOnTouchListener(irManager.createButtonTouchListener(IrManager.ID_CH_DOWN, true));
        btnChUp.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_CH_UP));
        btnChDown.setOnClickListener(v -> irManager.sendButtonOnce(IrManager.ID_CH_DOWN));

        remoteBottomBar.setEdgeMarginPx(dp(10));
        remoteBottomBar.setDragListener(new CornerDraggableBar.DragListener() {
            @Override
            public void onDragStarted() {
                irManager.stopRepeating();
                if (isRemotePanelOpen) {
                    reopenPanelAfterDrag = true;
                    remotePanelWrapper.setVisibility(View.GONE);
                } else {
                    reopenPanelAfterDrag = false;
                }
            }

            @Override
            public void onEdgeChanged(int edge, boolean horizontal,
                                      float firstLeft, float firstTop, int firstWidth, int firstHeight,
                                      float touchX, float touchY) {
                applyRemoteBarEdge(edge, horizontal);
                playFlipAnimation(firstLeft, firstTop, firstWidth, firstHeight, touchX, touchY);
            }

            @Override
            public void onDragSettled(int edge, boolean horizontal) {
                applyRemoteBarEdge(edge, horizontal);
                saveRemoteBarEdge();
                if (reopenPanelAfterDrag && isRemotePanelOpen) {
                    reopenPanelAfterDrag = false;
                    remotePanelWrapper.setAlpha(1f);
                    remotePanelWrapper.setVisibility(View.VISIBLE);
                }
            }
        });

        restoreRemoteBarDock();

        // 4-page ViewPager2: numpad, D-Pad, extra IR keys, media/color keys
        remoteViewPager.setAdapter(new RemotePagerAdapter(irManager));
        remoteViewPager.setOffscreenPageLimit(1);
        remoteViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateRemotePageDots(position);
            }
        });
        updateRemotePageDots(0);
    }

    private void updateRemotePageDots(int position) {
        View[] dots = {dotPage1, dotPage2, dotPage3, dotPage4};
        for (int i = 0; i < dots.length; i++) {
            if (dots[i] != null) {
                dots[i].setAlpha(i == position ? 1f : 0.35f);
            }
        }
    }

    private static int parseEdge(String raw) {
        if (raw == null || raw.isEmpty()) return CornerDraggableBar.EDGE_RIGHT;
        switch (raw.charAt(0)) {
            case 'L': return CornerDraggableBar.EDGE_LEFT;
            case 'T': return CornerDraggableBar.EDGE_TOP;
            case 'B': return CornerDraggableBar.EDGE_BOTTOM;
            default: return CornerDraggableBar.EDGE_RIGHT;
        }
    }

    private static String edgeKey(int edge) {
        switch (edge) {
            case CornerDraggableBar.EDGE_LEFT: return "L";
            case CornerDraggableBar.EDGE_TOP: return "T";
            case CornerDraggableBar.EDGE_BOTTOM: return "B";
            default: return "R";
        }
    }

    private void restoreRemoteBarDock() {
        applyRemoteBarEdge(remoteBarEdge, remoteBarHorizontal);
        runAfterLayout(remoteBottomBar, () -> remoteBottomBar.applyAlongOffset(alongOffsetFor(remoteBarEdge)));
    }

    private void saveRemoteBarEdge() {
        remoteBarEdge = remoteBottomBar.getEdge();
        remoteBarHorizontal = remoteBottomBar.isHorizontal();
        remoteBarAlongFraction = currentAlongFraction();
        prefs.edit()
                .putString(KEY_REMOTE_DOCK, edgeKey(remoteBarEdge))
                .putFloat(KEY_REMOTE_ALONG, remoteBarAlongFraction)
                .apply();
    }

    private float currentAlongFraction() {
        boolean horizontalEdge = remoteBarEdge == CornerDraggableBar.EDGE_TOP
                || remoteBarEdge == CornerDraggableBar.EDGE_BOTTOM;
        int extent = horizontalEdge ? getResources().getDisplayMetrics().widthPixels
                : getResources().getDisplayMetrics().heightPixels;
        int size = horizontalEdge ? remoteBottomBar.getWidth() : remoteBottomBar.getHeight();
        int usable = Math.max(1, extent - size - 2 * dp(10));
        return Math.max(0f, Math.min(1f, remoteBottomBar.getAlongOffset() / usable));
    }

    private float alongOffsetFor(int edge) {
        boolean horizontalEdge = edge == CornerDraggableBar.EDGE_TOP || edge == CornerDraggableBar.EDGE_BOTTOM;
        int extent = horizontalEdge ? getResources().getDisplayMetrics().widthPixels
                : getResources().getDisplayMetrics().heightPixels;
        int size = horizontalEdge ? remoteBottomBar.getWidth() : remoteBottomBar.getHeight();
        int usable = Math.max(0, extent - size - 2 * dp(10));
        return usable * remoteBarAlongFraction;
    }

    /**
     * Anchors the floating bar to one screen edge and switches its orientation
     * (left/right = vertical, top/bottom = horizontal).
     */
    private void applyRemoteBarEdge(int edge, boolean horizontal) {
        remoteBarEdge = edge;
        remoteBarHorizontal = horizontal;
        remoteBottomBar.setDockState(edge, horizontal);

        int margin = dp(10);
        int topInset = dp(10) + getStatusBarHeightPx();
        int barThickness = dp(56);
        int gap = dp(8);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;

        remoteBottomBar.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        FrameLayout.LayoutParams barLp = (FrameLayout.LayoutParams) remoteBottomBar.getLayoutParams();
        barLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        barLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        int verticalGravity = edge == CornerDraggableBar.EDGE_TOP ? Gravity.TOP
                : edge == CornerDraggableBar.EDGE_BOTTOM ? Gravity.BOTTOM : Gravity.TOP;
        int horizontalGravity = edge == CornerDraggableBar.EDGE_LEFT ? Gravity.LEFT
                : edge == CornerDraggableBar.EDGE_RIGHT ? Gravity.RIGHT : Gravity.START;
        barLp.gravity = verticalGravity | horizontalGravity;
        barLp.leftMargin = margin;
        barLp.rightMargin = margin;
        barLp.topMargin = edge == CornerDraggableBar.EDGE_TOP ? topInset : margin;
        barLp.bottomMargin = edge == CornerDraggableBar.EDGE_BOTTOM ? dp(14) : margin;
        remoteBottomBar.setLayoutParams(barLp);

        // Child spacing follows the bar orientation.
        for (int i = 0; i < remoteBottomBar.getChildCount(); i++) {
            View child = remoteBottomBar.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            if (horizontal) {
                lp.leftMargin = dp(4);
                lp.rightMargin = 0;
                lp.topMargin = 0;
                lp.bottomMargin = 0;
            } else {
                lp.leftMargin = 0;
                lp.rightMargin = 0;
                lp.topMargin = dp(2);
                lp.bottomMargin = 0;
            }
            child.setLayoutParams(lp);
        }

        // The pill groups also flip so each group keeps its icon row inline.
        applyGroupOrientation(findViewById(R.id.remoteVolGroup), horizontal);
        applyGroupOrientation(findViewById(R.id.remoteChannelGroup), horizontal);

        // Ellipsis rotates 90 degrees in the horizontal dock (as in the reference).
        View menu = findViewById(R.id.btnRemoteMenu);
        if (menu != null) {
            // Applied instantly so nothing animates after the bar is released.
            menu.setRotation(horizontal ? 90f : 0f);
        }

        positionRemotePanel(edge, horizontal, barThickness, gap, screenW, screenH);
    }

    /** Places the expanded remote panel next to (or above/below) the bar. */
    private void positionRemotePanel(int edge, boolean horizontal, int barThickness, int gap,
                                     int screenW, int screenH) {
        if (remotePanelWrapper == null) return;
        int margin = dp(10);
        int panelMaxWidth = Math.min(dp(290),
                Math.max(dp(220), screenW - (2 * margin + barThickness + gap)));
        FrameLayout.LayoutParams panelLp = (FrameLayout.LayoutParams) remotePanelWrapper.getLayoutParams();
        panelLp.width = panelMaxWidth;
        panelLp.leftMargin = margin;
        panelLp.rightMargin = margin;
        panelLp.topMargin = dp(10) + getStatusBarHeightPx();
        panelLp.bottomMargin = dp(18);

        switch (edge) {
            case CornerDraggableBar.EDGE_LEFT:
                panelLp.gravity = Gravity.TOP | Gravity.LEFT;
                panelLp.leftMargin = margin + barThickness + gap;
                panelLp.topMargin = clampPanelTop(remoteBarAlongFraction, screenH);
                break;
            case CornerDraggableBar.EDGE_RIGHT:
                panelLp.gravity = Gravity.TOP | Gravity.RIGHT;
                panelLp.rightMargin = margin + barThickness + gap;
                panelLp.topMargin = clampPanelTop(remoteBarAlongFraction, screenH);
                break;
            case CornerDraggableBar.EDGE_TOP:
                panelLp.gravity = Gravity.TOP | Gravity.LEFT;
                panelLp.topMargin = dp(10) + getStatusBarHeightPx() + barThickness + gap;
                panelLp.leftMargin = clampPanelLeft(remoteBarAlongFraction, screenW, panelMaxWidth);
                break;
            default: // BOTTOM
                panelLp.gravity = Gravity.BOTTOM | Gravity.LEFT;
                panelLp.bottomMargin = dp(14) + barThickness + gap;
                panelLp.leftMargin = clampPanelLeft(remoteBarAlongFraction, screenW, panelMaxWidth);
                break;
        }
        remotePanelWrapper.setLayoutParams(panelLp);

        int maxPanelHeight = Math.max(dp(200), screenH - panelLp.topMargin - panelLp.bottomMargin - dp(40));
        if (remotePanelWrapper.getHeight() > maxPanelHeight) {
            ViewGroup.LayoutParams lp = remotePanelWrapper.getLayoutParams();
            lp.height = maxPanelHeight;
            remotePanelWrapper.setLayoutParams(lp);
        }
    }

    private int clampPanelTop(float fraction, int screenH) {
        int estimatedPanelH = dp(270);
        int max = Math.max(dp(80), screenH - estimatedPanelH - dp(24));
        return (int) Math.max(dp(24), Math.min(max, fraction * (screenH - estimatedPanelH)));
    }

    private int clampPanelLeft(float fraction, int screenW, int panelWidth) {
        int max = Math.max(0, screenW - panelWidth - dp(12));
        return (int) Math.max(dp(10), Math.min(max, fraction * (screenW - panelWidth)));
    }

    /** FLIP: scale/translate from the old rect into the freshly laid-out one. */
    private void playFlipAnimation(float firstLeft, float firstTop, int firstWidth, int firstHeight,
                                   float touchX, float touchY) {
        runAfterLayout(remoteBottomBar, () -> {
            int lastW = Math.max(1, remoteBottomBar.getWidth());
            int lastH = Math.max(1, remoteBottomBar.getHeight());
            float baseLeft = remoteBottomBar.getLeft();
            float baseTop = remoteBottomBar.getTop();
            float scaleX = Math.max(0.05f, firstWidth / (float) lastW);
            float scaleY = Math.max(0.05f, firstHeight / (float) lastH);

            float targetTx;
            float targetTy;
            if (remoteBarEdge == CornerDraggableBar.EDGE_LEFT
                    || remoteBarEdge == CornerDraggableBar.EDGE_RIGHT) {
                targetTx = 0f;
                targetTy = touchY - lastH / 2f - baseTop;
            } else {
                targetTy = 0f;
                targetTx = touchX - lastW / 2f - baseLeft;
            }

            remoteBottomBar.setPivotX(0f);
            remoteBottomBar.setPivotY(0f);
            remoteBottomBar.setScaleX(scaleX);
            remoteBottomBar.setScaleY(scaleY);
            remoteBottomBar.setTranslationX(firstLeft - baseLeft);
            remoteBottomBar.setTranslationY(firstTop - baseTop);

            remoteBottomBar.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationX(targetTx)
                    .translationY(targetTy)
                    .setDuration(350)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0.8f, 0.2f, 1f))
                    .withEndAction(() -> {
                        remoteBottomBar.setPivotX(lastW / 2f);
                        remoteBottomBar.setPivotY(lastH / 2f);
                        remoteBottomBar.finishFlip();
                    })
                    .start();
        });
    }

    /** Runs the action once the view has a real measured size. */
    private void runAfterLayout(View view, Runnable action) {
        if (view == null) return;
        if (view.getWidth() > 0 && view.getHeight() > 0 && view.isLaidOut()) {
            action.run();
            return;
        }
        final android.view.ViewTreeObserver observer = view.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                android.view.ViewTreeObserver current = view.getViewTreeObserver();
                if (current.isAlive()) {
                    current.removeOnGlobalLayoutListener(this);
                }
                action.run();
            }
        });
    }

    private int getStatusBarHeightPx() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    /** Lays the icons of one floating pill horizontally or vertically. */
    private void applyGroupOrientation(LinearLayout group, boolean horizontal) {
        if (group == null) return;
        group.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        ViewGroup.LayoutParams gp = group.getLayoutParams();
        if (horizontal) {
            gp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            gp.height = dp(48);
        } else {
            gp.width = dp(48);
            gp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        group.setPadding(dp(2), dp(3), dp(2), dp(3));
        group.setLayoutParams(gp);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            lp.leftMargin = 0;
            lp.rightMargin = 0;
            lp.topMargin = 0;
            lp.bottomMargin = 0;
            child.setLayoutParams(lp);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toggleRemotePanel() {
        isRemotePanelOpen = !isRemotePanelOpen;
        if (isRemotePanelOpen) {
            applyRemoteBarEdge(remoteBarEdge, remoteBarHorizontal);
            remotePanelWrapper.setVisibility(View.VISIBLE);
            remotePanelWrapper.setAlpha(0f);
            remotePanelWrapper.setTranslationY(24f);
            remotePanelWrapper.animate().alpha(1f).translationY(0f).setDuration(180).start();
        } else {
            remotePanelWrapper.animate().alpha(0f).translationY(20f).setDuration(140)
                    .withEndAction(() -> remotePanelWrapper.setVisibility(View.GONE)).start();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        remoteBottomBar.post(() -> {
            applyRemoteBarEdge(remoteBarEdge, remoteBarHorizontal);
            remoteBottomBar.applyAlongOffset(alongOffsetFor(remoteBarEdge));
        });
    }

    private void setupChannelsGrid() {
        RecyclerView rv = findViewById(R.id.channelsRecycler);
        channelAdapter = new ChannelAdapter(imageCache, this, isTvDevice());
        rv.setLayoutManager(new GridLayoutManager(this, 2));
        rv.setAdapter(channelAdapter);
        rv.setItemAnimator(null);
    }

    // ==================== NATIVE EXOPLAYER (HLS + QUALITY) ====================

    private void setupPlayer() {
        trackSelector = new DefaultTrackSelector(this);
        exoPlayer = new ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .build();
        exoPlayerView.setPlayer(exoPlayer);
        exoPlayerView.setFocusable(false);

        exoPlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) {
                    playerLoadingOverlay.setVisibility(View.VISIBLE);
                    playerErrorOverlay.setVisibility(View.GONE);
                } else if (state == Player.STATE_READY) {
                    playerLoadingOverlay.setVisibility(View.GONE);
                    playerErrorOverlay.setVisibility(View.GONE);
                    updatePlayPauseIcons();
                } else if (state == Player.STATE_ENDED) {
                    updatePlayPauseIcons();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseIcons();
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    scheduleHideControls();
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    showPlayerControls(false);
                }
            }

            @Override
            public void onTracksChanged(@NonNull Tracks tracks) {
                if (!appliedDefaultQualityForCurrentStream) {
                    List<VideoQualityOption> opts = extractVideoQualities(tracks);
                    if (!opts.isEmpty()) {
                        appliedDefaultQualityForCurrentStream = true;
                        applyDefaultQualityPreference(opts);
                    }
                }
                updateQualityButtonLabel();
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                Log.e(TAG, "ExoPlayer error: " + error.getErrorCodeName(), error);
                playerLoadingOverlay.setVisibility(View.GONE);
                playerErrorOverlay.setVisibility(View.VISIBLE);
                txtPlayerError.setText("خطا در پخش استریم (" + error.getErrorCodeName() + ")");
                updatePlayPauseIcons();
            }
        });

        findViewById(R.id.btnPlayerClose).setOnClickListener(v -> closePlayer());
        findViewById(R.id.btnPlayerRetry).setOnClickListener(v -> {
            if (!currentStreamUrl.isEmpty()) startPlayback(currentStreamUrl);
        });
        btnPlayerCenterPlay.setOnClickListener(v -> togglePlayPause());
        btnPlayerPlayPause.setOnClickListener(v -> togglePlayPause());
        findViewById(R.id.btnPlayerPrev).setOnClickListener(v -> stepChannel(-1));
        findViewById(R.id.btnPlayerNext).setOnClickListener(v -> stepChannel(1));
        btnPlayerMute.setOnClickListener(v -> toggleMute());
        btnPlayerFullscreen.setOnClickListener(v -> toggleFullscreen());
        btnPlayerQuality.setOnClickListener(v -> openLiveQualitySheet());

        findViewById(R.id.playerTapOverlay).setOnClickListener(v -> {
            if (controlsVisible) {
                hidePlayerControls();
            } else {
                showPlayerControls(true);
            }
        });
    }

    private void playChannelStream(ChannelItem channel, String source) {
        int idx = channels.indexOf(channel);
        if (idx >= 0) currentChannelIndex = idx;
        currentStreamSource = source;

        String url = "telewebion".equals(source) ? channel.getTelewebionStreamUrl() : channel.sepehrStreamUrl;
        if (url == null || url.trim().isEmpty()) {
            showToast("آدرس استریم برای این شبکه یافت نشد", false);
            return;
        }

        String sourceName = "telewebion".equals(source) ? "تلوبیون" : "سپهر";
        txtPlayerTitle.setText(sourceName + " - " + channel.name);
        stickyPlayerSlot.setVisibility(View.VISIBLE);
        isPlayerOpen = true;
        showPlayerControls(true);
        startPlayback(url);
        btnPlayerPlayPause.post(() -> btnPlayerPlayPause.requestFocus());
    }

    private void startPlayback(String url) {
        currentStreamUrl = url;
        appliedDefaultQualityForCurrentStream = false;
        manualQualityLabel = null;

        trackSelector.setParameters(
                trackSelector.buildUponParameters()
                        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        );
        updateQualityButtonLabel();

        playerErrorOverlay.setVisibility(View.GONE);
        playerLoadingOverlay.setVisibility(View.VISIBLE);

        Map<String, String> headers = new HashMap<>();
        if (url.contains("telewebion")) {
            headers.put("Referer", "https://telewebion.com/");
        } else {
            headers.put("Referer", "https://sepehrtv.ir/");
            headers.put("Origin", "https://sepehrtv.ir");
        }

        DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(STREAM_UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(15000)
                .setDefaultRequestProperties(headers);

        HlsMediaSource mediaSource = new HlsMediaSource.Factory(httpFactory)
                .setAllowChunklessPreparation(true)
                .createMediaSource(MediaItem.fromUri(url));

        exoPlayer.setMediaSource(mediaSource);
        exoPlayer.prepare();
        exoPlayer.setPlayWhenReady(true);
    }

    private void closePlayer() {
        if (isFullscreen) exitFullscreen();
        exoPlayer.stop();
        exoPlayer.clearMediaItems();
        stickyPlayerSlot.setVisibility(View.GONE);
        isPlayerOpen = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void togglePlayPause() {
        if (exoPlayer.isPlaying()) {
            exoPlayer.pause();
        } else {
            if (exoPlayer.getPlaybackState() == Player.STATE_IDLE && !currentStreamUrl.isEmpty()) {
                startPlayback(currentStreamUrl);
            } else {
                exoPlayer.play();
            }
        }
        updatePlayPauseIcons();
    }

    private void stepChannel(int delta) {
        if (channels.isEmpty() || currentChannelIndex < 0) return;
        int next = (currentChannelIndex + delta + channels.size()) % channels.size();
        playChannelStream(channels.get(next), currentStreamSource);
    }

    private void toggleMute() {
        isMuted = !isMuted;
        exoPlayer.setVolume(isMuted ? 0f : 1f);
        btnPlayerMute.setImageResource(isMuted ? R.drawable.ic_volume_mute : R.drawable.ic_volume_high);
    }

    private void toggleFullscreen() {
        if (isFullscreen) {
            exitFullscreen();
        } else {
            enterFullscreen();
        }
    }

    private void enterFullscreen() {
        if (isFullscreen) return;
        isFullscreen = true;

        ViewGroup parent = (ViewGroup) playerAspectBox.getParent();
        if (parent != null) parent.removeView(playerAspectBox);
        fullscreenContainer.addView(playerAspectBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullscreenContainer.setVisibility(View.VISIBLE);
        btnPlayerFullscreen.setImageResource(R.drawable.ic_compress);

        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        WindowInsetsControllerCompat ctrl = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        ctrl.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        ctrl.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void exitFullscreen() {
        if (!isFullscreen) return;
        isFullscreen = false;

        ViewGroup parent = (ViewGroup) playerAspectBox.getParent();
        if (parent != null) parent.removeView(playerAspectBox);
        int w = Math.min(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int h = Math.round(w * 9f / 16f);
        stickyPlayerSlot.addView(playerAspectBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h));
        fullscreenContainer.setVisibility(View.GONE);
        btnPlayerFullscreen.setImageResource(R.drawable.ic_expand);

        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        WindowInsetsControllerCompat ctrl = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        ctrl.show(WindowInsetsCompat.Type.systemBars());
    }

    private void updatePlayPauseIcons() {
        boolean playing = exoPlayer.isPlaying();
        btnPlayerPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        btnPlayerCenterPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        btnPlayerCenterPlay.setVisibility((!playing || controlsVisible) ? View.VISIBLE : View.GONE);
    }

    private void showPlayerControls(boolean autoHide) {
        controlsVisible = true;
        playerControlsBar.setVisibility(View.VISIBLE);
        btnPlayerCenterPlay.setVisibility(View.VISIBLE);
        if (autoHide && exoPlayer.isPlaying()) {
            scheduleHideControls();
        } else if (hideControlsRunnable != null) {
            mainHandler.removeCallbacks(hideControlsRunnable);
        }
    }

    private void hidePlayerControls() {
        if (!exoPlayer.isPlaying()) return;
        controlsVisible = false;
        playerControlsBar.setVisibility(View.GONE);
        btnPlayerCenterPlay.setVisibility(View.GONE);
    }

    private void scheduleHideControls() {
        if (hideControlsRunnable != null) mainHandler.removeCallbacks(hideControlsRunnable);
        hideControlsRunnable = this::hidePlayerControls;
        mainHandler.postDelayed(hideControlsRunnable, 3200);
    }

    // ==================== STREAM QUALITY MANAGEMENT ====================

    private static class VideoQualityOption {
        final TrackGroup group;
        final int trackIndex;
        final int height;
        final int width;
        final int bitrate;
        final boolean selected;

        VideoQualityOption(TrackGroup group, int trackIndex, int width, int height, int bitrate, boolean selected) {
            this.group = group;
            this.trackIndex = trackIndex;
            this.width = width;
            this.height = height;
            this.bitrate = bitrate;
            this.selected = selected;
        }

        String shortLabel() {
            if (height > 0) return height + "p";
            if (bitrate > 0) return (bitrate / 1000) + "k";
            return "استاندارد";
        }

        String fullLabel() {
            StringBuilder sb = new StringBuilder();
            if (height > 0) {
                sb.append(height).append("p");
                if (width > 0) sb.append(" (").append(width).append("×").append(height).append(")");
            } else {
                sb.append("کیفیت استریم");
            }
            if (bitrate > 0) {
                sb.append(" • ").append(bitrate / 1000).append(" kbps");
            }
            return sb.toString();
        }
    }

    private List<VideoQualityOption> extractVideoQualities(Tracks tracks) {
        List<VideoQualityOption> options = new ArrayList<>();
        if (tracks == null) return options;
        for (Tracks.Group tg : tracks.getGroups()) {
            if (tg.getType() != C.TRACK_TYPE_VIDEO) continue;
            TrackGroup mediaGroup = tg.getMediaTrackGroup();
            for (int i = 0; i < tg.length; i++) {
                if (!tg.isTrackSupported(i)) continue;
                Format f = tg.getTrackFormat(i);
                options.add(new VideoQualityOption(
                        mediaGroup, i, f.width, f.height, f.bitrate, tg.isTrackSelected(i)));
            }
        }
        Collections.sort(options, new Comparator<VideoQualityOption>() {
            @Override
            public int compare(VideoQualityOption a, VideoQualityOption b) {
                int cmp = Integer.compare(b.height, a.height);
                return cmp != 0 ? cmp : Integer.compare(b.bitrate, a.bitrate);
            }
        });
        return options;
    }

    private void applyDefaultQualityPreference(List<VideoQualityOption> sortedDesc) {
        if (sortedDesc.isEmpty()) return;
        if (QUALITY_HIGHEST.equals(defaultQualityMode)) {
            VideoQualityOption best = sortedDesc.get(0);
            selectFixedQuality(best, null);
        } else if (QUALITY_LOWEST.equals(defaultQualityMode)) {
            VideoQualityOption low = sortedDesc.get(sortedDesc.size() - 1);
            selectFixedQuality(low, null);
        } else {
            trackSelector.setParameters(
                    trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO));
        }
        updateQualityButtonLabel();
    }

    private void selectFixedQuality(VideoQualityOption opt, String explicitLabel) {
        TrackSelectionOverride override = new TrackSelectionOverride(opt.group, Collections.singletonList(opt.trackIndex));
        trackSelector.setParameters(
                trackSelector.buildUponParameters()
                        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                        .addOverride(override));
        manualQualityLabel = explicitLabel;
        updateQualityButtonLabel();
    }

    private void updateQualityButtonLabel() {
        if (manualQualityLabel != null) {
            btnPlayerQuality.setText(manualQualityLabel);
            return;
        }
        String activeRes = "";
        if (exoPlayer != null) {
            Format vf = exoPlayer.getVideoFormat();
            if (vf != null && vf.height > 0) {
                activeRes = " (" + vf.height + "p)";
            }
        }
        if (QUALITY_HIGHEST.equals(defaultQualityMode)) {
            btnPlayerQuality.setText("بالاترین" + activeRes);
        } else if (QUALITY_LOWEST.equals(defaultQualityMode)) {
            btnPlayerQuality.setText("پایین‌ترین" + activeRes);
        } else {
            btnPlayerQuality.setText("تطبیقی" + activeRes);
        }
    }

    private String getDefaultQualityDisplayName() {
        if (QUALITY_HIGHEST.equals(defaultQualityMode)) return "بالاترین کیفیت";
        if (QUALITY_LOWEST.equals(defaultQualityMode)) return "پایین‌ترین کیفیت";
        return "تطبیقی (بر اساس سرعت اینترنت)";
    }

    private void openLiveQualitySheet() {
        BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_quality, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        TextView title = view.findViewById(R.id.txtQualitySheetTitle);
        title.setText("کیفیت پخش زنده");
        view.findViewById(R.id.btnCloseQualitySheet).setOnClickListener(v -> dialog.dismiss());

        LinearLayout container = view.findViewById(R.id.qualityOptionsContainer);
        List<VideoQualityOption> qualities = extractVideoQualities(exoPlayer.getCurrentTracks());

        boolean isAdaptiveNow = (manualQualityLabel == null && QUALITY_ADAPTIVE.equals(defaultQualityMode));
        addQualityOptionRow(container,
                "تطبیقی (بر اساس سرعت اینترنت)",
                "تغییر خودکار کیفیت متناسب با پهنای باند",
                isAdaptiveNow,
                () -> {
                    manualQualityLabel = null;
                    trackSelector.setParameters(
                            trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO));
                    updateQualityButtonLabel();
                    showToast("کیفیت پخش روی حالت تطبیقی قرار گرفت", true);
                    dialog.dismiss();
                });

        if (qualities.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("این استریم فقط یک کیفیت دارد یا هنوز لیست کیفیت‌ها بارگذاری نشده است.");
            empty.setTextColor(0xFF6B7280);
            empty.setTextSize(12f);
            empty.setPadding(8, 8, 8, 12);
            container.addView(empty);
        } else {
            for (VideoQualityOption q : qualities) {
                boolean checked = (manualQualityLabel != null && manualQualityLabel.equals(q.shortLabel()))
                        || (manualQualityLabel == null && !QUALITY_ADAPTIVE.equals(defaultQualityMode) && q.selected);
                addQualityOptionRow(container,
                        q.fullLabel(),
                        null,
                        checked,
                        () -> {
                            selectFixedQuality(q, q.shortLabel());
                            showToast("کیفیت پخش روی " + q.shortLabel() + " تنظیم شد", true);
                            dialog.dismiss();
                        });
            }
        }

        addQualityOptionRow(container,
                "تنظیم کیفیت پیش‌فرض: " + getDefaultQualityDisplayName(),
                "تغییر حالت پیش‌فرض برای شروع تمام شبکه‌ها",
                false,
                () -> {
                    dialog.dismiss();
                    openDefaultQualitySheet();
                });

        dialog.show();
        if (resolveTvFocusEnabled()) {
            view.post(() -> {
                if (container.getChildCount() > 0) container.getChildAt(0).requestFocus();
            });
        }
    }

    private void openDefaultQualitySheet() {
        BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_quality, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        TextView title = view.findViewById(R.id.txtQualitySheetTitle);
        title.setText("کیفیت پیش‌فرض پخش آنلاین");
        view.findViewById(R.id.btnCloseQualitySheet).setOnClickListener(v -> dialog.dismiss());

        LinearLayout container = view.findViewById(R.id.qualityOptionsContainer);

        addQualityOptionRow(container,
                "بالاترین کیفیت",
                "همیشه بالاترین رزولوشن موجود انتخاب می‌شود",
                QUALITY_HIGHEST.equals(defaultQualityMode),
                () -> setDefaultQualityMode(QUALITY_HIGHEST, dialog));

        addQualityOptionRow(container,
                "پایین‌ترین کیفیت",
                "مصرف اینترنت کمتر و بارگذاری سریع‌تر",
                QUALITY_LOWEST.equals(defaultQualityMode),
                () -> setDefaultQualityMode(QUALITY_LOWEST, dialog));

        addQualityOptionRow(container,
                "تطبیقی (بر اساس سرعت اینترنت)",
                "انتخاب هوشمند و خودکار کیفیت بر اساس سرعت اتصال",
                QUALITY_ADAPTIVE.equals(defaultQualityMode),
                () -> setDefaultQualityMode(QUALITY_ADAPTIVE, dialog));

        dialog.show();
        if (resolveTvFocusEnabled()) {
            view.post(() -> {
                if (container.getChildCount() > 0) container.getChildAt(0).requestFocus();
            });
        }
    }

    private void setDefaultQualityMode(String mode, BottomSheetDialog dialog) {
        defaultQualityMode = mode;
        prefs.edit().putString(KEY_DEFAULT_QUALITY, mode).apply();
        manualQualityLabel = null;
        if (isPlayerOpen && exoPlayer != null) {
            List<VideoQualityOption> opts = extractVideoQualities(exoPlayer.getCurrentTracks());
            applyDefaultQualityPreference(opts);
        }
        syncHeaderState();
        showToast("کیفیت پیش‌فرض: " + getDefaultQualityDisplayName(), true);
        dialog.dismiss();
    }

    private void addQualityOptionRow(LinearLayout parent, String label, String sub, boolean selected, Runnable onClick) {
        View row = LayoutInflater.from(this).inflate(R.layout.item_quality_option, parent, false);
        configureDialogFocus(row);
        TextView txtLabel = row.findViewById(R.id.txtQualityLabel);
        TextView txtSub = row.findViewById(R.id.txtQualitySub);
        ImageView check = row.findViewById(R.id.imgQualityCheck);

        txtLabel.setText(label);
        if (sub != null && !sub.isEmpty()) {
            txtSub.setText(sub);
            txtSub.setVisibility(View.VISIBLE);
        }
        if (selected) {
            row.setBackgroundResource(R.drawable.bg_model_selected);
            check.setVisibility(View.VISIBLE);
        }
        row.setOnClickListener(v -> onClick.run());
        parent.addView(row);
    }

    // ==================== HEADER BUTTON ACTIONS ====================

    private void onRefreshClicked() {
        refreshChannelsFromApi(false, false);
    }

    private void onCaptureFramesClicked() {
        if (isCapturingFrames) {
            showToast("دریافت تصاویر در حال انجام است...", true);
            return;
        }
        if (channels.isEmpty()) return;

        if (ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(frameSource)) {
            refreshAllSepehrPreviews(false);
            return;
        }

        isCapturingFrames = true;
        frameProgressText = "در حال دریافت فریم (0/" + channels.size() + ")...";
        List<String> pending = new ArrayList<>();
        for (ChannelItem ch : channels) pending.add(ch.uid);
        channelAdapter.setPendingUids(pending);
        syncHeaderState();
        String sourceName = ImageCacheManager.MODE_SEPEHR.equals(frameSource) ? "سپهر" : "تلوبیون";
        showToast("در حال دریافت اولین فریم از " + sourceName + " با پایین‌ترین کیفیت...", true);

        frameExtractor.extractAll(new ArrayList<>(channels), frameSource, new FrameExtractor.Listener() {
            @Override
            public void onProgress(String uid, int completed, int total, boolean success) {
                mainHandler.post(() -> {
                    frameProgressText = "در حال دریافت فریم (" + completed + "/" + total + ")...";
                    syncHeaderState();
                    if (success) {
                        channelAdapter.markUpdated(uid);
                    }
                });
            }

            @Override
            public void onFinished(int succeeded, int total) {
                mainHandler.post(() -> {
                    isCapturingFrames = false;
                    frameProgressText = null;
                    channelAdapter.clearPending();
                    syncHeaderState();
                    if (succeeded > 0) {
                        showToast("عکس " + succeeded + " از " + total + " شبکه در حافظه ذخیره شد", true);
                    } else {
                        showToast("امکان دریافت فریم استریم وجود نداشت", false);
                    }
                });
            }
        });
    }

    private void refreshAllSepehrPreviews(final boolean silent) {
        if (channels.isEmpty()) return;

        if (!silent) {
            isCapturingFrames = true;
            frameProgressText = "در حال دریافت پیش‌نمایش سپهر (0/" + channels.size() + ")...";
            List<String> pending = new ArrayList<>();
            for (ChannelItem ch : channels) pending.add(ch.uid);
            channelAdapter.setPendingUids(pending);
            syncHeaderState();
        }

        imageCache.refreshAllPreviews(new ArrayList<>(channels), new ImageCacheManager.PreviewRefreshListener() {
            @Override
            public void onProgress(String uid, int completed, int total, boolean success) {
                mainHandler.post(() -> {
                    if (!silent) {
                        frameProgressText = "در حال دریافت پیش‌نمایش سپهر (" + completed + "/" + total + ")...";
                        syncHeaderState();
                        if (success) {
                            channelAdapter.markUpdated(uid);
                        }
                    } else if (success) {
                        channelAdapter.notifyChannelUpdated(uid);
                    }
                });
            }

            @Override
            public void onFinished(int succeeded, int total) {
                mainHandler.post(() -> {
                    if (!silent) {
                        isCapturingFrames = false;
                        frameProgressText = null;
                        channelAdapter.clearPending();
                        syncHeaderState();
                        if (succeeded > 0) {
                            showToast("تصویر پیش‌نمایش " + succeeded + " از " + total + " شبکه بروزرسانی شد", true);
                        } else {
                            showToast("امکان دریافت تصاویر پیش‌نمایش وجود نداشت", false);
                        }
                    }
                });
            }
        });
    }

    private void onFetchAllEpgClicked() {
        if (isFetchingAllEpg) {
            showToast("دریافت جدول پخش همه شبکه‌ها در حال انجام است...", true);
            return;
        }
        if (channels.isEmpty()) return;

        isFetchingAllEpg = true;
        epgBatchProgressText = "دریافت جدول پخش (0/" + channels.size() + ")...";
        syncHeaderState();
        String sourceLabel = EpgManager.SOURCE_SEPEHR.equals(epgSource) ? "سپهر" : "پایگاه صداوسیما";
        showToast("در حال دریافت جدول پخش همه شبکه‌ها از " + sourceLabel + "...", true);

        epgManager.fetchAllSchedules(new ArrayList<>(channels), epgSource, false, new EpgManager.BatchListener() {
            @Override
            public void onProgress(String uid, int completed, int total, boolean success) {
                mainHandler.post(() -> {
                    epgBatchProgressText = "دریافت جدول پخش (" + completed + "/" + total + ")...";
                    syncHeaderState();
                    if (success) {
                        epgManager.applySchedulesToChannels(channels, epgMinDurationMinutes);
                        channelAdapter.notifyEpgUpdated(uid);
                    }
                });
            }

            @Override
            public void onFinished(int succeeded, int total) {
                mainHandler.post(() -> {
                    isFetchingAllEpg = false;
                    epgBatchProgressText = null;
                    applyEpgToMainList(false);
                    if (channelAdapter != null) channelAdapter.notifyEpgUpdated();
                    syncHeaderState();
                    if (succeeded > 0) {
                        showToast("جدول پخش " + succeeded + " از " + total + " شبکه دریافت شد", true);
                    } else {
                        showToast("دریافت جدول پخش شبکه‌ها ناموفق بود", false);
                    }
                });
            }
        });
    }

    @Override
    public void onDialChannel(ChannelItem channel) {
        if (channel.code == null || channel.code.trim().isEmpty()) {
            showToast("برای " + channel.name + " کد کانالی ثبت نشده است", false);
            return;
        }
        if (irManager.dialCode(channel.code)) {
            showToast("ارسال کد " + channel.code + " (" + channel.name + ")", true);
        }
    }

    @Override
    public void onPlayStream(ChannelItem channel, String source) {
        playChannelStream(channel, source);
    }

    @Override
    public void onOpenEpg(ChannelItem channel) {
        openEpgSheet(channel);
    }

    /** Long-press on a channel preview: full-screen zoomable viewer. */
    @Override
    public void onPreviewLongClick(ChannelItem channel) {
        if (channel == null) return;
        final android.app.Dialog dialog = new android.app.Dialog(
                this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.setContentView(R.layout.dialog_preview_zoom);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        ZoomImageView zoomImage = dialog.findViewById(R.id.zoomPreviewImage);
        imageCache.loadChannelThumbnail(channel, zoomImage);
        zoomImage.setBackgroundColor(0x00000000);
        // A single tap on the enlarged image switches the TV to this channel.
        zoomImage.setOnSingleTapListener(() -> {
            dialog.dismiss();
            onDialChannel(channel);
        });
        dialog.findViewById(R.id.btnCloseZoom).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    // ==================== SEPEHR API REFRESH ====================

    private void refreshChannelsFromApi(boolean overwriteCodesFromApi, boolean silent) {
        if (isRefreshing) return;
        isRefreshing = true;
        syncHeaderState();
        if (!silent) showToast("در حال بروزرسانی از API سپهر...", true);

        bgPool.execute(() -> {
            try {
                String json = sepehrApi.fetchChannelsJson();
                List<ChannelItem> updated = SepehrApiClient.parseChannels(json, savedCodes, overwriteCodesFromApi);
                if (updated.isEmpty()) throw new RuntimeException("لیست شبکه‌ها خالی بود");

                if (overwriteCodesFromApi) {
                    for (ChannelItem ch : updated) {
                        if (ch.code != null && !ch.code.isEmpty()) {
                            savedCodes.put(ch.uid, ch.code);
                        }
                    }
                    persistSavedCodes();
                }

                epgManager.applySchedulesToChannels(updated, epgMinDurationMinutes);

                mainHandler.post(() -> {
                    isRefreshing = false;
                    channels.clear();
                    channels.addAll(updated);
                    channelAdapter.setChannels(channels);
                    syncHeaderState();
                    if (!silent) {
                        showToast(updated.size() + " شبکه بروزرسانی شد", true);
                    }
                    if (ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(frameSource) && !isCapturingFrames) {
                        refreshAllSepehrPreviews(silent);
                    }
                });
            } catch (Exception e) {
                Log.w(TAG, "Sepehr API refresh failed", e);
                mainHandler.post(() -> {
                    isRefreshing = false;
                    syncHeaderState();
                    if (!silent) {
                        showToast("خطا در اتصال به API سپهر (نمایش لیست کش‌شده)", false);
                    } else if (ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(frameSource) && !isCapturingFrames) {
                        refreshAllSepehrPreviews(true);
                    }
                });
            }
        });
    }

    // ==================== SCHEDULE VIEWER (EPG) & REMINDERS ====================

    private void handleToggleProgramReminder(final ChannelItem channel, final EpgProgram program, final Runnable onUiUpdated) {
        if (channel == null || program == null) return;
        if (program.startMs <= System.currentTimeMillis()) {
            showToast("این برنامه هم‌اکنون شروع شده یا به پایان رسیده است", false);
            return;
        }

        if (EpgReminderManager.isScheduled(this, channel.uid, program.startMs)) {
            EpgReminderManager.cancelReminder(this, channel.uid, program.startMs);
            onUiUpdated.run();
            showToast("یادآور برنامه «" + program.title + "» لغو شد", true);
            return;
        }

        Runnable doSchedule = () -> {
            if (EpgReminderManager.scheduleReminder(this, channel.uid, channel.name, program.title,
                    program.startMs, program.endMs)) {
                onUiUpdated.run();
                showToast("یادآور برای ساعت " + program.getStartTimeFormatted() + " تنظیم شد", true);
            }
        };

        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            pendingReminderAction = doSchedule;
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        doSchedule.run();
    }

    /** «بگیر»: dials the channel automatically when the program starts. */
    private void handleToggleProgramDial(final ChannelItem channel, final EpgProgram program,
                                         final Runnable onUiUpdated) {
        if (channel == null || program == null) return;
        if (program.startMs <= System.currentTimeMillis()) {
            showToast("این برنامه هم‌اکنون شروع شده یا به پایان رسیده است", false);
            return;
        }

        if (EpgReminderManager.isDialScheduled(this, channel.uid, program.startMs)) {
            EpgReminderManager.cancelDialReminder(this, channel.uid, program.startMs);
            onUiUpdated.run();
            showToast("شماره‌گیری خودکار برنامه «" + program.title + "» لغو شد", true);
            return;
        }

        if (channel.code == null || channel.code.trim().isEmpty()) {
            showToast("برای " + channel.name + " کد کانالی ثبت نشده است", false);
            return;
        }

        if (EpgReminderManager.scheduleDialReminder(this, channel.uid, channel.name,
                program.title, program.startMs)) {
            onUiUpdated.run();
            showToast("هنگام شروع برنامه، " + channel.name + " به‌صورت خودکار گرفته می‌شود", true);
        }
    }

    private void openEpgSheet(ChannelItem initialChannel) {
        if (channels.isEmpty()) return;
        final BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_epg, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
                // Prevent BottomSheet vertical drag from hijacking program list scroll
                behavior.setDraggable(false);
            }
        });

        // Adjust content area height proportionally to screen height
        FrameLayout contentFrame = view.findViewById(R.id.epgContentFrame);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        ViewGroup.LayoutParams flp = contentFrame.getLayoutParams();
        flp.height = Math.max(dp(260), Math.min(dp(520), Math.round(screenH * 0.52f)));
        contentFrame.setLayoutParams(flp);

        ImageView imgHeaderLogo = view.findViewById(R.id.imgEpgHeaderLogo);
        TextView txtTitle = view.findViewById(R.id.txtEpgSheetTitle);
        TextView txtSubtitle = view.findViewById(R.id.txtEpgSheetSubtitle);
        ImageButton btnRefreshEpg = view.findViewById(R.id.btnRefreshEpgChannel);
        view.findViewById(R.id.btnCloseEpgSheet).setOnClickListener(v -> dialog.dismiss());

        TextView btnSourceIrib = view.findViewById(R.id.btnSheetSourceIrib);
        TextView btnSourceSepehr = view.findViewById(R.id.btnSheetSourceSepehr);

        TextView chipDur0 = view.findViewById(R.id.chipDur0);
        TextView chipDur5 = view.findViewById(R.id.chipDur5);
        TextView chipDur10 = view.findViewById(R.id.chipDur10);
        TextView chipDur15 = view.findViewById(R.id.chipDur15);
        TextView chipDur30 = view.findViewById(R.id.chipDur30);
        TextView chipDur60 = view.findViewById(R.id.chipDur60);
        TextView chipShowEnded = view.findViewById(R.id.chipShowEnded);

        RecyclerView rvChips = view.findViewById(R.id.rvEpgChannelChips);
        RecyclerView rvPrograms = view.findViewById(R.id.rvEpgPrograms);
        View loadingView = view.findViewById(R.id.epgLoadingView);
        View emptyView = view.findViewById(R.id.epgEmptyView);
        TextView txtEmptyMsg = view.findViewById(R.id.txtEpgEmptyMsg);
        TextView btnRetry = view.findViewById(R.id.btnEpgRetry);
        EditText editSearch = view.findViewById(R.id.editEpgSearch);
        ImageButton btnSearchClear = view.findViewById(R.id.btnEpgSearchClear);

        final ChannelItem[] activeChannel = {initialChannel != null ? initialChannel : channels.get(0)};
        final String[] desiredSource = {epgSource};
        final int[] loadGeneration = {0};
        final ChannelSchedule[] shownSchedule = {null};
        final String[] searchQuery = {""};
        // Number of ended programs at the last render; the sheet tick re-renders
        // when a program ends so it disappears from the default (hidden) view.
        final int[] endedSnapshot = {Integer.MIN_VALUE};

        rvPrograms.setLayoutManager(new LinearLayoutManager(this));
        rvPrograms.setNestedScrollingEnabled(true);
        final EpgProgramAdapter[] programAdapterHolder = new EpgProgramAdapter[1];
        programAdapterHolder[0] = new EpgProgramAdapter(resolveTvFocusEnabled(), (program, pos) ->
                handleToggleProgramReminder(activeChannel[0], program,
                        () -> programAdapterHolder[0].notifyItemChanged(pos)));
        programAdapterHolder[0].setFollowListener((program, pos) ->
                openFollowProgramDialog(activeChannel[0], program));
        programAdapterHolder[0].setDialListener((program, pos) ->
                handleToggleProgramDial(activeChannel[0], program,
                        () -> programAdapterHolder[0].notifyItemChanged(pos)));
        programAdapterHolder[0].setFollowedRuleListener(rule -> {
            FollowedProgram fresh = followedPrograms.findById(rule.id);
            showFollowRuleEditor(fresh != null ? fresh : rule);
        });
        programAdapterHolder[0].setFollowedRules(followedPrograms.load());
        rvPrograms.setAdapter(programAdapterHolder[0]);

        final Runnable updateFilterChips = () -> {
            styleFilterChip(chipDur0, epgMinDurationMinutes == 0);
            styleFilterChip(chipDur5, epgMinDurationMinutes == 5);
            styleFilterChip(chipDur10, epgMinDurationMinutes == 10);
            styleFilterChip(chipDur15, epgMinDurationMinutes == 15);
            styleFilterChip(chipDur30, epgMinDurationMinutes == 30);
            styleFilterChip(chipDur60, epgMinDurationMinutes == 60);
            styleFilterChip(chipShowEnded, epgShowEnded);
        };

        final Runnable updateSourceButtons = () -> {
            boolean iribSupported = IribConductorClient.isSupported(activeChannel[0].uid);
            if (!iribSupported) {
                desiredSource[0] = EpgManager.SOURCE_SEPEHR;
                btnSourceIrib.setText("پایگاه صداوسیما (ناموجود)");
                btnSourceIrib.setAlpha(0.55f);
                applyOptionButtonStyle(btnSourceIrib, false);
                applyOptionButtonStyle(btnSourceSepehr, true);
            } else {
                // Highlight the source the user picked (not the cached one) so the
                // tap is always visible, even when the cached schedule is reused.
                boolean iribSelected = EpgManager.SOURCE_IRIB.equals(desiredSource[0]);
                btnSourceIrib.setText("پایگاه صداوسیما");
                btnSourceIrib.setAlpha(1f);
                applyOptionButtonStyle(btnSourceIrib, iribSelected);
                applyOptionButtonStyle(btnSourceSepehr, !iribSelected);
            }
        };

        final Runnable[] renderCachedOrFetch = new Runnable[1];
        final boolean[] forceNextLoad = {false};
        final boolean[] noFallback = {false};

        final EpgDisplayCallback displaySchedule = new EpgDisplayCallback() {
            @Override
            public void show(ChannelSchedule sched) {
                if (sched == null || sched.programs.isEmpty()) {
                    shownSchedule[0] = null;
                    rvPrograms.setVisibility(View.GONE);
                    loadingView.setVisibility(View.GONE);
                    emptyView.setVisibility(View.VISIBLE);
                    return;
                }
                shownSchedule[0] = sched;
                programAdapterHolder[0].setFollowedRules(followedPrograms.load());
                int[] hiddenCounts = new int[2];
                List<EpgProgram> filtered = filterProgramsForDisplay(sched, searchQuery[0], hiddenCounts);
                long now = System.currentTimeMillis();
                int endedNow = 0;
                for (EpgProgram p : sched.programs) {
                    if (p.endMs <= now) endedNow++;
                }
                endedSnapshot[0] = endedNow;
                int scrollTo = programAdapterHolder[0].setPrograms(
                        activeChannel[0].uid, filtered, now, epgMinDurationMinutes);

                String srcText = EpgManager.SOURCE_IRIB.equals(sched.source) ? "پایگاه صداوسیما" : "سپهر";
                String filterNote = "";
                if (searchQuery[0] == null || searchQuery[0].trim().isEmpty()) {
                    if (hiddenCounts[0] > 0) {
                        filterNote += " • " + hiddenCounts[0] + " تمام‌شده پنهان";
                    }
                    if (hiddenCounts[1] > 0) {
                        filterNote += " • " + hiddenCounts[1] + " کوتاه پنهان";
                    }
                }
                long lastEnd = sched.getLastProgramEndMs();
                String validUntil = lastEnd > 0 ? EpgProgram.formatTimeHHmm(lastEnd) : "—";
                boolean cachedFromOtherSource = desiredSource[0] != null && sched.source != null
                        && !desiredSource[0].equals(sched.source);
                String preferNote = cachedFromOtherSource ? " • جدول ذخیره‌شده" : "";
                txtSubtitle.setText("منبع: " + srcText + " • اعتبار تا " + validUntil + filterNote + preferNote);
                updateSourceButtons.run();

                loadingView.setVisibility(View.GONE);
                boolean searching = searchQuery[0] != null && !searchQuery[0].trim().isEmpty();
                if (filtered.isEmpty()) {
                    rvPrograms.setVisibility(View.GONE);
                    emptyView.setVisibility(View.VISIBLE);
                    if (searching) {
                        txtEmptyMsg.setText("برنامه‌ای با «" + searchQuery[0].trim() + "» پیدا نشد");
                    } else {
                        txtEmptyMsg.setText("با فیلتر فعلی (" + epgMinDurationMinutes
                                + "+ دقیقه) برنامه‌ای در این بازه نیست");
                    }
                } else {
                    emptyView.setVisibility(View.GONE);
                    rvPrograms.setVisibility(View.VISIBLE);
                    final int targetIdx = Math.max(0, scrollTo);
                    rvPrograms.post(() -> {
                        RecyclerView.LayoutManager lm = rvPrograms.getLayoutManager();
                        if (lm instanceof LinearLayoutManager) {
                            ((LinearLayoutManager) lm).scrollToPositionWithOffset(targetIdx, dp(24));
                        }
                    });
                }
            }
        };

        renderCachedOrFetch[0] = () -> {
            final ChannelItem ch = activeChannel[0];
            final boolean force = forceNextLoad[0];
            final boolean allowFallback = !noFallback[0];
            forceNextLoad[0] = false;
            noFallback[0] = false;

            final String reqSource = (EpgManager.SOURCE_IRIB.equals(desiredSource[0])
                    && !IribConductorClient.isSupported(ch.uid))
                    ? EpgManager.SOURCE_SEPEHR
                    : desiredSource[0];

            txtTitle.setText("جدول پخش " + ch.name);
            imageCache.loadChannelLogo(ch, imgHeaderLogo);
            updateSourceButtons.run();
            updateFilterChips.run();

            final int gen = ++loadGeneration[0];

            // If ANY valid schedule for today already exists for this channel, show it right away
            if (!force && epgManager.hasValidSchedule(ch.uid)) {
                ChannelSchedule cached = epgManager.getValidSchedule(ch.uid);
                displaySchedule.show(cached);
                return;
            }

            txtSubtitle.setText("در حال دریافت جدول پخش امروز...");
            rvPrograms.setVisibility(View.GONE);
            emptyView.setVisibility(View.GONE);
            loadingView.setVisibility(View.VISIBLE);

            // Allow transparent fallback between sources since both carry the same broadcast schedule
            epgManager.fetchChannelScheduleAsync(ch, reqSource, force, allowFallback, (schedule, errorMsg) -> mainHandler.post(() -> {
                if (gen != loadGeneration[0] || !dialog.isShowing()) return;
                if (schedule != null && !schedule.programs.isEmpty()) {
                    displaySchedule.show(schedule);
                    applyEpgToMainList(true);
                    syncHeaderState();
                } else {
                    loadingView.setVisibility(View.GONE);
                    rvPrograms.setVisibility(View.GONE);
                    emptyView.setVisibility(View.VISIBLE);
                    txtEmptyMsg.setText(errorMsg != null ? errorMsg : "جدول پخش در دسترس نیست");
                    txtSubtitle.setText("امروز • ناموفق");
                }
            }));
        };

        // Periodic live refresh inside open sheet (keeps progress bar & 1-min red circle up to date)
        final Runnable sheetTick = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                // A program just ended: re-render so it is dropped from the list
                // (ended programs are hidden unless the toggle is on).
                ChannelSchedule shown = shownSchedule[0];
                if (shown != null && !epgShowEnded
                        && (searchQuery[0] == null || searchQuery[0].trim().isEmpty())) {
                    long nowMs = System.currentTimeMillis();
                    int endedNow = 0;
                    for (EpgProgram p : shown.programs) {
                        if (p.endMs <= nowMs) endedNow++;
                    }
                    if (endedNow != endedSnapshot[0]) {
                        displaySchedule.show(shown);
                    }
                }
                if (rvPrograms.getVisibility() == View.VISIBLE) {
                    programAdapterHolder[0].refreshLiveState();
                }
                mainHandler.postDelayed(this, EPG_TICK_INTERVAL_MS);
            }
        };
        mainHandler.postDelayed(sheetTick, EPG_TICK_INTERVAL_MS);
        dialog.setOnDismissListener(d -> mainHandler.removeCallbacks(sheetTick));

        // Channel switcher horizontal chips
        rvChips.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        final EpgChannelChipAdapter chipAdapter = new EpgChannelChipAdapter(
                channels, activeChannel[0].uid, imageCache, resolveTvFocusEnabled(), ch -> {
            activeChannel[0] = ch;
            renderCachedOrFetch[0].run();
        });
        rvChips.setAdapter(chipAdapter);
        int initChipIdx = channels.indexOf(activeChannel[0]);
        if (initChipIdx >= 0) {
            rvChips.post(() -> rvChips.scrollToPosition(initChipIdx));
        }

        // Tapping a source button fetches that source explicitly. A cached schedule is
        // still kept for the home cards, but the sheet shows the freshly requested one,
        // and the request does not silently fall back to the other source.
        btnSourceIrib.setOnClickListener(v -> {
            if (!IribConductorClient.isSupported(activeChannel[0].uid)) {
                txtSubtitle.setText("این شبکه در پایگاه صداوسیما موجود نیست؛ جدول از سپهر نمایش داده می‌شود");
                return;
            }
            desiredSource[0] = EpgManager.SOURCE_IRIB;
            epgSource = EpgManager.SOURCE_IRIB;
            prefs.edit().putString(KEY_EPG_SOURCE, epgSource).apply();
            updateSourceButtons.run();
            forceNextLoad[0] = true;
            noFallback[0] = true;
            renderCachedOrFetch[0].run();
        });

        btnSourceSepehr.setOnClickListener(v -> {
            desiredSource[0] = EpgManager.SOURCE_SEPEHR;
            epgSource = EpgManager.SOURCE_SEPEHR;
            prefs.edit().putString(KEY_EPG_SOURCE, epgSource).apply();
            updateSourceButtons.run();
            forceNextLoad[0] = true;
            noFallback[0] = true;
            renderCachedOrFetch[0].run();
        });

        View.OnClickListener filterClick = v -> {
            int mins = 0;
            int id = v.getId();
            if (id == R.id.chipDur5) mins = 5;
            else if (id == R.id.chipDur10) mins = 10;
            else if (id == R.id.chipDur15) mins = 15;
            else if (id == R.id.chipDur30) mins = 30;
            else if (id == R.id.chipDur60) mins = 60;

            setEpgMinDuration(mins);
            updateFilterChips.run();
            ChannelSchedule cur = epgManager.getValidSchedule(activeChannel[0].uid);
            if (cur != null) {
                displaySchedule.show(cur);
            }
        };
        chipDur0.setOnClickListener(filterClick);
        chipDur5.setOnClickListener(filterClick);
        chipDur10.setOnClickListener(filterClick);
        chipDur15.setOnClickListener(filterClick);
        chipDur30.setOnClickListener(filterClick);
        chipDur60.setOnClickListener(filterClick);

        // «تمام‌شده‌ها» — hidden by default, this chip reveals ended programs.
        chipShowEnded.setOnClickListener(v -> {
            epgShowEnded = !epgShowEnded;
            prefs.edit().putBoolean(KEY_EPG_SHOW_ENDED, epgShowEnded).apply();
            updateFilterChips.run();
            ChannelSchedule cur = epgManager.getValidSchedule(activeChannel[0].uid);
            if (cur != null) {
                displaySchedule.show(cur);
            }
        });

        btnRefreshEpg.setOnClickListener(v -> {
            forceNextLoad[0] = true;
            noFallback[0] = false;
            renderCachedOrFetch[0].run();
        });

        btnRetry.setOnClickListener(v -> {
            forceNextLoad[0] = true;
            noFallback[0] = false;
            renderCachedOrFetch[0].run();
        });

        editSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s1, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s1, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                searchQuery[0] = editable != null ? editable.toString() : "";
                boolean hasQuery = !searchQuery[0].trim().isEmpty();
                btnSearchClear.setVisibility(hasQuery ? View.VISIBLE : View.GONE);
                if (shownSchedule[0] != null) {
                    displaySchedule.show(shownSchedule[0]);
                }
            }
        });

        btnSearchClear.setOnClickListener(v -> editSearch.setText(""));

        renderCachedOrFetch[0].run();
        dialog.show();
        if (resolveTvFocusEnabled()) {
            rvChips.post(rvChips::requestFocus);
        }
    }

    /**
     * Applies the «حداقل مدت» filter (persisted globally) plus the «تمام‌شده‌ها»
     * visibility toggle to the sheet. The currently-airing program and the one
     * right after it are always kept — whatever their length or state — and the
     * in-sheet search query is applied on top.
     *
     * @param hiddenCounts optional {@code int[2]}: [0] = ended programs hidden by
     *                     the default toggle, [1] = programs hidden by the
     *                     duration filter (both zero while searching).
     */
    private List<EpgProgram> filterProgramsForDisplay(ChannelSchedule sched, String query, int[] hiddenCounts) {
        int minSec = epgMinDurationMinutes > 0 ? epgMinDurationMinutes * 60 : 0;
        long now = System.currentTimeMillis();
        if (hiddenCounts != null && hiddenCounts.length >= 2) {
            hiddenCounts[0] = 0;
            hiddenCounts[1] = 0;
        }

        // The current program and the one right after it: always visible, whatever their length.
        EpgProgram immediateNext = null;
        int currentIdx = -1;
        for (int i = 0; i < sched.programs.size(); i++) {
            if (sched.programs.get(i).isActiveAt(now)) currentIdx = i;
        }
        if (currentIdx >= 0 && currentIdx + 1 < sched.programs.size()) {
            immediateNext = sched.programs.get(currentIdx + 1);
        } else if (currentIdx < 0) {
            for (EpgProgram candidate : sched.programs) {
                if (candidate.startMs > now) {
                    immediateNext = candidate;
                    break;
                }
            }
        }

        List<EpgProgram> filtered = new ArrayList<>();
        for (EpgProgram program : sched.programs) {
            boolean isCurrent = program.isActiveAt(now)
                    || (currentIdx >= 0 && program == sched.programs.get(currentIdx));
            boolean ended = program.endMs <= now;
            if (!epgShowEnded && ended && !isCurrent) {
                if (hiddenCounts != null && hiddenCounts.length >= 2) hiddenCounts[0]++;
                continue;
            }
            if (program == immediateNext || isCurrent || minSec <= 0 || program.durationSeconds >= minSec) {
                filtered.add(program);
            } else if (hiddenCounts != null && hiddenCounts.length >= 2) {
                hiddenCounts[1]++;
            }
        }

        String trimmed = query != null ? query.trim() : "";
        if (trimmed.isEmpty()) return filtered;
        if (hiddenCounts != null && hiddenCounts.length >= 2) {
            hiddenCounts[0] = 0;
            hiddenCounts[1] = 0;
        }
        String needle = FollowedProgram.stripToLettersAndDigits(trimmed);
        if (needle.isEmpty()) return filtered;
        List<EpgProgram> out = new ArrayList<>();
        for (EpgProgram program : filtered) {
            if (FollowedProgram.stripToLettersAndDigits(program.title).contains(needle)) {
                out.add(program);
            }
        }
        return out;
    }

    private ChannelItem findChannelByUid(String uid) {
        if (uid == null) return null;
        for (ChannelItem ch : channels) {
            if (uid.equals(ch.uid)) return ch;
        }
        return null;
    }

    /**
     * Opens the «دنبال کردن برنامه» editor pre-filled from the tapped EPG row.
     */
    private void openFollowProgramDialog(ChannelItem channel, EpgProgram program) {
        FollowedProgram rule = new FollowedProgram();
        if (channel != null) {
            rule.channelUid = channel.uid;
            rule.channelName = channel.name;
        }
        if (program != null) {
            rule.name = program.title;
            rule.regex = FollowedProgram.buildDefaultRegex(program.title);
            // Days default to every day; the broadcast time stays optional.
            rule.daysMask = 0x7F;
            rule.startMinutes = -1;
            rule.endMinutes = -1;
        } else if (rule.channelName.isEmpty() && !channels.isEmpty()) {
            rule.channelName = channels.get(0).name;
            rule.channelUid = channels.get(0).uid;
        }
        showFollowRuleEditor(rule);
    }

    private void showFollowRuleEditor(final FollowedProgram rule) {
        final BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_follow_program, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
                behavior.setDraggable(false);
            }
        });

        final TextView btnChannel = view.findViewById(R.id.btnFollowChannel);
        final EditText editName = view.findViewById(R.id.editFollowName);
        final EditText editStart = view.findViewById(R.id.editFollowStart);
        final EditText editEnd = view.findViewById(R.id.editFollowEnd);
        final EditText editRegex = view.findViewById(R.id.editFollowRegex);
        final TextView txtError = view.findViewById(R.id.txtFollowRegexError);
        final TextView txtPreview = view.findViewById(R.id.txtFollowPreview);
        TextView btnResetRegex = view.findViewById(R.id.btnFollowResetRegex);
        final CheckBox chkNotify = view.findViewById(R.id.chkFollowNotify);
        final CheckBox chkDial = view.findViewById(R.id.chkFollowDial);
        TextView btnCancel = view.findViewById(R.id.btnFollowCancel);
        TextView btnSave = view.findViewById(R.id.btnFollowSave);

        final TextView[] dayChips = {
                view.findViewById(R.id.followDay0), view.findViewById(R.id.followDay1),
                view.findViewById(R.id.followDay2), view.findViewById(R.id.followDay3),
                view.findViewById(R.id.followDay4), view.findViewById(R.id.followDay5),
                view.findViewById(R.id.followDay6)
        };

        final String[] selectedUid = {rule.channelUid != null ? rule.channelUid : ""};
        final String[] selectedName = {rule.channelName != null ? rule.channelName : ""};

        editName.setText(rule.name);
        editRegex.setText(rule.regex);
        if (chkNotify != null) {
            chkNotify.setChecked(rule.notifyEnabled);
        }
        if (chkDial != null) {
            chkDial.setChecked(rule.dialEnabled);
        }
        if (rule.startMinutes >= 0) editStart.setText(FollowedProgram.formatMinutes(rule.startMinutes));
        if (rule.endMinutes >= 0) editEnd.setText(FollowedProgram.formatMinutes(rule.endMinutes));

        final Runnable updateChannelLabel = () -> btnChannel.setText(
                selectedUid[0] == null || selectedUid[0].isEmpty()
                        ? "همه شبکه‌ها"
                        : (selectedName[0] != null && !selectedName[0].isEmpty() ? selectedName[0] : "شبکه انتخابی"));

        final Runnable updateDays = () -> {
            for (int i = 0; i < dayChips.length; i++) {
                if (dayChips[i] == null) continue;
                boolean selected = rule.isDaySelected(i);
                dayChips[i].setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip_default);
                dayChips[i].setTextColor(selected ? 0xFFFFFFFF : 0xFF1F2937);
            }
        };

        final Runnable refreshPreview = () -> {
            rule.name = editName.getText().toString().trim();
            rule.regex = editRegex.getText().toString().trim();
            rule.startMinutes = FollowedProgram.parseMinutes(editStart.getText().toString());
            rule.endMinutes = FollowedProgram.parseMinutes(editEnd.getText().toString());
            rule.channelUid = selectedUid[0] != null ? selectedUid[0] : "";
            rule.channelName = selectedName[0] != null ? selectedName[0] : "";

            String error = rule.validateRegex();
            if (error != null) {
                txtError.setText(error);
                txtError.setVisibility(View.VISIBLE);
                txtPreview.setText("نتیجه تطبیق: عبارت منظم نامعتبر است");
                return;
            }
            txtError.setVisibility(View.GONE);

            // Live match preview against today's cached schedules (shorter than
            // the configured minimum duration are ignored and repeats merged).
            List<String> lines = new ArrayList<>();
            boolean anyChannelHasSchedule = false;
            for (ChannelItem channel : channels) {
                if (!rule.matchesAllChannels() && !channel.uid.equals(rule.channelUid)) continue;
                ChannelSchedule sched = epgManager.getValidSchedule(channel.uid);
                if (sched == null) continue;
                anyChannelHasSchedule = true;
                List<EpgProgram> matches = followedPrograms.previewMatches(
                        rule, channel.uid, sched.programs, false, followMinDurationMinutes);
                for (EpgProgram program : matches) {
                    if (lines.size() < 6) {
                        lines.add("• " + program.getStartTimeFormatted() + " — " + channel.name
                                + ": " + program.title);
                    }
                }
            }
            int titleMatches = lines.size();
            StringBuilder sb = new StringBuilder("نتیجه تطبیق امروز: ");
            if (!anyChannelHasSchedule) {
                sb.append("جدول پخشی برای این شبکه در حافظه نیست");
            } else if (titleMatches == 0) {
                sb.append("برنامه‌ای پیدا نشد (برنامه‌های کوتاه‌تر از ")
                        .append(followMinDurationMinutes).append(" دقیقه و تکرارهای زیر ۳۰ دقیقه نادیده گرفته می‌شوند)");
            } else {
                sb.append(titleMatches).append(" برنامه");
                if (rule.startMinutes >= 0) {
                    sb.append(" (فیلتر ساعت «").append(rule.describeTime()).append("» اعمال می‌شود)");
                }
                for (String line : lines) {
                    sb.append("\n").append(line);
                }
            }
            sb.append("\nاعلان: ").append(chkNotify.isChecked() ? "فعال" : "خاموش");
            sb.append("\nشماره‌گیری خودکار (بگیر): ").append(chkDial.isChecked() ? "فعال" : "خاموش");
            txtPreview.setText(sb.toString());
        };

        updateChannelLabel.run();
        updateDays.run();

        btnChannel.setOnClickListener(v -> {
            final List<String> names = new ArrayList<>();
            names.add("همه شبکه‌ها");
            for (ChannelItem ch : channels) names.add(ch.name);
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("انتخاب شبکه")
                    .setItems(names.toArray(new String[0]), (d, which) -> {
                        if (which == 0) {
                            selectedUid[0] = "";
                            selectedName[0] = "";
                        } else {
                            ChannelItem ch = channels.get(which - 1);
                            selectedUid[0] = ch.uid;
                            selectedName[0] = ch.name;
                        }
                        updateChannelLabel.run();
                        refreshPreview.run();
                    })
                    .show();
        });

        for (int i = 0; i < dayChips.length; i++) {
            final int dayIndex = i;
            if (dayChips[i] == null) continue;
            dayChips[i].setOnClickListener(v -> {
                rule.setDaySelected(dayIndex, !rule.isDaySelected(dayIndex));
                updateDays.run();
                refreshPreview.run();
            });
        }

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s1, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s1, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                refreshPreview.run();
            }
        };
        editName.addTextChangedListener(watcher);
        editRegex.addTextChangedListener(watcher);
        editStart.addTextChangedListener(watcher);
        editEnd.addTextChangedListener(watcher);

        btnResetRegex.setOnClickListener(v -> {
            editRegex.setText(FollowedProgram.buildDefaultRegex(editName.getText().toString()));
            refreshPreview.run();
        });

        if (chkNotify != null) {
            chkNotify.setOnCheckedChangeListener((b, checked) -> refreshPreview.run());
        }
        if (chkDial != null) {
            chkDial.setOnCheckedChangeListener((b, checked) -> refreshPreview.run());
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnSave.setOnClickListener(v -> {
            rule.name = editName.getText().toString().trim();
            rule.regex = editRegex.getText().toString().trim();
            rule.startMinutes = FollowedProgram.parseMinutes(editStart.getText().toString());
            rule.endMinutes = FollowedProgram.parseMinutes(editEnd.getText().toString());
            rule.channelUid = selectedUid[0] != null ? selectedUid[0] : "";
            rule.channelName = selectedName[0] != null ? selectedName[0] : "";

            if (rule.name.isEmpty()) {
                rule.name = rule.regex.isEmpty() ? "برنامه دنبال‌شده" : rule.regex;
            }
            String error = rule.validateRegex();
            if (error != null) {
                txtError.setText(error);
                txtError.setVisibility(View.VISIBLE);
                return;
            }
            if (!editStart.getText().toString().trim().isEmpty() && rule.startMinutes < 0) {
                txtError.setText("ساعت شروع نامعتبر است (مثال: 16:50)");
                txtError.setVisibility(View.VISIBLE);
                return;
            }
            if (!editEnd.getText().toString().trim().isEmpty() && rule.endMinutes < 0) {
                txtError.setText("ساعت پایان نامعتبر است (مثال: 17:30)");
                txtError.setVisibility(View.VISIBLE);
                return;
            }
            if (rule.daysMask == 0) {
                showToast("حداقل یک روز پخش را انتخاب کنید", false);
                return;
            }
            rule.notifyEnabled = chkNotify != null && chkNotify.isChecked();
            rule.dialEnabled = chkDial != null && chkDial.isChecked();
            if (rule.regex.isEmpty() && rule.name.isEmpty()) {
                showToast("نام برنامه یا عبارت منظم لازم است", false);
                return;
            }
            followedPrograms.upsert(rule);
            // Re-arm every alarm of this rule from its current flags.
            cancelFollowReminders(rule);
            scheduleFollowedReminders();
            refreshFollowedSections();
            String modeText = rule.notifyEnabled && rule.dialEnabled
                    ? "اطلاع‌رسانی و شماره‌گیری خودکار فعال است"
                    : rule.notifyEnabled
                    ? "اطلاع‌رسانی فعال است"
                    : rule.dialEnabled
                    ? "شماره‌گیری خودکار (بگیر) فعال است"
                    : "بدون اطلاع‌رسانی";
            showToast("«" + rule.name + "» دنبال می‌شود و " + modeText, true);
            dialog.dismiss();
        });

        refreshPreview.run();
        dialog.show();
    }

    /** Schedules «خبرم کن» / «بگیر» alarms for today's upcoming followed-program airings. */
    private void scheduleFollowedReminders() {
        if (followedPrograms == null || epgManager == null) return;
        long now = System.currentTimeMillis();
        for (FollowedProgramManager.Airing airing
                : followedPrograms.getUpcomingAirings(channels, epgManager, now, followMinDurationMinutes)) {
            if (airing.program.startMs <= now) continue;
            if (airing.rule == null) continue;
            // Notifications and auto-dial are both opt-in per rule.
            if (airing.rule.notifyEnabled) {
                EpgReminderManager.scheduleReminder(this, airing.channel.uid, airing.channel.name,
                        airing.program.title, airing.program.startMs, airing.program.endMs);
            }
            if (airing.rule.dialEnabled) {
                EpgReminderManager.scheduleDialReminder(this, airing.channel.uid, airing.channel.name,
                        airing.program.title, airing.program.startMs);
            }
        }
    }

    /** Removes already-scheduled alarms of a rule whose notifications were turned off. */
    private void cancelFollowReminders(FollowedProgram rule) {
        cancelFollowReminders(rule, true, true);
    }

    /** Removes the notify and/or auto-dial alarms of a rule for upcoming programs. */
    private void cancelFollowReminders(FollowedProgram rule, boolean cancelNotify, boolean cancelDial) {
        if (rule == null || epgManager == null) return;
        long now = System.currentTimeMillis();
        for (ChannelItem channel : channels) {
            if (!rule.matchesAllChannels() && !channel.uid.equals(rule.channelUid)) continue;
            ChannelSchedule schedule = epgManager.getValidSchedule(channel.uid);
            if (schedule == null) continue;
            for (EpgProgram program : schedule.programs) {
                if (program.startMs > now && rule.matchesTitle(program.title) && rule.matchesTime(program)) {
                    if (cancelNotify) {
                        EpgReminderManager.cancelReminder(this, channel.uid, program.startMs);
                    }
                    if (cancelDial) {
                        EpgReminderManager.cancelDialReminder(this, channel.uid, program.startMs);
                    }
                }
            }
        }
    }

    /** Rebuilds today's airings + rule list inside the open settings sheet. */
    private void refreshFollowedSections() {
        renderFollowedAirings();
        renderFollowedRules();
    }

    /** "پخش امروز" list of the followed-programs drawer. */
    private void renderFollowedAirings() {
        if (containerFollowedAirings == null) return;
        containerFollowedAirings.removeAllViews();

        List<FollowedProgramManager.Airing> airings =
                followedPrograms.getTodayAirings(channels, epgManager, followMinDurationMinutes);
        long now = System.currentTimeMillis();
        int rendered = 0;
        for (FollowedProgramManager.Airing airing : airings) {
            // Ended programs are hidden unless the user toggles them back on.
            if (!followShowEnded && airing.program.endMs <= now) continue;
            rendered++;
            View row = LayoutInflater.from(this)
                    .inflate(R.layout.item_follow_airing, containerFollowedAirings, false);
            TextView time = row.findViewById(R.id.txtFollowAiringTime);
            TextView channel = row.findViewById(R.id.txtFollowAiringChannel);
            TextView title = row.findViewById(R.id.txtFollowAiringTitle);
            time.setText(airing.program.getStartTimeFormatted() + "-" + airing.program.getEndTimeFormatted());
            channel.setText(airing.channel != null ? airing.channel.name : "");
            title.setText(airing.program.title);
            boolean live = airing.program.isActiveAt(now);
            boolean past = airing.program.endMs <= now;
            row.setAlpha(past ? 0.55f : 1f);
            if (live) {
                // Same look as the "در حال پخش" row of the EPG sheet.
                row.setBackgroundResource(R.drawable.bg_model_selected);
            }
            containerFollowedAirings.addView(row);
        }
        if (txtFollowedAiringsEmpty != null) {
            txtFollowedAiringsEmpty.setVisibility(rendered == 0 ? View.VISIBLE : View.GONE);
        }
    }

    /** Rules list of the dedicated rules drawer. */
    private void renderFollowedRules() {
        if (containerFollowedRules == null) return;
        containerFollowedRules.removeAllViews();

        List<FollowedProgram> rules = followedPrograms.load();
        for (FollowedProgram rule : rules) {
            View row = LayoutInflater.from(this)
                    .inflate(R.layout.item_follow_rule, containerFollowedRules, false);
            TextView name = row.findViewById(R.id.txtFollowRuleName);
            TextView details = row.findViewById(R.id.txtFollowRuleDetails);
            TextView btnEdit = row.findViewById(R.id.btnFollowRuleEdit);
            TextView btnDelete = row.findViewById(R.id.btnFollowRuleDelete);
            TextView btnNotify = row.findViewById(R.id.btnFollowRuleNotify);
            TextView btnDial = row.findViewById(R.id.btnFollowRuleDial);
            name.setText(rule.name);
            String channelLabel = rule.matchesAllChannels()
                    ? "همه شبکه‌ها"
                    : (rule.channelName != null && !rule.channelName.isEmpty() ? rule.channelName : "شبکه");
            details.setText(channelLabel + " • " + rule.describeDays() + " • " + rule.describeTime());

            btnNotify.setText(rule.notifyEnabled ? "اطلاع‌رسانی روشن" : "اطلاع‌رسانی خاموش");
            btnNotify.setBackgroundResource(rule.notifyEnabled
                    ? R.drawable.bg_btn_notify_active : R.drawable.bg_chip_default);
            btnNotify.setTextColor(rule.notifyEnabled ? 0xFFFFFFFF : 0xFF6B7280);
            btnNotify.setOnClickListener(v -> {
                FollowedProgram fresh = followedPrograms.findById(rule.id);
                FollowedProgram target = fresh != null ? fresh : rule;
                target.notifyEnabled = !target.notifyEnabled;
                followedPrograms.upsert(target);
                if (!target.notifyEnabled) {
                    cancelFollowReminders(target, true, false);
                } else {
                    scheduleFollowedReminders();
                }
                refreshFollowedSections();
                showToast(target.notifyEnabled
                        ? "اطلاع‌رسانی این برنامه روشن شد" : "اطلاع‌رسانی این برنامه خاموش شد", true);
            });

            btnDial.setText(rule.dialEnabled ? "بگیر روشن" : "بگیر خاموش");
            btnDial.setBackgroundResource(rule.dialEnabled
                    ? R.drawable.bg_btn_notify_active : R.drawable.bg_chip_default);
            btnDial.setTextColor(rule.dialEnabled ? 0xFFFFFFFF : 0xFF6B7280);
            btnDial.setOnClickListener(v -> {
                FollowedProgram fresh = followedPrograms.findById(rule.id);
                FollowedProgram target = fresh != null ? fresh : rule;
                target.dialEnabled = !target.dialEnabled;
                followedPrograms.upsert(target);
                if (!target.dialEnabled) {
                    cancelFollowReminders(target, false, true);
                } else {
                    scheduleFollowedReminders();
                }
                refreshFollowedSections();
                showToast(target.dialEnabled
                        ? "شماره‌گیری خودکار (بگیر) این برنامه روشن شد"
                        : "شماره‌گیری خودکار (بگیر) این برنامه خاموش شد", true);
            });
            btnEdit.setOnClickListener(v -> showFollowRuleEditor(followedPrograms.findById(rule.id) != null
                    ? followedPrograms.findById(rule.id)
                    : rule));
            btnDelete.setOnClickListener(v -> {
                cancelFollowReminders(rule);
                followedPrograms.remove(rule.id);
                refreshFollowedSections();
                showToast("برنامه از دنبال‌شده‌ها حذف شد", true);
            });
            containerFollowedRules.addView(row);
        }
        if (txtFollowedRulesEmpty != null) {
            txtFollowedRulesEmpty.setVisibility(rules.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    /** Opens the system battery-optimization list so reminders are not delayed. */
    /** Lets the user pick the notification sound (or silence) for reminders. */
    private void openNotificationSoundPicker() {
        try {
            Intent intent = new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER);
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
                    android.media.RingtoneManager.TYPE_NOTIFICATION);
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, "صدای اعلان یادآور پخش");
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true);
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,
                    android.provider.Settings.System.DEFAULT_NOTIFICATION_URI);

            String current = EpgReminderManager.getSoundUri(this);
            Uri existing;
            if (EpgReminderManager.SOUND_SILENT.equals(current)) {
                existing = null;
            } else if (EpgReminderManager.SOUND_DEFAULT.equals(current)) {
                existing = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI;
            } else {
                existing = Uri.parse(current);
            }
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing);
            notifySoundLauncher.launch(intent);
        } catch (Exception e) {
            showToast("انتخاب صدا در این دستگاه ممکن نیست", false);
        }
    }

    private void openBatteryOptimizationSettings() {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            showToast("این برنامه را در فهرست «بدون محدودیت» قرار دهید", true);
        } catch (Exception e) {
            showToast("تنظیمات باتری در این دستگاه باز نشد", false);
        }
    }

    private void styleFilterChip(TextView chip, boolean selected) {
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip_default);
        chip.setTextColor(selected ? 0xFFFFFFFF : 0xFF1F2937);
    }

    private static class EpgChannelChipAdapter extends RecyclerView.Adapter<EpgChannelChipAdapter.ChipVH> {
        interface OnChipSelect {
            void onSelect(ChannelItem channel);
        }

        private final List<ChannelItem> items;
        private final ImageCacheManager imageCache;
        private final boolean tvFocusEnabled;
        private final OnChipSelect onSelect;
        private String selectedUid;

        EpgChannelChipAdapter(List<ChannelItem> items, String selectedUid, ImageCacheManager imageCache,
                              boolean tvFocusEnabled, OnChipSelect onSelect) {
            this.items = items;
            this.selectedUid = selectedUid;
            this.imageCache = imageCache;
            this.tvFocusEnabled = tvFocusEnabled;
            this.onSelect = onSelect;
        }

        @NonNull
        @Override
        public ChipVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_epg_channel_chip, parent, false);
            stripTouchFocusMode(v);
            if (!tvFocusEnabled) clearFocusRings(v);
            return new ChipVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ChipVH h, int pos) {
            final ChannelItem ch = items.get(pos);
            h.txtName.setText(ch.name);
            imageCache.loadChannelLogo(ch, h.imgLogo);

            boolean sel = ch.uid.equals(selectedUid);
            h.root.setBackgroundResource(sel ? R.drawable.bg_chip_selected : R.drawable.bg_chip_default);
            h.txtName.setTextColor(sel ? 0xFFFFFFFF : 0xFF1F2937);

            h.root.setOnClickListener(v -> {
                selectedUid = ch.uid;
                notifyDataSetChanged();
                onSelect.onSelect(ch);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ChipVH extends RecyclerView.ViewHolder {
            final View root;
            final ImageView imgLogo;
            final TextView txtName;

            ChipVH(@NonNull View v) {
                super(v);
                root = v.findViewById(R.id.epgChipRoot);
                imgLogo = v.findViewById(R.id.imgEpgChipLogo);
                txtName = v.findViewById(R.id.txtEpgChipName);
            }
        }
    }

    // ==================== BOTTOM SHEET: EDIT CHANNEL CODES ====================

    private void openEditCodesSheet() {
        BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_edit_codes, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        view.findViewById(R.id.btnCloseEditSheet).setOnClickListener(v -> dialog.dismiss());

        final Map<String, String> draftCodes = new HashMap<>();
        for (ChannelItem ch : channels) {
            draftCodes.put(ch.uid, ch.code != null ? ch.code : "");
        }

        RecyclerView rv = view.findViewById(R.id.rvEditCodes);
        rv.setLayoutManager(new LinearLayoutManager(this));
        EditCodesAdapter adapter = new EditCodesAdapter(channels, draftCodes, resolveTvFocusEnabled());
        rv.setAdapter(adapter);

        activeEditCodesCallback = imported -> {
            for (ChannelItem ch : channels) {
                if (imported.containsKey(ch.uid)) {
                    draftCodes.put(ch.uid, imported.get(ch.uid));
                }
            }
            adapter.notifyDataSetChanged();
        };
        dialog.setOnDismissListener(d -> activeEditCodesCallback = null);

        view.findViewById(R.id.btnFetchCodesApi).setOnClickListener(v -> {
            showToast("در حال دریافت شماره کانال‌ها از API سپهر...", true);
            bgPool.execute(() -> {
                try {
                    String json = sepehrApi.fetchChannelsJson();
                    List<ChannelItem> fresh = SepehrApiClient.parseChannels(json, null, true);
                    mainHandler.post(() -> {
                        for (ChannelItem ch : fresh) {
                            draftCodes.put(ch.uid, ch.defaultNumber);
                        }
                        adapter.notifyDataSetChanged();
                        showToast("شماره کانال‌ها از API سپهر دریافت شد", true);
                    });
                } catch (Exception e) {
                    mainHandler.post(() -> showToast("خطا در دریافت از API سپهر", false));
                }
            });
        });

        view.findViewById(R.id.btnExportCodes).setOnClickListener(v -> {
            try {
                JSONObject out = new JSONObject();
                for (ChannelItem ch : channels) {
                    out.put(ch.uid, draftCodes.get(ch.uid));
                }
                pendingExportJson = out.toString(2);
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, "smart_remote_codes.json");
                exportLauncher.launch(intent);
            } catch (Exception e) {
                showToast("خطا در آماده سازی فایل خروجی", false);
            }
        });

        view.findViewById(R.id.btnImportCodes).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            importLauncher.launch(intent);
        });

        view.findViewById(R.id.btnSaveCodes).setOnClickListener(v -> {
            for (ChannelItem ch : channels) {
                String c = draftCodes.get(ch.uid);
                ch.code = c != null ? c.trim() : "";
                savedCodes.put(ch.uid, ch.code);
            }
            persistSavedCodes();
            channelAdapter.notifyDataSetChanged();
            showToast("کد کانال‌ها با موفقیت ذخیره شد", true);
            dialog.dismiss();
        });

        dialog.show();
        if (resolveTvFocusEnabled()) {
            rv.post(rv::requestFocus);
        }
    }

    private static class EditCodesAdapter extends RecyclerView.Adapter<EditCodesAdapter.RowVH> {
        private final List<ChannelItem> items;
        private final Map<String, String> draft;
        private final boolean tvFocusEnabled;

        EditCodesAdapter(List<ChannelItem> items, Map<String, String> draft, boolean tvFocusEnabled) {
            this.items = items;
            this.draft = draft;
            this.tvFocusEnabled = tvFocusEnabled;
        }

        @NonNull
        @Override
        public RowVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View row = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_edit_code_row, parent, false);
            stripTouchFocusMode(row);
            if (!tvFocusEnabled) clearFocusRings(row);
            return new RowVH(row);
        }

        @Override
        public void onBindViewHolder(@NonNull RowVH h, int pos) {
            ChannelItem ch = items.get(pos);
            h.txtName.setText(ch.name);
            h.txtUid.setText(ch.uid);

            if (h.watcher != null) h.edtCode.removeTextChangedListener(h.watcher);
            String val = draft.get(ch.uid);
            h.edtCode.setText(val != null ? val : "");
            h.watcher = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    draft.put(ch.uid, s.toString().trim());
                }
            };
            h.edtCode.addTextChangedListener(h.watcher);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class RowVH extends RecyclerView.ViewHolder {
            final TextView txtName;
            final TextView txtUid;
            final EditText edtCode;
            TextWatcher watcher;

            RowVH(@NonNull View v) {
                super(v);
                txtName = v.findViewById(R.id.txtEditChannelName);
                txtUid = v.findViewById(R.id.txtEditChannelUid);
                edtCode = v.findViewById(R.id.edtChannelCode);
            }
        }
    }

    // ==================== BOTTOM SHEET: TV MODEL SELECTOR (IRREMOTE DB) ====================

    private void openTvModelSheet() {
        BottomSheetDialog dialog = trackSheet(new BottomSheetDialog(this, R.style.Theme_SmartRemote_BottomSheetDialog));
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_tv_model, null);
        configureDialogFocus(view);
        dialog.setContentView(view);

        view.findViewById(R.id.btnCloseTvSheet).setOnClickListener(v -> dialog.dismiss());

        TextView txtStatus = view.findViewById(R.id.txtIrStatus);
        if (irManager.hasIrEmitter()) {
            txtStatus.setText("فرستنده مادون قرمز گوشی فعال است");
            txtStatus.setTextColor(0xFF059669);
        } else {
            txtStatus.setText("این دستگاه فاقد فرستنده مادون قرمز (IR) است");
            txtStatus.setTextColor(0xFFD97706);
        }

        TextView tabTv = view.findViewById(R.id.tabTv);
        TextView tabCable = view.findViewById(R.id.tabCable);
        EditText edtSearch = view.findViewById(R.id.edtBrandSearch);
        RecyclerView rvModels = view.findViewById(R.id.rvTvModels);
        CheckBox chkPulse = view.findViewById(R.id.chkPulseFix);

        chkPulse.setChecked(irManager.getSignalCorrector().isPulseFixEnabled());
        chkPulse.setOnCheckedChangeListener((buttonView, isChecked) ->
                irManager.getSignalCorrector().setPulseFixEnabled(isChecked));

        final String[] activeCategory = {irManager.getSelectedCategory()};
        final List<IrManager.BrandItem> filtered = new ArrayList<>();

        rvModels.setLayoutManager(new GridLayoutManager(this, 2));
        TvModelAdapter adapter = new TvModelAdapter(filtered, irManager, (brand) -> {
            irManager.setSelectedModel(activeCategory[0], brand.name);
            syncHeaderState();
            showToast("مدل " + brand.name + " انتخاب شد", true);
        }, resolveTvFocusEnabled());
        rvModels.setAdapter(adapter);

        Runnable applyFilter = () -> {
            String q = edtSearch.getText().toString().trim().toLowerCase(Locale.US);
            List<IrManager.BrandItem> all = irManager.getBrands(activeCategory[0]);
            filtered.clear();
            for (IrManager.BrandItem b : all) {
                if (q.isEmpty() || b.name.toLowerCase(Locale.US).contains(q)) {
                    filtered.add(b);
                }
            }
            adapter.setActiveCategory(activeCategory[0]);
            adapter.notifyDataSetChanged();

            boolean isTv = "TV".equals(activeCategory[0]);
            tabTv.setBackgroundResource(isTv ? R.drawable.bg_sheet_btn_cyan : R.drawable.bg_sheet_btn_white);
            tabTv.setTextColor(isTv ? 0xFFFFFFFF : 0xFF1F2937);
            tabCable.setBackgroundResource(!isTv ? R.drawable.bg_sheet_btn_cyan : R.drawable.bg_sheet_btn_white);
            tabCable.setTextColor(!isTv ? 0xFFFFFFFF : 0xFF1F2937);
        };

        tabTv.setOnClickListener(v -> {
            activeCategory[0] = "TV";
            applyFilter.run();
        });
        tabCable.setOnClickListener(v -> {
            activeCategory[0] = "Cable";
            applyFilter.run();
        });
        edtSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilter.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        view.findViewById(R.id.btnTestPower).setOnClickListener(v -> {
            if (irManager.sendButtonOnce(IrManager.ID_POWER)) {
                showToast("ارسال فرمان تست پاور برای " + irManager.getSelectedBrand(), true);
            }
        });
        view.findViewById(R.id.btnConfirmTvModel).setOnClickListener(v -> dialog.dismiss());

        applyFilter.run();
        dialog.show();
        if (resolveTvFocusEnabled()) {
            rvModels.post(rvModels::requestFocus);
        }
    }

    private static class TvModelAdapter extends RecyclerView.Adapter<TvModelAdapter.ModelVH> {
        interface OnSelect {
            void onSelected(IrManager.BrandItem brand);
        }

        private final List<IrManager.BrandItem> items;
        private final IrManager irManager;
        private final OnSelect onSelect;
        private final boolean tvFocusEnabled;
        private String activeCategory = "TV";

        TvModelAdapter(List<IrManager.BrandItem> items, IrManager irManager, OnSelect onSelect,
                       boolean tvFocusEnabled) {
            this.items = items;
            this.irManager = irManager;
            this.onSelect = onSelect;
            this.tvFocusEnabled = tvFocusEnabled;
        }

        void setActiveCategory(String cat) {
            this.activeCategory = cat;
        }

        @NonNull
        @Override
        public ModelVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View row = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_tv_model, parent, false);
            stripTouchFocusMode(row);
            if (!tvFocusEnabled) clearFocusRings(row);
            return new ModelVH(row);
        }

        @Override
        public void onBindViewHolder(@NonNull ModelVH h, int pos) {
            IrManager.BrandItem b = items.get(pos);
            h.txtBrand.setText(b.name);
            h.txtCount.setText(b.buttonCount + " کلید");

            boolean sel = activeCategory.equals(irManager.getSelectedCategory())
                    && b.name.equals(irManager.getSelectedBrand());
            h.root.setBackgroundResource(sel ? R.drawable.bg_model_selected : R.drawable.bg_model_default);
            h.imgCheck.setVisibility(sel ? View.VISIBLE : View.GONE);

            h.root.setOnClickListener(v -> {
                onSelect.onSelected(b);
                notifyDataSetChanged();
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ModelVH extends RecyclerView.ViewHolder {
            final View root;
            final TextView txtBrand;
            final TextView txtCount;
            final ImageView imgCheck;

            ModelVH(@NonNull View v) {
                super(v);
                root = v.findViewById(R.id.modelItemRoot);
                txtBrand = v.findViewById(R.id.txtBrandName);
                txtCount = v.findViewById(R.id.txtBrandCount);
                imgCheck = v.findViewById(R.id.imgModelSelected);
            }
        }
    }

    // ==================== PERSISTENCE & HELPERS ====================

    private void syncHeaderState() {
        if (btnRefresh == null) return;
        btnRefresh.setEnabled(!isRefreshing);
        btnRefresh.setAlpha(isRefreshing ? 0.65f : 1f);
        if (isRefreshing) {
            if (refreshSpinAnimator == null) {
                refreshSpinAnimator = ObjectAnimator.ofFloat(btnRefresh, View.ROTATION, 0f, 360f);
                refreshSpinAnimator.setDuration(900);
                refreshSpinAnimator.setRepeatCount(ValueAnimator.INFINITE);
                refreshSpinAnimator.setInterpolator(new LinearInterpolator());
            }
            if (!refreshSpinAnimator.isStarted()) refreshSpinAnimator.start();
        } else if (refreshSpinAnimator != null) {
            refreshSpinAnimator.cancel();
            btnRefresh.setRotation(0f);
        }

        if (ImageCacheManager.MODE_SEPEHR_PREVIEW.equals(frameSource)) {
            TooltipCompat.setTooltipText(btnCaptureFrames, "بروزرسانی تصاویر پیش‌نمایش سپهر");
        } else {
            TooltipCompat.setTooltipText(btnCaptureFrames, "دریافت فریم اول");
        }
        btnCaptureFrames.setAlpha(isCapturingFrames ? 0.65f : 1f);

        if (btnFetchAllEpg != null) {
            btnFetchAllEpg.setAlpha(epgBatchProgressText != null ? 0.6f : 1f);
            TooltipCompat.setTooltipText(btnFetchAllEpg, epgBatchProgressText != null
                    ? epgBatchProgressText
                    : "دریافت جدول پخش همه شبکه‌ها");
        }

        if (frameProgressText != null) {
            txtHeaderProgress.setText(frameProgressText);
            txtHeaderProgress.setVisibility(View.VISIBLE);
        } else if (isRefreshing) {
            txtHeaderProgress.setText("در حال بروزرسانی لیست شبکه‌ها...");
            txtHeaderProgress.setVisibility(View.VISIBLE);
        } else {
            txtHeaderProgress.setVisibility(View.GONE);
        }
    }

    private void loadSavedCodes() {
        savedCodes.clear();
        String raw = prefs.getString(KEY_CHANNEL_CODES, "{}");
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                savedCodes.put(k, obj.optString(k, ""));
            }
        } catch (Exception ignored) {
        }
    }

    private void persistSavedCodes() {
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : savedCodes.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
            prefs.edit().putString(KEY_CHANNEL_CODES, obj.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** Registers a bottom sheet so toast messages can be drawn above it. */
    private BottomSheetDialog trackSheet(BottomSheetDialog dialog) {
        openSheets.add(new java.lang.ref.WeakReference<>(dialog));
        return dialog;
    }

    private BottomSheetDialog topShowingSheet() {
        for (int i = openSheets.size() - 1; i >= 0; i--) {
            BottomSheetDialog d = openSheets.get(i).get();
            if (d == null) {
                openSheets.remove(i);
                continue;
            }
            if (d.isShowing()) return d;
        }
        return null;
    }

    private void showToast(String message, boolean success) {
        // A bottom sheet lives in its own window above the activity, so the
        // activity chip would be hidden behind it. Draw the chip inside the
        // sheet's window instead (and let the user dismiss it by tapping).
        BottomSheetDialog sheet = topShowingSheet();
        if (sheet != null && showToastInSheet(sheet, message, success)) {
            return;
        }

        toastText.setText(message);
        toastIcon.setColorFilter(success ? 0xFF34D399 : 0xFFF87171);
        toastChip.setVisibility(View.VISIBLE);
        toastChip.setAlpha(1f);
        toastChip.setOnClickListener(v -> {
            if (hideToastRunnable != null) mainHandler.removeCallbacks(hideToastRunnable);
            toastChip.setVisibility(View.GONE);
        });

        if (hideToastRunnable != null) mainHandler.removeCallbacks(hideToastRunnable);
        hideToastRunnable = () -> toastChip.animate().alpha(0f).setDuration(220)
                .withEndAction(() -> toastChip.setVisibility(View.GONE)).start();
        mainHandler.postDelayed(hideToastRunnable, 3200);
    }

    /** Draws a dismissible chip at the top of the sheet's window (above the sheet). */
    private boolean showToastInSheet(BottomSheetDialog sheet, String message, boolean success) {
        android.view.Window window = sheet.getWindow();
        if (window == null) return false;
        View decor = window.getDecorView();
        if (!(decor instanceof ViewGroup)) return false;
        final ViewGroup root = (ViewGroup) decor;

        View previous = root.findViewWithTag(TOAST_TAG);
        if (previous != null) root.removeView(previous);

        LinearLayout chip = new LinearLayout(this);
        chip.setTag(TOAST_TAG);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackgroundResource(R.drawable.bg_toast_chip);
        chip.setElevation(dp(16));
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));

        ImageView icon = new ImageView(this);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        iconLp.setMarginEnd(dp(7));
        icon.setLayoutParams(iconLp);
        icon.setImageResource(R.drawable.ic_check);
        icon.setColorFilter(success ? 0xFF34D399 : 0xFFF87171);

        TextView text = new TextView(this);
        text.setText(message);
        text.setTextColor(0xFFFFFFFF);
        text.setTextSize(12f);
        text.setMaxWidth(dp(280));

        chip.addView(icon);
        chip.addView(text);
        chip.setOnClickListener(v -> root.removeView(chip));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(16) + getStatusBarHeightPx();
        chip.setLayoutParams(lp);
        chip.setAlpha(0f);
        root.addView(chip);
        chip.animate().alpha(1f).setDuration(160).start();

        mainHandler.postDelayed(() -> {
            if (chip.getParent() == root) root.removeView(chip);
        }, 3600);
        return true;
    }

    @Override
    public void onBackPressed() {
        if (isFullscreen) {
            exitFullscreen();
            return;
        }
        if (isRemotePanelOpen) {
            toggleRemotePanel();
            return;
        }
        if (isPlayerOpen) {
            closePlayer();
            return;
        }
        super.onBackPressed();
    }

    // ==================== TV REMOTE (D-PAD / MEDIA KEYS) ====================

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_GUIDE) {
            toggleRemotePanel();
            return true;
        }
        if (isPlayerOpen) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    togglePlayPause();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                case KeyEvent.KEYCODE_CHANNEL_UP:
                    stepChannel(1);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                case KeyEvent.KEYCODE_CHANNEL_DOWN:
                    stepChannel(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (!isInPlayerArea(getCurrentFocus())) {
                        showPlayerControls(true);
                        btnPlayerPlayPause.requestFocus();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (!controlsVisible && !isInPlayerArea(getCurrentFocus())) {
                        showPlayerControls(true);
                        btnPlayerPlayPause.requestFocus();
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean isInPlayerArea(View v) {
        while (v != null) {
            if (v == playerAspectBox) return true;
            if (v.getParent() instanceof View) {
                v = (View) v.getParent();
            } else {
                return false;
            }
        }
        return false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (exoPlayer != null && exoPlayer.isPlaying()) {
            exoPlayer.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        if (refreshSpinAnimator != null) {
            refreshSpinAnimator.cancel();
            refreshSpinAnimator = null;
        }
        if (exoPlayer != null) {
            exoPlayer.release();
            exoPlayer = null;
        }
        irManager.release();
        frameExtractor.shutdown();
        imageCache.shutdown();
        epgManager.shutdown();
        bgPool.shutdownNow();
    }
}
