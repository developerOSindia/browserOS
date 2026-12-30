package in.devos.browser.extensions.installer;

import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import java.io.*;
import java.util.*;

/**
 * Installs validated declarative extension packages atomically, keeps the previous
 * version for rollback, and flags permission escalations during updates.
 */
public final class ExtensionInstaller {
    public static final class InstallResult {
        public final ExtensionManifest manifest;
        public final String sha256;
        public final boolean isUpdate;
        public final Set<String> addedPermissions;
        public final File installDir;

        public InstallResult(ExtensionManifest manifest, String sha256, boolean isUpdate,
                             Set<String> addedPermissions, File installDir) {
            this.manifest = manifest;
            this.sha256 = sha256;
            this.isUpdate = isUpdate;
            this.addedPermissions = Collections.unmodifiableSet(new LinkedHashSet<>(addedPermissions));
            this.installDir = installDir;
        }

        public boolean requiresApproval() {
            return !isUpdate || !addedPermissions.isEmpty();
        }
    }

    private final File rootDir;

    public ExtensionInstaller(File rootDir) {
        this.rootDir = rootDir;
        if (rootDir != null) rootDir.mkdirs();
    }

    public InstallResult install(ExtensionValidator.ValidatedPackage pkg,
                                 ExtensionManifest currentInstalled,
                                 boolean approvePermissions) throws IOException {
        ExtensionManifest manifest = pkg.manifest;
        boolean isUpdate = currentInstalled != null;
        Set<String> added = ExtensionPermissionManager.addedPermissions(currentInstalled, manifest);
        if (isUpdate && ExtensionManifest.compareVersions(manifest.version, currentInstalled.version) <= 0) {
            throw new IOException("Update version must be newer than " + currentInstalled.version);
        }
        if (isUpdate && !added.isEmpty() && !approvePermissions) {
            throw new SecurityException("Update requests additional permissions: " + added);
        }
        if (!isUpdate && !manifest.permissions.isEmpty() && !approvePermissions) {
            throw new SecurityException("Extension install requires permission approval: " + manifest.permissions);
        }

        File extDir = new File(rootDir, manifest.id);
        File verDir = new File(extDir, manifest.version);
        File tmpDir = new File(extDir, manifest.version + ".tmp");
        erase(tmpDir);
        if (!tmpDir.mkdirs()) throw new IOException("Cannot create staging directory");
        try {
            String rootCanonical = tmpDir.getCanonicalFile().toPath().toString();
            for (Map.Entry<String, byte[]> e : pkg.files.entrySet()) {
                if (!in.devos.browser.extensions.sandbox.ExtensionSandbox.isSafeRelativePath(e.getKey())) {
                    throw new SecurityException("Unsafe path in extension package: " + e.getKey());
                }
                File out = new File(tmpDir, e.getKey());
                if (!out.getCanonicalFile().toPath().startsWith(rootCanonical)) {
                    throw new SecurityException("Path escapes staging directory: " + e.getKey());
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("Cannot create directory for " + e.getKey());
                }
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(e.getValue());
                    fos.getFD().sync();
                }
            }
            if (verDir.exists()) erase(verDir);
            if (!tmpDir.renameTo(verDir)) throw new IOException("Cannot finalize extension install");
        } catch (IOException e) {
            erase(tmpDir);
            throw e;
        }
        return new InstallResult(manifest, pkg.sha256, isUpdate, added, verDir);
    }

    public File findPreviousVersion(String extensionId, String currentVersion) {
        if (extensionId == null || !extensionId.matches("^[a-z0-9][a-z0-9._-]{2,63}$")) return null;
        File extDir = new File(rootDir, extensionId);
        File[] versions = extDir.listFiles();
        if (versions == null) return null;
        File best = null;
        String bestVer = null;
        for (File dir : versions) {
            if (!dir.isDirectory() || dir.getName().endsWith(".tmp") || dir.getName().equals(currentVersion)) continue;
            if (!new File(dir, "manifest.json").isFile()) continue;
            if (bestVer == null || ExtensionManifest.compareVersions(dir.getName(), bestVer) > 0) {
                bestVer = dir.getName();
                best = dir;
            }
        }
        return best;
    }

    public void uninstall(String extensionId) {
        if (extensionId != null && extensionId.matches("^[a-z0-9][a-z0-9._-]{2,63}$")) {
            erase(new File(rootDir, extensionId));
        }
    }

    public static void erase(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File c : children) erase(c);
        file.delete();
    }
}
