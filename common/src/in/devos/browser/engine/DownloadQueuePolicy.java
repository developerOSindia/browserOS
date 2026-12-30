package in.devos.browser.engine;

import java.util.*;

/**
 * Pure-Java download queue classification, safe filename handling,
 * duplicate naming, ETA formatting, and storage-space guardrails.
 */
public final class DownloadQueuePolicy {
    public static final long STORAGE_HEADROOM_BYTES = 64L * 1024L * 1024L;
    private static final Set<String> RESERVED_NAMES = new HashSet<>(Arrays.asList(
        "job.json", "chunks.json", "working.part", "deleted", "validator", "segments", "mux"
    ));

    public enum Category {
        VIDEOS("Videos", "वीडियो"),
        MUSIC("Music", "संगीत"),
        DOCUMENTS("Documents", "दस्तावेज़"),
        IMAGES("Images", "इमेज"),
        APK("APK", "APK"),
        ARCHIVES("Archives", "आर्काइव"),
        OTHER("Other", "अन्य");

        public final String labelEn;
        public final String labelHi;

        Category(String labelEn, String labelHi) {
            this.labelEn = labelEn;
            this.labelHi = labelHi;
        }

        public String label(boolean hindi) { return hindi ? labelHi : labelEn; }
    }

    private DownloadQueuePolicy() {}

    public static Category classify(String filename, String mimeType) {
        String name = filename == null ? "" : filename.trim().toLowerCase(Locale.ROOT);
        String mime = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String ext = (dot >= 0 && dot < name.length() - 1) ? name.substring(dot + 1) : "";

        if (mime.startsWith("video/") || in(ext, "mp4", "webm", "mkv", "mov", "ts", "m3u8", "avi", "m4v", "3gp")) {
            return Category.VIDEOS;
        }
        if (mime.startsWith("audio/") || in(ext, "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")) {
            return Category.MUSIC;
        }
        if (mime.equals("application/vnd.android.package-archive") || "apk".equals(ext)) {
            return Category.APK;
        }
        if (mime.startsWith("image/") || in(ext, "jpg", "jpeg", "png", "webp", "gif", "svg", "bmp", "avif")) {
            return Category.IMAGES;
        }
        if (mime.equals("application/pdf") || mime.startsWith("text/")
                || in(ext, "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json", "epub", "html", "htm")) {
            return Category.DOCUMENTS;
        }
        if (in(ext, "zip", "tar", "gz", "7z", "rar", "bz2", "xz")) {
            return Category.ARCHIVES;
        }
        return Category.OTHER;
    }

    private static boolean in(String value, String... options) {
        for (String o : options) if (o.equals(value)) return true;
        return false;
    }

    public static String sanitizeFilename(String raw) {
        String base = raw == null ? "" : raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        while (base.startsWith(".")) base = base.substring(1);
        if (base.contains("..")) base = base.replace("..", "_");
        if (base.length() > 100) {
            int dot = base.lastIndexOf('.');
            if (dot > 0 && base.length() - dot <= 10) {
                String ext = base.substring(dot);
                base = base.substring(0, 100 - ext.length()) + ext;
            } else {
                base = base.substring(0, 100);
            }
        }
        if (base.isEmpty() || RESERVED_NAMES.contains(base.toLowerCase(Locale.ROOT))) {
            return "download.bin";
        }
        return base;
    }

    public static boolean isDuplicateName(String candidate, Collection<String> existingNames) {
        if (candidate == null || existingNames == null) return false;
        String target = candidate.trim().toLowerCase(Locale.ROOT);
        for (String name : existingNames) {
            if (name != null && name.trim().toLowerCase(Locale.ROOT).equals(target)) return true;
        }
        return false;
    }

    public static String suggestUniqueFilename(String raw, Collection<String> existingNames) {
        String clean = sanitizeFilename(raw);
        if (!isDuplicateName(clean, existingNames)) return clean;
        int dot = clean.lastIndexOf('.');
        String stem = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        for (int i = 1; i <= 999; i++) {
            String next = stem + "_" + i + ext;
            if (!isDuplicateName(next, existingNames)) return next;
        }
        return stem + "_" + System.currentTimeMillis() + ext;
    }

    public static boolean hasEnoughStorage(long availableBytes, long expectedBytes) {
        if (availableBytes <= 0L) return false;
        if (expectedBytes > Long.MAX_VALUE - STORAGE_HEADROOM_BYTES) return false;
        long needed = expectedBytes > 0L ? expectedBytes + STORAGE_HEADROOM_BYTES : STORAGE_HEADROOM_BYTES;
        return availableBytes >= needed;
    }

    public static String formatEta(long remainingBytes, long speedBytesPerSec) {
        if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return "";
        long secs = Math.max(1L, remainingBytes / speedBytesPerSec);
        if (secs < 60L) return secs + "s";
        long mins = secs / 60L;
        long remSecs = secs % 60L;
        if (mins < 60L) return mins + "m " + remSecs + "s";
        long hrs = mins / 60L;
        return hrs + "h " + (mins % 60L) + "m";
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0L) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
