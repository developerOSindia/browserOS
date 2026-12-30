package in.devos.browser;

import java.io.IOException;
import java.io.InputStream;

/**
 * Exposes package-private Policy helpers to the cross-platform desktop core
 * without modifying Android Policy.java.
 */
public final class DesktopPolicyBridge {
    private DesktopPolicyBridge() {}

    public static void loadFilters(InputStream in) throws IOException {
        Policy.load(in);
    }

    public static boolean isBlockedHost(String host) {
        return Policy.blocked(host);
    }
}
