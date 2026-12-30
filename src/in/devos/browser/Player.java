package in.devos.browser;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import in.devos.browser.ui.SpatialEffects;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.*;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class Player {
    private static final String POS_PREFS = "player_positions";
    private static final int MAX_SAVED_POSITIONS = 50;
    private static final long MIN_RESUME_DURATION_MS = 20_000L;
    private static final long MIN_RESUME_POS_MS = 3_000L;
    private static final float[] SPEED_RATES = in.devos.browser.engine.PlaybackPrefs.SPEED_RATES;
    private static final String[] SPEED_LABELS = in.devos.browser.engine.PlaybackPrefs.SPEED_LABELS;
    private long seekStepMs = 10_000L;
    private int subtitleStyleMode = 0; // 0=Standard, 1=High Contrast, 2=Large, 3=Minimal
    private Uri externalSubUri;
    private String externalSubMime;
    private String externalSubRawText;
    private long subtitleDelayMs = 0L;
    private java.io.File tempDelayedSubFile;
    private final java.util.List<java.io.File> staleSubFiles = new java.util.ArrayList<>();
    private final java.util.concurrent.atomic.AtomicInteger subtitleLoadGen = new java.util.concurrent.atomic.AtomicInteger(0);
    private final java.util.concurrent.ExecutorService subtitleExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread th = new Thread(r, "browseros-sub-io");
            th.setDaemon(true);
            return th;
        });
    private volatile boolean dismissed;

    final Browser b;
    final Dialog dialog;
    final FrameLayout stage;
    final PlayerView video;
    final ExoPlayer engine;
    final LinkedHashMap<String, String> sources;
    final Button toggle, quality, speed, save, lockBtn, tracksBtn, unlockBtn, backSkip, fwdSkip, rotateBtn;
    final ImageButton aspectBtn;
    final SeekBar seek;
    final TextView clock, hint, hudTitle, titleView, liveBadge, errorText;
    final LinearLayout hudBox;
    final FrameLayout hudTrack;
    final View hudFill;
    final ProgressBar spinner;
    final LinearLayout top, footer, errorBox;
    final AudioManager audioManager;
    final int maxStreamVolume;
    final int touchSlop;
    final int originalOrientation;
    final String referer, userAgent, customTitle;

    final Map<String, Hls.Variant> variants = new LinkedHashMap<>();
    String url;
    long position;
    long durationMs = C.TIME_UNSET;
    float rate = 1f;
    private static final int ORIENT_AUTO = 0, ORIENT_LAND = 1, ORIENT_PORT = 2;
    int orientMode = ORIENT_AUTO;
    boolean landscape;
    boolean qualityAvailable = true;
    boolean ready;
    boolean playing = true;
    boolean dragging;
    boolean locked;
    boolean zoomed;
    boolean errorVisible;
    boolean speedBoost;
    boolean variantsLoading;
    boolean pendingSave;
    boolean manualQuality;
    boolean loopEnabled;
    boolean muted;
    boolean bgAudioEnabled;
    boolean handedOffToService;
    boolean hasExternalSubtitle;
    boolean sleepAtEnd;
    long sleepDeadlineMs;
    long abStartMs = -1, abEndMs = -1;
    int aspectMode = 0; // 0=FIT, 1=ZOOM, 2=FILL, 3=FIXED_WIDTH
    final MediaPlaybackService.Controller bgController = new MediaPlaybackService.Controller() {
        @Override public void onMediaToggle() {
            b.runOnUiThread(() -> {
                if (handedOffToService) return;
                toggle();
                if (bgAudioEnabled && !b.guest) {
                    MediaPlaybackService.update(
                        b.getApplicationContext(), resolveTitle(), playing,
                        Math.max(0L, engine.getCurrentPosition()), validDuration(), rate);
                }
            });
        }
        @Override public void onMediaStop() {
            b.runOnUiThread(() -> {
                bgAudioEnabled = false;
                if (!handedOffToService) dialog.dismiss();
            });
        }
        @Override public void onMediaSeekTo(long positionMs) {
            b.runOnUiThread(() -> {
                if (handedOffToService || !engine.isCurrentMediaItemSeekable()) return;
                long dur = validDuration();
                long target = Math.max(0L, positionMs);
                if (dur > 0) target = Math.min(dur, target);
                engine.seekTo(target);
                if (bgAudioEnabled && !b.guest) {
                    MediaPlaybackService.update(
                        b.getApplicationContext(), resolveTitle(), playing,
                        target, dur, rate);
                }
            });
        }
        @Override public void onMediaSeekBy(long deltaMs) {
            b.runOnUiThread(() -> {
                if (handedOffToService) return;
                jump(deltaMs, false);
                if (bgAudioEnabled && !b.guest) {
                    MediaPlaybackService.update(
                        b.getApplicationContext(), resolveTitle(), playing,
                        Math.max(0L, engine.getCurrentPosition()), validDuration(), rate);
                }
            });
        }
    };
    androidx.media3.common.Player.Listener engineListener;

    long pendingSeekTarget = -1;
    int pendingSeekDelta;
    int lastSeekSide;
    long lastSeekTapTime;
    boolean swallowedTap;
    long seekDragStartMs;

    final Runnable hide = () -> {
        if (this.playing && !this.dragging && !this.errorVisible && !this.locked) {
            controls(false);
        }
    };
    final Runnable hideUnlock;
    final Runnable clearPendingSeek;

    Player(Browser host, LinkedHashMap<String, String> choices, long start) {
        this(host, choices, start, null, null, null);
    }

    Player(Browser host, LinkedHashMap<String, String> choices, long start,
           String referer, String userAgent, String customTitle) {
        this.b = host;
        this.referer = referer;
        this.userAgent = userAgent;
        this.customTitle = customTitle != null && !customTitle.trim().isEmpty() ? customTitle.trim() : null;
        this.originalOrientation = b.getRequestedOrientation();
        this.position = Math.max(0, start);
        this.sources = choices;
        this.url = sources.keySet().iterator().next();
        this.audioManager = b.getSystemService(AudioManager.class);
        this.maxStreamVolume = audioManager != null ? audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 0;
        this.touchSlop = ViewConfiguration.get(b).getScaledTouchSlop();
        SharedPreferences playerPrefs = b.getSharedPreferences("devos_player_prefs", Context.MODE_PRIVATE);
        int savedSeekSec = in.devos.browser.engine.PlaybackPrefs.clampSeekStepSeconds(
            playerPrefs.getInt("seek_step_sec", 10));
        this.seekStepMs = savedSeekSec * 1000L;
        if (!b.guest) {
            this.rate = in.devos.browser.engine.PlaybackPrefs.clampSpeed(
                playerPrefs.getFloat("default_speed", 1f));
        }
        this.subtitleStyleMode = Math.max(0, Math.min(3, playerPrefs.getInt("subtitle_style_mode", 0)));

        MediaPlaybackService.releaseDetachedEngine();
        this.engine = buildEngine();

        dialog = new Dialog(b, android.R.style.Theme_Material_NoActionBar) {
            @Override public void onWindowFocusChanged(boolean hasFocus) {
                super.onWindowFocusChanged(hasFocus);
                if (hasFocus && !top.isShown()) applyImmersive();
            }
        };
        Window window = dialog.getWindow();
        if (window != null) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }

        stage = new FrameLayout(b);
        stage.setBackgroundColor(Color.BLACK);

        video = new PlayerView(b);
        video.setUseController(false);
        video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        video.setPlayer(engine);
        applySubtitleStyle();
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        View touch = new View(b);
        stage.addView(touch, -1, -1);

        spinner = new ProgressBar(b);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xffff7a26));
        spinner.setVisibility(View.VISIBLE);
        stage.addView(spinner, new FrameLayout.LayoutParams(b.dp(46), b.dp(46), Gravity.CENTER));

        hint = new TextView(b);
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(15);
        hint.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        hint.setBackground(SpatialEffects.glassCard(0xd9111927, 0x33ffffff, b.dp(18), b.dp(1)));
        hint.setElevation(b.dp(6));
        hint.setPadding(b.dp(18), b.dp(10), b.dp(18), b.dp(10));
        hint.setVisibility(View.GONE);
        stage.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        hudBox = new LinearLayout(b);
        hudBox.setOrientation(LinearLayout.VERTICAL);
        hudBox.setGravity(Gravity.CENTER_HORIZONTAL);
        hudBox.setBackground(SpatialEffects.glassCard(0xe00e1522, 0x3dffffff, b.dp(20), b.dp(1)));
        hudBox.setElevation(b.dp(8));
        hudBox.setPadding(b.dp(18), b.dp(12), b.dp(18), b.dp(13));
        hudBox.setVisibility(View.GONE);
        hudTitle = new TextView(b);
        hudTitle.setTextColor(Color.WHITE);
        hudTitle.setTextSize(13.5f);
        hudTitle.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        hudTitle.setGravity(Gravity.CENTER);
        hudBox.addView(hudTitle, new LinearLayout.LayoutParams(-2, -2));
        hudTrack = new FrameLayout(b);
        hudTrack.setBackground(b.round(0x38ffffff, 4));
        hudFill = new View(b);
        hudFill.setBackground(b.round(0xffff914d, 4));
        hudTrack.addView(hudFill, new FrameLayout.LayoutParams(0, -1, Gravity.START | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(b.dp(168), b.dp(6));
        trackLp.topMargin = b.dp(9);
        hudBox.addView(hudTrack, trackLp);
        stage.addView(hudBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        errorBox = new LinearLayout(b);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL);
        errorBox.setBackground(b.round(0xe6111927, 18));
        errorBox.setPadding(b.dp(24), b.dp(20), b.dp(24), b.dp(18));
        errorBox.setVisibility(View.GONE);
        errorText = new TextView(b);
        errorText.setTextColor(Color.WHITE);
        errorText.setTextSize(15);
        errorText.setGravity(Gravity.CENTER);
        errorBox.addView(errorText, new LinearLayout.LayoutParams(-2, -2));
        Button retry = control(b.t("Retry", "फिर चलाएँ"), this::retry);
        retry.setBackground(b.round(Browser.ORANGE, 20));
        retry.setPadding(b.dp(22), 0, b.dp(22), 0);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, b.dp(42));
        retryLp.topMargin = b.dp(14);
        errorBox.addView(retry, retryLp);
        stage.addView(errorBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        unlockBtn = iconTextButton("unlock", b.t("Locked · Tap to unlock", "लॉक · खोलने के लिए दबाएँ"), this::toggleLock);
        unlockBtn.setBackground(b.round(0xcc111927, 22));
        unlockBtn.setVisibility(View.GONE);
        FrameLayout.LayoutParams unlockLp = new FrameLayout.LayoutParams(-2, b.dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        unlockLp.topMargin = b.dp(22);
        stage.addView(unlockBtn, unlockLp);

        top = new LinearLayout(b);
        top.setBackgroundColor(0xb3070c16);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button closeBtn = control("×", dialog::dismiss);
        closeBtn.setContentDescription(b.t("Close player", "प्लेयर बंद करें"));
        top.addView(closeBtn, b.dp(44), -1);
        titleView = new TextView(b);
        titleView.setText(resolveTitle());
        titleView.setSingleLine();
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTextSize(14.5f);
        titleView.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titleView.setTextColor(Color.WHITE);
        top.addView(titleView, new LinearLayout.LayoutParams(0, -1, 1));

        tracksBtn = iconButton("captions", b.t("Audio and subtitles", "ऑडियो व उपशीर्षक"), this::showTracks);
        tracksBtn.setVisibility(View.GONE);
        top.addView(tracksBtn, b.dp(38), b.dp(44));

        Button pipBtn = iconButton("pip", b.t("Picture in picture", "पिक्चर-इन-पिक्चर"), this::enterPip);
        top.addView(pipBtn, b.dp(38), b.dp(44));

        lockBtn = iconButton("lock", b.t("Lock controls", "नियंत्रण लॉक करें"), this::toggleLock);
        top.addView(lockBtn, b.dp(38), b.dp(44));

        Button moreBtn = control("⋯", this::showMoreControls);
        moreBtn.setTextSize(19);
        moreBtn.setContentDescription(b.t("More player controls", "अधिक नियंत्रण"));
        top.addView(moreBtn, b.dp(36), b.dp(44));

        save = control(b.t("↓ Save", "↓ सहेजें"), this::save);
        save.setBackground(b.round(Browser.ORANGE, 18));
        save.setTextSize(12.5f);
        save.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        save.setPadding(b.dp(10), 0, b.dp(10), 0);
        if (!isLocal()) {
            LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-2, b.dp(38));
            saveLp.leftMargin = b.dp(4);
            top.addView(save, saveLp);
        } else {
            qualityAvailable = false;
        }
        top.setPadding(0, 0, b.dp(10), 0);
        stage.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        footer = new LinearLayout(b);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setBackgroundColor(0xc7070c16);
        stage.addView(footer, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        LinearLayout clockRow = new LinearLayout(b);
        clockRow.setGravity(Gravity.CENTER_VERTICAL);
        clockRow.setPadding(b.dp(14), b.dp(6), b.dp(14), 0);
        clock = new TextView(b);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(13);
        clock.setTypeface(in.devos.browser.ui.Theme.font(b, false));
        clock.setText(b.t("Loading…", "लोड हो रहा है…"));
        clockRow.addView(clock, new LinearLayout.LayoutParams(0, -2, 1));

        liveBadge = new TextView(b);
        liveBadge.setText(b.t("● LIVE", "● लाइव"));
        liveBadge.setTextColor(Color.WHITE);
        liveBadge.setTextSize(11);
        liveBadge.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        liveBadge.setBackground(b.round(0xffd93025, 8));
        liveBadge.setPadding(b.dp(8), b.dp(2), b.dp(8), b.dp(2));
        liveBadge.setVisibility(View.GONE);
        clockRow.addView(liveBadge, new LinearLayout.LayoutParams(-2, -2));
        footer.addView(clockRow, -1, -2);

        seek = new SeekBar(b);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffff7a26));
        seek.setSecondaryProgressTintList(android.content.res.ColorStateList.valueOf(0x66ffffff));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffff7a26));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x40ffffff));
        footer.addView(seek, -1, b.dp(34));

        LinearLayout row = new LinearLayout(b);
        row.setGravity(Gravity.CENTER_VERTICAL);
        toggle = control("Ⅱ", this::toggle);
        toggle.setTextSize(17);
        toggle.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        quality = control(b.t("Quality", "गुणवत्ता"), this::choose);
        quality.setSingleLine();
        quality.setEllipsize(TextUtils.TruncateAt.END);
        quality.setTextSize(12.5f);
        quality.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        backSkip = control("−" + (seekStepMs / 1000L), () -> jump(-seekStepMs, true));
        backSkip.setTextSize(12.5f);
        backSkip.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        fwdSkip = control("+" + (seekStepMs / 1000L), () -> jump(seekStepMs, true));
        fwdSkip.setTextSize(12.5f);
        fwdSkip.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        row.addView(backSkip, b.dp(38), -1);
        row.addView(toggle, b.dp(36), -1);
        row.addView(fwdSkip, b.dp(38), -1);
        row.addView(quality, new LinearLayout.LayoutParams(0, -1, 1));
        if (!qualityAvailable) quality.setVisibility(View.INVISIBLE);

        speed = control(in.devos.browser.engine.PlaybackPrefs.formatSpeedLabel(rate), this::speedMenu);
        speed.setTextSize(12.5f);
        speed.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        row.addView(speed, b.dp(42), -1);

        aspectBtn = new ImageButton(b);
        aspectBtn.setImageDrawable(tintedIcon("aspect", Color.WHITE));
        aspectBtn.setBackgroundColor(Color.TRANSPARENT);
        aspectBtn.setScaleType(ImageView.ScaleType.CENTER);
        aspectBtn.setContentDescription(b.t("Zoom video", "वीडियो फ़िट/ज़ूम"));
        aspectBtn.setOnClickListener(v -> toggleZoom());
        row.addView(aspectBtn, b.dp(36), -1);

        rotateBtn = control("↻", this::rotate);
        rotateBtn.setTextSize(11.5f);
        rotateBtn.setTypeface(in.devos.browser.ui.Theme.font(b, true));
        rotateBtn.setText("AUTO");
        rotateBtn.setTextColor(0xffff914d);
        rotateBtn.setContentDescription(b.t("Orientation: Auto-rotate", "ओरिएंटेशन: ऑटो-रोटेट"));
        row.addView(rotateBtn, b.dp(56), -1);
        footer.addView(row, -1, b.dp(48));

        stage.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, bot;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = bars.left;
                t = bars.top;
                r = bars.right;
                bot = bars.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                bot = insets.getSystemWindowInsetBottom();
            }
            top.setPadding(l, t + b.dp(4), r + b.dp(10), b.dp(4));
            footer.setPadding(l, 0, r, bot);
            FrameLayout.LayoutParams ulp = (FrameLayout.LayoutParams) unlockBtn.getLayoutParams();
            ulp.topMargin = t + b.dp(18);
            unlockBtn.setLayoutParams(ulp);
            return insets;
        });

        hideUnlock = () -> {
            if (this.locked) this.unlockBtn.setVisibility(View.GONE);
        };
        clearPendingSeek = () -> {
            this.pendingSeekTarget = -1;
            this.pendingSeekDelta = 0;
            this.lastSeekSide = 0;
            if (!this.dragging && !this.speedBoost) {
                this.hint.setVisibility(View.GONE);
                this.hudBox.setVisibility(View.GONE);
            }
        };
        gestures(touch);
        dialog.setContentView(stage);
        applyImmersive();

        dialog.setOnKeyListener((d, k, event) -> {
            if (k != KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() != KeyEvent.ACTION_UP) return true;
            if (orientMode != ORIENT_AUTO) {
                orientMode = ORIENT_AUTO;
                applyOrientationMode(true);
                return true;
            }
            dialog.dismiss();
            return true;
        });

        dialog.setOnDismissListener(d -> {
            dismissed = true;
            subtitleLoadGen.incrementAndGet();
            subtitleExecutor.shutdownNow();
            video.removeCallbacks(tick);
            video.removeCallbacks(hide);
            video.removeCallbacks(hideUnlock);
            video.removeCallbacks(clearPendingSeek);
            setKeepScreenOn(false);
            b.setRequestedOrientation(originalOrientation);
            if (!handedOffToService) {
                savePosition();
                MediaPlaybackService.detach(bgController);
                if (bgAudioEnabled) {
                    bgAudioEnabled = false;
                    MediaPlaybackService.stop(b.getApplicationContext());
                }
                video.setPlayer(null);
                if (engineListener != null) engine.removeListener(engineListener);
                engine.release();
            }
            cleanupTempSubtitleFiles();
            if (b.player == this) b.player = null;
        });

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                long dur = validDuration();
                if (dur <= 0) return;
                long target = p;
                long delta = target - seekDragStartMs;
                clock.setText(time(target) + " / " + time(dur));
                float frac = Math.max(0f, Math.min(1f, target / (float) dur));
                showHud(formatDelta(delta) + "   " + time(target) + " / " + time(dur), frac, 0xffff7a26, false);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
                seekDragStartMs = Math.max(0, engine.getCurrentPosition());
                engine.setSeekParameters(SeekParameters.CLOSEST_SYNC);
                video.removeCallbacks(hide);
            }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                hint.setVisibility(View.GONE);
                hudBox.setVisibility(View.GONE);
                engine.setSeekParameters(SeekParameters.EXACT);
                if (validDuration() > 0 && engine.isCurrentMediaItemSeekable()) {
                    engine.seekTo(s.getProgress());
                }
                controls(true);
            }
        });

        engineListener = new androidx.media3.common.Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                ready = state == androidx.media3.common.Player.STATE_READY;
                spinner.setVisibility(state == androidx.media3.common.Player.STATE_BUFFERING && !errorVisible ? View.VISIBLE : View.GONE);
                if (state == androidx.media3.common.Player.STATE_READY) {
                    errorVisible = false;
                    errorBox.setVisibility(View.GONE);
                    durationMs = engine.getDuration();
                    updateLiveState();
                    updateToggleIcon();
                    updateKeepScreenOn();
                    updateClock();
                } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                    playing = false;
                    clearPosition();
                    updateToggleIcon();
                    updateKeepScreenOn();
                    controls(true);
                } else if (state == androidx.media3.common.Player.STATE_BUFFERING) {
                    updateKeepScreenOn();
                }
            }
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                playing = isPlaying || (engine.getPlayWhenReady() && engine.getPlaybackState() == androidx.media3.common.Player.STATE_BUFFERING);
                updateToggleIcon();
                updateKeepScreenOn();
                if (bgAudioEnabled && !b.guest && !handedOffToService) {
                    MediaPlaybackService.update(
                        b.getApplicationContext(), resolveTitle(), playing,
                        Math.max(0L, engine.getCurrentPosition()), validDuration(), rate);
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                ready = false;
                playing = false;
                errorVisible = true;
                spinner.setVisibility(View.GONE);
                updateToggleIcon();
                updateKeepScreenOn();
                errorText.setText(describeError(error));
                errorBox.setVisibility(View.VISIBLE);
                controls(true);
            }
            @Override public void onVideoSizeChanged(VideoSize size) {
                label();
                Format audio = engine.getAudioFormat();
                android.util.Log.d("browserOSPlayer", "Video " + size.width + "x" + size.height +
                    " at " + engine.getCurrentPosition() + " ms, audio=" + (audio == null ? "pending" : audio.sampleMimeType));
            }
            @Override public void onTracksChanged(Tracks tracks) {
                label();
                tracksBtn.setVisibility(hasExtraTracks() ? View.VISIBLE : View.GONE);
                durationMs = engine.getDuration();
                updateLiveState();
            }
        };
        engine.addListener(engineListener);
    }

    ExoPlayer buildEngine() {
        Context appCtx = b.getApplicationContext();
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(appCtx)
            .setEnableDecoderFallback(true);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 1_500, 3_000)
            .build();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(false);
        if (userAgent != null && !userAgent.isEmpty()) http.setUserAgent(userAgent);
        if (referer != null && !referer.isEmpty()) {
            http.setDefaultRequestProperties(Collections.singletonMap("Referer", referer));
        }
        DefaultDataSource.Factory dataSource = new DefaultDataSource.Factory(appCtx, http);
        DefaultMediaSourceFactory mediaSource = new DefaultMediaSourceFactory(dataSource);
        AudioAttributes audioAttrs = new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build();
        return new ExoPlayer.Builder(appCtx, renderers)
            .setMediaSourceFactory(mediaSource)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build();
    }

    public boolean isBackgroundAudioActive() {
        return !b.guest && bgAudioEnabled && !handedOffToService;
    }

    public void handoffToBackgroundService() {
        if (b.guest || !bgAudioEnabled || handedOffToService) {
            dialog.dismiss();
            return;
        }
        handedOffToService = true;
        savePosition();
        MediaPlaybackService.detach(bgController);
        if (engineListener != null) engine.removeListener(engineListener);
        video.removeCallbacks(tick);
        video.removeCallbacks(hide);
        video.removeCallbacks(hideUnlock);
        video.removeCallbacks(clearPendingSeek);
        setKeepScreenOn(false);
        b.setRequestedOrientation(originalOrientation);
        video.setPlayer(null);
        MediaPlaybackService.handoffEngine(
            b.getApplicationContext(),
            engine,
            resolveTitle(),
            validDuration()
        );
        dialog.dismiss();
    }

    boolean isLocal() {
        return url != null && url.startsWith("file:");
    }

    String resolveTitle() {
        if (isLocal()) return sources.get(url);
        if (customTitle != null) return customTitle;
        String host = Uri.parse(url).getHost();
        return host != null ? host : sources.get(url);
    }

    void applyImmersive() {
        Window w = dialog.getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    void setKeepScreenOn(boolean keep) {
        Window w = dialog.getWindow();
        if (w == null) return;
        if (keep) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void updateKeepScreenOn() {
        int state = engine.getPlaybackState();
        boolean active = playing && !errorVisible &&
            (state == androidx.media3.common.Player.STATE_READY || state == androidx.media3.common.Player.STATE_BUFFERING);
        setKeepScreenOn(active);
    }

    android.graphics.drawable.Drawable tintedIcon(String name, int color) {
        int id = b.getResources().getIdentifier(name, "drawable", b.getPackageName());
        android.graphics.drawable.Drawable d = b.getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0, 0, b.dp(22), b.dp(22));
        return d;
    }

    Button control(String label, Runnable task) {
        Button v = b.button(label, task);
        v.setTextColor(Color.WHITE);
        v.setBackgroundColor(Color.TRANSPARENT);
        return v;
    }

    Button iconButton(String iconName, String description, Runnable task) {
        Button v = control("", task);
        v.setCompoundDrawables(null, tintedIcon(iconName, Color.WHITE), null, null);
        v.setPadding(0, b.dp(11), 0, 0);
        v.setContentDescription(description);
        return v;
    }

    Button iconTextButton(String iconName, String label, Runnable task) {
        Button v = control(label, task);
        v.setCompoundDrawables(tintedIcon(iconName, Color.WHITE), null, null, null);
        v.setCompoundDrawablePadding(b.dp(8));
        v.setTextSize(13);
        v.setPadding(b.dp(14), 0, b.dp(16), 0);
        return v;
    }

    long validDuration() {
        long d = engine.getDuration();
        if (d == C.TIME_UNSET || d <= 0) d = durationMs;
        if (d == C.TIME_UNSET || d <= 0) return -1;
        return Math.min(d, 1_000_000_000L);
    }

    void updateLiveState() {
        boolean live = engine.isCurrentMediaItemLive();
        boolean seekable = !live && engine.isCurrentMediaItemSeekable() && validDuration() > 0;
        liveBadge.setVisibility(live ? View.VISIBLE : View.GONE);
        seek.setEnabled(seekable);
        backSkip.setEnabled(seekable);
        fwdSkip.setEnabled(seekable);
        float alpha = seekable ? 1f : 0.4f;
        seek.setAlpha(alpha);
        backSkip.setAlpha(alpha);
        fwdSkip.setAlpha(alpha);
    }

    void updateToggleIcon() {
        if (engine.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) {
            toggle.setText("↻");
            toggle.setContentDescription(b.t("Replay", "फिर से चलाएँ"));
        } else if (playing) {
            toggle.setText("Ⅱ");
            toggle.setContentDescription(b.t("Pause", "रोकें"));
        } else {
            toggle.setText("▶");
            toggle.setContentDescription(b.t("Play", "चलाएँ"));
        }
    }

    void updateClock() {
        if (errorVisible) {
            clock.setText(b.t("Playback error", "वीडियो में त्रुटि"));
            return;
        }
        long now = Math.max(0, engine.getCurrentPosition());
        if (engine.isCurrentMediaItemLive()) {
            clock.setText(b.t("Live stream", "लाइव स्ट्रीम"));
            seek.setMax(100);
            seek.setProgress(100);
            seek.setSecondaryProgress(100);
            return;
        }
        long total = validDuration();
        if (total > 0) {
            int max = (int) total;
            seek.setMax(max);
            seek.setProgress((int) Math.min(max, now));
            seek.setSecondaryProgress((int) Math.min(max, Math.max(0, engine.getBufferedPosition())));
            clock.setText(time(now) + " / " + time(total));
        } else if (ready) {
            clock.setText(time(now));
        }
    }

    void label() {
        Format videoFormat = engine.getVideoFormat();
        String value = videoFormat != null && videoFormat.height > 0 ? videoFormat.height + "p" : "";
        boolean auto = !manualQuality && !hasVideoOverride();
        if (auto) {
            quality.setText((value.isEmpty() ? b.t("Auto", "ऑटो") : b.t("Auto · ", "ऑटो · ") + value) + " ▾");
        } else {
            quality.setText((value.isEmpty() ? b.t("Quality", "गुणवत्ता") : value) + " ▾");
        }
    }

    boolean hasVideoOverride() {
        for (TrackSelectionOverride o : engine.getTrackSelectionParameters().overrides.values()) {
            if (o.getType() == C.TRACK_TYPE_VIDEO) return true;
        }
        return false;
    }

    void show() {
        if (position == 0) {
            long saved = loadSavedPosition();
            if (saved > 0) position = saved;
        }
        orientMode = ORIENT_AUTO;
        landscape = b.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        b.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        dialog.show();
        load();
        video.post(tick);
        fetchVariantsIfHls();
    }

    void onOrientationChanged(android.content.res.Configuration newConfig) {
        landscape = newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        video.post(() -> updateSubtitlePadding(top.isShown()));
    }

    void fetchVariantsIfHls() {
        String master = url;
        if (!Browser.stream(master)) return;
        variantsLoading = true;
        new Thread(() -> {
            Map<String, Hls.Variant> available = Collections.emptyMap();
            try {
                available = Hls.qualities(URI.create(master), Hls.HTTPS);
            } catch (Exception ignored) {}
            Map<String, Hls.Variant> result = available;
            b.runOnUiThread(() -> {
                if (!dialog.isShowing() || !master.equals(url)) return;
                variantsLoading = false;
                for (Map.Entry<String, Hls.Variant> entry : result.entrySet()) {
                    variants.put(entry.getKey(), entry.getValue());
                    sources.put(entry.getKey(), entry.getValue().label);
                }
                if (pendingSave) {
                    pendingSave = false;
                    save();
                }
            });
        }).start();
    }

    void load() {
        ready = false;
        errorVisible = false;
        errorBox.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        durationMs = C.TIME_UNSET;
        titleView.setText(resolveTitle());
        label();
        clock.setText(b.t("Loading…", "लोड हो रहा है…"));
        MediaItem.Builder item = new MediaItem.Builder().setUri(url);
        if (Browser.stream(url)) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        engine.setPlaybackSpeed(rate);
        engine.setMediaItem(item.build(), position);
        engine.setPlayWhenReady(playing);
        engine.prepare();
        updateToggleIcon();
        updateKeepScreenOn();
    }

    void retry() {
        position = Math.max(0, engine.getCurrentPosition());
        playing = true;
        load();
    }

    String describeError(PlaybackException error) {
        Throwable cause = error.getCause();
        if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
            int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            if (code == 403) return b.t("Access denied by server (HTTP 403).\nThe link may have expired.", "सर्वर ने अनुमति नहीं दी (HTTP 403)।\nलिंक समाप्त हो सकता है।");
            if (code == 404) return b.t("Video not found (HTTP 404).", "वीडियो नहीं मिला (HTTP 404)।");
            return b.t("Server error (HTTP " + code + ").", "सर्वर त्रुटि (HTTP " + code + ")।");
        }
        switch (error.errorCode) {
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return b.t("Network error. Check your connection and retry.", "नेटवर्क त्रुटि। कनेक्शन जाँचें और फिर प्रयास करें।");
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
                return b.t("This device cannot decode this video format.", "यह डिवाइस इस वीडियो फ़ॉर्मेट को नहीं चला सकता।");
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                return b.t("Unsupported video format or stream.", "असमर्थित वीडियो फ़ॉर्मेट या स्ट्रीम।");
            default:
                return b.t("Cannot play this source.", "यह वीडियो नहीं चल सका।");
        }
    }

    void save() {
        if (variantsLoading) {
            pendingSave = true;
            b.say(b.t("Checking available qualities…", "उपलब्ध गुणवत्ता जाँची जा रही है…"));
            return;
        }
        if (sources.size() == 1) {
            b.confirm(url, "video/*");
            return;
        }
        ArrayList<String> choices = new ArrayList<>(sources.keySet());
        if (variants.values().stream().anyMatch(v -> v.audio != null)) choices.remove(url);
        String[] labels = choices.stream().map(sources::get).toArray(String[]::new);
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Download quality", "डाउनलोड की गुणवत्ता"))
            .setItems(labels, (d, i) -> {
                String selected = choices.get(i);
                Hls.Variant variant = variants.get(selected);
                b.confirm(selected, "video/*", variant == null ? null : variant.audio);
            }).show();
    }

    static final class TrackOption {
        final String label;
        final TrackSelectionOverride override;
        final int height;
        final int bitrate;
        final boolean selected;
        TrackOption(String label, TrackSelectionOverride override, int height, int bitrate) {
            this(label, override, height, bitrate, false);
        }
        TrackOption(String label, TrackSelectionOverride override, int height, int bitrate, boolean selected) {
            this.label = label;
            this.override = override;
            this.height = height;
            this.bitrate = bitrate;
            this.selected = selected;
        }
    }

    void choose() {
        if (!Browser.stream(url) && sources.size() > 1) {
            ArrayList<String> urls = new ArrayList<>(sources.keySet());
            int current = Math.max(0, urls.indexOf(url));
            new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Playback quality", "प्लेबैक गुणवत्ता"))
                .setSingleChoiceItems(sources.values().toArray(new String[0]), current, (d, i) -> {
                    d.dismiss();
                    if (url.equals(urls.get(i))) return;
                    position = Math.max(0, engine.getCurrentPosition());
                    url = urls.get(i);
                    manualQuality = true;
                    load();
                }).setNegativeButton(b.t("Cancel", "रद्द करें"), null).show();
            return;
        }
        List<TrackOption> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Tracks.Group group : engine.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < group.length; i++) {
                Format f = group.getTrackFormat(i);
                if (!group.isTrackSupported(i) || f.height <= 0 || (f.roleFlags & C.ROLE_FLAG_TRICK_PLAY) != 0) continue;
                String dedupKey = f.height + "x" + (f.bitrate / 1000);
                if (!seen.add(dedupKey)) continue;
                String text = f.height + "p" + (f.bitrate > 0 ? " · " + f.bitrate / 1000 + " kbps" : "");
                options.add(new TrackOption(text, new TrackSelectionOverride(group.getMediaTrackGroup(), i), f.height, f.bitrate));
            }
        }
        options.sort((a, c) -> a.height != c.height ? Integer.compare(c.height, a.height) : Integer.compare(c.bitrate, a.bitrate));
        String[] labels = new String[options.size() + 1];
        labels[0] = b.t("Automatic", "अपने आप");
        TrackSelectionOverride active = null;
        for (TrackSelectionOverride o : engine.getTrackSelectionParameters().overrides.values()) {
            if (o.getType() == C.TRACK_TYPE_VIDEO) { active = o; break; }
        }
        int checked = 0;
        for (int i = 0; i < options.size(); i++) {
            labels[i + 1] = options.get(i).label;
            if (active != null && active.equals(options.get(i).override)) checked = i + 1;
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Playback quality", "प्लेबैक गुणवत्ता"))
            .setSingleChoiceItems(labels, checked, (d, i) -> {
                d.dismiss();
                TrackSelectionParameters.Builder settings = engine.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO);
                if (i > 0) {
                    settings.setOverrideForType(options.get(i - 1).override);
                    manualQuality = true;
                } else {
                    manualQuality = false;
                }
                engine.setTrackSelectionParameters(settings.build());
                label();
                controls(true);
            }).setNegativeButton(b.t("Cancel", "रद्द करें"), null).show();
    }

    boolean hasExtraTracks() {
        int audioCount = 0;
        int textCount = 0;
        for (Tracks.Group g : engine.getCurrentTracks().getGroups()) {
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                if (g.getType() == C.TRACK_TYPE_AUDIO) audioCount++;
                else if (g.getType() == C.TRACK_TYPE_TEXT) textCount++;
            }
        }
        return audioCount > 1 || textCount > 0 || hasExternalSubtitle;
    }

    String trackLabel(Format f, int fallbackIndex) {
        String lang = f.language != null && !f.language.equals("und")
            ? new Locale(f.language).getDisplayLanguage(b.hindi ? new Locale("hi") : Locale.ENGLISH) : "";
        String name = f.label != null && !f.label.isEmpty() ? f.label : lang;
        if (name.isEmpty()) name = b.t("Track ", "ट्रैक ") + fallbackIndex;
        String mime = f.sampleMimeType != null ? f.sampleMimeType : "";
        if (mime.startsWith("audio/")) {
            if (f.channelCount == 6) name += " · 5.1";
            else if (f.channelCount == 2) name += " · Stereo";
        } else if (mime.equals(MimeTypes.APPLICATION_CEA608)) {
            name += " (CC)";
        } else if (mime.equals(MimeTypes.APPLICATION_CEA708)) {
            name += " (CC HD)";
        } else if (mime.equals(MimeTypes.TEXT_VTT)) {
            name += " (VTT)";
        } else if (mime.equals(MimeTypes.APPLICATION_SUBRIP)) {
            name += " (SRT)";
        }
        return name;
    }

    void deduplicateLabels(List<TrackOption> list) {
        Map<String, Integer> counts = new HashMap<>();
        for (TrackOption o : list) counts.put(o.label, counts.getOrDefault(o.label, 0) + 1);
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < list.size(); i++) {
            TrackOption o = list.get(i);
            if (counts.get(o.label) > 1) {
                int n = seen.getOrDefault(o.label, 0) + 1;
                seen.put(o.label, n);
                list.set(i, new TrackOption(o.label + " #" + n, o.override, o.height, o.bitrate, o.selected));
            }
        }
    }

    void showTracks() {
        List<TrackOption> audio = new ArrayList<>();
        List<TrackOption> text = new ArrayList<>();
        for (Tracks.Group g : engine.getCurrentTracks().getGroups()) {
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                boolean sel = g.isTrackSelected(i);
                if (g.getType() == C.TRACK_TYPE_AUDIO) {
                    audio.add(new TrackOption(trackLabel(f, audio.size() + 1),
                        new TrackSelectionOverride(g.getMediaTrackGroup(), i), 0, f.bitrate, sel));
                } else if (g.getType() == C.TRACK_TYPE_TEXT) {
                    text.add(new TrackOption(trackLabel(f, text.size() + 1),
                        new TrackSelectionOverride(g.getMediaTrackGroup(), i), 0, 0, sel));
                }
            }
        }
        deduplicateLabels(audio);
        deduplicateLabels(text);
        ArrayList<String> menu = new ArrayList<>();
        if (audio.size() > 1) menu.add(b.t("Audio language", "ऑडियो भाषा"));
        if (!text.isEmpty()) menu.add(b.t("Subtitles / Captions", "उपशीर्षक"));
        if (menu.isEmpty()) return;
        if (menu.size() == 1) {
            if (audio.size() > 1) pickAudio(audio);
            else pickSubtitles(text);
            return;
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Audio & Subtitles", "ऑडियो व उपशीर्षक"))
            .setItems(menu.toArray(new String[0]), (d, i) -> {
                if (i == 0) pickAudio(audio);
                else pickSubtitles(text);
            }).show();
    }

    void pickAudio(List<TrackOption> audio) {
        String[] labels = audio.stream().map(o -> o.label).toArray(String[]::new);
        int checked = 0;
        TrackSelectionOverride active = null;
        for (TrackSelectionOverride o : engine.getTrackSelectionParameters().overrides.values()) {
            if (o.getType() == C.TRACK_TYPE_AUDIO) { active = o; break; }
        }
        for (int i = 0; i < audio.size(); i++) {
            if (active != null ? active.equals(audio.get(i).override) : audio.get(i).selected) { checked = i; break; }
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Audio language", "ऑडियो भाषा"))
            .setSingleChoiceItems(labels, checked, (d, i) -> {
                d.dismiss();
                engine.setTrackSelectionParameters(engine.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .setOverrideForType(audio.get(i).override)
                    .build());
                controls(true);
            }).setNegativeButton(b.t("Cancel", "रद्द करें"), null).show();
    }

    void pickSubtitles(List<TrackOption> text) {
        String[] labels = new String[text.size() + 1];
        labels[0] = b.t("Off", "बंद");
        boolean disabled = engine.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        TrackSelectionOverride active = null;
        for (TrackSelectionOverride o : engine.getTrackSelectionParameters().overrides.values()) {
            if (o.getType() == C.TRACK_TYPE_TEXT) { active = o; break; }
        }
        int checked = 0;
        for (int i = 0; i < text.size(); i++) {
            labels[i + 1] = text.get(i).label;
            if (!disabled && (active != null ? active.equals(text.get(i).override) : text.get(i).selected)) {
                checked = i + 1;
            }
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Subtitles", "उपशीर्षक"))
            .setSingleChoiceItems(labels, checked, (d, i) -> {
                d.dismiss();
                TrackSelectionParameters.Builder params = engine.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT);
                if (i == 0) {
                    params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                } else {
                    params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(text.get(i - 1).override);
                }
                engine.setTrackSelectionParameters(params.build());
                controls(true);
            }).setNegativeButton(b.t("Cancel", "रद्द करें"), null).show();
    }

    void enterPip() {
        try {
            Format vf = engine.getVideoFormat();
            int w = vf != null && vf.width > 0 ? vf.width : 16;
            int h = vf != null && vf.height > 0 ? vf.height : 9;
            float ratio = Math.max(0.45f, Math.min(2.35f, w / (float) h));
            android.util.Rational rational = new android.util.Rational(Math.round(ratio * 100), 100);
            controls(false);
            b.enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder()
                .setAspectRatio(rational).build());
        } catch (Exception e) {
            b.say(b.t("Picture-in-picture unavailable", "पिक्चर-इन-पिक्चर उपलब्ध नहीं"));
        }
    }

    void onPipChanged(boolean inPip) {
        if (inPip) {
            top.setVisibility(View.GONE);
            footer.setVisibility(View.GONE);
            unlockBtn.setVisibility(View.GONE);
        } else {
            controls(true);
        }
    }

    void pause() {
        if (isBackgroundAudioActive() || handedOffToService) return; // Keep playing in UC-style Background Audio mode
        if (!playing) return;
        playing = false;
        engine.setPlayWhenReady(false);
        updateToggleIcon();
        updateKeepScreenOn();
        controls(true);
    }

    void toggle() {
        if (errorVisible) { retry(); return; }
        playing = !playing;
        if (playing && engine.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) {
            engine.seekTo(0);
        }
        engine.setPlayWhenReady(playing);
        updateToggleIcon();
        updateKeepScreenOn();
        controls(true);
    }

    void toggleLock() {
        locked = !locked;
        endSpeedBoost();
        if (locked) {
            top.setVisibility(View.GONE);
            footer.setVisibility(View.GONE);
            video.removeCallbacks(hide);
            showUnlockTemporarily();
        } else {
            unlockBtn.setVisibility(View.GONE);
            video.removeCallbacks(hideUnlock);
            controls(true);
        }
    }

    void showUnlockTemporarily() {
        video.removeCallbacks(hideUnlock);
        unlockBtn.setVisibility(View.VISIBLE);
        video.postDelayed(hideUnlock, 2500);
    }

    void toggleZoom() {
        aspectMode = (aspectMode + 1) % 4;
        applyAspectMode();
        controls(true);
    }

    void setZoom(boolean zoom) {
        aspectMode = zoom ? 1 : 0;
        applyAspectMode();
    }

    void applyAspectMode() {
        zoomed = (aspectMode != 0);
        int mode;
        String label;
        switch (aspectMode) {
            case 1: mode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM; label = b.t("Zoom to fill", "ज़ूम फ़िल"); break;
            case 2: mode = AspectRatioFrameLayout.RESIZE_MODE_FILL; label = b.t("Stretch fill", "स्ट्रेच फ़िल"); break;
            case 3: mode = AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH; label = b.t("Fixed width", "फ़िक्स्ड चौड़ाई"); break;
            default: mode = AspectRatioFrameLayout.RESIZE_MODE_FIT; label = b.t("Fit screen", "स्क्रीन फ़िट"); break;
        }
        video.setResizeMode(mode);
        aspectBtn.setColorFilter(zoomed ? 0xffff7a26 : Color.WHITE);
        updateSubtitlePadding(top.isShown());
        showHint(label, true);
    }

    void showMoreControls() {
        String abLabel = (abStartMs >= 0 && abEndMs > abStartMs)
            ? b.t("Clear A–B Loop (", "A–B लूप हटाएँ (") + time(abStartMs) + "–" + time(abEndMs) + ")"
            : (abStartMs >= 0
                ? b.t("Set B Point (A=", "B पॉइंट चुनें (A=") + time(abStartMs) + ")"
                : b.t("Set A–B Loop Start (A)", "A–B लूप शुरू (A)"));
        String sleepLabel = sleepAtEnd
            ? b.t("Sleep timer: End of video", "स्लीप टाइमर: वीडियो समाप्त पर")
            : (sleepDeadlineMs > System.currentTimeMillis()
                ? b.t("Sleep timer: ", "स्लीप टाइमर: ") + time(sleepDeadlineMs - System.currentTimeMillis())
                : b.t("Sleep timer: Off", "स्लीप टाइमर: बंद"));
        ArrayList<String> opts = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();

        opts.add((loopEnabled ? "✓ " : "") + b.t("Repeat / Loop video", "वीडियो लूप करें"));
        actions.add(() -> {
            loopEnabled = !loopEnabled;
            engine.setRepeatMode(loopEnabled
                ? androidx.media3.common.Player.REPEAT_MODE_ONE
                : androidx.media3.common.Player.REPEAT_MODE_OFF);
            showHint(loopEnabled ? b.t("Loop ON", "लूप चालू") : b.t("Loop OFF", "लूप बंद"), true);
        });

        opts.add((muted ? "✓ " : "") + b.t("Mute audio", "आवाज़ म्यूट करें"));
        actions.add(() -> {
            muted = !muted;
            engine.setVolume(muted ? 0f : 1f);
            showHint(muted ? b.t("Muted", "म्यूट") : b.t("Unmuted", "अनम्यूट"), true);
        });

        if (!b.guest) {
            opts.add((bgAudioEnabled ? "✓ " : "") + b.t("Background audio (screen off)", "बैकग्राउंड ऑडियो (स्क्रीन बंद)"));
            actions.add(() -> {
                bgAudioEnabled = !bgAudioEnabled;
                if (bgAudioEnabled) {
                    MediaPlaybackService.attach(bgController);
                    MediaPlaybackService.update(
                        b.getApplicationContext(), resolveTitle(), playing,
                        Math.max(0L, engine.getCurrentPosition()), validDuration(), rate);
                    showHint(b.t("Background audio ON", "बैकग्राउंड ऑडियो चालू"), true);
                } else {
                    MediaPlaybackService.detach(bgController);
                    MediaPlaybackService.stop(b.getApplicationContext());
                    showHint(b.t("Background audio OFF", "बैकग्राउंड ऑडियो बंद"), true);
                }
            });
        }

        opts.add(sleepLabel);
        actions.add(this::showSleepTimerMenu);

        opts.add(abLabel);
        actions.add(() -> {
            long cur = Math.max(0, engine.getCurrentPosition());
            if (abStartMs < 0) {
                abStartMs = cur;
                abEndMs = -1;
                showHint("A = " + time(abStartMs), true);
            } else if (abEndMs < 0 && cur > abStartMs + 500) {
                abEndMs = cur;
                showHint("A–B Loop: " + time(abStartMs) + " → " + time(abEndMs), true);
            } else {
                abStartMs = -1;
                abEndMs = -1;
                showHint(b.t("A–B Loop cleared", "A–B लूप हटाया गया"), true);
            }
        });

        opts.add(b.t("Aspect ratio mode", "स्क्रीन अनुपात"));
        actions.add(this::toggleZoom);

        opts.add(b.t("Load external subtitle (.srt / .vtt)", "बाहरी उपशीर्षक चुनें (.srt / .vtt)"));
        actions.add(this::pickExternalSubtitle);

        opts.add(b.t("Seek interval: " + (seekStepMs / 1000L) + "s", "सीक अंतराल: " + (seekStepMs / 1000L) + "s"));
        actions.add(this::showSeekIntervalMenu);

        opts.add(b.t("Subtitle style & size", "उपशीर्षक शैली व आकार"));
        actions.add(this::showSubtitleStyleMenu);

        if (hasExternalSubtitle && externalSubRawText != null) {
            long delaySecLabel = Math.round(subtitleDelayMs / 100.0);
            opts.add(b.t("Subtitle delay: " + (delaySecLabel / 10.0) + "s", "उपशीर्षक देरी: " + (delaySecLabel / 10.0) + "s"));
            actions.add(this::showSubtitleDelayMenu);
        }

        new AlertDialog.Builder(b, b.theme.dialogTheme())
            .setTitle(b.t("Player Controls", "प्लेयर नियंत्रण"))
            .setItems(opts.toArray(new String[0]), (d, i) -> {
                if (i >= 0 && i < actions.size()) actions.get(i).run();
                controls(true);
            }).setNegativeButton(b.t("Close", "बंद करें"), null).show();
    }

    void showSeekIntervalMenu() {
        int[] steps = in.devos.browser.engine.PlaybackPrefs.SEEK_STEPS_SECONDS;
        String[] labels = new String[steps.length];
        int checked = 1;
        for (int i = 0; i < steps.length; i++) {
            labels[i] = steps[i] + "s";
            if (steps[i] * 1000L == seekStepMs) checked = i;
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme())
            .setTitle(b.t("Seek Step Duration", "सीक अवधि"))
            .setSingleChoiceItems(labels, checked, (d, i) -> {
                d.dismiss();
                seekStepMs = steps[i] * 1000L;
                backSkip.setText("−" + steps[i]);
                fwdSkip.setText("+" + steps[i]);
                if (!b.guest) {
                    b.getSharedPreferences("devos_player_prefs", Context.MODE_PRIVATE)
                        .edit().putInt("seek_step_sec", steps[i]).apply();
                }
                showHint(b.t("Seek step: ", "सीक: ") + steps[i] + "s", true);
            }).show();
    }

    void showSubtitleStyleMenu() {
        String[] labels = {
            b.t("Standard (outlined)", "सामान्य"),
            b.t("High Contrast (yellow / black)", "उच्च कंट्रास्ट"),
            b.t("Large Text", "बड़ा टेक्स्ट"),
            b.t("Minimal (no box)", "मिनिमल")
        };
        new AlertDialog.Builder(b, b.theme.dialogTheme())
            .setTitle(b.t("Subtitle Style", "उपशीर्षक शैली"))
            .setSingleChoiceItems(labels, subtitleStyleMode, (d, i) -> {
                d.dismiss();
                subtitleStyleMode = i;
                applySubtitleStyle();
                if (!b.guest) {
                    b.getSharedPreferences("devos_player_prefs", Context.MODE_PRIVATE)
                        .edit().putInt("subtitle_style_mode", i).apply();
                }
            }).show();
    }

    void applySubtitleStyle() {
        SubtitleView subs = video.getSubtitleView();
        if (subs == null) return;
        if (subtitleStyleMode == 1) {
            subs.setStyle(new CaptionStyleCompat(
                Color.YELLOW, 0xcc000000, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
            subs.setFractionalTextSize(0.056f);
        } else if (subtitleStyleMode == 2) {
            subs.setStyle(new CaptionStyleCompat(
                Color.WHITE, 0xaa000000, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
            subs.setFractionalTextSize(0.072f);
        } else if (subtitleStyleMode == 3) {
            subs.setStyle(new CaptionStyleCompat(
                Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null));
            subs.setFractionalTextSize(0.048f);
        } else {
            subs.setStyle(new CaptionStyleCompat(
                Color.WHITE, 0x99000000, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
            subs.setFractionalTextSize(0.052f);
        }
    }

    void showSleepTimerMenu() {
        String[] labels = {
            b.t("Off", "बंद"),
            "15 min", "30 min", "60 min",
            b.t("End of video", "वीडियो समाप्त पर")
        };
        long[] mins = {0, 15, 30, 60, -1};
        new AlertDialog.Builder(b, b.theme.dialogTheme())
            .setTitle(b.t("Sleep timer", "स्लीप टाइमर"))
            .setItems(labels, (d, i) -> {
                if (mins[i] == 0) {
                    sleepDeadlineMs = 0;
                    sleepAtEnd = false;
                    showHint(b.t("Sleep timer OFF", "स्लीप टाइमर बंद"), true);
                } else if (mins[i] < 0) {
                    sleepDeadlineMs = 0;
                    sleepAtEnd = true;
                    showHint(b.t("Stops at end of video", "वीडियो के अंत में रुकेगा"), true);
                } else {
                    sleepAtEnd = false;
                    sleepDeadlineMs = System.currentTimeMillis() + mins[i] * 60_000L;
                    showHint(b.t("Sleep in ", "स्लीप: ") + mins[i] + "m", true);
                }
            }).show();
    }

    void pickExternalSubtitle() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            b.startActivityForResult(i, Browser.REQ_SUBTITLE);
        } catch (Exception e) {
            b.say(b.t("File picker unavailable", "फ़ाइल पिकर उपलब्ध नहीं"));
        }
    }

    String detectSubtitleMime(Uri subUri) {
        ContentResolver cr = b.getContentResolver();
        String type = null;
        try { type = cr.getType(subUri); } catch (Exception ignored) {}
        String lowType = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (lowType.contains("vtt")) return MimeTypes.TEXT_VTT;
        if (lowType.contains("subrip") || lowType.contains("srt")) return MimeTypes.APPLICATION_SUBRIP;
        if (lowType.contains("ssa") || lowType.contains("ass")) return MimeTypes.TEXT_SSA;
        if (lowType.contains("ttml")) return MimeTypes.APPLICATION_TTML;

        String name = "";
        try (Cursor cursor = cr.query(subUri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = cursor.getString(idx);
            }
        } catch (Exception ignored) {}
        String candidate = (name + " " + subUri.getLastPathSegment() + " " + subUri).toLowerCase(Locale.ROOT);
        if (candidate.contains(".vtt")) return MimeTypes.TEXT_VTT;
        if (candidate.contains(".ass") || candidate.contains(".ssa")) return MimeTypes.TEXT_SSA;
        if (candidate.contains(".ttml") || candidate.contains(".xml")) return MimeTypes.APPLICATION_TTML;
        if (candidate.contains(".srt")) return MimeTypes.APPLICATION_SUBRIP;
        return MimeTypes.APPLICATION_SUBRIP;
    }

    void showSubtitleDelayMenu() {
        if (externalSubUri == null || externalSubRawText == null) return;
        String[] labels = {
            b.t("−1.0s earlier", "−1.0s पहले"),
            b.t("−0.5s earlier", "−0.5s पहले"),
            b.t("Reset (0.0s)", "रीसेट (0.0s)"),
            b.t("+0.5s later", "+0.5s बाद में"),
            b.t("+1.0s later", "+1.0s बाद में")
        };
        long[] deltas = {-1000L, -500L, 0L, 500L, 1000L};
        new AlertDialog.Builder(b, b.theme.dialogTheme())
            .setTitle(b.t("Subtitle Delay", "उपशीर्षक देरी"))
            .setItems(labels, (d, i) -> {
                long next = deltas[i] == 0L ? 0L : in.devos.browser.engine.PlaybackPrefs.clampSubtitleDelayMs(subtitleDelayMs + deltas[i]);
                subtitleDelayMs = next;
                applyDelayedSubtitle(next);
            }).setNegativeButton(b.t("Close", "बंद करें"), null).show();
    }

    private void cleanupTempSubtitleFiles() {
        if (tempDelayedSubFile != null) {
            tempDelayedSubFile.delete();
            tempDelayedSubFile = null;
        }
        synchronized (staleSubFiles) {
            for (java.io.File f : staleSubFiles) {
                if (f != null) f.delete();
            }
            staleSubFiles.clear();
        }
    }

    void applyDelayedSubtitle(long delayMs) {
        final Uri origUri = externalSubUri;
        final String origMime = externalSubMime;
        final String rawText = externalSubRawText;
        if (origUri == null) return;
        if (delayMs == 0L || rawText == null) {
            subtitleLoadGen.incrementAndGet();
            subtitleDelayMs = delayMs;
            spinner.setVisibility(View.GONE);
            applySubtitleSource(origUri, origMime, false);
            showHint(b.t("Subtitle delay: ", "उपशीर्षक देरी: ") + (Math.round(delayMs / 100.0) / 10.0) + "s", true);
            return;
        }
        final int gen = subtitleLoadGen.incrementAndGet();
        final int playerId = System.identityHashCode(this);
        final java.io.File cacheDir = b.getCacheDir();
        spinner.setVisibility(View.VISIBLE);
        try {
            subtitleExecutor.execute(() -> {
                java.io.File outFile = null;
                boolean emptyCues = false;
                try {
                    List<in.devos.browser.engine.PlaybackPrefs.SubtitleCue> cues =
                        in.devos.browser.engine.PlaybackPrefs.parseSrtOrVtt(rawText);
                    List<in.devos.browser.engine.PlaybackPrefs.SubtitleCue> shifted =
                        in.devos.browser.engine.PlaybackPrefs.applyDelay(cues, delayMs);
                    if (shifted.isEmpty()) {
                        emptyCues = true;
                    } else {
                        outFile = new java.io.File(cacheDir, "delayed_sub_" + playerId + "_" + gen + ".srt");
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                            fos.write(in.devos.browser.engine.PlaybackPrefs.toSrt(shifted).getBytes(StandardCharsets.UTF_8));
                        }
                    }
                } catch (Exception e) {
                    if (outFile != null) outFile.delete();
                    final Exception err = e;
                    b.runOnUiThread(() -> {
                        if (dismissed || !dialog.isShowing() || gen != subtitleLoadGen.get()) return;
                        spinner.setVisibility(View.GONE);
                        android.util.Log.w("browserOSPlayer", "Failed shifting subtitle delay", err);
                        b.say(b.t("Could not adjust subtitle delay", "उपशीर्षक देरी नहीं बदली जा सकी"));
                    });
                    return;
                }
                final java.io.File readyFile = outFile;
                final boolean noCues = emptyCues;
                b.runOnUiThread(() -> {
                    if (dismissed || !dialog.isShowing() || gen != subtitleLoadGen.get()
                            || !origUri.equals(externalSubUri)) {
                        if (readyFile != null) readyFile.delete();
                        return;
                    }
                    if (noCues || readyFile == null) {
                        spinner.setVisibility(View.GONE);
                        b.say(b.t("No valid SRT/VTT cues to shift", "शिफ्ट करने हेतु वैध SRT/VTT क्यू नहीं"));
                        return;
                    }
                    if (tempDelayedSubFile != null && !tempDelayedSubFile.equals(readyFile)) {
                        synchronized (staleSubFiles) {
                            staleSubFiles.add(tempDelayedSubFile);
                            // Keep at most 2 previous temp files while ExoPlayer releases old URIs.
                            while (staleSubFiles.size() > 2) {
                                java.io.File old = staleSubFiles.remove(0);
                                if (old != null) old.delete();
                            }
                        }
                    }
                    tempDelayedSubFile = readyFile;
                    subtitleDelayMs = delayMs;
                    applySubtitleSource(Uri.fromFile(readyFile), MimeTypes.APPLICATION_SUBRIP, false);
                    showHint(b.t("Subtitle delay: ", "उपशीर्षक देरी: ") + (Math.round(delayMs / 100.0) / 10.0) + "s", true);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            spinner.setVisibility(View.GONE);
        }
    }

    void attachExternalSubtitle(Uri subUri) {
        if (subUri == null || dismissed) return;
        final int gen = subtitleLoadGen.incrementAndGet();
        externalSubUri = subUri;
        externalSubMime = null;
        subtitleDelayMs = 0L;
        externalSubRawText = null;
        spinner.setVisibility(View.VISIBLE);
        final ContentResolver cr = b.getContentResolver();
        try {
            subtitleExecutor.execute(() -> {
                String mime;
                String rawText = null;
                try {
                    try {
                        cr.takePersistableUriPermission(subUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {}
                    mime = detectSubtitleMime(subUri);
                    if (MimeTypes.APPLICATION_SUBRIP.equals(mime) || MimeTypes.TEXT_VTT.equals(mime)) {
                        try (java.io.InputStream in = cr.openInputStream(subUri)) {
                            if (in != null) {
                                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                                byte[] buf = new byte[4096];
                                int total = 0;
                                int n;
                                while ((n = in.read(buf)) != -1) {
                                    if (Thread.currentThread().isInterrupted() || dismissed || gen != subtitleLoadGen.get()) {
                                        return;
                                    }
                                    total += n;
                                    if (total > 1024 * 1024) { out = null; break; }
                                    out.write(buf, 0, n);
                                }
                                if (out != null) {
                                    rawText = new String(out.toByteArray(), StandardCharsets.UTF_8);
                                    if (!rawText.isEmpty() && rawText.charAt(0) == '\uFEFF') {
                                        rawText = rawText.substring(1);
                                    }
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                } catch (Exception e) {
                    b.runOnUiThread(() -> {
                        if (dismissed || !dialog.isShowing() || gen != subtitleLoadGen.get()) return;
                        spinner.setVisibility(View.GONE);
                        b.say(b.t("Could not load subtitle file", "उपशीर्षक लोड नहीं हो सका"));
                    });
                    return;
                }
                final String finalMime = mime;
                final String finalRawText = rawText;
                b.runOnUiThread(() -> {
                    if (dismissed || !dialog.isShowing() || gen != subtitleLoadGen.get()
                            || !subUri.equals(externalSubUri)) {
                        return;
                    }
                    try {
                        externalSubMime = finalMime;
                        externalSubRawText = finalRawText;
                        applySubtitleSource(subUri, finalMime, true);
                    } catch (Exception e) {
                        spinner.setVisibility(View.GONE);
                        b.say(b.t("Could not load subtitle file", "उपशीर्षक लोड नहीं हो सका"));
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            spinner.setVisibility(View.GONE);
        }
    }

    void applySubtitleSource(Uri subUri, String mime, boolean showLoadedHint) {
        long pos = Math.max(0, engine.getCurrentPosition());
        boolean keepPlaying = playing;
        MediaItem.SubtitleConfiguration sub = new MediaItem.SubtitleConfiguration.Builder(subUri)
            .setMimeType(mime)
            .setLanguage("und")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build();
        MediaItem currentItem = engine.getCurrentMediaItem();
        if (currentItem == null) return;
        engine.setTrackSelectionParameters(
            engine.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
        );
        MediaItem updated = currentItem.buildUpon()
            .setSubtitleConfigurations(Collections.singletonList(sub))
            .build();
        hasExternalSubtitle = true;
        ready = false;
        errorVisible = false;
        errorBox.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        engine.setMediaItem(updated, pos);
        engine.prepare();
        engine.setPlayWhenReady(keepPlaying);
        tracksBtn.setVisibility(View.VISIBLE);
        if (showLoadedHint) showHint(b.t("Subtitle loaded", "उपशीर्षक जोड़ा गया"), true);
    }

    void controls(boolean visible) {
        video.removeCallbacks(hide);
        if (locked) {
            top.setVisibility(View.GONE);
            footer.setVisibility(View.GONE);
            updateSubtitlePadding(false);
            return;
        }
        top.setVisibility(visible ? View.VISIBLE : View.GONE);
        footer.setVisibility(visible ? View.VISIBLE : View.GONE);
        updateSubtitlePadding(visible);
        if (visible && playing && !dragging && !errorVisible) {
            video.postDelayed(hide, 3600);
        } else if (!visible) {
            applyImmersive();
        }
    }

    void updateSubtitlePadding(boolean controlsVisible) {
        SubtitleView subs = video.getSubtitleView();
        if (subs == null) return;
        float fraction = controlsVisible && (landscape || zoomed)
            ? 0.24f : SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION;
        subs.setBottomPaddingFraction(fraction);
    }

    void rotate() {
        orientMode = (orientMode + 1) % 3;
        applyOrientationMode(true);
    }

    void applyOrientationMode(boolean showToast) {
        if (orientMode == ORIENT_AUTO) {
            b.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
            rotateBtn.setText("AUTO");
            rotateBtn.setTextColor(0xffff914d);
            rotateBtn.setContentDescription(b.t("Orientation: Auto-rotate", "ओरिएंटेशन: ऑटो-रोटेट"));
            if (showToast) showHint(b.t("Auto-Rotate ON", "ऑटो-रोटेट चालू"), true);
        } else if (orientMode == ORIENT_LAND) {
            landscape = true;
            b.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            rotateBtn.setText("LAND");
            rotateBtn.setTextColor(Color.WHITE);
            rotateBtn.setContentDescription(b.t("Orientation: Landscape locked", "लैंडस्केप लॉक"));
            if (showToast) showHint(b.t("Landscape Locked", "लैंडस्केप लॉक"), true);
        } else {
            landscape = false;
            b.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            rotateBtn.setText("PORT");
            rotateBtn.setTextColor(Color.WHITE);
            rotateBtn.setContentDescription(b.t("Orientation: Portrait locked", "पोर्ट्रेट लॉक"));
            if (showToast) showHint(b.t("Portrait Locked", "पोर्ट्रेट लॉक"), true);
        }
        controls(true);
        video.post(() -> updateSubtitlePadding(top.isShown()));
    }

    void applySpeed() {
        engine.setPlaybackSpeed(speedBoost ? 2f : rate);
    }

    void endSpeedBoost() {
        if (!speedBoost) return;
        speedBoost = false;
        applySpeed();
        if (!dragging && pendingSeekDelta == 0) hint.setVisibility(View.GONE);
    }

    void speedMenu() {
        int checked = 3;
        for (int i = 0; i < SPEED_RATES.length; i++) {
            if (Math.abs(rate - SPEED_RATES[i]) < 0.01f) { checked = i; break; }
        }
        new AlertDialog.Builder(b, b.theme.dialogTheme()).setTitle(b.t("Playback speed", "वीडियो की गति"))
            .setSingleChoiceItems(SPEED_LABELS, checked, (d, i) -> {
                d.dismiss();
                rate = SPEED_RATES[i];
                speed.setText(SPEED_LABELS[i]);
                if (!b.guest) {
                    b.getSharedPreferences("devos_player_prefs", Context.MODE_PRIVATE)
                        .edit().putFloat("default_speed", rate).apply();
                }
                applySpeed();
                controls(true);
            }).setNegativeButton(b.t("Cancel", "रद्द करें"), null).show();
    }

    void showHint(String message, boolean autoClear) {
        hudBox.setVisibility(View.GONE);
        hint.setText(message);
        hint.setVisibility(View.VISIBLE);
        video.removeCallbacks(clearPendingSeek);
        if (autoClear) video.postDelayed(clearPendingSeek, 750);
    }

    void showHud(String title, float fraction, int accentColor, boolean autoClear) {
        hint.setVisibility(View.GONE);
        hudTitle.setText(title);
        float clamped = Math.max(0f, Math.min(1f, fraction));
        ViewGroup.LayoutParams lp = hudFill.getLayoutParams();
        lp.width = clamped <= 0f ? 0 : Math.max(b.dp(6), Math.round(b.dp(168) * clamped));
        hudFill.setLayoutParams(lp);
        hudFill.setBackground(b.round(accentColor, 4));
        hudBox.setVisibility(View.VISIBLE);
        video.removeCallbacks(clearPendingSeek);
        if (autoClear) video.postDelayed(clearPendingSeek, 750);
    }

    void applyTapSeek(long deltaMs) {
        if (!engine.isCurrentMediaItemSeekable() || validDuration() <= 0) return;
        long total = validDuration();
        long base = pendingSeekTarget >= 0 ? pendingSeekTarget : Math.max(0, engine.getCurrentPosition());
        long target = Math.max(0, Math.min(total, base + deltaMs));
        pendingSeekTarget = target;
        pendingSeekDelta += (int) deltaMs;
        lastSeekTapTime = SystemClock.uptimeMillis();
        engine.seekTo(target);
        int secs = Math.abs(pendingSeekDelta / 1000);
        showHint(pendingSeekDelta < 0 ? "« " + secs + "s" : secs + "s »", true);
    }

    void jump(long delta, boolean showPill) {
        if (engine.isCurrentMediaItemLive() || !engine.isCurrentMediaItemSeekable()) return;
        long total = validDuration();
        if (total <= 0) return;
        if (showPill) {
            applyTapSeek(delta);
        } else {
            long target = Math.max(0, Math.min(total, Math.max(0, engine.getCurrentPosition()) + delta));
            engine.seekTo(target);
        }
        controls(true);
    }

    float currentBrightness() {
        Window w = dialog.getWindow();
        if (w != null && w.getAttributes().screenBrightness >= 0) {
            return w.getAttributes().screenBrightness;
        }
        try {
            return Settings.System.getInt(b.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (Settings.SettingNotFoundException e) {
            return 0.5f;
        }
    }

    void gestures(View touch) {
        ScaleGestureDetector scaler = new ScaleGestureDetector(b, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (locked || errorVisible) return false;
                float factor = d.getScaleFactor();
                if (factor > 1.08f) { setZoom(true); return true; }
                if (factor < 0.92f) { setZoom(false); return true; }
                return false;
            }
        });

        GestureDetector detector = new GestureDetector(b, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                swallowedTap = false;
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (locked || errorVisible) return false;
                if (pendingSeekDelta != 0 && SystemClock.uptimeMillis() - lastSeekTapTime < 700) {
                    int side = e.getX() < touch.getWidth() * 0.35f ? -1 : (e.getX() > touch.getWidth() * 0.65f ? 1 : 0);
                    if (side != 0 && side == lastSeekSide) {
                        applyTapSeek(side * seekStepMs);
                        swallowedTap = true;
                        return true;
                    }
                }
                return false;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (swallowedTap) return true;
                if (locked) {
                    if (unlockBtn.isShown()) unlockBtn.setVisibility(View.GONE);
                    else showUnlockTemporarily();
                    return true;
                }
                controls(!top.isShown());
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (locked || errorVisible) return true;
                if (e.getX() < touch.getWidth() * 0.35f) {
                    lastSeekSide = -1;
                    applyTapSeek(-seekStepMs);
                } else if (e.getX() > touch.getWidth() * 0.65f) {
                    lastSeekSide = 1;
                    applyTapSeek(seekStepMs);
                } else {
                    toggle();
                    showHint(playing ? "▶" : "Ⅱ", true);
                }
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                if (locked || errorVisible || engine.isCurrentMediaItemLive() || !playing) return;
                speedBoost = true;
                applySpeed();
                showHint(b.t("2× speed", "2× गति"), false);
            }
        });

        touch.setOnTouchListener(new View.OnTouchListener() {
            float startX, startY, startLevel;
            int axis;
            long startPos, targetPos;
            int lastVolIndex = -1;
            boolean pinching;

            @Override public boolean onTouch(View view, MotionEvent event) {
                scaler.onTouchEvent(event);
                int action = event.getActionMasked();
                if (event.getPointerCount() >= 2 || action == MotionEvent.ACTION_POINTER_DOWN) {
                    pinching = true;
                    axis = 0;
                    endSpeedBoost();
                    return true;
                }
                if (pinching) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        pinching = false;
                    }
                    return true;
                }
                detector.onTouchEvent(event);
                if (locked) return true;

                float dx = event.getX() - startX;
                float dy = startY - event.getY();
                switch (action) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getX();
                        startY = event.getY();
                        axis = 0;
                        lastVolIndex = -1;
                        startPos = Math.max(0, engine.getCurrentPosition());
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (speedBoost || errorVisible) break;
                        if (axis == 0 && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop * 2f) {
                            if (Math.abs(dx) > Math.abs(dy)) {
                                if (!engine.isCurrentMediaItemSeekable() || validDuration() <= 0) break;
                                axis = 1;
                            } else {
                                axis = startX < view.getWidth() / 2f ? 2 : 3;
                                if (axis == 2) {
                                    startLevel = currentBrightness();
                                } else if (audioManager != null && maxStreamVolume > 0) {
                                    startLevel = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) maxStreamVolume;
                                } else {
                                    startLevel = engine.getVolume();
                                }
                            }
                            video.removeCallbacks(hide);
                        }
                        if (axis == 0) break;
                        if (axis == 1) {
                            long duration = validDuration();
                            if (duration <= 0) break;
                            long span = Math.min(duration, 120_000L);
                            long delta = (long) (dx / Math.max(1, view.getWidth()) * span);
                            targetPos = Math.min(duration, Math.max(0, startPos + delta));
                            float frac = targetPos / (float) duration;
                            showHud(formatDelta(targetPos - startPos) + "   " + time(targetPos) + " / " + time(duration), frac, 0xffff7a26, false);
                        } else {
                            float value = Math.min(1f, Math.max(0f, startLevel + dy / Math.max(1f, view.getHeight() * 0.8f)));
                            if (axis == 2) {
                                Window w = dialog.getWindow();
                                if (w != null) {
                                    WindowManager.LayoutParams p = w.getAttributes();
                                    p.screenBrightness = Math.max(0.02f, value);
                                    w.setAttributes(p);
                                }
                                showHud("☀ " + b.t("Brightness ", "चमक ") + Math.round(value * 100) + "%", value, 0xffff914d, false);
                            } else {
                                if (audioManager != null && maxStreamVolume > 0) {
                                    int idx = Math.round(value * maxStreamVolume);
                                    if (idx != lastVolIndex) {
                                        lastVolIndex = idx;
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0);
                                    }
                                    int pct = Math.round(idx * 100f / maxStreamVolume);
                                    showHud(pct == 0 ? b.t("Muted", "म्यूट") : b.t("Volume ", "आवाज़ ") + pct + "%", pct / 100f, 0xff00cbe5, false);
                                } else {
                                    engine.setVolume(value);
                                    showHud(b.t("Volume ", "आवाज़ ") + Math.round(value * 100) + "%", value, 0xff00cbe5, false);
                                }
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (axis == 1 && engine.isCurrentMediaItemSeekable() && validDuration() > 0) {
                            engine.seekTo(targetPos);
                        }
                    case MotionEvent.ACTION_CANCEL:
                        if (speedBoost) endSpeedBoost();
                        if (axis != 0) {
                            hint.setVisibility(View.GONE);
                            hudBox.setVisibility(View.GONE);
                            controls(true);
                        }
                        axis = 0;
                        break;
                }
                return true;
            }
        });
    }

    String positionKey() {
        if (url == null) return null;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (int i = 0; i < 12; i++) hex.append(String.format(Locale.ROOT, "%02x", hash[i]));
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf(url.hashCode());
        }
    }

    long loadSavedPosition() {
        if (b.guest || in.devos.browser.storage.ZeroHistoryPolicy.isZeroHistory(b)) return 0;
        String key = positionKey();
        if (key == null) return 0;
        String raw = b.getSharedPreferences(POS_PREFS, 0).getString(key, null);
        if (raw == null) return 0;
        try {
            return Long.parseLong(raw.split(":")[0]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    void savePosition() {
        if (b.guest || engine.isCurrentMediaItemLive()) return;
        String key = positionKey();
        long dur = validDuration();
        long pos = Math.max(0, engine.getCurrentPosition());
        if (key == null || dur < MIN_RESUME_DURATION_MS) return;
        in.devos.browser.storage.ZeroHistoryPolicy.runIfHistoryAllowed(b, () -> {
            SharedPreferences prefs = b.getSharedPreferences(POS_PREFS, 0);
            if (pos < MIN_RESUME_POS_MS || pos > dur * 0.92) {
                prefs.edit().remove(key).commit();
                return;
            }
            SharedPreferences.Editor editor = prefs.edit();
            Map<String, ?> all = prefs.getAll();
            if (all.size() >= MAX_SAVED_POSITIONS && !all.containsKey(key)) {
                String oldestKey = null;
                long oldestTs = Long.MAX_VALUE;
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    String[] parts = String.valueOf(e.getValue()).split(":");
                    long ts = parts.length > 1 ? parseLong(parts[1]) : 0;
                    if (ts < oldestTs) { oldestTs = ts; oldestKey = e.getKey(); }
                }
                if (oldestKey != null) editor.remove(oldestKey);
            }
            editor.putString(key, pos + ":" + System.currentTimeMillis()).commit();
        });
    }

    void clearPosition() {
        if (b.guest) return;
        String key = positionKey();
        if (key == null) return;
        in.devos.browser.privacy.ZeroHistoryCoordinator.SHARED.runExclusive(() -> {
            SharedPreferences prefs = b.getSharedPreferences(POS_PREFS, 0);
            if (prefs.contains(key)) prefs.edit().remove(key).commit();
        });
    }

    static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    static String formatDelta(long deltaMs) {
        return (deltaMs >= 0 ? "+" : "−") + time(Math.abs(deltaMs));
    }

    static String time(long ms) {
        long totalSec = Math.max(0, ms) / 1000L;
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (handedOffToService || !dialog.isShowing()) return;
            if (!dragging) updateClock();
            long cur = Math.max(0, engine.getCurrentPosition());
            // A-B clip loop
            if (abStartMs >= 0 && abEndMs > abStartMs && cur >= abEndMs) {
                engine.seekTo(abStartMs);
            }
            // Sleep timer countdown & end-of-video stop
            if (sleepDeadlineMs > 0 && System.currentTimeMillis() >= sleepDeadlineMs) {
                sleepDeadlineMs = 0;
                bgAudioEnabled = false;
                pause();
                showHint(b.t("Sleep timer paused video", "स्लीप टाइमर से वीडियो रुका"), true);
            } else if (sleepAtEnd && engine.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) {
                sleepAtEnd = false;
                bgAudioEnabled = false;
                pause();
            }
            video.postDelayed(this, 400);
        }
    };
}
