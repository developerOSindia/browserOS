package in.devos.browser.ai;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.text.format.Formatter;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ForegroundService (dataSync) that downloads one or more GGUF models reliably in the
 * background with HTTP Range resume, live notification progress, Pause/Cancel actions,
 * and a multi-listener in-process status map so closing LocalModelsScreen never stops downloads.
 */
public final class ModelDownloadService extends Service {
    public static final String ACTION_ENQUEUE = "in.devos.browser.action.MODEL_ENQUEUE";
    public static final String ACTION_ENQUEUE_ALL = "in.devos.browser.action.MODEL_ENQUEUE_ALL";
    public static final String ACTION_PAUSE = "in.devos.browser.action.MODEL_PAUSE";
    public static final String ACTION_PAUSE_ALL = "in.devos.browser.action.MODEL_PAUSE_ALL";
    public static final String EXTRA_MODEL_ID = "model_id";

    private static final String CHANNEL_ID = "browseros_model_downloads";
    private static final int NOTIF_ID = 4201;

    public enum State { QUEUED, DOWNLOADING, PAUSED, DONE, ERROR }

    public static final class Status {
        public final String modelId;
        public final State state;
        public final long downloadedBytes;
        public final long totalBytes;
        public final int percent;
        public final long bytesPerSec;
        public final String message;

        public Status(String modelId, State state, long downloadedBytes, long totalBytes,
                      int percent, long bytesPerSec, String message) {
            this.modelId = modelId;
            this.state = state;
            this.downloadedBytes = downloadedBytes;
            this.totalBytes = totalBytes;
            this.percent = percent;
            this.bytesPerSec = bytesPerSec;
            this.message = message == null ? "" : message;
        }
    }

    public interface Listener {
        void onStateChanged(Map<String, Status> snapshot);
    }

    private static final ConcurrentHashMap<String, Status> STATES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicBoolean> CANCELS = new ConcurrentHashMap<>();
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ExecutorService pool;
    private LocalModelManager manager;
    private NotificationManager notifMgr;
    private volatile long lastNotifMs = 0L;

