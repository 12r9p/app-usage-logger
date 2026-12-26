#!/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$HOME/.local/share/app-usage-logger"
PLIST="$HOME/Library/LaunchAgents/com.sato.app-usage-logger.plist"
mkdir -p "$DEST" "$HOME/Library/LaunchAgents" "$HOME/Library/Logs/app-usage-logger"
cp "$ROOT/mac/agent.py" "$DEST/agent.py"
chmod 700 "$DEST/agent.py"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.sato.app-usage-logger</string>
<key>ProgramArguments</key><array><string>/usr/bin/python3</string><string>$DEST/agent.py</string><string>run</string></array>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
<key>StandardOutPath</key><string>$HOME/Library/Logs/app-usage-logger/stdout.log</string>
<key>StandardErrorPath</key><string>$HOME/Library/Logs/app-usage-logger/stderr.log</string>
</dict></plist>
EOF
launchctl bootout "gui/$(id -u)" "$PLIST" >/dev/null 2>&1 || true
launchctl bootstrap "gui/$(id -u)" "$PLIST"
echo "Installed. Run: python3 $DEST/agent.py auth"
python3 "$DEST/agent.py" setup-permissions || true
