# Rachana Extension Security Model (formerly browserOS)

- **Deny-by-default**: Every permission requires explicit user approval on install and whenever an update requests additional permissions.
- **No third-party executable code in v1**: `.so`, `.dex`, `.jar`, `.apk`, `.sh`, `.js`, `.mjs`, and `.wasm` files are rejected during ZIP validation.
- **ZIP bomb & path traversal defense**: Max 50 entries, 2 MB/file, 5 MB total uncompressed, strict relative paths only (`../`, leading `/`, backslashes, and null bytes rejected).
- **Private mode isolation**: `private_browsing` defaults to `false`; even opt-in extensions stay disabled in `:private` unless explicitly enabled by the user.
- **No unrestricted JS bridges**: Zero `addJavascriptInterface` exposure to webpages or extensions.
- **CSS sanitization**: Rejects `@import`, `javascript:`, `vbscript:`, `expression(`, `behavior:`, external `url(...)`, and `<script>` / `</style>` breakout tags.
- **Secret protection**: `ExtensionMessageBus` blocks `apikey`, `api_key`, `token`, `password`, `cookie`, `authorization`, `secret`, and `otp` keys.
- **Rollback**: Previous installed versions remain on disk so users can roll back failed updates.
