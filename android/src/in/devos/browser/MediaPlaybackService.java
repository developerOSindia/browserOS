package in.devos.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.exoplayer.ExoPlayer;

/**
 * Foreground media-playback service with native MediaSession & Notification.MediaStyle
 * lock-screen/shade controls. Supports both live Player attachment and detached ExoPlayer
 * handoff so UC-style Background Audio survives Browser.onDestroy().
 */
public final class MediaPlaybackService extends Service {
    public static final String CHANNEL_ID = "browseros_media";
    public static final int NOTIF_ID = 4202;
    public static final String ACTION_START = "in.devos.browser.media.START";
    public static final String ACTION_HANDOFF = "in.devos.browser.media.HANDOFF";
    public static final String ACTION_PLAY = "in.devos.browser.media.PLAY";
    public static final String ACTION_PAUSE = "in.devos.browser.media.PAUSE";
    public static final String ACTION_TOGGLE = "in.devos.browser.media.TOGGLE";
    public static final String ACTION_REWIND = "in.devos.browser.media.REWIND";
    public static final String ACTION_FORWARD = "in.devos.browser.media.FORWARD";
    public static final String ACTION_STOP = "in.devos.browser.media.STOP";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PLAYING = "playing";
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_DURATION = "duration";
    public static final String EXTRA_SPEED = "speed";
    private static final long SEEK_STEP_MS = 10_000L;

    public interface Controller {
        void onMediaToggle();
        void onMediaStop();
        default void onMediaSeekTo(long positionMs) {}
        default void onMediaSeekBy(long deltaMs) {}
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Controller controller;
    private static volatile ExoPlayer detachedEngine;
    private static volatile androidx.media3.common.Player.Listener detachedListener;
    private static volatile Context appContext;
    private static volatile MediaPlaybackService activeInstance;
    private static volatile String activeTitle = "browserOS Media";
    private static volatile boolean activePlaying = true;
    private static volatile long activePositionMs = 0L;
    private static volatile long activeDurationMs = C.TIME_UNSET;
    private static volatile float activeSpeed = 1.0f;

    private MediaSession session;

    public static void attach(Controller c) { controller = c; }
    public static void detach(Controller c) { if (controller == c) controller = null; }

    private static String sanitizeTitle(String title) {
        return (title == null || title.trim().isEmpty()) ? "browserOS Media" : title.trim();
    }

    public static void update(Context ctx, String title, boolean playing) {
        update(ctx, title, playing, PlaybackState.PLAYBACK_POSITION_UNKNOWN, C.TIME_UNSET, playing ? 1.0f : 0f);
    }

    public static void update(Context ctx, String title, boolean playing, long positionMs, long durationMs, float speed) {
        if (ctx != null) appContext = ctx.getApplicationContext();
        activeTitle = sanitizeTitle(title);
        activePlaying = playing;
        if (positionMs >= 0L) activePositionMs = positionMs;
        if (durationMs > 0L) activeDurationMs = durationMs;
        activeSpeed = playing ? Math.max(0.25f, speed) : 0f;
        Context target = appContext != null ? appContext : ctx;
        if (target == null) return;
        Intent i = new Intent(target, MediaPlaybackService.class)
            .setAction(ACTION_START)
            .putExtra(EXTRA_TITLE, activeTitle)
            .putExtra(EXTRA_PLAYING, playing)
            .putExtra(EXTRA_POSITION, activePositionMs)
            .putExtra(EXTRA_DURATION, activeDurationMs)
            .putExtra(EXTRA_SPEED, activeSpeed);
        startForegroundCompat(target, i);
    }

