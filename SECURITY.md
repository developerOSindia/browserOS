# DevOS Security Model

- **HTTPS-only**: `Policy.secure` upgrades `http://` to `https://` and blocks embedded userinfo. Global cleartext traffic is disabled via `res/xml/network.xml` (only `127.0.0.1` permitted for local AI servers).
- **SSL rejection**: `Browser` explicitly calls `handler.cancel()` on SSL certificate errors.
- **SSRF protection**: `PrivacyEngine.isPublicHttpsUrl` blocks `http://`, `localhost`, `127.*`, `10.*`, `172.16-31.*`, `192.168.*`, `169.254.*`, `[::1]`, `file://`, and `javascript:` for agent-initiated navigation.
- **API key protection**: `KeyStoreVault` encrypts saved AI keys with AES-256-GCM inside `AndroidKeyStore`. Private mode never persists keys to disk.
- **WebView hardening**: Third-party cookies, file access, content access, mixed content, and app backups (`allowBackup="false"`) are disabled. Camera/mic/geo requests require explicit user confirmation.
- **No covert telemetry**: Only `INTERNET` permission is requested. No advertising or analytics SDK is bundled.
- **Known limits**: WebView does not provide full fingerprint randomization or system-wide DNS filtering. HaGeZi filter list is currently a static bundled snapshot (`assets/light.txt`).

## Local signing and verification scope

The existing local debug certificate is preserved. Store its key and
configuration under ignored `signing/` or use the environment settings in
[BUILD.md](BUILD.md). The old debug defaults in Git history are conventional
Android debug credentials. CI uses a separate runner-generated debug key.

The release preparation review checked the loopback-only cleartext exception,
SSL error handling, WebView file and mixed-content settings, and the
non-exported sharing provider. The provider grants access to individual files
through the Android share flow. The repository script checks common credential
patterns and generated artifacts. A full security audit, receiver-side file
sharing tests, private-mode data lifecycle tests, vault recovery tests, and
live provider interoperability tests remain outstanding.
