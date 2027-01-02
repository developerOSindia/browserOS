# Rachana Extension API Reference (formerly browserOS)

- **`content_styles`**: Injects sanitized CSS (`<= 128 KB`, no `@import`, no `javascript:`, no external `url()`, no `</style>`) into matching public `https://` pages.
- **`filter_rules`**: Declares up to 500 domain-level blocking rules.
- **`native_tools`**: Declares structured tools (`id`, `description`, `risk_level`, `required_params`, `network_access`) registered into `ToolRegistry` only when `aiTools` permission is granted. Every invocation passes through `PermissionGateway`.
- **`storage`**: Isolated per-extension key/value store (`<= 100` keys, `<= 256 KB`).
- **Permissions**: `activeTab`, `storage`, `declarativeNetRequest`, `bookmarks`, `history`, `downloads`, `notifications`, `clipboardWrite`, `siteAccess`, `allSites`, `aiTools`, `mcpTools`.
