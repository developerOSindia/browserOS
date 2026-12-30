package in.devos.browser.ai;

import in.devos.browser.privacy.PinnedHttpsClient;
import in.devos.browser.privacy.PrivacyEngine;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

/**
 * Pure-Java (zero Android imports) integrity verifier and pinned HTTPS downloader for AI model
 * artifacts. Shared by {@link ModelDownloadService}, {@link LocalModelManager}, and JVM tests.
 *
 * Guarantees:
 * - Every hop uses {@link PinnedHttpsClient#openValidated} with {@code followRedirects=false},
 *   public-HTTPS checks, single-resolution peer IP pinning, strict TLS hostname/SNI verification,
 *   CR/LF header cleanliness, <= 5 redirects, per-hop Range/If-Range/User-Agent attachment, and
 *   immediate disconnection of intermediate redirect connections.
 * - Safe HTTP Range resume validates Content-Range bounds, total byte length, strong ETag,
 *   Last-Modified, and persisted partial metadata so changed upstream artifacts never append
 *   mismatched fragments.
 * - SHA-256 verification and exact expected-size verification execute on the temporary .part file
 *   before any atomic target replacement. Known-good target files are never deleted before
 *   verification succeeds and are preserved on failure/mismatch or rollback.
 * - Missing SHA-256 metadata is never silently labeled VERIFIED.
 */
public final class ModelDownloadVerifier {
    public static final int MAX_REDIRECTS = 5;
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 15_000;
    public static final int DEFAULT_READ_TIMEOUT_MS = 30_000;
    public static final String USER_AGENT = "browserOS/1.0 (ModelDownloader)";

    private static final int IO_BUFFER_BYTES = 65_536;
    private static final Pattern CONTENT_RANGE_SATISFIED =
        Pattern.compile("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$");
    private static final Pattern CONTENT_RANGE_UNSATISFIED =
        Pattern.compile("(?i)^bytes\\s+\\*/(\\d+)$");

    private ModelDownloadVerifier() {}

    public enum IntegrityStatus {
        VERIFIED,
        UNVERIFIED_NO_METADATA,
        USER_IMPORTED,
        MISMATCH,
        INVALID_METADATA,
        FAILED
    }

    public static final class IntegrityResult {
        public final IntegrityStatus status;
        public final String computedSha256;
        public final String expectedSha256;
        public final long actualBytes;
        public final boolean promoted;
        public final boolean cancelled;
        public final String message;

        public IntegrityResult(IntegrityStatus status, String computedSha256, String expectedSha256,
                               long actualBytes, boolean promoted, boolean cancelled, String message) {
            this.status = status;
            this.computedSha256 = computedSha256 == null ? "" : computedSha256;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.actualBytes = Math.max(0L, actualBytes);
            this.promoted = promoted;
            this.cancelled = cancelled;
            this.message = message == null ? "" : message;
        }

        public boolean isVerified() {
            return status == IntegrityStatus.VERIFIED && promoted;
        }
    }

    public static final class ContentRange {
        public final long start;
        public final long end;
        public final long total;
        public final boolean unsatisfied;

        public ContentRange(long start, long end, long total, boolean unsatisfied) {
            this.start = start;
            this.end = end;
            this.total = total;
            this.unsatisfied = unsatisfied;
        }

        public long length() {
            return unsatisfied ? 0L : (end - start + 1L);
        }
    }

    /**
     * Persisted alongside {@code <file>.part} so resumed downloads only append when the URL,
     * expected SHA-256, total byte length, and strong HTTP validators remain identical.
     */
    public static final class PartialMeta {
        public final String url;
        public final String expectedSha256;
        public final String etag;
        public final String lastModified;
        public final long totalBytes;

        public PartialMeta(String url, String expectedSha256, String etag,
                           String lastModified, long totalBytes) {
            this.url = cleanHeaderOrEmpty(url);
            this.expectedSha256 = normalizeSha256Hex(expectedSha256);
            this.etag = cleanHeaderOrEmpty(etag);
            this.lastModified = cleanHeaderOrEmpty(lastModified);
            this.totalBytes = totalBytes > 0L ? totalBytes : -1L;
        }

        public static boolean isStrongEtag(String etag) {
            if (etag == null) return false;
            String t = etag.trim();
            if (t.length() < 2 || containsControlChars(t)) return false;
            if (t.startsWith("W/") || t.startsWith("w/")) return false;
            return t.startsWith("\"") && t.endsWith("\"");
        }

        /**
         * Returns a safe RFC 9110 {@code If-Range} validator value (strong ETag preferred, else
         * Last-Modified HTTP-date). Returns {@code null} when no safe validator exists (including
         * when the server only supplied a weak ETag).
         */
        public String ifRangeHeaderValue() {
            if (!etag.isEmpty()) {
                return isStrongEtag(etag) ? etag : null;
            }
            if (!lastModified.isEmpty() && !containsControlChars(lastModified)) {
                return lastModified;
            }
            return null;
        }

