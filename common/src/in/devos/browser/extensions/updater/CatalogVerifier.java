package in.devos.browser.extensions.updater;

import in.devos.browser.privacy.FilterSubscriptionManager;
import in.devos.browser.privacy.PrivacyEngine;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Verifies static GitHub-hosted browserOS Hub catalog entries and SHA-256 integrity
 * metadata without fabricating ratings, reviews, or download statistics.
 */
public final class CatalogVerifier {

    public static final class Entry {
        public final String id;
        public final String category;
        public final String name;
        public final String version;
        public final String license;
        public final String downloadUrl;
        public final String sha256;

        public Entry(String id, String category, String name, String version,
                     String license, String downloadUrl, String sha256) {
            this.id = id;
            this.category = category;
            this.name = name;
            this.version = version;
            this.license = license;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
        }
    }

    private static final Set<String> VALID_CATEGORIES = new HashSet<>(Arrays.asList(
            "extensions", "models", "skills", "agents", "mcp", "automations", "themes", "widgets"
    ));

    private CatalogVerifier() {}

    public static String validateEntry(Entry e) {
        if (e == null) return "Catalog entry is null";
        if (isBlank(e.id) || !e.id.matches("[a-z0-9._-]{3,80}")) return "Invalid entry ID: " + e.id;
        if (isBlank(e.category) || !VALID_CATEGORIES.contains(e.category.toLowerCase(Locale.ROOT))) {
            return "Unsupported category: " + e.category;
        }
        if (isBlank(e.name)) return "Entry name is required";
        if (isBlank(e.version)) return "Entry version is required";
        if (isBlank(e.license)) return "License metadata is required";
        if (isBlank(e.downloadUrl) || !PrivacyEngine.isPublicHttpsUrl(e.downloadUrl)) {
            return "Only public HTTPS download URLs are permitted";
        }
        if (isBlank(e.sha256) || !e.sha256.matches("(?i)[0-9a-f]{64}")) {
            return "Valid 64-char SHA-256 checksum is required";
        }
        return null;
    }

    public static boolean verifyPayloadDigest(byte[] payload, String expectedSha256) {
        if (payload == null || isBlank(expectedSha256)) return false;
        String actual = FilterSubscriptionManager.sha256Hex(payload);
        return actual.equalsIgnoreCase(expectedSha256.trim());
    }

    public static boolean verifyUtf8Digest(String text, String expectedSha256) {
        return text != null && verifyPayloadDigest(text.getBytes(StandardCharsets.UTF_8), expectedSha256);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
