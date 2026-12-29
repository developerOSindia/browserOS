package in.devos.browser.ai;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.text.format.Formatter;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ForegroundService (dataSync) that downloads one or more GGUF models reliably in the
 * background using pinned HTTPS ({@link ModelDownloadVerifier}), strict HTTP Range resume
 * validation, SHA-256 verification before atomic target promotion, live notification progress,
 * Pause/Cancel actions, and a multi-listener in-process status map.
 */
public final class ModelDownloadService extends Service {
    public static final String ACTION_ENQUEUE = "in.devos.browser.action.MODEL_ENQUEUE";
    public static final String ACTION_ENQUEUE_ALL = "in.devos.browser.action.MODEL_ENQUEUE_ALL";
    public static final String ACTION_PAUSE = "in.devos.browser.action.MODEL_PAUSE";
    public static final String ACTION_PAUSE_ALL = "in.devos.browser.action.MODEL_PAUSE_ALL";
    public static final String EXTRA_MODEL_ID = "model_id";
    public static final String EXTRA_ALLOW_UNVERIFIED = "allow_unverified";

    private static final String CHANNEL_ID = "browseros_model_downloads";
    private static final int NOTIF_ID = 4201;

    public enum State { QUEUED, DOWNLOADING, PAUSED, DONE, UNVERIFIED, ERROR }

    public static final class Status {
        public final String modelId;
        public final State state;
        public final long downloadedBytes;
        public final long totalBytes;
        public final int percent;
        public final long bytesPerSec;
        public final String message;
        public final ModelDownloadVerifier.IntegrityStatus integrityStatus;

        public Status(String modelId, State state, long downloadedBytes, long totalBytes,
                      int percent, long bytesPerSec, String message) {
            this(modelId, state, downloadedBytes, totalBytes, percent, bytesPerSec, message,
                inferIntegrityStatus(state));
        }

        public Status(String modelId, State state, long downloadedBytes, long totalBytes,
                      int percent, long bytesPerSec, String message,
                      ModelDownloadVerifier.IntegrityStatus integrityStatus) {
            this.modelId = modelId;
            this.state = state;
            this.downloadedBytes = downloadedBytes;
            this.totalBytes = totalBytes;
            this.percent = percent;
            this.bytesPerSec = bytesPerSec;
            this.message = message == null ? "" : message;
            this.integrityStatus = integrityStatus;
        }

        private static ModelDownloadVerifier.IntegrityStatus inferIntegrityStatus(State state) {
            if (state == State.DONE) return ModelDownloadVerifier.IntegrityStatus.VERIFIED;
            if (state == State.UNVERIFIED) return ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA;
            if (state == State.ERROR) return ModelDownloadVerifier.IntegrityStatus.FAILED;
            return null;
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
        enqueue(ctx, modelId, false);
    }