        public boolean canSafelyResume(String currentUrl, String currentExpectedSha256) {
            if (url.isEmpty() || currentUrl == null || !url.equals(currentUrl.trim())) return false;
            if (!expectedSha256.equals(normalizeSha256Hex(currentExpectedSha256))) return false;
            return ifRangeHeaderValue() != null;
        }

        public void save(File metaFile) throws IOException {
            Properties props = new Properties();
            props.setProperty("url", url);
            props.setProperty("expectedSha256", expectedSha256);
            props.setProperty("etag", etag);
            props.setProperty("lastModified", lastModified);
            props.setProperty("totalBytes", Long.toString(totalBytes));
            writePropertiesAtomically(props, metaFile, "model partial metadata");
        }

        public static PartialMeta load(File metaFile) {
            if (metaFile == null || !metaFile.isFile()) return null;
            try (InputStream in = new FileInputStream(metaFile)) {
                Properties props = new Properties();
                props.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                String url = props.getProperty("url", "");
                String sha = props.getProperty("expectedSha256", "");
                String etag = props.getProperty("etag", "");
                String lastMod = props.getProperty("lastModified", "");
                long total = -1L;
                String rawTotal = props.getProperty("totalBytes", "-1").trim();
                if (!rawTotal.isEmpty()) {
                    try {
                        total = Long.parseLong(rawTotal);
                    } catch (NumberFormatException ignored) {
                        return null;
                    }
                }
                if (url.isEmpty()) return null;
                return new PartialMeta(url, sha, etag, lastMod, total);
            } catch (Exception e) {
                return null;
            }
        }
    }

    /** Persisted alongside the installed target model file to record honest integrity state. */
    public static final class IntegrityRecord {
        public final IntegrityStatus status;
        public final String sha256;
        public final String expectedSha256;
        public final long sizeBytes;
        public final long fileModifiedMs;
        public final String url;
        public final long verifiedAtMs;

        public IntegrityRecord(IntegrityStatus status, String sha256, String expectedSha256,
                               long sizeBytes, long fileModifiedMs, String url, long verifiedAtMs) {
            this.status = status;
            this.sha256 = sha256 == null ? "" : sha256;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.sizeBytes = sizeBytes;
            this.fileModifiedMs = fileModifiedMs;
            this.url = url == null ? "" : url;
            this.verifiedAtMs = verifiedAtMs;
        }

        public boolean matchesTarget(File target, String currentExpectedSha256) {
            if (target == null || !target.isFile()) return false;
            if (target.length() != sizeBytes || target.lastModified() != fileModifiedMs) return false;
            if (status == IntegrityStatus.VERIFIED) {
                String normCurrent = normalizeSha256Hex(currentExpectedSha256);
                return isValidSha256Hex(expectedSha256)
                    && expectedSha256.equals(normCurrent)
                    && expectedSha256.equals(sha256);
            }
            return true;
        }

        public void save(File integrityFile) throws IOException {
            Properties props = new Properties();
            props.setProperty("status", status.name());
            props.setProperty("sha256", sha256);
            props.setProperty("expectedSha256", expectedSha256);
            props.setProperty("sizeBytes", Long.toString(sizeBytes));
            props.setProperty("fileModifiedMs", Long.toString(fileModifiedMs));
            props.setProperty("url", url);
            props.setProperty("verifiedAtMs", Long.toString(verifiedAtMs));
            writePropertiesAtomically(props, integrityFile, "model integrity metadata");
        }

        public static IntegrityRecord load(File integrityFile) {
            if (integrityFile == null || !integrityFile.isFile()) return null;
            try (InputStream in = new FileInputStream(integrityFile)) {
                Properties props = new Properties();
                props.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                IntegrityStatus status = IntegrityStatus.valueOf(props.getProperty("status", ""));
                String sha = props.getProperty("sha256", "");
                String exp = props.getProperty("expectedSha256", "");
                long size = Long.parseLong(props.getProperty("sizeBytes", "-1").trim());
                long mtime = Long.parseLong(props.getProperty("fileModifiedMs", "-1").trim());
                String url = props.getProperty("url", "");
                long ts = Long.parseLong(props.getProperty("verifiedAtMs", "0").trim());
                if (size < 0L) return null;
                return new IntegrityRecord(status, sha, exp, size, mtime, url, ts);
            } catch (Exception e) {
                return null;
            }
        }
    }

    public static final class OpenedResponse {
        public final HttpsURLConnection connection;
        public final int statusCode;
        public final String finalUrl;
        public final java.net.InetAddress pinnedAddress;
        public final List<String> redirects;

