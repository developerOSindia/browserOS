package in.devos.browser;

import in.devos.browser.privacy.SitePermissionPolicy;
import java.util.*;

/**
 * JVM unit tests for origin-specific website permissions, resource mapping,
 * stale request checks, persistence, revocation, and private-mode isolation.
 */
public final class SitePermissionPolicyTest {
    public static void main(String[] args) {
        testOriginNormalization();
        testResourceMapping();
        testPrivateModeIsolation();
        testPersistenceAndRevocation();
        testStaleRequestGuard();
        System.out.println("SitePermissionPolicyTest passed");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testOriginNormalization() {
        check("https://example.org".equals(SitePermissionPolicy.normalizeOrigin("https://Example.ORG/path?q=1")), "lowercase host + strip path");
        check("https://example.org".equals(SitePermissionPolicy.normalizeOrigin("https://example.org.:443/a")), "strip trailing dot & default 443");
        check("https://example.org:8443".equals(SitePermissionPolicy.normalizeOrigin("https://example.org:8443/x")), "preserve non-default port");
        check("".equals(SitePermissionPolicy.normalizeOrigin("http://example.org")), "reject http");
        check("".equals(SitePermissionPolicy.normalizeOrigin("file:///etc/passwd")), "reject file");
        check("".equals(SitePermissionPolicy.normalizeOrigin("javascript:alert(1)")), "reject javascript");
        check("".equals(SitePermissionPolicy.normalizeOrigin("https://user:pass@example.org")), "reject userinfo");
        check("".equals(SitePermissionPolicy.normalizeOrigin("https://example.org../")), "reject double trailing dot");
        check("".equals(SitePermissionPolicy.normalizeOrigin("https://example.org:/")), "reject empty trailing colon");
        check("".equals(SitePermissionPolicy.normalizeOrigin("https://example.org\nfoo")), "reject control chars");
    }

    private static void testResourceMapping() {
        SitePermissionPolicy.ResourceMapping m = SitePermissionPolicy.mapWebViewResources(new String[]{
            SitePermissionPolicy.WV_VIDEO_CAPTURE,
            SitePermissionPolicy.WV_AUDIO_CAPTURE,
            "android.webkit.resource.PROTECTED_MEDIA_ID",
            "android.webkit.resource.MIDI_SYSEX",
            null,
            ""
        });
        check(m.supported.size() == 2, "only camera & mic supported");
        check(m.supported.get(SitePermissionPolicy.WV_VIDEO_CAPTURE) == SitePermissionPolicy.PermissionType.CAMERA, "video->camera");
        check(m.supported.get(SitePermissionPolicy.WV_AUDIO_CAPTURE) == SitePermissionPolicy.PermissionType.MICROPHONE, "audio->mic");
        check(m.unsupported.size() == 2, "unsupported resources recorded for denial");

        SitePermissionPolicy.ResourceMapping empty = SitePermissionPolicy.mapWebViewResources(new String[]{"unknown.resource"});
        check(!empty.hasSupported(), "unknown only has no supported resources");
        check(!SitePermissionPolicy.mapWebViewResources(null).hasSupported(), "null safe");
    }

    private static void testPrivateModeIsolation() {
        SitePermissionPolicy p = new SitePermissionPolicy();
        boolean savedRegular = p.setDecision("https://meet.example.org", SitePermissionPolicy.PermissionType.CAMERA,
            SitePermissionPolicy.Decision.ALLOW, false);
        check(savedRegular, "regular save persists");
        check(p.getDecision("https://meet.example.org", SitePermissionPolicy.PermissionType.CAMERA, true)
            == SitePermissionPolicy.Decision.ASK, "private mode ignores regular saved ALLOW");

        boolean savedGuest = p.setDecision("https://cam.example.org", SitePermissionPolicy.PermissionType.MICROPHONE,
            SitePermissionPolicy.Decision.BLOCK, true);
        check(!savedGuest, "private save must report non-persistent");
        check(p.getDecision("https://cam.example.org", SitePermissionPolicy.PermissionType.MICROPHONE, true)
            == SitePermissionPolicy.Decision.BLOCK, "private session honors in-memory block");
        check(p.getDecision("https://cam.example.org", SitePermissionPolicy.PermissionType.MICROPHONE, false)
            == SitePermissionPolicy.Decision.ASK, "private decision never leaks to regular");
        check(!p.serializePersistent().contains("cam.example.org"), "serialization excludes private entries");

        p.clearSession();
        check(p.getDecision("https://cam.example.org", SitePermissionPolicy.PermissionType.MICROPHONE, true)
            == SitePermissionPolicy.Decision.ASK, "clearSession wipes guest rules");
    }

    private static void testPersistenceAndRevocation() {
        SitePermissionPolicy p = new SitePermissionPolicy();
        p.setDecision("https://maps.example.org", SitePermissionPolicy.PermissionType.LOCATION,
            SitePermissionPolicy.Decision.ALLOW, false);
        p.setDecision("https://call.example.org", SitePermissionPolicy.PermissionType.CAMERA,
            SitePermissionPolicy.Decision.BLOCK, false);
        String raw = p.serializePersistent() + "\nhttp://bad.example.org\tCAMERA\tALLOW\nbadline\nhttps://x.org\tBOGUS\tALLOW";

        SitePermissionPolicy restored = new SitePermissionPolicy();
        restored.loadPersistent(raw);
        check(restored.listGrants(false).size() == 2, "corrupt & http rows skipped");
        check(restored.getDecision("https://maps.example.org", SitePermissionPolicy.PermissionType.LOCATION, false)
            == SitePermissionPolicy.Decision.ALLOW, "location restored");
        check(restored.getDecision("https://call.example.org", SitePermissionPolicy.PermissionType.CAMERA, false)
            == SitePermissionPolicy.Decision.BLOCK, "camera block restored");

        restored.revokePermission("https://maps.example.org", SitePermissionPolicy.PermissionType.LOCATION, false);
        check(restored.getDecision("https://maps.example.org", SitePermissionPolicy.PermissionType.LOCATION, false)
            == SitePermissionPolicy.Decision.ASK, "revoke resets to ASK");
        restored.revokeOrigin("https://call.example.org", false);
        check(restored.listGrants(false).isEmpty(), "revokeOrigin empties list");
    }

    private static void testStaleRequestGuard() {
        check(!SitePermissionPolicy.isStaleRequest(3L, 3L, true, false), "matching active request valid");
        check(SitePermissionPolicy.isStaleRequest(2L, 3L, true, false), "old navigation gen stale");
        check(SitePermissionPolicy.isStaleRequest(3L, 3L, false, false), "background tab stale");
        check(SitePermissionPolicy.isStaleRequest(3L, 3L, true, true), "finishing activity stale");
    }
}
