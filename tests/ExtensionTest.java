package in.devos.browser;

import in.devos.browser.agent.PermissionGateway;
import in.devos.browser.agent.AgentAction;
import in.devos.browser.agent.AgentMode;
import in.devos.browser.agent.ToolRegistry;
import in.devos.browser.extensions.api.*;
import in.devos.browser.extensions.compatibility.ExtensionCompatibilityChecker;
import in.devos.browser.extensions.installer.*;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.runtime.*;
import in.devos.browser.extensions.sandbox.ExtensionSandbox;
import in.devos.browser.extensions.storage.ExtensionStorage;
import in.devos.browser.extensions.updater.ExtensionUpdateManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ExtensionTest {
    public static void main(String[] args) throws Exception {
        testManifestValidation();
        testSandboxAndCss();
        testPermissionsAndPrivateMode();
        testIsolatedStorage();
        testMessageBus();
        testZipSecurityAndInstallRollback();
        testCompatibilityChecker();
        testAgentToolBridge();
        System.out.println("Extension checks passed");
    }

    static String darkModeJson(String version, String extraPerm) {
        String perms = extraPerm == null ? "[\"activeTab\",\"storage\",\"allSites\"]"
            : "[\"activeTab\",\"storage\",\"allSites\",\"" + extraPerm + "\"]";
        return "{\"manifest_version\":1,\"id\":\"browseros.test-dark\",\"name\":\"Test Dark\"," +
            "\"version\":\"" + version + "\",\"permissions\":" + perms + "," +
            "\"content_styles\":[{\"matches\":[\"https://*/*\"],\"css\":[\"content.css\"]}]," +
            "\"private_browsing\":false}";
    }

    static void testManifestValidation() {
        ExtensionManifest m = ExtensionManifest.parseAndValidate(darkModeJson("1.0.0", null));
        assertEq("browseros.test-dark", m.id);
        assertEq(1, m.contentStyles.size());
        assertThrows(() -> ExtensionManifest.parseAndValidate(
            "{\"manifest_version\":1,\"id\":\"../bad\",\"name\":\"X\",\"version\":\"1.0.0\"}"));
        assertThrows(() -> ExtensionManifest.parseAndValidate(
            "{\"manifest_version\":1,\"id\":\"browseros.ok\",\"name\":\"X\",\"version\":\"1.0.0\",\"permissions\":[\"rootShell\"]}"));
        assertThrows(() -> ExtensionManifest.parseAndValidate(
            "{\"manifest_version\":1,\"id\":\"browseros.ok\",\"name\":\"X\",\"version\":\"1.0.0\"," +
            "\"content_styles\":[{\"matches\":[\"http://*/*\"],\"css\":[\"a.css\"]}]}"));
        assertThrows(() -> ExtensionManifest.parseAndValidate(
            "{\"manifest_version\":1,\"id\":\"browseros.ok\",\"name\":\"X\",\"version\":\"1.0.0\",\"update_url\":\"http://evil.example/u.json\"}"));
    }

    static void testSandboxAndCss() {
        assertTrue(ExtensionSandbox.matchesUrl("https://*/*", "https://en.wikipedia.org/wiki/Java"));
        assertTrue(ExtensionSandbox.matchesUrl("https://*.wikipedia.org/*", "https://en.wikipedia.org/wiki/Java"));
        assertTrue(!ExtensionSandbox.matchesUrl("https://*.wikipedia.org/*", "https://evilwikipedia.org/"));
        assertTrue(!ExtensionSandbox.matchesUrl("https://*/*", "http://example.com/"));
        assertTrue(!ExtensionSandbox.matchesUrl("https://*/*", "https://127.0.0.1/"));
        assertTrue(!ExtensionSandbox.isSafeRelativePath("../secret.txt"));
        assertTrue(!ExtensionSandbox.isSafeRelativePath("/etc/passwd"));
        assertTrue(!ExtensionSandbox.isSafeRelativePath("a\\b.css"));

        assertEq("body{background:#000;}", ExtensionSandbox.sanitizeCss("body{background:#000;}"));
        assertThrows(() -> ExtensionSandbox.sanitizeCss("@import url('https://evil.example/a.css');"));
        assertThrows(() -> ExtensionSandbox.sanitizeCss("a{background:url(javascript:alert(1))}"));
        assertThrows(() -> ExtensionSandbox.sanitizeCss("body{}</style><script>alert(1)</script>"));
        assertThrows(() -> ExtensionSandbox.sanitizeCss("div{background:url('https://evil.example/track.png')}"));
    }

    static void testPermissionsAndPrivateMode() {
        ExtensionManifest m = ExtensionManifest.parseAndValidate(darkModeJson("1.0.0", null));
        ExtensionPermissionManager pm = new ExtensionPermissionManager();
        // Deny by default
        assertTrue(!pm.isAllowedOnUrl(m, "https://example.org/", false));
        pm.grant(m.id, "allSites");
        assertTrue(pm.isAllowedOnUrl(m, "https://example.org/", false));
        // Private browsing MUST remain blocked when manifest private_browsing is false
        pm.setPrivateBrowsingAllowed(m.id, true);
        assertTrue(!pm.isAllowedOnUrl(m, "https://example.org/", true));
        pm.revoke(m.id, "allSites");
        assertTrue(!pm.isAllowedOnUrl(m, "https://example.org/", false));

        ExtensionManifest v2 = ExtensionManifest.parseAndValidate(darkModeJson("1.1.0", "aiTools"));
        assertEq(Collections.singleton("aiTools"), ExtensionPermissionManager.addedPermissions(m, v2));
    }

    static void testIsolatedStorage() throws Exception {
        File dir = Files.createTempDirectory("bos-ext-store").toFile();
        try {
            ExtensionStorage st = new ExtensionStorage(dir);
            st.put("ext.one", "theme", "amoled");
            st.put("ext.two", "theme", "light");
            assertEq("amoled", st.getString("ext.one", "theme", ""));
            assertEq("light", st.getString("ext.two", "theme", ""));
            st.clear("ext.one");
            assertEq("", st.getString("ext.one", "theme", ""));
            assertEq("light", st.getString("ext.two", "theme", ""));
        } finally {
            ExtensionInstaller.erase(dir);
        }
    }

    static void testMessageBus() {
        ExtensionMessageBus bus = new ExtensionMessageBus();
        bus.register("ext.alpha", (origin, type, payload) -> type + ":" + payload.get("note"));
        assertEq("clip:hello", bus.dispatch("ext.alpha", "https://example.org/", "clip",
            Collections.singletonMap("note", "hello")));
        assertThrows(() -> bus.dispatch("ext.alpha", "http://insecure.example/", "clip", null));
        assertThrows(() -> bus.dispatch("ext.alpha", "https://example.org/", "clip",
            Collections.singletonMap("api_key", "secret123")));
    }

    static byte[] makeZip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    static void testZipSecurityAndInstallRollback() throws Exception {
        Map<String, String> good = new LinkedHashMap<>();
        good.put("manifest.json", darkModeJson("1.0.0", null));
        good.put("content.css", "body{background:#111!important;}");
        byte[] goodZip = makeZip(good);
        ExtensionValidator.ValidatedPackage pkg = ExtensionValidator.validateZipBytes(goodZip);
        assertEq("browseros.test-dark", pkg.manifest.id);

        // Path traversal rejected
        Map<String, String> traversal = new LinkedHashMap<>(good);
        traversal.put("../evil.txt", "boom");
        assertThrows(() -> ExtensionValidator.validateZipBytes(makeZip(traversal)));

        // Disallowed JS/native payload rejected
        Map<String, String> scriptPkg = new LinkedHashMap<>(good);
        scriptPkg.put("payload.js", "alert(1)");
        assertThrows(() -> ExtensionValidator.validateZipBytes(makeZip(scriptPkg)));

        Map<String, String> nativePkg = new LinkedHashMap<>(good);
        nativePkg.put("libevil.so", "ELF");
        assertThrows(() -> ExtensionValidator.validateZipBytes(makeZip(nativePkg)));

        // Install, permission escalation check, update, rollback
        File dir = Files.createTempDirectory("bos-ext-install").toFile();
        try {
            ExtensionInstaller installer = new ExtensionInstaller(dir);
            assertThrows(() -> installer.install(pkg, null, false));
            ExtensionInstaller.InstallResult r1 = installer.install(pkg, null, true);
            assertTrue(r1.installDir.isDirectory());

            Map<String, String> upd = new LinkedHashMap<>();
            upd.put("manifest.json", darkModeJson("1.1.0", "aiTools"));
            upd.put("content.css", "body{background:#000!important;}");
            ExtensionValidator.ValidatedPackage pkg2 = ExtensionValidator.validateZipBytes(makeZip(upd));
            // Must reject update requesting extra permission without approval
            assertThrows(() -> installer.install(pkg2, r1.manifest, false));
            ExtensionInstaller.InstallResult r2 = installer.install(pkg2, r1.manifest, true);
            assertTrue(r2.isUpdate && r2.addedPermissions.contains("aiTools"));
            File prev = installer.findPreviousVersion("browseros.test-dark", "1.1.0");
            assertTrue(prev != null && prev.getName().equals("1.0.0"));

            // ID impersonation rejected in update manager
            ExtensionManifest spoof = ExtensionManifest.parseAndValidate(
                "{\"manifest_version\":1,\"id\":\"other.ext\",\"name\":\"Spoof\",\"version\":\"9.0.0\"}");
            assertThrows(() -> ExtensionUpdateManager.compare(r1.manifest, spoof));
        } finally {
            ExtensionInstaller.erase(dir);
        }
    }

    static void testCompatibilityChecker() {
        ExtensionManifest v1 = ExtensionManifest.parseAndValidate(darkModeJson("1.0.0", null));
        assertEq(ExtensionCompatibilityChecker.Level.FULL, ExtensionCompatibilityChecker.check(v1).level);

        ExtensionManifest mv3 = ExtensionManifest.parseAndValidate(
            "{\"manifest_version\":3,\"name\":\"Chrome Ext\",\"version\":\"1.0.0\"," +
            "\"background\":{\"service_worker\":\"sw.js\"},\"permissions\":[\"storage\"]}");
        assertEq(ExtensionCompatibilityChecker.Level.UNSUPPORTED, ExtensionCompatibilityChecker.check(mv3).level);
        assertEq(ExtensionApiRegistry.Support.UNSUPPORTED, ExtensionApiRegistry.statusOf("chrome.scripting"));
    }

    static void testAgentToolBridge() {
        String clipperJson = "{\"manifest_version\":1,\"id\":\"browseros.clip\",\"name\":\"Clipper\"," +
            "\"version\":\"1.0.0\",\"permissions\":[\"aiTools\"]," +
            "\"native_tools\":[{\"id\":\"clip_ext_save\",\"description\":\"Save clip\",\"risk_level\":\"HIGH\"}]}";
        ExtensionManifest m = ExtensionManifest.parseAndValidate(clipperJson);
        ExtensionRegistry reg = new ExtensionRegistry();
        reg.put(new ExtensionRegistry.Record(m, false, true, Collections.emptyMap(), ""));
        ExtensionPermissionManager pm = new ExtensionPermissionManager();
        ToolRegistry tools = new ToolRegistry();
        assertEq(0, reg.registerAgentTools(tools, pm)); // Not granted yet
        pm.grant(m.id, "aiTools");
        assertEq(1, reg.registerAgentTools(tools, pm));
        PermissionGateway gw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        assertEq(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            gw.evaluate(AgentMode.RESEARCH, tools.get("clip_ext_save"),
                AgentAction.call("clip_ext_save", Collections.emptyMap(), ""), 0, 0, 0).verdict);
    }

    @FunctionalInterface interface ThrowingRunnable { void run() throws Exception; }
    static void assertTrue(boolean c) { if (!c) throw new AssertionError("Expected true"); }
    static void assertEq(Object e, Object a) { if (!Objects.equals(e, a)) throw new AssertionError("Expected <" + e + "> got <" + a + ">"); }
    static void assertThrows(ThrowingRunnable r) {
        try { r.run(); } catch (Exception ok) { return; }
        throw new AssertionError("Expected exception");
    }
}