        public OpenedResponse(HttpsURLConnection connection, int statusCode, String finalUrl,
                              java.net.InetAddress pinnedAddress, List<String> redirects) {
            this.connection = connection;
            this.statusCode = statusCode;
            this.finalUrl = finalUrl;
            this.pinnedAddress = pinnedAddress;
            this.redirects = Collections.unmodifiableList(new ArrayList<>(redirects));
        }
    }

    public enum ResumeAction {
        WRITE_FROM_ZERO,
        APPEND_FROM_OFFSET,
        RESTART_FROM_ZERO,
        VERIFY_EXISTING_PART,
        FAIL
    }

    public static final class ResumeDecision {
        public final ResumeAction action;
        public final long startOffset;
        public final long expectedTotalBytes;
        public final long expectedBodyBytes;
        public final PartialMeta newMeta;
        public final String reason;

        public ResumeDecision(ResumeAction action, long startOffset, long expectedTotalBytes,
                              long expectedBodyBytes, PartialMeta newMeta, String reason) {
            this.action = action;
            this.startOffset = startOffset;
            this.expectedTotalBytes = expectedTotalBytes;
            this.expectedBodyBytes = expectedBodyBytes;
            this.newMeta = newMeta;
            this.reason = reason == null ? "" : reason;
        }
    }

    public interface ProgressCallback {
        void onProgress(long downloadedBytes, long totalBytes);
        boolean isCancelled();
    }

    public static File metaFileFor(File partFile) {
        return new File(partFile.getParentFile(), partFile.getName() + ".meta");
    }

    public static File integrityFileFor(File targetFile) {
        return new File(targetFile.getParentFile(), targetFile.getName() + ".integrity");
    }

    public static File backupFileFor(File targetFile) {
        return new File(targetFile.getParentFile(), targetFile.getName() + ".bak");
    }

