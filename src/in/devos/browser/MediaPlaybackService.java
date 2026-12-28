package in.devos.browser;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.core.app.NotificationCompat;

/**
 * Lightweight foreground media-playback service so audio keeps playing with
 * notification controls when the user minimizes browserOS or locks the screen
 * in UC Browser-style Background Audio mode.
 */
public final class MediaPlaybackService extends Service {
    public static final String CHANNEL_ID = "browseros_media";
    public static final int NOTIF_ID = 4202;
    public static final String ACTION_START = "in.devos.browser.media.START";
    public static final String ACTION_TOGGLE = "in.devos.browser.media.TOGGLE";
    public static final String ACTION_STOP = "in.devos.browser.media.STOP";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PLAYING = "playing";

    public interface Controller {
        void onMediaToggle();
        void onMediaStop();
    }

    private static volatile Controller controller;
    private static volatile String activeTitle = "browserOS Media";
    private static volatile boolean activePlaying = true;

    public static void attach(Controller c) { controller = c; }
    public static void detach(Controller c) { if (controller == c) controller = null; }

    public static void update(Context ctx, String title, boolean playing) {
        activeTitle = (title == null || title.trim().isEmpty()) ? "browserOS Media" : title.trim();
        activePlaying = playing;
        Intent i = new Intent(ctx, MediaPlaybackService.class)
            .setAction(ACTION_START)
            .putExtra(EXTRA_TITLE, activeTitle)
            .putExtra(EXTRA_PLAYING, playing);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Exception ignored) {}
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, MediaPlaybackService.class));
        } catch (Exception ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Background Audio", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Controls for background video/audio playback");
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            Controller c = controller;
            if (c != null) c.onMediaStop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            Controller c = controller;
            if (c == null) {
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
            c.onMediaToggle();
        } else if (intent != null) {
            if (intent.hasExtra(EXTRA_TITLE)) activeTitle = intent.getStringExtra(EXTRA_TITLE);
            activePlaying = intent.getBooleanExtra(EXTRA_PLAYING, true);
        }
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notif);
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent openApp = PendingIntent.getActivity(
            this, 1, new Intent(this, Browser.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), piFlags);
        PendingIntent togglePi = PendingIntent.getService(
            this, 2, new Intent(this, MediaPlaybackService.class).setAction(ACTION_TOGGLE), piFlags);
        PendingIntent stopPi = PendingIntent.getService(
            this, 3, new Intent(this, MediaPlaybackService.class).setAction(ACTION_STOP), piFlags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(activeTitle)
            .setContentText(activePlaying ? "Playing in background · No history saved" : "Paused")
            .setContentIntent(openApp)
            .setOngoing(activePlaying)
            .addAction(activePlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                activePlaying ? "Pause" : "Play", togglePi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build();
    }

    @Override public void onDestroy() {
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
