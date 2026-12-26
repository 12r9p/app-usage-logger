#!/bin/bash
set -euo pipefail
PLIST="$HOME/Library/LaunchAgents/com.sato.app-usage-logger.plist"
launchctl bootout "gui/$(id -u)" "$PLIST" >/dev/null 2>&1 || true
rm -f "$PLIST"
rm -rf "$HOME/.local/share/app-usage-logger"
echo "Stopped and removed app-usage-logger files. OAuth config/token remain in ~/.config/app-usage-logger."
