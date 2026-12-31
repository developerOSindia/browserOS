# Rachana for Linux (GTK3 + WebKitGTK 4.1 / 4.0)

This directory contains the **Rachana** Linux desktop browser shell built with **Python 3, PyGObject (`gi`), GTK 3, and WebKit2GTK** (`4.1` with `4.0` fallback). It mirrors the macOS and Windows Arc + Brave + Comet design and consumes the **exact same pure-Java core** (`desktop/build/browseros-core.jar`) over `stdin`/`stdout` JSON-lines (with an optional loopback-only `127.0.0.1` MCP server when started by the user).

> **Honest verification status:** This Linux shell was **authored and syntax-checked on macOS** (`python3 -m py_compile`) and `core_bridge.py` communicates with `desktop/build/browseros-core.jar` over `stdin`/`stdout` JSON-lines. `browseros_linux.py` has **NOT** yet been runtime-tested on a Linux GTK3/WebKitGTK host. Expect minor WebKit2GTK version or theme tweaks when running it on Linux for the first time.

## Prerequisites

Install **Python 3**, **PyGObject (`gi`)**, **GTK 3**, **WebKit2GTK** (`4.1` preferred, `4.0` supported as fallback), and **JDK/JRE 17+** (JDK 17+ is required to compile `browseros-core.jar`; JRE 17+ suffices if the JAR is already built).

### Debian / Ubuntu (22.04 / 24.04+)

```bash
sudo apt update
sudo apt install -y \
  python3 python3-gi gir1.2-gtk-3.0 \
  gir1.2-webkit2-4.1 \
  openjdk-17-jdk
```

*(On older Debian/Ubuntu releases without `gir1.2-webkit2-4.1`, install `gir1.2-webkit2-4.0` instead.)*

### Fedora (39+)

```bash
sudo dnf install -y \
  python3 python3-gobject gtk3 \
  webkit2gtk4.1 \
  java-17-openjdk-devel
```

*(Fallback on older Fedora releases: `webkit2gtk4.0`.)*

### Arch Linux

```bash
sudo pacman -S --needed \
  python python-gobject gtk3 \
  webkit2gtk-4.1 \
  jdk17-openjdk
```

*(Fallback if needed: `webkit2gtk`.)*

## Build & Run

Build `desktop/build/browseros-core.jar`, verify Python syntax & GI bindings, and launch Rachana:

```bash
chmod +x desktop/linux/build-linux.sh
./desktop/linux/build-linux.sh
```

Useful flags:

```bash
# Verify core build + Python syntax + GTK3/WebKit2 bindings without launching GUI
./desktop/linux/build-linux.sh --check-only

# Skip rebuilding browseros-core.jar (use existing desktop/build/browseros-core.jar)
./desktop/linux/build-linux.sh --skip-core

# Launch directly once browseros-core.jar is built
python3 desktop/linux/browseros_linux.py
```

### Installing the XDG `.desktop` Entry

`desktop/linux/browseros.desktop` (`Name=Rachana`, `Exec=rachana-linux %u`) contains no hardcoded user home paths. To add it to your app launcher:

```bash
mkdir -p ~/.local/bin ~/.local/share/applications
cat > ~/.local/bin/rachana-linux <<EOF
#!/usr/bin/env bash
exec python3 "$(pwd)/desktop/linux/browseros_linux.py" "\$@"
EOF
chmod +x ~/.local/bin/rachana-linux
cp desktop/linux/browseros.desktop ~/.local/share/applications/rachana.desktop
```

## Included Files