    public static void enqueue(Context ctx, String modelId, boolean allowUnverified) {
        Intent i = new Intent(ctx, ModelDownloadService.class)
                .setAction(ACTION_ENQUEUE)
                .putExtra(EXTRA_MODEL_ID, modelId)
                .putExtra(EXTRA_ALLOW_UNVERIFIED, allowUnverified);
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
                for (String id : ids) queueOne(id, false);
            }
            stopIfIdle();
            return START_STICKY;
        }
        if (ACTION_ENQUEUE.equals(action)) {
            String id = intent.getStringExtra(EXTRA_MODEL_ID);
            boolean allowUnverified = intent.getBooleanExtra(EXTRA_ALLOW_UNVERIFIED, false);
            if (id != null) queueOne(id, allowUnverified);
            stopIfIdle();
            return START_STICKY;
        }
        stopIfIdle();
        return START_NOT_STICKY;
    }

    private void queueOne(String modelId, boolean allowUnverified) {
        LocalModelManager.DownloadableModel model = LocalModelManager.findById(modelId);
        if (model == null || manager.isDownloaded(model)) return;
        Status cur = STATES.get(modelId);
        if (cur != null && (cur.state == State.DOWNLOADING || cur.state == State.QUEUED)) return;

        long existing = manager.partialBytes(model);
        long estTotal = model.expectedSizeBytes > 0L ? model.expectedSizeBytes : model.sizeMb * 1024L * 1024L;
        int pct = estTotal > 0 ? (int) Math.min(99, (existing * 100L) / estTotal) : 0;
        AtomicBoolean cancel = new AtomicBoolean(false);
        CANCELS.put(modelId, cancel);
        update(modelId, new Status(modelId, State.QUEUED, existing, estTotal, pct, 0, "Queued (background)", null));
        refreshNotification(true);

        pool.execute(() -> runDownload(model, cancel, allowUnverified));
    }

    static Status statusFromIntegrity(String modelId, ModelDownloadVerifier.IntegrityResult result, long fallbackTotalBytes) {
        long total = result.actualBytes > 0L ? result.actualBytes : fallbackTotalBytes;
        int pct = total > 0L ? (int) Math.min(99, (result.actualBytes * 100L) / total) : 0;
        if (result.cancelled) {
            return new Status(modelId, State.PAUSED, result.actualBytes, total, pct, 0, "Paused", null);
        }
        if (result.status == ModelDownloadVerifier.IntegrityStatus.VERIFIED && result.promoted) {
            return new Status(modelId, State.DONE, result.actualBytes, result.actualBytes, 100, 0,
                result.message, result.status);
        }
        if (result.status == ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA && result.promoted) {
            return new Status(modelId, State.UNVERIFIED, result.actualBytes, result.actualBytes, 100, 0,
                result.message, result.status);
        }
        return new Status(modelId, State.ERROR, result.actualBytes, total, pct, 0,
            result.message.isEmpty() ? "Download failed" : result.message, result.status);
    }

    private void runDownload(LocalModelManager.DownloadableModel model, AtomicBoolean cancel, boolean allowUnverified) {
        long estTotal = model.expectedSizeBytes > 0L ? model.expectedSizeBytes : model.sizeMb * 1024L * 1024L;
        if (cancel.get()) {
            CANCELS.remove(model.id, cancel);
            stopIfIdle();
            return;
        }
        long reqMb = Math.max(model.sizeMb, estTotal / (1024L * 1024L));
        long freeMb = manager.freeStorageMb();
        if (freeMb > 0 && freeMb < reqMb + 300) {
            CANCELS.remove(model.id, cancel);
            String msg = "Low storage (" + freeMb + " MB free, need ~" + (reqMb + 300) + " MB)";
            update(model.id, new Status(model.id, State.ERROR, 0, estTotal, 0, 0,
                    msg, ModelDownloadVerifier.IntegrityStatus.FAILED));
            postErrorNotification(model.name, msg);
            stopIfIdle();
            return;
        }
        File part = manager.partFor(model.filename);
        File target = manager.fileFor(model.filename);
        long startMs = System.currentTimeMillis();
        long[] startBytes = new long[]{part.isFile() ? part.length() : 0L};
        int[] lastPct = new int[]{-1};
        long[] lastUiMs = new long[]{0L};

        try {
            ModelDownloadVerifier.IntegrityResult result = ModelDownloadVerifier.downloadAndVerify(
                model.url,
                model.expectedSha256,
                model.expectedSizeBytes,
                part,
                target,
                allowUnverified,
                ModelDownloadVerifier.DEFAULT_CONNECT_TIMEOUT_MS,
                ModelDownloadVerifier.DEFAULT_READ_TIMEOUT_MS,
                ModelDownloadVerifier.MAX_REDIRECTS,
                null,
                null,
                null,
                new ModelDownloadVerifier.ProgressCallback() {
                    @Override
                    public void onProgress(long downloadedBytes, long totalBytes) {
                        long effectiveTotal = totalBytes > 0L ? totalBytes : estTotal;
                        if (downloadedBytes < startBytes[0]) {
                            startBytes[0] = 0L;
                        }
                        long now = System.currentTimeMillis();
                        int pct = effectiveTotal > 0L ? (int) Math.min(99, (downloadedBytes * 100L) / effectiveTotal) : 0;
                        if (pct != lastPct[0] || now - lastUiMs[0] >= 650L) {
                            lastPct[0] = pct;
                            lastUiMs[0] = now;
                            long elapsed = Math.max(250L, now - startMs);
                            long bps = ((downloadedBytes - startBytes[0]) * 1000L) / elapsed;
                            update(model.id, new Status(model.id, State.DOWNLOADING, downloadedBytes,
                                effectiveTotal, pct, Math.max(0L, bps), "", null));
                            refreshNotification(false);
                        }
                    }

                    @Override
                    public boolean isCancelled() {
                        return cancel.get();
                    }
                }
            );
            CANCELS.remove(model.id, cancel);
            Status finalStatus = statusFromIntegrity(model.id, result, estTotal);
            update(model.id, finalStatus);
            if (finalStatus.state == State.DONE) {
                postCompletedNotification(model.name, true);
            } else if (finalStatus.state == State.UNVERIFIED) {
                postCompletedNotification(model.name, false);
            } else if (finalStatus.state == State.ERROR) {
                postErrorNotification(model.name, finalStatus.message);
            }
        } catch (Exception e) {
            CANCELS.remove(model.id, cancel);
            long existing = part.isFile() ? part.length() : 0L;
            int p = estTotal > 0L ? (int) Math.min(99, (existing * 100L) / estTotal) : 0;
            String errMsg = e.getMessage() == null ? "Download failed" : e.getMessage();
            update(model.id, new Status(model.id, State.ERROR, existing, estTotal, p, 0,
                    errMsg, ModelDownloadVerifier.IntegrityStatus.FAILED));
            postErrorNotification(model.name, errMsg);
        } finally {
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

    private void postCompletedNotification(String modelName, boolean verified) {
        if (notifMgr == null) return;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(verified ? "Model Verified & Ready" : "Model Downloaded (Unverified)")
                .setContentText(verified
                    ? modelName + " verified by SHA-256. Open browserOS → Run AI on Phone."
                    : modelName + " saved WITHOUT SHA-256 verification. Review before use.")
                .setAutoCancel(true);
        notifMgr.notify(NOTIF_ID + Math.abs(modelName.hashCode() % 100) + 1, b.build());
    }

    private void postErrorNotification(String modelName, String reason) {
        if (notifMgr == null) return;
        String safe = (reason == null || reason.trim().isEmpty()) ? "Download failed" : reason.trim();
        if (safe.length() > 140) safe = safe.substring(0, 140) + "…";
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Model Download Failed")
                .setContentText(modelName + ": " + safe)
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
