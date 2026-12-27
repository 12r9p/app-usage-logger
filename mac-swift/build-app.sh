#!/bin/bash
# Swift版をアプリバンドルとしてビルドし、launchdへ登録する。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$HOME/Applications/AppUsageLogger.app"
PLIST="$HOME/Library/LaunchAgents/com.sato.app-usage-logger.plist"
mkdir -p "$APP/Contents/MacOS" "$HOME/Library/LaunchAgents" "$HOME/Library/Logs/app-usage-logger"
cat > "$APP/Contents/Info.plist" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>AppUsageLogger</string>
<key>CFBundleDisplayName</key><string>App Usage Logger</string>
<key>CFBundleIdentifier</key><string>work.s-t.app-usage-logger</string>
<key>CFBundleExecutable</key><string>AppUsageLogger</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.0</string>
<key>LSUIElement</key><true/>
<key>NSAppleEventsUsageDescription</key><string>前面ブラウザのURLを記録するために使います。</string>
</dict></plist>
EOF
swiftc -O -o "$APP/Contents/MacOS/AppUsageLogger" "$ROOT/mac-swift/Core.swift" "$ROOT/mac-swift/IOSImport.swift" "$ROOT/mac-swift/main.swift" \
  -framework AppKit -framework ApplicationServices
codesign --force --sign - "$APP"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.sato.app-usage-logger</string>
<key>ProgramArguments</key><array><string>$APP/Contents/MacOS/AppUsageLogger</string><string>run</string></array>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
<key>StandardOutPath</key><string>$HOME/Library/Logs/app-usage-logger/stdout.log</string>
<key>StandardErrorPath</key><string>$HOME/Library/Logs/app-usage-logger/stderr.log</string>
</dict></plist>
EOF
launchctl bootout "gui/$(id -u)" "$PLIST" >/dev/null 2>&1 || true
launchctl bootstrap "gui/$(id -u)" "$PLIST"
echo "Installed: $APP"
"$APP/Contents/MacOS/AppUsageLogger" setup-permissions || true