    public static void addListener(Listener l) {
        if (l != null) {
            LISTENERS.add(l);
            l.onStateChanged(snapshot());
        }
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    public static Map<String, Status> snapshot() {
        return new LinkedHashMap<>(STATES);
    }

    public static int activeCount() {
        int n = 0;
        for (Status s : STATES.values()) {
            if (s.state == State.QUEUED || s.state == State.DOWNLOADING) n++;
        }
        return n;
    }

    public static void enqueue(Context ctx, String modelId) {
        Intent i = new Intent(ctx, ModelDownloadService.class)
                .setAction(ACTION_ENQUEUE)
                .putExtra(EXTRA_MODEL_ID, modelId);
        startCompat(ctx, i);
    }

    public static void enqueueAll(Context ctx, ArrayList<String> modelIds) {
        Intent i = new Intent(ctx, ModelDownloadService.class)
                .setAction(ACTION_ENQUEUE_ALL)
                .putStringArrayListExtra("model_ids", modelIds);
        startCompat(ctx, i);
    }

    public static void pause(Context ctx, String modelId) {
        AtomicBoolean flag = CANCELS.get(modelId);
        if (flag != null) flag.set(true);
        Status cur = STATES.get(modelId);
        if (cur != null && cur.state == State.QUEUED) {
            update(modelId, new Status(modelId, State.PAUSED, cur.downloadedBytes, cur.totalBytes, cur.percent, 0, "Paused"));
        }
    }

    public static void pauseAll(Context ctx) {
        for (Map.Entry<String, AtomicBoolean> e : CANCELS.entrySet()) {
            e.getValue().set(true);
        }
        try {
            ctx.startService(new Intent(ctx, ModelDownloadService.class).setAction(ACTION_PAUSE_ALL));
        } catch (Exception ignored) {}
    }

    private static void startCompat(Context ctx, Intent i) {
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        pool = Executors.newFixedThreadPool(2);
        manager = new LocalModelManager(this);
        notifMgr = getSystemService(NotificationManager.class);
        ensureChannel();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        for (AtomicBoolean flag : CANCELS.values()) flag.set(true);
        stopForeground(true);
        stopSelf(startId);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureForeground("Preparing model download…", 0, true);
        if (intent == null || intent.getAction() == null) {
            stopIfIdle();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_PAUSE_ALL.equals(action)) {
            for (AtomicBoolean flag : CANCELS.values()) flag.set(true);
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            String id = intent.getStringExtra(EXTRA_MODEL_ID);
            if (id != null) pause(this, id);
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (ACTION_ENQUEUE_ALL.equals(action)) {
            ArrayList<String> ids = intent.getStringArrayListExtra("model_ids");
            if (ids != null) {
                for (String id : ids) queueOne(id);
            }
            stopIfIdle();
            return START_STICKY;
        }
        if (ACTION_ENQUEUE.equals(action)) {
            String id = intent.getStringExtra(EXTRA_MODEL_ID);
            if (id != null) queueOne(id);
            stopIfIdle();
            return START_STICKY;
        }
        stopIfIdle();
        return START_NOT_STICKY;
    }

    private void queueOne(String modelId) {
        LocalModelManager.DownloadableModel model = LocalModelManager.findById(modelId);
        if (model == null || manager.isDownloaded(model)) return;
        Status cur = STATES.get(modelId);
        if (cur != null && (cur.state == State.DOWNLOADING || cur.state == State.QUEUED)) return;

        long existing = manager.partialBytes(model);
        long estTotal = model.sizeMb * 1024L * 1024L;
        int pct = estTotal > 0 ? (int) Math.min(99, (existing * 100L) / estTotal) : 0;
        AtomicBoolean cancel = new AtomicBoolean(false);
        CANCELS.put(modelId, cancel);
        update(modelId, new Status(modelId, State.QUEUED, existing, estTotal, pct, 0, "Queued (background)"));
        refreshNotification(true);

        pool.execute(() -> runDownload(model, cancel));
    }

    private void runDownload(LocalModelManager.DownloadableModel model, AtomicBoolean cancel) {
        if (cancel.get()) {
            CANCELS.remove(model.id, cancel);
            stopIfIdle();
            return;
        }
        long freeMb = manager.freeStorageMb();
        if (freeMb > 0 && freeMb < model.sizeMb + 300) {
            CANCELS.remove(model.id, cancel);
            update(model.id, new Status(model.id, State.ERROR, 0, model.sizeMb * 1024L * 1024L, 0, 0,
                    "Low storage (" + freeMb + " MB free, need ~" + (model.sizeMb + 300) + " MB)"));
            stopIfIdle();
            return;
        }
        File part = manager.partFor(model.filename);
        File target = manager.fileFor(model.filename);
        long existing = part.isFile() ? part.length() : 0L;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(model.url).openConnection();
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setInstanceFollowRedirects(true);
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            int code = conn.getResponseCode();
            if (!"https".equalsIgnoreCase(conn.getURL().getProtocol())) {
                CANCELS.remove(model.id, cancel);
                update(model.id, new Status(model.id, State.ERROR, existing, model.sizeMb * 1024L * 1024L, 0, 0,
                        "Blocked non-HTTPS redirect"));
                stopIfIdle();
                return;
            }
            if (code == 200) {
                existing = 0;
            } else if (code == 206) {
                String cr = conn.getHeaderField("Content-Range");
                if (existing > 0 && (cr == null || !cr.startsWith("bytes " + existing + "-"))) {
                    existing = 0;
                    throw new java.io.IOException("Range offset mismatch — please retry download");
                }
            } else {
                CANCELS.remove(model.id, cancel);
                update(model.id, new Status(model.id, State.ERROR, existing, model.sizeMb * 1024L * 1024L, 0, 0,
                        "Server HTTP " + code));
                stopIfIdle();
                return;
            }
            if (cancel.get()) {
                CANCELS.remove(model.id, cancel);
                update(model.id, new Status(model.id, State.PAUSED, existing, model.sizeMb * 1024L * 1024L,
                        model.sizeMb > 0 ? (int) Math.min(99, (existing * 100L) / (model.sizeMb * 1024L * 1024L)) : 0, 0, "Paused"));
                stopIfIdle();
                return;
            }
            long len = conn.getContentLengthLong();
            long total = len > 0 ? existing + len : model.sizeMb * 1024L * 1024L;
            long done = existing;
            long startMs = System.currentTimeMillis();
            long startBytes = existing;
            int lastPct = -1;
            long lastUiMs = 0L;

            try (InputStream in = conn.getInputStream();
                 RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                if (existing == 0) raf.setLength(0);
                else raf.seek(existing);
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) != -1;) {
                    if (cancel.get()) {
                        int p = total > 0 ? (int) Math.min(99, (done * 100L) / total) : 0;
                        CANCELS.remove(model.id, cancel);
                        update(model.id, new Status(model.id, State.PAUSED, done, total, p, 0, "Paused"));
                        stopIfIdle();
                        return;
                    }
                    raf.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    int pct = total > 0 ? (int) Math.min(99, (done * 100L) / total) : 0;
                    if (pct != lastPct || now - lastUiMs >= 650L) {
                        lastPct = pct;
                        lastUiMs = now;
                        long elapsed = Math.max(250L, now - startMs);
                        long bps = ((done - startBytes) * 1000L) / elapsed;
                        update(model.id, new Status(model.id, State.DOWNLOADING, done, total, pct, Math.max(0, bps), ""));
                        refreshNotification(false);
                    }
                }
                raf.getFD().sync();
            }
            if (target.exists()) target.delete();
            if (!part.renameTo(target)) {
                CANCELS.remove(model.id, cancel);
                update(model.id, new Status(model.id, State.ERROR, done, total, 99, 0, "Could not finalize file"));
                stopIfIdle();
                return;
            }
            CANCELS.remove(model.id, cancel);
            update(model.id, new Status(model.id, State.DONE, done, done, 100, 0, "Ready"));
            postCompletedNotification(model.name);
        } catch (Exception e) {
            CANCELS.remove(model.id, cancel);
            int p = model.sizeMb > 0 ? (int) Math.min(99, (existing * 100L) / (model.sizeMb * 1024L * 1024L)) : 0;
            update(model.id, new Status(model.id, State.ERROR, existing, model.sizeMb * 1024L * 1024L, p, 0,
                    e.getMessage() == null ? "Download failed" : e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
            stopIfIdle();
        }
    }

    private static void update(String id, Status s) {
        STATES.put(id, s);
        Map<String, Status> snap = snapshot();
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onStateChanged(snap);
        });
    }

    private void stopIfIdle() {
        if (activeCount() == 0) {
            stopForeground(true);
            stopSelf();
        } else {
            refreshNotification(true);
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26 && notifMgr != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Model Downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Background downloads for offline AI models");
            notifMgr.createNotificationChannel(ch);
        }
    }

    private void ensureForeground(String text, int progress, boolean indeterminate) {
        Notification n = buildProgressNotification("browserOS AI Models", text, progress, indeterminate);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void refreshNotification(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifMs < 750L) return;
        lastNotifMs = now;
        int active = activeCount();
        if (active == 0 || notifMgr == null) return;
        Status lead = null;
        for (Status s : STATES.values()) {
            if (s.state == State.DOWNLOADING) { lead = s; break; }
            if (lead == null && s.state == State.QUEUED) lead = s;
        }
        if (lead == null) return;
        LocalModelManager.DownloadableModel m = LocalModelManager.findById(lead.modelId);
        String title = (m == null ? lead.modelId : m.name) + (active > 1 ? " (+" + (active - 1) + " queued)" : "");
        String txt = lead.percent + "% · " + Formatter.formatShortFileSize(this, lead.downloadedBytes)
                + " / " + Formatter.formatShortFileSize(this, lead.totalBytes)
                + (lead.bytesPerSec > 0 ? " · " + Formatter.formatShortFileSize(this, lead.bytesPerSec) + "/s" : "");
        notifMgr.notify(NOTIF_ID, buildProgressNotification(title, txt, lead.percent, lead.state == State.QUEUED));
    }

    private Notification buildProgressNotification(String title, String text, int progress, boolean indeterminate) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        PendingIntent pauseAllPi = PendingIntent.getService(
                this, 1,
                new Intent(this, ModelDownloadService.class).setAction(ACTION_PAUSE_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, Math.max(0, Math.min(100, progress)), indeterminate)
                .addAction(new Notification.Action.Builder(null, "Pause All", pauseAllPi).build());
        return b.build();
    }

    private void postCompletedNotification(String modelName) {
        if (notifMgr == null) return;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Model Ready — Tap to Use")
                .setContentText(modelName + " downloaded. Open browserOS → Run AI on Phone.")
                .setAutoCancel(true);
        notifMgr.notify(NOTIF_ID + Math.abs(modelName.hashCode() % 100) + 1, b.build());
    }

    @Override
    public void onDestroy() {
        for (AtomicBoolean flag : CANCELS.values()) flag.set(true);
        if (pool != null) pool.shutdownNow();
        super.onDestroy();
    }
}