    public static boolean isValidSha256Hex(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = t.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    public static boolean hasInvalidSha256Metadata(String raw) {
        return raw != null && !raw.trim().isEmpty() && !isValidSha256Hex(raw);
    }

    public static String normalizeSha256Hex(String raw) {
        if (!isValidSha256Hex(raw)) return "";
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    public static String computeSha256Hex(File file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), IO_BUFFER_BYTES)) {
            byte[] buf = new byte[IO_BUFFER_BYTES];
            for (int n; (n = in.read(buf)) != -1;) {
                md.update(buf, 0, n);
            }
        }
        return toHexLower(md.digest());
    }

    public static String computeSha256Short(File file) {
        try {
            return computeSha256Hex(file).substring(0, 8);
        } catch (Exception e) {
            return "error";
        }
    }

    public static ContentRange parseContentRange(String header) {
        if (header == null) return null;
        String t = header.trim();
        if (t.isEmpty() || containsControlChars(t)) return null;

        Matcher unsat = CONTENT_RANGE_UNSATISFIED.matcher(t);
        if (unsat.matches()) {
            try {
                long total = Long.parseLong(unsat.group(1));
                if (total < 0L) return null;
                return new ContentRange(-1L, -1L, total, true);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        Matcher m = CONTENT_RANGE_SATISFIED.matcher(t);
        if (!m.matches()) return null;
        try {
            long start = Long.parseLong(m.group(1));
            long end = Long.parseLong(m.group(2));
            String totalGroup = m.group(3);
            long total = "*".equals(totalGroup) ? -1L : Long.parseLong(totalGroup);
            if (start < 0L || end < start) return null;
            if (total >= 0L && (end >= total || start >= total)) return null;
            if (end - start == Long.MAX_VALUE) return null;
            return new ContentRange(start, end, total, false);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static ResumeDecision evaluateResponse(
            int httpCode,
            String requestedUrl,
            String expectedSha256,
            long requestedOffset,
            PartialMeta priorMeta,
            String contentRangeHeader,
            String etagHeader,
            String lastModifiedHeader,
            long contentLength
    ) {
        String normSha = normalizeSha256Hex(expectedSha256);
        String cleanEtag = cleanHeaderOrEmpty(etagHeader);
        String cleanLastMod = cleanHeaderOrEmpty(lastModifiedHeader);

        if (httpCode == 200) {
            if (contentLength == 0L) {
                return new ResumeDecision(ResumeAction.FAIL, 0L, -1L, 0L, null,
                    "Server returned an empty response body");
            }
            long total = contentLength > 0L ? contentLength : -1L;
            PartialMeta meta = new PartialMeta(requestedUrl, normSha, cleanEtag, cleanLastMod, total);
            return new ResumeDecision(ResumeAction.WRITE_FROM_ZERO, 0L, total, total, meta, "OK");
        }

        if (httpCode == 206) {
            if (requestedOffset <= 0L) {
                return new ResumeDecision(ResumeAction.FAIL, 0L, -1L, -1L, null,
                    "Unexpected HTTP 206 response without Range request");
            }
            if (priorMeta == null || !priorMeta.canSafelyResume(requestedUrl, normSha)) {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "Missing or incompatible resume validator metadata");
            }
            ContentRange cr = parseContentRange(contentRangeHeader);
            if (cr == null || cr.unsatisfied) {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "Invalid or missing Content-Range on HTTP 206");
            }
            if (cr.start != requestedOffset) {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "Content-Range start mismatch (expected " + requestedOffset + ", got " + cr.start + ")");
            }
            long bodyLen = cr.length();
            if (contentLength >= 0L && contentLength != bodyLen) {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "Content-Length does not match Content-Range span");
            }
            if (priorMeta.totalBytes > 0L) {
                if (cr.total < 0L) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "Content-Range omitted total size on resumed download");
                }
                if (cr.total != priorMeta.totalBytes) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "Upstream file size changed during resume");
                }
            }
            if (!priorMeta.etag.isEmpty()) {
                if (cleanEtag.isEmpty()) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "HTTP 206 response missing ETag validator");
                }
                if (!PartialMeta.isStrongEtag(cleanEtag)) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "HTTP 206 response returned weak ETag validator");
                }
                if (!priorMeta.etag.equals(cleanEtag)) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "Upstream ETag changed during resume");
                }
                if (!priorMeta.lastModified.isEmpty() && !cleanLastMod.isEmpty()
                        && !priorMeta.lastModified.equals(cleanLastMod)) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "Upstream Last-Modified changed during resume");
                }
            } else if (!priorMeta.lastModified.isEmpty()) {
                if (cleanLastMod.isEmpty() || !priorMeta.lastModified.equals(cleanLastMod)) {
                    return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                        "Upstream Last-Modified changed or missing during resume");
                }
            } else {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "No strong validator available for resumed download");
            }
            long total = cr.total > 0L ? cr.total : priorMeta.totalBytes;
            PartialMeta merged = new PartialMeta(
                requestedUrl,
                normSha,
                !cleanEtag.isEmpty() ? cleanEtag : priorMeta.etag,
                !cleanLastMod.isEmpty() ? cleanLastMod : priorMeta.lastModified,
                total
            );
            return new ResumeDecision(ResumeAction.APPEND_FROM_OFFSET, requestedOffset, total, bodyLen, merged, "OK");
        }

        if (httpCode == 412) {
            if (requestedOffset > 0L) {
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "HTTP 412 Precondition Failed — upstream file changed");
            }
            return new ResumeDecision(ResumeAction.FAIL, 0L, -1L, -1L, null, "Server HTTP 412");
        }

        if (httpCode == 416) {
            if (requestedOffset > 0L) {
                ContentRange cr = parseContentRange(contentRangeHeader);
                boolean etagCompatible = cleanEtag.isEmpty()
                    || (priorMeta != null && !priorMeta.etag.isEmpty()
                        && PartialMeta.isStrongEtag(cleanEtag) && priorMeta.etag.equals(cleanEtag));
                boolean lastModCompatible = cleanLastMod.isEmpty()
                    || (priorMeta != null && !priorMeta.lastModified.isEmpty()
                        && priorMeta.lastModified.equals(cleanLastMod));
                if (cr != null && cr.unsatisfied && cr.total == requestedOffset
                        && priorMeta != null && priorMeta.canSafelyResume(requestedUrl, normSha)
                        && priorMeta.totalBytes == requestedOffset
                        && etagCompatible && lastModCompatible
                        && isValidSha256Hex(normSha)) {
                    return new ResumeDecision(ResumeAction.VERIFY_EXISTING_PART, requestedOffset,
                        cr.total, 0L, priorMeta, "Existing partial file matches total length; verifying SHA-256");
                }
                return new ResumeDecision(ResumeAction.RESTART_FROM_ZERO, 0L, -1L, -1L, null,
                    "HTTP 416 Range Not Satisfiable — restarting from byte 0");
            }
            return new ResumeDecision(ResumeAction.FAIL, 0L, -1L, -1L, null, "Server HTTP 416");
        }

        return new ResumeDecision(ResumeAction.FAIL, 0L, -1L, -1L, null, "Server HTTP " + httpCode);
    }

    /**
     * Opens an HTTPS request with hop-by-hop {@link PinnedHttpsClient#openValidated} pinning,
     * manual redirect handling (<= 5 hops), CR/LF header cleanliness, per-hop Range/If-Range/
     * User-Agent attachment, and immediate disconnection of intermediate connections.
     */
    public static OpenedResponse openPinnedWithRedirects(
            String initialUrl,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxRedirects,
            long rangeStartOffset,
            String ifRangeValue,
            Map<String, String> extraHeaders,
            PinnedHttpsClient.DnsResolver resolver,
            PinnedHttpsClient.DomainScope scope,
            PinnedHttpsClient.ConnectionOpener opener
    ) throws IOException {
        if (ifRangeValue != null && containsControlChars(ifRangeValue)) {
            throw new IOException("Blocked If-Range header containing control characters");
        }
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                if (e.getKey() == null || containsControlChars(e.getKey())
                        || (e.getValue() != null && containsControlChars(e.getValue()))) {
                    throw new IOException("Blocked request header containing control characters");
                }
            }
        }
        String currentUrl = initialUrl == null ? "" : initialUrl.trim();
        int allowedHops = Math.max(0, Math.min(maxRedirects, MAX_REDIRECTS));
        List<String> hops = new ArrayList<>();

        for (int hop = 0; hop <= allowedHops; hop++) {
            if (containsControlChars(currentUrl)) {
                throw new IOException("Blocked URL containing control characters");
            }
            if (!PrivacyEngine.isPublicHttpsUrl(currentUrl)) {
                throw new IOException("Blocked non-public or insecure URL: " + currentUrl);
            }
            PinnedHttpsClient.PreparedConnection prep = (opener == null)
                ? PinnedHttpsClient.openValidated(
                    currentUrl, connectTimeoutMs, readTimeoutMs, 0, false, resolver, scope)
                : PinnedHttpsClient.openValidated(
                    currentUrl, connectTimeoutMs, readTimeoutMs, 0, false, resolver, scope, opener);
            HttpsURLConnection conn = prep.connection;
            boolean handOff = false;
            try {
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (rangeStartOffset > 0L) {
                    conn.setRequestProperty("Range", "bytes=" + rangeStartOffset + "-");
                    if (ifRangeValue != null && !ifRangeValue.trim().isEmpty()) {
                        conn.setRequestProperty("If-Range", ifRangeValue.trim());
                    }
                }
                if (extraHeaders != null) {
                    for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                        String key = e.getKey().trim();
                        if ("host".equalsIgnoreCase(key) || "range".equalsIgnoreCase(key)
                                || "if-range".equalsIgnoreCase(key)) {
                            continue;
                        }
                        if (e.getValue() != null) {
                            conn.setRequestProperty(key, e.getValue());
                        }
                    }
                }
                int status = conn.getResponseCode();
                if (isRedirectStatus(status)) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new IOException("Redirect HTTP " + status + " missing Location header");
                    }
                    String cleanLoc = loc.trim();
                    if (containsControlChars(cleanLoc)) {
                        throw new IOException("Blocked redirect Location containing control characters");
                    }
                    if (hop == allowedHops) {
                        throw new IOException("Too many redirects (>" + allowedHops + ")");
                    }
                    final String resolvedNext;
                    try {
                        resolvedNext = URI.create(currentUrl).resolve(cleanLoc).toString();
                    } catch (IllegalArgumentException e) {
                        throw new IOException("Malformed redirect Location header", e);
                    }
                    if (containsControlChars(resolvedNext) || !PrivacyEngine.isPublicHttpsUrl(resolvedNext)) {
                        throw new IOException("Blocked redirect to non-public or insecure URL: " + resolvedNext);
                    }
                    String nextHost = PrivacyEngine.hostOf(resolvedNext);
                    if (nextHost.isEmpty()) {
                        throw new IOException("Blocked redirect missing valid host: " + resolvedNext);
                    }
                    if (scope != null && !scope.isAllowed(nextHost)) {
                        throw new IOException("Blocked redirect outside allowed scope: " + nextHost);
                    }
                    hops.add(resolvedNext);
                    currentUrl = resolvedNext;
                    continue;
                }
                handOff = true;
                return new OpenedResponse(conn, status, currentUrl, prep.pinnedAddress, hops);
            } finally {
                if (!handOff) {
                    conn.disconnect();
                }
            }
        }
        throw new IOException("Exceeded redirect limit");
    }

    /**
     * Full download-resume-verify-atomic-replace workflow reusable on JVM and Android.
     */
    public static IntegrityResult downloadAndVerify(
            String url,
            String expectedSha256,
            long expectedSizeBytes,
            File partFile,
            File targetFile,
            boolean allowUnverified,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxRedirects,
            PinnedHttpsClient.DnsResolver resolver,
            PinnedHttpsClient.DomainScope scope,
            PinnedHttpsClient.ConnectionOpener opener,
            ProgressCallback callback
    ) {
        if (hasInvalidSha256Metadata(expectedSha256)) {
            return new IntegrityResult(
                IntegrityStatus.INVALID_METADATA, "", expectedSha256.trim(), 0L, false, false,
                "Invalid expected SHA-256 metadata — download refused");
        }
        String normExp = normalizeSha256Hex(expectedSha256);
        boolean hasExpected = !normExp.isEmpty();
        if (!hasExpected && !allowUnverified) {
            return new IntegrityResult(
                IntegrityStatus.UNVERIFIED_NO_METADATA, "", "", 0L, false, false,
                "Unverified — missing trusted SHA-256 metadata; refusing automatic download");
        }
        if (partFile == null || targetFile == null) {
            return new IntegrityResult(
                IntegrityStatus.FAILED, "", normExp, 0L, false, false, "Missing target file path");
        }
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return new IntegrityResult(
                IntegrityStatus.FAILED, "", normExp, 0L, false, false, "Could not create model directory");
        }

        File metaFile = metaFileFor(partFile);
        PartialMeta priorMeta = PartialMeta.load(metaFile);
        long existing = partFile.isFile() ? partFile.length() : 0L;
        if (existing > 0L && (priorMeta == null || !priorMeta.canSafelyResume(url, normExp)
                || (expectedSizeBytes > 0L && existing > expectedSizeBytes)
                || (priorMeta.totalBytes > 0L && existing > priorMeta.totalBytes))) {
            existing = 0L;
            priorMeta = null;
        }

        for (int attempt = 0; attempt < 2; attempt++) {
            if (callback != null && callback.isCancelled()) {
                return new IntegrityResult(
                    IntegrityStatus.FAILED, "", normExp, existing, false, true, "Paused");
            }
            OpenedResponse resp = null;
            try {
                String ifRange = (existing > 0L && priorMeta != null) ? priorMeta.ifRangeHeaderValue() : null;
                resp = openPinnedWithRedirects(
                    url, connectTimeoutMs, readTimeoutMs, maxRedirects,
                    existing, ifRange, null, resolver, scope, opener);

                ResumeDecision decision = evaluateResponse(
                    resp.statusCode,
                    url,
                    normExp,
                    existing,
                    priorMeta,
                    resp.connection.getHeaderField("Content-Range"),
                    resp.connection.getHeaderField("ETag"),
                    resp.connection.getHeaderField("Last-Modified"),
                    resp.connection.getContentLengthLong()
                );

                if (decision.action == ResumeAction.RESTART_FROM_ZERO) {
                    deleteQuietly(partFile);
                    deleteQuietly(metaFile);
                    if (attempt == 0) {
                        existing = 0L;
                        priorMeta = null;
                        continue;
                    }
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, 0L, false, false,
                        "Resume failed after restart: " + decision.reason);
                }
                if (decision.action == ResumeAction.FAIL) {
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, existing, false, false, decision.reason);
                }
                if (decision.action == ResumeAction.VERIFY_EXISTING_PART) {
                    break;
                }
                if (expectedSizeBytes > 0L && decision.expectedTotalBytes > 0L
                        && decision.expectedTotalBytes != expectedSizeBytes) {
                    deleteQuietly(partFile);
                    deleteQuietly(metaFile);
                    return new IntegrityResult(
                        IntegrityStatus.MISMATCH, "", normExp, decision.expectedTotalBytes, false, false,
                        "Remote size (" + decision.expectedTotalBytes + " B) does not match expected size ("
                            + expectedSizeBytes + " B)");
                }

                long startOffset = decision.startOffset;
                long effectiveTotal = expectedSizeBytes > 0L
                    ? expectedSizeBytes
                    : (decision.expectedTotalBytes > 0L ? decision.expectedTotalBytes : -1L);
                long maxAllowedTotal = expectedSizeBytes > 0L ? expectedSizeBytes : decision.expectedTotalBytes;

                if (decision.action == ResumeAction.WRITE_FROM_ZERO) {
                    deleteQuietly(metaFile);
                } else if (!partFile.isFile() || partFile.length() != startOffset) {
                    deleteQuietly(partFile);
                    deleteQuietly(metaFile);
                    if (attempt == 0) {
                        existing = 0L;
                        priorMeta = null;
                        continue;
                    }
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, 0L, false, false,
                        "Partial file length changed unexpectedly");
                }

                long done = startOffset;
                long readThisResponse = 0L;
                boolean exceededDeclared = false;
                try (RandomAccessFile raf = new RandomAccessFile(partFile, "rw")) {
                    if (decision.action == ResumeAction.WRITE_FROM_ZERO) {
                        raf.setLength(0L);
                        raf.getFD().sync();
                        if (decision.newMeta != null) decision.newMeta.save(metaFile);
                    } else {
                        raf.seek(startOffset);
                        if (decision.newMeta != null) decision.newMeta.save(metaFile);
                    }
                    try (InputStream in = resp.connection.getInputStream()) {
                        byte[] buf = new byte[IO_BUFFER_BYTES];
                        for (int n; (n = in.read(buf)) != -1;) {
                            if (callback != null && callback.isCancelled()) {
                                raf.getFD().sync();
                                return new IntegrityResult(
                                    IntegrityStatus.FAILED, "", normExp, done, false, true, "Paused");
                            }
                            if (decision.expectedBodyBytes >= 0L
                                    && readThisResponse + n > decision.expectedBodyBytes) {
                                exceededDeclared = true;
                                break;
                            }
                            if (maxAllowedTotal > 0L && done + n > maxAllowedTotal) {
                                exceededDeclared = true;
                                break;
                            }
                            raf.write(buf, 0, n);
                            readThisResponse += n;
                            done += n;
                            if (callback != null) {
                                callback.onProgress(done, effectiveTotal);
                            }
                        }
                        if (!exceededDeclared) {
                            raf.getFD().sync();
                        }
                    } catch (IOException ioEx) {
                        try { raf.getFD().sync(); } catch (IOException ignored) {}
                        throw ioEx;
                    }
                }
                if (exceededDeclared) {
                    deleteQuietly(partFile);
                    deleteQuietly(metaFile);
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, done, false, false,
                        "Response exceeded declared or expected size — discarded");
                }
                if (decision.expectedBodyBytes >= 0L && readThisResponse != decision.expectedBodyBytes) {
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, done, false, false,
                        "Truncated download (" + readThisResponse + " of " + decision.expectedBodyBytes + " bytes)");
                }
                if (decision.expectedTotalBytes > 0L && done != decision.expectedTotalBytes) {
                    if (done > decision.expectedTotalBytes) {
                        deleteQuietly(partFile);
                        deleteQuietly(metaFile);
                    }
                    return new IntegrityResult(
                        IntegrityStatus.FAILED, "", normExp, done, false, false,
                        "Incomplete download (" + done + " of " + decision.expectedTotalBytes + " bytes)");
                }
                if (expectedSizeBytes > 0L && done != expectedSizeBytes) {
                    deleteQuietly(partFile);
                    deleteQuietly(metaFile);
                    return new IntegrityResult(
                        IntegrityStatus.MISMATCH, "", normExp, done, false, false,
                        "Downloaded size (" + done + " B) does not match expected size (" + expectedSizeBytes + " B)");
                }
                break;
            } catch (Exception e) {
                long savedNow = partFile.isFile() ? partFile.length() : existing;
                return new IntegrityResult(
                    IntegrityStatus.FAILED, "", normExp, savedNow, false, false,
                    e.getMessage() == null ? "Download failed" : e.getMessage());
            } finally {
                if (resp != null) resp.connection.disconnect();
            }
        }

        return finalizeDownload(partFile, targetFile, metaFile, expectedSha256,
            expectedSizeBytes, url, allowUnverified, false);
    }

    /**
     * Verifies {@code partFile} and atomically promotes it to {@code targetFile} with backup and
     * rollback. Existing verified {@code targetFile} entries are never overwritten by failed,
     * mismatched, invalid-metadata, or unverified artifacts.
     */
    public static IntegrityResult finalizeDownload(
            File partFile,
            File targetFile,
            File metaFile,
            String expectedSha256,
            long expectedSizeBytes,
            String sourceUrl,
            boolean allowUnverified,
            boolean userImport
    ) {
        if (hasInvalidSha256Metadata(expectedSha256)) {
            deleteQuietly(partFile);
            deleteQuietly(metaFile);
            return new IntegrityResult(
                IntegrityStatus.INVALID_METADATA, "", expectedSha256.trim(), 0L, false, false,
                "Invalid expected SHA-256 metadata — target preserved");
        }
        String normExp = normalizeSha256Hex(expectedSha256);
        boolean hasExpected = !normExp.isEmpty();
        if (!hasExpected && !allowUnverified && !userImport) {
            return new IntegrityResult(
                IntegrityStatus.UNVERIFIED_NO_METADATA, "", "",
                partFile != null && partFile.isFile() ? partFile.length() : 0L,
                false, false,
                "Unverified — missing trusted SHA-256 metadata; refusing automatic promotion");
        }
        if (partFile == null || !partFile.isFile()) {
            return new IntegrityResult(
                IntegrityStatus.FAILED, "", normExp, 0L, false, false, "Temporary download file missing");
        }
        long partSize = partFile.length();
        if (expectedSizeBytes > 0L && partSize != expectedSizeBytes) {
            deleteQuietly(partFile);
            deleteQuietly(metaFile);
            return new IntegrityResult(
                IntegrityStatus.MISMATCH, "", normExp, partSize, false, false,
                "File size mismatch (got " + partSize + " B, expected " + expectedSizeBytes + " B) — discarded");
        }

        final String computed;
        try {
            computed = computeSha256Hex(partFile);
        } catch (IOException e) {
            return new IntegrityResult(
                IntegrityStatus.FAILED, "", normExp, partSize, false, false,
                "Could not compute SHA-256: " + e.getMessage());
        }

        if (hasExpected && !normExp.equals(computed)) {
            deleteQuietly(partFile);
            deleteQuietly(metaFile);
            return new IntegrityResult(
                IntegrityStatus.MISMATCH, computed, normExp, partSize, false, false,
                "Integrity verification failed (SHA-256 mismatch) — download discarded");
        }

        if (!hasExpected && isTargetVerified(targetFile)) {
            deleteQuietly(partFile);
            deleteQuietly(metaFile);
            return new IntegrityResult(
                IntegrityStatus.UNVERIFIED_NO_METADATA, computed, "", partSize, false, false,
                "Refusing to overwrite verified model with unverified file");
        }

        IntegrityStatus finalStatus = hasExpected
            ? IntegrityStatus.VERIFIED
            : (userImport ? IntegrityStatus.USER_IMPORTED : IntegrityStatus.UNVERIFIED_NO_METADATA);
        String msg;
        if (finalStatus == IntegrityStatus.VERIFIED) {
            msg = "Verified (SHA-256 " + computed.substring(0, 12) + "…)";
        } else if (finalStatus == IntegrityStatus.USER_IMPORTED) {
            msg = "User-imported (not catalog-verified)";
        } else {
            msg = "Downloaded (UNVERIFIED — no trusted SHA-256 metadata)";
        }

        File backupFile = backupFileFor(targetFile);
        File integrityFile = integrityFileFor(targetFile);
        File integrityBackup = new File(targetFile.getParentFile(), integrityFile.getName() + ".bak");
        try {
            replaceWithRollback(partFile, targetFile, backupFile, integrityFile, integrityBackup,
                finalStatus, computed, normExp, partSize, sourceUrl);
        } catch (IOException e) {
            return new IntegrityResult(
                IntegrityStatus.FAILED, computed, normExp, partSize, false, false,
                "Could not finalize model file (existing file preserved): " + e.getMessage());
        }
        deleteQuietly(metaFile);
        return new IntegrityResult(finalStatus, computed, normExp, partSize, true, false, msg);
    }

    /** Returns true only when {@code targetFile} has a matching, up-to-date VERIFIED sidecar. */
    public static boolean isTargetVerified(File targetFile) {
        if (targetFile == null || !targetFile.isFile()) return false;
        IntegrityRecord rec = IntegrityRecord.load(integrityFileFor(targetFile));
        if (rec == null || rec.status != IntegrityStatus.VERIFIED) return false;
        return rec.matchesTarget(targetFile, rec.expectedSha256);
    }

    private static void replaceWithRollback(
            File source,
            File target,
            File backup,
            File integrityFile,
            File integrityBackup,
            IntegrityStatus status,
            String computedSha256,
            String expectedSha256,
            long expectedSize,
            String sourceUrl
    ) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create directory " + parent);
        }
        deleteQuietly(backup);
        deleteQuietly(integrityBackup);

        boolean hadTarget = target.exists();
        boolean hadIntegrity = integrityFile.exists();
        if (hadTarget) {
            moveFile(target, backup);
        }
        if (hadIntegrity) {
            try {
                moveFile(integrityFile, integrityBackup);
            } catch (IOException e) {
                if (hadTarget && backup.exists()) {
                    try { moveFile(backup, target); } catch (IOException ignored) {}
                }
                throw e;
            }
        }
        try {
            moveFile(source, target);
            IntegrityRecord rec = new IntegrityRecord(
                status, computedSha256, expectedSha256, expectedSize,
                target.lastModified(), sourceUrl, System.currentTimeMillis());
            rec.save(integrityFile);
        } catch (IOException | RuntimeException e) {
            // Roll back target and integrity sidecar so a known-good model is never lost.
            if (hadTarget && backup.exists()) {
                try { moveFile(backup, target); } catch (IOException ignored) {}
            } else {
                deleteQuietly(target);
            }
            if (hadIntegrity && integrityBackup.exists()) {
                try { moveFile(integrityBackup, integrityFile); } catch (IOException ignored) {}
            } else {
                deleteQuietly(integrityFile);
            }
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e.getMessage(), e);
        }
        deleteQuietly(backup);
        deleteQuietly(integrityBackup);
    }

    private static void moveFile(File src, File dst) throws IOException {
        try {
            Files.move(src.toPath(), dst.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writePropertiesAtomically(Properties props, File dest, String comment) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create metadata directory");
        }
        File tmp = new File(parent, dest.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            props.store(new OutputStreamWriter(fos, StandardCharsets.UTF_8), comment);
            fos.flush();
            fos.getFD().sync();
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw e;
        }
        try {
            moveFile(tmp, dest);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw e;
        }
    }

    private static boolean isRedirectStatus(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static String cleanHeaderOrEmpty(String value) {
        if (value == null) return "";
        String t = value.trim();
        if (t.isEmpty() || containsControlChars(t)) return "";
        return t;
    }

    private static boolean containsControlChars(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    private static String toHexLower(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public static void deleteQuietly(File f) {
        if (f != null && f.exists()) {
            f.delete();
        }
    }
}