    public static void handoffEngine(Context ctx, ExoPlayer engine, String title, long durationMs) {
        if (ctx == null || engine == null) return;
        Context app = ctx.getApplicationContext();
        appContext = app;
        Runnable task = () -> {
            if (detachedEngine != null && detachedEngine != engine) {
                releaseDetachedEngineOnMain(false);
            }
            detachedEngine = engine;
            activeTitle = sanitizeTitle(title);
            long engineDur = engine.getDuration();
            activeDurationMs = durationMs > 0L ? durationMs : (engineDur > 0L ? engineDur : C.TIME_UNSET);
            activePositionMs = Math.max(0L, engine.getCurrentPosition());
            activePlaying = engine.isPlaying()
                || (engine.getPlayWhenReady() && engine.getPlaybackState() != androidx.media3.common.Player.STATE_ENDED);
            activeSpeed = activePlaying ? engine.getPlaybackParameters().speed : 0f;
            attachDetachedListener(engine);
            Intent i = new Intent(app, MediaPlaybackService.class)
                .setAction(ACTION_HANDOFF)
                .putExtra(EXTRA_TITLE, activeTitle)
                .putExtra(EXTRA_PLAYING, activePlaying)
                .putExtra(EXTRA_POSITION, activePositionMs)
                .putExtra(EXTRA_DURATION, activeDurationMs)
                .putExtra(EXTRA_SPEED, activeSpeed);
            startForegroundCompat(app, i);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    public static void releaseDetachedEngine() {
        Runnable task = () -> releaseDetachedEngineOnMain(true);
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    private static void releaseDetachedEngineOnMain(boolean stopIfIdle) {
        ExoPlayer engine = detachedEngine;
        androidx.media3.common.Player.Listener listener = detachedListener;
        detachedEngine = null;
        detachedListener = null;
        if (engine != null) {
            if (listener != null) {
                try { engine.removeListener(listener); } catch (Exception ignored) {}
            }
            try { engine.release(); } catch (Exception ignored) {}
        }
        activeDurationMs = C.TIME_UNSET;
        activePositionMs = 0L;
        if (stopIfIdle && controller == null) {
            MediaPlaybackService svc = activeInstance;
            if (svc != null) {
                svc.stopForegroundCompat();
                svc.stopSelf();
            } else if (appContext != null) {
                stop(appContext);
            }
        }
    }

    private static void attachDetachedListener(ExoPlayer engine) {
        if (engine == null) return;
        if (detachedListener != null) {
            try { engine.removeListener(detachedListener); } catch (Exception ignored) {}
        }
        androidx.media3.common.Player.Listener listener = new androidx.media3.common.Player.Listener() {
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                if (detachedEngine != engine) return;
                activePlaying = isPlaying || (engine.getPlayWhenReady()
                    && engine.getPlaybackState() == androidx.media3.common.Player.STATE_BUFFERING);
                activePositionMs = Math.max(0L, engine.getCurrentPosition());
                activeSpeed = activePlaying ? engine.getPlaybackParameters().speed : 0f;
                MediaPlaybackService svc = activeInstance;
                if (svc != null) svc.syncSessionAndNotification();
            }

            @Override public void onPlaybackStateChanged(int playbackState) {
                if (detachedEngine != engine) return;
                long dur = engine.getDuration();
                if (dur > 0L && dur != C.TIME_UNSET) activeDurationMs = dur;
                activePositionMs = Math.max(0L, engine.getCurrentPosition());
                if (playbackState == androidx.media3.common.Player.STATE_ENDED) {
                    activePlaying = false;
                    activeSpeed = 0f;
                } else {
                    activePlaying = engine.isPlaying() || (engine.getPlayWhenReady()
                        && playbackState == androidx.media3.common.Player.STATE_BUFFERING);
                    activeSpeed = activePlaying ? engine.getPlaybackParameters().speed : 0f;
                }
                MediaPlaybackService svc = activeInstance;
                if (svc != null) svc.syncSessionAndNotification();
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (detachedEngine != engine) return;
                activePlaying = false;
                activeSpeed = 0f;
                MediaPlaybackService svc = activeInstance;
                if (svc != null) svc.syncSessionAndNotification(PlaybackState.STATE_ERROR);
            }
        };
        detachedListener = listener;
        engine.addListener(listener);
    }

    private static void startForegroundCompat(Context ctx, Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent);
            else ctx.startService(intent);
        } catch (Exception ignored) {}
    }

