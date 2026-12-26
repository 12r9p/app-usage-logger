# app-usage-logger

前面アプリを全部記録し、Googleカレンダーの「25 Screen Time」へ1区間1予定で書き込む。集計はNow Dashboardの `/usage` で行う。スクリーンショットは撮らない。

## 更新

リポジトリはpublicなので、cloneせずにファイルだけ取得できる。設定とトークンは残る。

```bash
curl -fsSL https://raw.githubusercontent.com/12r9p/app-usage-logger/main/mac/agent.py -o ~/.local/share/app-usage-logger/agent.py
launchctl kickstart -k "gui/$(id -u)/com.sato.app-usage-logger"
python3 ~/.local/share/app-usage-logger/agent.py once
```

## Macセットアップ（Swift版・推奨）

Python版は権限の帰属が不安定なため、アプリバンドルとして動くSwift版を推奨する。設定とトークンはPython版と共通。

```bash
git clone https://github.com/12r9p/app-usage-logger.git
cd app-usage-logger
bash mac-swift/build-app.sh
```

ビルドにはXcode Command Line Tools（`swiftc`）が要る。権限確認はターミナルから実行するとターミナル側の許可を見てしまうため、メニューバーの「権限を確認」から行う。macOS 27.3以降、通常アプリのアクセシビリティ許可はPrivacy & Security内の「System & App Protection Override」で付与する（Accessibility一覧は支援技術専用）。フルディスクアクセスは、システム設定へ `~/Applications/AppUsageLogger.app` を追加する。

更新は次で行う。

```bash
cd app-usage-logger
git pull
bash mac-swift/build-app.sh
```

## Macセットアップ（Python版）

### 1. OAuthクライアントを作る（初回のみ）

1. Google Cloud Consoleで、Now DashboardのOAuthクライアントがあるプロジェクトを開く。
2. 「APIとサービス」→「認証情報」→「認証情報を作成」→「OAuth クライアント ID」。
3. アプリケーションの種類は「デスクトップ アプリ」、名前は `app-usage-logger-mac`。
4. 表示されたクライアントIDとクライアントシークレットを控える。チャットには貼らない。

### 2. 設定ファイルを作る

```bash
mkdir -p ~/.config/app-usage-logger
cat > ~/.config/app-usage-logger/config.json <<'JSON'
{
  "client_id": "ここにクライアントID",
  "client_secret": "ここにクライアントシークレット",
  "calendar_id": "a6f09596919c74216ef51e777142b956d21d316f706c3e7d48356eacb13aeff9@group.calendar.google.com",
  "device_name": "mac"
}
JSON
chmod 600 ~/.config/app-usage-logger/config.json
```

### 3. 認証して常駐させる

このフォルダで次を実行する。

```bash
python3 mac/agent.py once   # 前面アプリが取れるか確認
python3 mac/agent.py auth   # ブラウザでGoogle認可（カレンダーの予定の編集）
bash mac/install.sh         # launchdへ登録して常駐開始
```

ウィンドウタイトル・位置・サイズにはアクセシビリティ権限、集中モードの読み取りにはフルディスクアクセスが要る。install.sh実行時に権限確認が走り、未許可なら要求ダイアログと設定画面を開く。手動で確認する場合は次を実行する。

```bash
python3 ~/.local/share/app-usage-logger/agent.py setup-permissions
```

YabなどChromium系ブラウザのドメインは、同梱のブラウザ拡張で取る。

1. Yabで `chrome://extensions` を開き、デベロッパーモードを有効にする。
2. 「パッケージ化されていない拡張機能を読み込む」で、このフォルダの `browser-extension` を選ぶ。
3. 拡張は前面タブのドメインだけを `127.0.0.1:8765` のエージェントへ送る。URL全体やページ内容は送らない。

Chrome・Arc・Brave・Edgeでも同じ拡張が使える。SafariはAppleScriptで取得する。

### 4. 確認と停止

- ログ：`~/Library/Logs/app-usage-logger/`
- 未送信キュー：`~/.local/share/app-usage-logger/queue.jsonl`（5分ごとに送信、オフライン時は残る）
- 手動送信：`python3 ~/.local/share/app-usage-logger/agent.py flush`
- 停止：`bash mac/uninstall.sh`（設定とトークンは残る）

## 記録形式

- summary：ドメイン（ブラウザ）またはアプリ名
- description：device / app / app_id / domain / window_title / title_changes / idle_sec / source / segment_id のkey=value行
- extendedProperties.private：device / app_id / domain / source / segment_id / idle_sec
- 無操作120秒以上は別区間になる。ダッシュボード側で除外できる。
- イベントIDは区間から決定的に作るため、再送しても重複しない。

## ダッシュボード

https://now-dashboard.sato-t-5970.workers.dev/usage

Googleで接続すると、25 Screen Timeを読み取ってアプリ別・カテゴリ別に集計する。


## Androidセットアップ

APKはGitHub Actionsでビルドし、リリース `android-latest` からダウンロードできる。

https://github.com/12r9p/app-usage-logger/releases/tag/android-latest

1. APKをインストールする
2. アプリを開き、Macの `~/.config/app-usage-logger/config.json` と `token.json` から `client_id`、`client_secret`、`refresh_token` を写して保存する
3. 「ユーザー補助設定を開く」から App Usage Logger を有効にする

前面アプリ、ブラウザのドメイン・パス・URL、バッテリー、画面オフを記録し、同じカレンダーへ送る。
