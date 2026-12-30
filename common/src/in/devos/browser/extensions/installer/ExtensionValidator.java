package in.devos.browser.extensions.installer;

import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.sandbox.ExtensionSandbox;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Strict validator for declarative browserOS extension packages.
 * Defends against:
 * - ZIP path traversal (../, absolute paths, backslashes, null bytes)
 * - Decompression bombs (entry count, single file size, total uncompressed size)
 * - Executable binary / script smuggling (.so, .dex, .jar, .apk, .sh, .js, .mjs, .wasm)
 * - Malformed manifests or unsafe CSS stylesheets
 */
public final class ExtensionValidator {
    public static final int MAX_ENTRIES = 50;
    public static final int MAX_ENTRY_BYTES = 2 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 5 * 1024 * 1024;

    private static final Set<String> ALLOWED_EXTENSIONS = new HashSet<>(Arrays.asList(
        ".json", ".css", ".png", ".jpg", ".jpeg", ".webp", ".svg", ".md", ".txt", ""
    ));
    private static final Set<String> ALLOWED_BARE_NAMES = new HashSet<>(Arrays.asList(
        "LICENSE", "NOTICE", "README"
    ));

    public static final class ValidatedPackage {
        public final ExtensionManifest manifest;
        public final Map<String, byte[]> files;
        public final String sha256;

        public ValidatedPackage(ExtensionManifest manifest, Map<String, byte[]> files, String sha256) {
            this.manifest = manifest;
            this.files = Collections.unmodifiableMap(files);
            this.sha256 = sha256;
        }
    }

    private ExtensionValidator() {}

    public static ValidatedPackage validateZip(InputStream zipStream) throws IOException {
        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        byte[] copyBuf = new byte[16384];
        int totalRead = 0;
        for (int n; (n = zipStream.read(copyBuf)) != -1;) {
            totalRead += n;
            if (totalRead > MAX_TOTAL_BYTES) {
                throw new IOException("Extension ZIP exceeds 5 MB limit");
            }
            rawOut.write(copyBuf, 0, n);
        }
        return validateZipBytes(rawOut.toByteArray());
    }

    public static ValidatedPackage validateZipBytes(byte[] zipBytes) throws IOException {
        if (zipBytes == null || zipBytes.length == 0) {
            throw new IOException("Empty extension package");
        }
        if (zipBytes.length > MAX_TOTAL_BYTES) {
            throw new IOException("Extension ZIP exceeds 5 MB limit");
        }
        String digest = sha256Hex(zipBytes);
        Map<String, byte[]> files = new LinkedHashMap<>();
        int entryCount = 0;
        int totalUncompressed = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ENTRIES) {
                    throw new IOException("Too many files in extension package (max " + MAX_ENTRIES + ")");
                }
                String name = entry.getName();
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                if (!ExtensionSandbox.isSafeRelativePath(name)) {
                    throw new IOException("Unsafe file path in extension package: " + name);
                }
                checkAllowedFilename(name);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int entryBytes = 0;
                for (int n; (n = zis.read(buf)) != -1;) {
                    entryBytes += n;
                    totalUncompressed += n;
                    if (entryBytes > MAX_ENTRY_BYTES) {
                        throw new IOException("File too large in extension package: " + name);
                    }
                    if (totalUncompressed > MAX_TOTAL_BYTES) {
                        throw new IOException("Uncompressed package exceeds 5 MB limit");
                    }
                    out.write(buf, 0, n);
                }
                files.put(name, out.toByteArray());
                zis.closeEntry();
            }
        }
        return validateFiles(files, digest);
    }

    public static ValidatedPackage validateFiles(Map<String, byte[]> files, String sha256) throws IOException {
        byte[] manifestBytes = files.get("manifest.json");
        if (manifestBytes == null) {
            throw new IOException("Extension package is missing manifest.json");
        }
        ExtensionManifest manifest = ExtensionManifest.parseAndValidate(
            new String(manifestBytes, StandardCharsets.UTF_8));
        if (manifest.manifestVersion != 1) {
            throw new IOException("Only browserOS declarative manifest_version 1 can be installed (got " +
                manifest.manifestVersion + "). Use Compatibility Checker for MV2/MV3 inspection.");
        }
        if (manifest.hasUnsupportedScripts) {
            throw new IOException("Third-party executable scripts are disabled in declarative v1");
        }
        if (!manifest.sha256.isEmpty() && sha256 != null && !manifest.sha256.equalsIgnoreCase(sha256)) {
            throw new IOException("Package SHA-256 mismatch (expected " + manifest.sha256 + ")");
        }
        for (ExtensionManifest.ContentStyle style : manifest.contentStyles) {
            for (String cssPath : style.cssFiles) {
                byte[] cssBytes = files.get(cssPath);
                if (cssBytes == null) {
                    throw new IOException("Missing declared CSS file: " + cssPath);
                }
                ExtensionSandbox.sanitizeCss(new String(cssBytes, StandardCharsets.UTF_8));
            }
        }
        if (!manifest.icon.isEmpty() && !files.containsKey(manifest.icon)) {
            throw new IOException("Missing declared icon file: " + manifest.icon);
        }
        return new ValidatedPackage(manifest, files, sha256 == null ? "" : sha256);
    }

    private static void checkAllowedFilename(String name) throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        String base = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
        String baseUpper = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
        int dot = base.lastIndexOf('.');
        String ext = dot < 0 ? "" : base.substring(dot);
        if (ext.isEmpty()) {
            if (!ALLOWED_BARE_NAMES.contains(baseUpper)) {
                throw new IOException("Disallowed file without extension: " + name);
            }
            return;
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new IOException("Disallowed file type in declarative extension: " + name);
        }
    }

    public static String sha256Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