    public static void stop(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), MediaPlaybackService.class));
        } catch (Exception ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        activeInstance = this;
        appContext = getApplicationContext();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Background Audio", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Controls for background video/audio playback");
            nm.createNotificationChannel(ch);
        }
        session = new MediaSession(this, "browserOSMedia");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { handlePlay(); }
            @Override public void onPause() { handlePause(); }
            @Override public void onStop() { handleStop(); }
            @Override public void onSeekTo(long pos) { handleSeekTo(pos); }
            @Override public void onFastForward() { handleSeekBy(SEEK_STEP_MS); }
            @Override public void onRewind() { handleSeekBy(-SEEK_STEP_MS); }
        }, MAIN);
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            handleStop();
            return START_NOT_STICKY;
        }
        if (ACTION_PLAY.equals(action)) {
            if (!hasPlaybackTarget()) { stopGracefully(); return START_NOT_STICKY; }
            handlePlay();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            if (!hasPlaybackTarget()) { stopGracefully(); return START_NOT_STICKY; }
            handlePause();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            if (!hasPlaybackTarget()) { stopGracefully(); return START_NOT_STICKY; }
            handleToggle();
            return START_NOT_STICKY;
        }
        if (ACTION_REWIND.equals(action)) {
            if (!hasPlaybackTarget()) { stopGracefully(); return START_NOT_STICKY; }
            handleSeekBy(-SEEK_STEP_MS);
            return START_NOT_STICKY;
        }
        if (ACTION_FORWARD.equals(action)) {
            if (!hasPlaybackTarget()) { stopGracefully(); return START_NOT_STICKY; }
            handleSeekBy(SEEK_STEP_MS);
            return START_NOT_STICKY;
        }
        if (intent != null) {
            if (intent.hasExtra(EXTRA_TITLE)) activeTitle = sanitizeTitle(intent.getStringExtra(EXTRA_TITLE));
            if (intent.hasExtra(EXTRA_PLAYING)) activePlaying = intent.getBooleanExtra(EXTRA_PLAYING, true);
            long p = intent.getLongExtra(EXTRA_POSITION, -1L);
            if (p >= 0L) activePositionMs = p;
            long d = intent.getLongExtra(EXTRA_DURATION, C.TIME_UNSET);
            if (d > 0L) activeDurationMs = d;
            if (intent.hasExtra(EXTRA_SPEED)) activeSpeed = intent.getFloatExtra(EXTRA_SPEED, activePlaying ? 1.0f : 0f);
        }
        if (ACTION_HANDOFF.equals(action) && detachedEngine != null) {
            attachDetachedListener(detachedEngine);
        }
        syncSessionAndStartForeground();
        return START_NOT_STICKY;
    }

    private boolean hasPlaybackTarget() {
        return detachedEngine != null || controller != null;
    }

    private void handlePlay() {
        ExoPlayer engine = detachedEngine;
        if (engine != null) {
            if (engine.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) {
                engine.seekTo(0L);
            }
            engine.setPlayWhenReady(true);
            activePlaying = true;
            activeSpeed = engine.getPlaybackParameters().speed;
            syncSessionAndStartForeground();
            return;
        }
        Controller c = controller;
        if (c != null) {
            if (!activePlaying) c.onMediaToggle();
            else syncSessionAndStartForeground();
        }
    }

    private void handlePause() {
        ExoPlayer engine = detachedEngine;
        if (engine != null) {
            engine.setPlayWhenReady(false);
            activePlaying = false;
            activeSpeed = 0f;
            syncSessionAndStartForeground();
            return;
        }
        Controller c = controller;
        if (c != null) {
            if (activePlaying) c.onMediaToggle();
            else syncSessionAndStartForeground();
        }
    }

    private void handleToggle() {
        ExoPlayer engine = detachedEngine;
        if (engine != null) {
            if (activePlaying) handlePause();
            else handlePlay();
            return;
        }
        Controller c = controller;
        if (c != null) {
            c.onMediaToggle();
        }
    }

    private void handleSeekTo(long posMs) {
        ExoPlayer engine = detachedEngine;
        if (engine != null) {
            if (engine.isCurrentMediaItemSeekable()) {
                long dur = engine.getDuration();
                long clamped = Math.max(0L, posMs);
                if (dur > 0L && dur != C.TIME_UNSET) clamped = Math.min(dur, clamped);
                engine.seekTo(clamped);
                activePositionMs = clamped;
            }
            syncSessionAndStartForeground();
            return;
        }
        Controller c = controller;
        if (c != null) {
            c.onMediaSeekTo(Math.max(0L, posMs));
            syncSessionAndStartForeground();
        }
    }

    private void handleSeekBy(long deltaMs) {
        ExoPlayer engine = detachedEngine;
        if (engine != null) {
            if (engine.isCurrentMediaItemSeekable()) {
                long cur = Math.max(0L, engine.getCurrentPosition());
                long dur = engine.getDuration();
                long target = Math.max(0L, cur + deltaMs);
                if (dur > 0L && dur != C.TIME_UNSET) target = Math.min(dur, target);
                engine.seekTo(target);
                activePositionMs = target;
            }
            syncSessionAndStartForeground();
            return;
        }
        Controller c = controller;
        if (c != null) {
            c.onMediaSeekBy(deltaMs);
            syncSessionAndStartForeground();
        }
    }

    private void handleStop() {
        Controller c = controller;
        controller = null;
        if (c != null) c.onMediaStop();
        releaseDetachedEngineOnMain(false);
        activePlaying = false;
        updateMediaSession(PlaybackState.STATE_STOPPED);
        stopGracefully();
    }

    private void stopGracefully() {
        stopForegroundCompat();
        stopSelf();
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Exception ignored) {}
    }

    private void syncSessionAndStartForeground() {
        syncSessionAndNotification();
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void syncSessionAndNotification() {
        syncSessionAndNotification(-1);
    }

    private void syncSessionAndNotification(int explicitState) {
        int state = explicitState;
        if (state < 0) {
            ExoPlayer engine = detachedEngine;
            if (engine != null) {
                int ps = engine.getPlaybackState();
                if (ps == androidx.media3.common.Player.STATE_BUFFERING && engine.getPlayWhenReady()) {
                    state = PlaybackState.STATE_BUFFERING;
                } else if (ps == androidx.media3.common.Player.STATE_ENDED) {
                    state = PlaybackState.STATE_PAUSED;
                } else if (engine.isPlaying() || activePlaying) {
                    state = PlaybackState.STATE_PLAYING;
                } else {
                    state = PlaybackState.STATE_PAUSED;
                }
            } else {
                state = activePlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            }
        }
        updateMediaSession(state);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            try {
                nm.notify(NOTIF_ID, buildNotification());
            } catch (SecurityException ignored) {}
        }
    }

    private void updateMediaSession(int state) {
        if (session == null) return;
        ExoPlayer engine = detachedEngine;
        long pos = engine != null ? Math.max(0L, engine.getCurrentPosition()) : activePositionMs;
        long dur = activeDurationMs;
        if (engine != null) {
            long ed = engine.getDuration();
            if (ed > 0L && ed != C.TIME_UNSET) dur = ed;
        }
        float speed = state == PlaybackState.STATE_PLAYING
            ? (engine != null ? engine.getPlaybackParameters().speed : Math.max(0.25f, activeSpeed))
            : 0f;
        long actions = PlaybackState.ACTION_PLAY
            | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_STOP
            | PlaybackState.ACTION_SEEK_TO
            | PlaybackState.ACTION_FAST_FORWARD
            | PlaybackState.ACTION_REWIND;
        PlaybackState playbackState = new PlaybackState.Builder()
            .setActions(actions)
            .setState(state, pos, speed)
            .build();
        session.setPlaybackState(playbackState);

        MediaMetadata.Builder meta = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, activeTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "browserOS Media");
        if (dur > 0L && dur != C.TIME_UNSET) {
            meta.putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
        }
        session.setMetadata(meta.build());
    }

    private PendingIntent pendingServiceIntent(String action, int reqCode) {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(
            this, reqCode, new Intent(this, MediaPlaybackService.class).setAction(action), piFlags);
    }

    private Notification buildNotification() {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent openApp = PendingIntent.getActivity(
            this, 1, new Intent(this, Browser.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), piFlags);

        Notification.Action rewindAction = new Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_rew),
            "Rewind 10s",
            pendingServiceIntent(ACTION_REWIND, 4)
        ).build();

        Notification.Action playPauseAction = new Notification.Action.Builder(
            Icon.createWithResource(this, activePlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
            activePlaying ? "Pause" : "Play",
            pendingServiceIntent(ACTION_TOGGLE, 2)
        ).build();

        Notification.Action forwardAction = new Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_ff),
            "Forward 10s",
            pendingServiceIntent(ACTION_FORWARD, 5)
        ).build();

        Notification.Action stopAction = new Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Stop",
            pendingServiceIntent(ACTION_STOP, 3)
        ).build();

        Notification.MediaStyle style = new Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2);
        if (session != null) {
            style.setMediaSession(session.getSessionToken());
        }

        return new Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(activeTitle)
            .setContentText(activePlaying ? "Playing in background · No history saved" : "Paused")
            .setContentIntent(openApp)
            .setOngoing(activePlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(rewindAction)
            .addAction(playPauseAction)
            .addAction(forwardAction)
            .addAction(stopAction)
            .setStyle(style)
            .build();
    }

    @Override public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        releaseDetachedEngineOnMain(false);
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        stopForegroundCompat();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
