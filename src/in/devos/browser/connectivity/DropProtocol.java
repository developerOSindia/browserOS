package in.devos.browser.connectivity;

import in.devos.browser.privacy.FilterSubscriptionManager;
import java.util.*;

/**
 * Local-network file/text/URL transfer model inspired by LocalSend ("browserOS Drop").
 * Enforces explicit incoming approval, safe filename sanitization, and SHA-256 integrity.
 */
public final class DropProtocol {

    public enum Status { PENDING_APPROVAL, APPROVED, REJECTED, COMPLETED, CANCELLED, FAILED }

    public static final class TransferOffer {
        public final String id;
        public final String senderDeviceId;
        public final String senderName;
        public final String fileName;
        public final long sizeBytes;
        public final String expectedSha256;
        public final boolean isTextOrUrl;
        public Status status;

        public TransferOffer(String id, String senderDeviceId, String senderName, String fileName,
                             long sizeBytes, String expectedSha256, boolean isTextOrUrl) {
            this.id = id;
            this.senderDeviceId = senderDeviceId;
            this.senderName = senderName == null ? "Unknown device" : senderName;
            this.fileName = sanitizeFileName(fileName);
            this.sizeBytes = Math.max(0, sizeBytes);
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256.trim().toLowerCase(Locale.ROOT);
            this.isTextOrUrl = isTextOrUrl;
            this.status = Status.PENDING_APPROVAL;
        }
    }

    private final List<TransferOffer> queue = new ArrayList<>();

    public synchronized TransferOffer receiveOffer(String id, String senderDeviceId, String senderName,
                                                   String rawFileName, long sizeBytes, String sha256,
                                                   boolean isTextOrUrl) {
        TransferOffer offer = new TransferOffer(id, senderDeviceId, senderName, rawFileName, sizeBytes, sha256, isTextOrUrl);
        queue.add(0, offer);
        return offer;
    }

    public synchronized boolean approve(String offerId) {
        TransferOffer o = find(offerId);
        if (o == null || o.status != Status.PENDING_APPROVAL) return false;
        o.status = Status.APPROVED;
        return true;
    }

    public synchronized boolean reject(String offerId) {
        TransferOffer o = find(offerId);
        if (o == null || o.status != Status.PENDING_APPROVAL) return false;
        o.status = Status.REJECTED;
        return true;
    }

    public synchronized boolean cancel(String offerId) {
        TransferOffer o = find(offerId);
        if (o == null || o.status == Status.COMPLETED || o.status == Status.REJECTED) return false;
        o.status = Status.CANCELLED;
        return true;
    }

    /** Completes a transfer only if explicitly approved and SHA-256 matches when provided. */
    public synchronized boolean completeWithPayload(String offerId, byte[] payload) {
        TransferOffer o = find(offerId);
        if (o == null || o.status != Status.APPROVED || payload == null) return false;
        if (!o.expectedSha256.isEmpty()) {
            String actual = FilterSubscriptionManager.sha256Hex(payload);
            if (!actual.equalsIgnoreCase(o.expectedSha256)) {
                o.status = Status.FAILED;
                return false;
            }
        }
        o.status = Status.COMPLETED;
        return true;
    }

    public synchronized List<TransferOffer> history() {
        return Collections.unmodifiableList(new ArrayList<>(queue));
    }

    private TransferOffer find(String id) {
        for (TransferOffer o : queue) {
            if (o.id.equals(id)) return o;
        }
        return null;
    }

    /** Strips directory traversal, slashes, and control characters from incoming filenames. */
    public static String sanitizeFileName(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "shared-file";
        String s = raw.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        s = s.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.isEmpty() || s.equals("..")) return "shared-file";
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    /** Validates 6-digit pairing PIN format without exposing long-lived secrets in QR codes. */
    public static boolean isValidPairingPin(String pin) {
        return pin != null && pin.matches("[0-9]{6}");
    }
}
