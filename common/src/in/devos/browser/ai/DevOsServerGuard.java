package in.devos.browser.ai;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/**
 * Security boundary for the optional local DevOS AI Server.
 * - Defaults strictly to localhost (127.0.0.1).
 * - Requires cryptographically random bearer tokens for every request.
 * - Uses constant-time token comparison and bounded per-minute rate limiting.
 */
public final class DevOsServerGuard {
    private static final SecureRandom RNG = new SecureRandom();
    private final byte[] tokenHash;
    private final int maxRequestsPerMinute;
    private final boolean lanEnabled;
    private final ArrayDeque<Long> requestTimestamps = new ArrayDeque<>();

    public DevOsServerGuard(String rawToken, int maxRequestsPerMinute, boolean lanEnabled) {
        if (rawToken == null || rawToken.length() < 16) {
            throw new IllegalArgumentException("Server token must be at least 16 characters");
        }
        this.tokenHash = sha256(rawToken);
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
        this.lanEnabled = lanEnabled;
    }

    public static String generateToken() {
        byte[] bytes = new byte[24];
        RNG.nextBytes(bytes);
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b));
        return "dvs_" + hex;
    }

    public boolean isClientAllowed(String remoteIp) {
        if (remoteIp == null) return false;
        String candidate = remoteIp.trim();
        if (candidate.isEmpty()) return false;
        if (candidate.startsWith("[") && candidate.endsWith("]")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        boolean loopback;
        try {
            loopback = InetAddress.getByName(candidate).isLoopbackAddress();
        } catch (Exception e) {
            loopback = false;
        }
        return loopback || lanEnabled;
    }

    public boolean isAuthorized(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) return false;
        String candidate = authHeader.substring(7).trim();
        return MessageDigest.isEqual(tokenHash, sha256(candidate));
    }

    public synchronized boolean allowRequest(long nowMs) {
        long cutoff = nowMs - 60_000L;
        while (!requestTimestamps.isEmpty() && requestTimestamps.peekFirst() < cutoff) {
            requestTimestamps.removeFirst();
        }
        if (requestTimestamps.size() >= maxRequestsPerMinute) return false;
        requestTimestamps.addLast(nowMs);
        return true;
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
