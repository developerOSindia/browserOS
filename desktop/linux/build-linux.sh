#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
BUILD_CORE="$REPO_ROOT/desktop/common/build-core.sh"
CORE_JAR="$REPO_ROOT/desktop/build/browseros-core.jar"

SKIP_CORE=0
CHECK_ONLY=0

for arg in "$@"; do
  case "$arg" in
    --skip-core)
      SKIP_CORE=1
      ;;
    --check-only)
      CHECK_ONLY=1
      ;;
    -h|--help)
      echo "Usage: $0 [--skip-core] [--check-only]"
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      exit 2
      ;;
  esac
done

if [ "$SKIP_CORE" -eq 0 ]; then
  if [ -x "$BUILD_CORE" ]; then
    echo "==> Building shared Java core via desktop/common/build-core.sh"
    "$BUILD_CORE"
  else
    echo "Error: missing executable $BUILD_CORE" >&2
    exit 1
  fi
elif [ ! -f "$CORE_JAR" ]; then
  echo "Warning: $CORE_JAR not found (continuing because --skip-core was passed)." >&2
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "Error: python3 is required. See desktop/linux/README.md for prerequisites." >&2
  exit 1
fi

echo "==> Checking Python syntax"
python3 -m py_compile "$SCRIPT_DIR/core_bridge.py" "$SCRIPT_DIR/browseros_linux.py"

echo "==> Checking PyGObject (gi), GTK 3, and WebKit2GTK"
if python3 - <<'PY'
import sys
try:
    import gi
    gi.require_version("Gtk", "3.0")
    gi.require_version("Gdk", "3.0")
    try:
        gi.require_version("WebKit2", "4.1")
        ver = "4.1"
    except ValueError:
        gi.require_version("WebKit2", "4.0")
        ver = "4.0"
    from gi.repository import Gtk, WebKit2  # noqa: F401
    print(f"OK: GTK 3.0 + WebKit2 {ver} bindings available")
except Exception as exc:
    print(f"MISSING: {exc}", file=sys.stderr)
    sys.exit(1)
PY
then
  GI_OK=1
else
  GI_OK=0
fi

if [ "$CHECK_ONLY" -eq 1 ]; then
  if [ "$GI_OK" -eq 1 ]; then
    echo "Check passed (core + Python syntax + GTK3/WebKit2 bindings)."
    exit 0
  else
    echo "Syntax check passed, but GTK3/WebKit2 Python bindings are missing on this host." >&2
    exit 1
  fi
fi

if [ "$GI_OK" -ne 1 ]; then
  cat >&2 <<'EOF'
Cannot launch GUI: PyGObject/GTK3/WebKit2GTK bindings are not installed.
Install prerequisites from desktop/linux/README.md:
  Debian/Ubuntu: sudo apt install python3-gi gir1.2-gtk-3.0 gir1.2-webkit2-4.1 openjdk-17-jre-headless
  Fedora:        sudo dnf install python3-gobject gtk3 webkit2gtk4.1 java-17-openjdk-headless
  Arch Linux:    sudo pacman -S python-gobject gtk3 webkit2gtk-4.1 jre17-openjdk-headless
EOF
  exit 1
fi

ICON_SRC="$SCRIPT_DIR/rachana.png"
if [ -f "$ICON_SRC" ]; then
  ICON_DST="$HOME/.local/share/icons/hicolor/256x256/apps/rachana.png"
  mkdir -p "$(dirname "$ICON_DST")"
  cp -f "$ICON_SRC" "$ICON_DST"
  echo "==> Installed icon to $ICON_DST"
fi

echo "==> Launching Rachana Linux"
exec python3 "$SCRIPT_DIR/browseros_linux.py"
