package in.devos.browser.extensions.updater;

import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.Set;

/**
 * Checks extension update metadata, enforces HTTPS-only update URLs, and flags
 * permission escalations that must be explicitly approved by the user.
 */
public final class ExtensionUpdateManager {
    public static final class UpdateCheck {
        public final boolean updateAvailable;
        public final String currentVersion;
        public final String candidateVersion;
        public final Set<String> addedPermissions;
        public final boolean requiresApproval;

        public UpdateCheck(boolean updateAvailable, String currentVersion, String candidateVersion,
                           Set<String> addedPermissions) {
            this.updateAvailable = updateAvailable;
            this.currentVersion = currentVersion;
            this.candidateVersion = candidateVersion;
            this.addedPermissions = addedPermissions;
            this.requiresApproval = updateAvailable && !addedPermissions.isEmpty();
        }
    }

    private ExtensionUpdateManager() {}

    public static UpdateCheck compare(ExtensionManifest installed, ExtensionManifest remote) {
        if (!installed.id.equals(remote.id)) {
            throw new SecurityException("Extension ID impersonation detected: " + remote.id + " != " + installed.id);
        }
        if (!remote.updateUrl.isEmpty() && !PrivacyEngine.isPublicHttpsUrl(remote.updateUrl)) {
            throw new SecurityException("Unsafe update URL: " + remote.updateUrl);
        }
        boolean newer = ExtensionManifest.compareVersions(remote.version, installed.version) > 0;
        Set<String> added = ExtensionPermissionManager.addedPermissions(installed, remote);
        return new UpdateCheck(newer, installed.version, remote.version, added);
    }
}