- `core_bridge.py` — Thread-safe `stdin`/`stdout` JSON-lines subprocess wrapper for `browseros-core.jar` (request IDs, locks, per-request timeout, stderr drain thread, clean shutdown, zero unrequested TCP ports). Supports **31 `DesktopCoreMain.java` RPC commands**: `ping`, `check_url`, `strip_think`, `bookmarks_list`, `bookmarks_add`, `bookmarks_remove`, `bookmarks_toggle_favorite`, `bookmarks_export_json`, `bookmarks_import_json`, `bookmarks_import_chromium`, `export_bookmarks_html`, `bookmarks_import_html`, `history_list`, `history_add`, `history_clear`, `download_info`, `download_progress`, `search_offline`, `site_perm_list`, `site_perm_set`, `site_perm_revoke`, `site_perm_reset_all`, `extension_validate_manifest`, `drop_pairing_pin`, `drop_sanitize_file`, `sync_plan_bookmarks`, `research_brief`, `mcp_start`, `mcp_stop`, `mcp_status`, and `mcp_update_snapshot`.
- `browseros_linux.py` — GTK3 + `WebKit2` **Rachana** browser application:
  - Arc-inspired vertical **Spaces** sidebar: `Personal` (`#FF6B1A`), `Work` (`#3B82F6`), `Research` (`#10B981`), `Private` (`#9333EA`).
  - Real per-Space `WebKit2.WebsiteDataManager` persistent directories under `~/.local/share/rachana/spaces/<spaceId>` (`data/`, `cache/`, `cookies.sqlite` with `NO_THIRD_PARTY`).
  - `Private` Space uses `WebKit2.WebContext.new_ephemeral()` (zero disk persistence, never records history, disables adding bookmarks, excludes Private tabs from MCP snapshots, and keeps site permissions strictly session-only).
  - HTTPS-only navigation (`http://` upgraded to `https://`; blocks `javascript:`, `file:`, `data:`, `vbscript:` and unknown schemes), tracking-parameter stripping, `check_url` top-level blocking against `common/assets/light.txt`, and native `WebKit2.UserContentFilterStore` third-party rule blocking (up to 10,000 rules) when available.
  - **Find in Page (`Ctrl+F`)** toolbar powered by `WebKit2.WebView.get_find_controller()` (`search`, `search_next`, `search_previous`, `search_finish`, `Esc` to close) and **Page Zoom** (`Ctrl+=`/`Ctrl++`, `Ctrl+-`, `Ctrl+0`, status-bar zoom indicator) via `get_zoom_level`/`set_zoom_level`.
  - Right sidebar panels:
    - **Bookmarks**: add/remove, favorite star toggle (`bookmarks_toggle_favorite`), Netscape HTML import/export (`rachana-bookmarks.html`), bounded JSON backup/restore (`rachana-bookmarks-backup.json` via `bookmarks_export_json`/`bookmarks_import_json`), and **Import Chrome/Brave/Chromium...** (`bookmarks_import_chromium` with auto-discovery of standard Linux Chromium-family `Bookmarks` files plus `Gtk.FileChooserDialog` fallback).
    - **History**: searchable, clearable, never records Private Space.
    - **Downloads**: safe filenames via `download_info`, progress/ETA via `download_progress`, cancel.
    - **Site Permissions**: live `permission-request` handling + manager via `site_perm_list`/`site_perm_set`/`site_perm_revoke`, plus **Reset All** with confirmation (`site_perm_reset_all`).
    - **Extensions Hub**: scans `extensions/built-in/*/manifest.json` and injects declarative CSS live via `WebKit2.UserStyleSheet` (honoring `private_browsing`), includes **Validate Extension Manifest** (bounded `.json` read calling `extension_validate_manifest`, displaying `extensionId`, permissions, and errors without executing JS), and displays an honest note that Chrome `.crx` / full MV3 compatibility requires a Chromium/CEF engine.
    - **AI & Agent + Local MCP Server (`127.0.0.1`)**: loopback-only SSE streaming (`stream: True` on `127.0.0.1` ports `11434`/`8080`/`1234`, proxies disabled, redirects blocked) updating bubbles live via `GLib.idle_add` while stripping `<think>` tags via `strip_think`, Cancel/Stop (`threading.Event`), a **Local MCP Server (`127.0.0.1`)** Start/Stop toggle + Sync + Copy URL row (`mcp_start`, `mcp_stop`, `mcp_status`, `mcp_update_snapshot`), plus an **Agent / Browse for Me** tab extracting active page text/links via `evaluate_javascript` (`run_javascript` fallback), requesting explicit GTK dialog approval before off-domain navigation, and producing cited briefs via `research_brief`.
  - Keyboard shortcuts: `Ctrl+T` (new tab), `Ctrl+Shift+N` (new Private tab), `Ctrl+W` (close tab), `Ctrl+L` (focus address bar), `Ctrl+R` (reload), `Ctrl+F` (find in page), `Ctrl+=`/`Ctrl++` (zoom in), `Ctrl+-` (zoom out), `Ctrl+0` (reset zoom), `Ctrl+1`–`Ctrl+4` (switch Spaces).
- `build-linux.sh` — Builds `desktop/common/build-core.sh`, validates Python syntax and GI bindings, and launches (or verifies with `--check-only`).
- `browseros.desktop` — Standard XDG desktop entry template (`Name=Rachana`, `Comment=Fast, private, AI-assisted desktop browser (developerOS)`, `Exec=rachana-linux %u`).

## Data Locations

- Core data (`bookmarks.json`, `history.json`, `site_permissions.json`): managed by `browseros-core.jar` (`~/.config/browserOS/` or `~/.config/rachana/` depending on core build)
- Extension toggle state: `~/.config/rachana/linux_extensions.json` (with fallback lookup for `~/.config/browserOS/linux_extensions.json`)
- Per-Space WebKitGTK profiles: `~/.local/share/rachana/spaces/<spaceId>/`
- Compiled content-blocker filter cache: `~/.local/share/rachana/filters/`
- Private Space: ephemeral in-memory `WebKit2.WebContext.new_ephemeral()` (nothing persisted to disk)
