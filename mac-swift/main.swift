import AppKit
import ApplicationServices
import Foundation
import ServiceManagement
import CryptoKit


func setupPermissions() {
    let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
    let trusted = AXIsProcessTrustedWithOptions(options)
    print("アクセシビリティ権限:", trusted ? "許可済み" : "未許可（ダイアログで許可してください）")
    let focusFile = home.appendingPathComponent("Library/DoNotDisturb/DB/Assertions.json")
    if (try? Data(contentsOf: focusFile)) != nil {
        print("集中モード状態ファイル: 読めます")
    } else {
        print("集中モード状態ファイル: 読めません。フルディスクアクセスへこのアプリを追加してください。")
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles")!)
    }
}

let command = CommandLine.arguments.dropFirst().first ?? "run"
switch command {
case "once":
    let s = takeSample()
    let object: [String: Any] = [
        "app": s.app, "app_id": s.appId, "pid": s.pid, "bundle_path": s.bundlePath,
        "window_title": s.title, "window_bounds": s.bounds, "domain": s.domain,
        "path": s.path, "url": s.url, "power_source": s.power, "battery": s.battery,
        "focus_mode": s.focus, "idle_sec": s.idle,
    ]
    if let data = try? JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted, .sortedKeys]) {
        print(String(data: data, encoding: .utf8) ?? "")
    }
case "ios-check":
    // iOSデバイスが同期されているか確認する
    let dbPath = home.appendingPathComponent(
        "Library/Application Support/Knowledge/knowledgeC.db").path
    let query = """
    SELECT s.ZDEVICEID, COUNT(*),
           datetime(MAX(o.ZENDDATE) + 978307200, 'unixepoch', 'localtime')
    FROM ZOBJECT o LEFT JOIN ZSOURCE s ON o.ZSOURCE = s.Z_PK
    WHERE o.ZSTREAMNAME IN ('/app/usage', '/app/inFocus')
      AND s.ZDEVICEID IS NOT NULL
    GROUP BY s.ZDEVICEID;
    SELECT '--- streams ---';
    SELECT ZSTREAMNAME, COUNT(*) FROM ZOBJECT
    WHERE ZSTREAMNAME LIKE '%app%' OR ZSTREAMNAME LIKE '%usage%'
    GROUP BY ZSTREAMNAME;
    SELECT '--- sample usage ---';
    SELECT ZVALUESTRING, ZSOURCE,
           datetime(ZSTARTDATE + 978307200, 'unixepoch', 'localtime'),
           datetime(ZENDDATE + 978307200, 'unixepoch', 'localtime')
    FROM ZOBJECT WHERE ZSTREAMNAME = '/app/usage'
    ORDER BY ZSTARTDATE DESC LIMIT 10;
    SELECT '--- usage by source ---';
    SELECT ZSOURCE, COUNT(*) FROM ZOBJECT
    WHERE ZSTREAMNAME = '/app/usage' GROUP BY ZSOURCE;
    """
    let process = Process()
    process.executableURL = URL(fileURLWithPath: "/usr/bin/sqlite3")
    process.arguments = ["-readonly", "-separator", " | ", dbPath, query]
    let pipe = Pipe(); process.standardOutput = pipe
    let errPipe = Pipe(); process.standardError = errPipe
    try? process.run(); process.waitUntilExit()
    let out = String(data: pipe.fileHandleForReading.readDataToEndOfFile(),
                     encoding: .utf8) ?? ""
    let err = String(data: errPipe.fileHandleForReading.readDataToEndOfFile(),
                     encoding: .utf8) ?? ""
    if out.isEmpty {
        print("iOSデバイスの記録が見つかりません。")
        print("・iPhone/iPadでスクリーンタイム「デバイス間で共有」がオンか")
        print("・このアプリにフルディスクアクセスがあるか")
        if !err.isEmpty { print("エラー: \(err)") }
    } else {
        print("デバイスID | 区間数 | 最新")
        print(out)
    }
case "ios-devices":
    // Biome sync.dbからデバイス名を探す
    let syncPath = home.appendingPathComponent("Library/Biome/sync/sync.db").path
    let process = Process()
    process.executableURL = URL(fileURLWithPath: "/usr/bin/sqlite3")
    process.arguments = ["-readonly", "-separator", " | ", syncPath,
        "SELECT device_identifier, name, model, me FROM DevicePeer;"]
    let pipe = Pipe(); process.standardOutput = pipe
    let errPipe = Pipe(); process.standardError = errPipe
    try? process.run(); process.waitUntilExit()
    print(String(data: pipe.fileHandleForReading.readDataToEndOfFile(),
                 encoding: .utf8) ?? "")
    let err = String(data: errPipe.fileHandleForReading.readDataToEndOfFile(),
                     encoding: .utf8) ?? ""
    if !err.isEmpty { print("エラー: \(err)") }
    let remoteDir = home.appendingPathComponent(
        "Library/Biome/streams/restricted/App.InFocus/remote")
    if let dirs = try? FileManager.default.contentsOfDirectory(
        at: remoteDir, includingPropertiesForKeys: nil) {
        let fmt = DateFormatter(); fmt.dateFormat = "MM/dd HH:mm"
        for dir in dirs.sorted(by: { $0.lastPathComponent < $1.lastPathComponent }) {
            var events: [FocusEvent] = []
            if let files = try? FileManager.default.contentsOfDirectory(
                at: dir, includingPropertiesForKeys: nil) {
                for file in files {
                    if let data = try? Data(contentsOf: file) {
                        events.append(contentsOf: parseSEGB(data))
                    }
                }
            }
            events.sort { $0.time > $1.time }
            let recent = events.prefix(5).map {
                "\(fmt.string(from: Date(timeIntervalSince1970: $0.time))) \($0.bundle)"
            }.joined(separator: ", ")
            var counts: [String: Int] = [:]
            for e in events { counts[e.bundle, default: 0] += 1 }
            let top = counts.sorted { $0.value > $1.value }.prefix(8)
                .map { "\($0.key):\($0.value)" }.joined(separator: ", ")
            print("\(dir.lastPathComponent) 区間イベント\(events.count)件")
            print("  よく使う: \(top)")
            print("  最新: \(recent)")
        }
    }
case "ios-rename":
    print("更新: \(renameIOSDevices()) 件")
case "ios-import":
    print("取り込み: \(importIOSBiome()) 件")
    print("送信済み: \(flush()) 件")
case "flush-burst":
    // 1000件ずつ一気に送る
    var total = 0
    while true {
        let sent = flush()
        total += sent
        print("送信済み累計: \(total) 件")
        if sent == 0 {
            print("上限のため60秒待機します")
            Thread.sleep(forTimeInterval: 60)
        }
    }
case "flush":
    print("送信済み: \(flush()) 件")
case "setup-permissions":
    setupPermissions()
default:
    let app = NSApplication.shared
    let delegate = AppDelegate()
    app.delegate = delegate
    app.setActivationPolicy(.accessory)
    app.run()
}
