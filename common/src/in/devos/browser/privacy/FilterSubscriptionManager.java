package in.devos.browser.privacy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Manages declarative filter-list subscriptions with validation, SHA-256 integrity
 * verification, atomic replacement, rollback to the previous valid snapshot,
 * and per-site protection profiles. Zero external dependencies.
 */
public final class FilterSubscriptionManager {

    public enum ProtectionLevel { STRICT, BALANCED, OFF }

    public static final class Snapshot {
        public final String subscriptionId;
        public final String version;
        public final String sha256;
        public final Set<String> domains;
        public final long updatedAtMs;

        public Snapshot(String subscriptionId, String version, String sha256, Set<String> domains, long updatedAtMs) {
            this.subscriptionId = subscriptionId;
            this.version = version;
            this.sha256 = sha256;
            this.domains = Collections.unmodifiableSet(new LinkedHashSet<>(domains));
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class ValidationResult {
        public final boolean ok;
        public final String error;
        public final Set<String> parsedDomains;
        public final String sha256;
        public final int rejectedLines;

        private ValidationResult(boolean ok, String error, Set<String> parsedDomains, String sha256, int rejectedLines) {
            this.ok = ok;
            this.error = error;
            this.parsedDomains = parsedDomains;
            this.sha256 = sha256;
            this.rejectedLines = rejectedLines;
        }

        static ValidationResult fail(String error) {
            return new ValidationResult(false, error, Collections.emptySet(), "", 0);
        }

        static ValidationResult pass(Set<String> domains, String sha256, int rejectedLines) {
            return new ValidationResult(true, "", domains, sha256, rejectedLines);
        }
    }

    private static final int MAX_LIST_BYTES = 8 * 1024 * 1024;
    private static final int MAX_DOMAINS = 250_000;

    private final Map<String, Snapshot> active = new LinkedHashMap<>();
    private final Map<String, Snapshot> previous = new LinkedHashMap<>();
    private final Map<String, ProtectionLevel> siteLevels = new LinkedHashMap<>();

    public synchronized ValidationResult validateRaw(String rawText, String expectedSha256) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return ValidationResult.fail("Filter list is empty");
        }
        byte[] bytes = rawText.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_LIST_BYTES) {
            return ValidationResult.fail("Filter list exceeds maximum size limit");
        }
        String digest = sha256Hex(bytes);
        if (expectedSha256 != null && !expectedSha256.trim().isEmpty()
                && !digest.equalsIgnoreCase(expectedSha256.trim())) {
            return ValidationResult.fail("SHA-256 mismatch: expected " + expectedSha256 + " got " + digest);
        }

        Set<String> domains = new LinkedHashSet<>();
        int rejected = 0;
        for (String line : rawText.split("\\r?\\n")) {
            String trimmed = line.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
            // Reject script/HTML injection payloads inside filter lists
            if (trimmed.contains("<") || trimmed.contains(">") || trimmed.contains("javascript:")
                    || trimmed.contains(" ") || trimmed.contains("\t")) {
                rejected++;
                continue;
            }
            if (trimmed.startsWith("||") && trimmed.endsWith("^")) {
                trimmed = trimmed.substring(2, trimmed.length() - 1);
            } else if (trimmed.startsWith("0.0.0.0")) {
                rejected++;
                continue;
            }
            trimmed = normalizeHost(trimmed);
            if (isValidDomain(trimmed)) {
                domains.add(trimmed);
                if (domains.size() > MAX_DOMAINS) {
                    return ValidationResult.fail("Filter list exceeds maximum domain count");
                }
            } else {
                rejected++;
            }
        }
        if (domains.isEmpty()) {
            return ValidationResult.fail("No valid domains found in filter list");
        }
        return ValidationResult.pass(domains, digest, rejected);
    }

    /** Atomically replaces a subscription snapshot, retaining the prior snapshot for rollback. */
    public synchronized boolean applyUpdate(String subscriptionId, String version, String rawText,
                                            String expectedSha256, long nowMs) {
        if (subscriptionId == null || subscriptionId.trim().isEmpty()) return false;
        ValidationResult res = validateRaw(rawText, expectedSha256);
        if (!res.ok) return false;
        Snapshot current = active.get(subscriptionId);
        if (current != null) previous.put(subscriptionId, current);
        active.put(subscriptionId, new Snapshot(subscriptionId, version == null ? "unknown" : version,
                res.sha256, res.parsedDomains, nowMs));
        return true;
    }

    /** Rolls back a subscription to its previous valid snapshot. */
    public synchronized boolean rollback(String subscriptionId) {
        Snapshot prev = previous.remove(subscriptionId);
        if (prev == null) return false;
        active.put(subscriptionId, prev);
        return true;
    }

    public synchronized Snapshot getActive(String subscriptionId) {
        return active.get(subscriptionId);
    }

    public static String normalizeHost(String host) {
        if (host == null) return "";
        String clean = host.trim().toLowerCase(Locale.ROOT);
        while (clean.endsWith(".")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }

    public synchronized boolean isBlockedDomain(String host) {
        String clean = normalizeHost(host);
        if (clean.isEmpty()) return false;
        for (Snapshot snap : active.values()) {
            if (matchesDomainBoundary(clean, snap.domains)) return true;
        }
        return false;
    }

    public synchronized void setSiteProtection(String host, ProtectionLevel level) {
        String clean = normalizeHost(host);
        if (clean.isEmpty() || level == null) return;
        siteLevels.put(clean, level);
    }

    public synchronized ProtectionLevel getSiteProtection(String host) {
        String clean = normalizeHost(host);
        if (clean.isEmpty()) return ProtectionLevel.BALANCED;
        ProtectionLevel level = siteLevels.get(clean);
        return level == null ? ProtectionLevel.BALANCED : level;
    }

    public synchronized Map<String, Snapshot> allActive() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(active));
    }

    public static boolean matchesDomainBoundary(String host, Set<String> blocked) {
        String candidate = normalizeHost(host);
        if (candidate.isEmpty() || blocked == null || blocked.isEmpty()) return false;
        while (true) {
            if (blocked.contains(candidate)) return true;
            int dot = candidate.indexOf('.');
            if (dot < 0 || dot + 1 >= candidate.length()) return false;
            candidate = candidate.substring(dot + 1);
        }
    }

    public static boolean isValidDomain(String d) {
        String clean = normalizeHost(d);
        if (clean.length() < 3 || clean.length() > 253 || !clean.contains(".")) return false;
        if (clean.startsWith(".") || clean.contains("..")) return false;
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
