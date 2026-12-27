import AppKit
import ApplicationServices
import Foundation
import ServiceManagement
import CryptoKit

// フルディスクアクセス権限が必要。
func importIOS() -> Int {
    let dbPath = home.appendingPathComponent(
        "Library/Application Support/Knowledge/knowledgeC.db").path
    guard FileManager.default.fileExists(atPath: dbPath) else { return 0 }
    let stateURL = dataDir.appendingPathComponent("ios-import-state.json")
    var lastEnd = 0.0
    if let data = try? Data(contentsOf: stateURL),
       let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
        lastEnd = obj["last_end"] as? Double ?? 0
    }
    // ライブDBをコピーして読む
    let tmpDir = FileManager.default.temporaryDirectory
        .appendingPathComponent("aul-ios-\(ProcessInfo.processInfo.processIdentifier)")
    try? FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: tmpDir) }
    let copied = tmpDir.appendingPathComponent("knowledgeC.db")
    do {
        try FileManager.default.copyItem(atPath: dbPath, toPath: copied.path)
        for suffix in ["-wal", "-shm"] {
            if FileManager.default.fileExists(atPath: dbPath + suffix) {
                try? FileManager.default.copyItem(
                    atPath: dbPath + suffix, toPath: copied.path + suffix)
            }
        }
    } catch {
        NSLog("ios import: copy failed (full disk access?) \(error)")
        return 0
    }
    let cocoaSince = lastEnd - 978307200
    let query = """
    SELECT o.ZVALUESTRING, o.ZSTARTDATE, o.ZENDDATE, s.ZDEVICEID
    FROM ZOBJECT o LEFT JOIN ZSOURCE s ON o.ZSOURCE = s.Z_PK
    WHERE o.ZSTREAMNAME IN ('/app/usage', '/app/inFocus')
      AND o.ZENDDATE > \(cocoaSince)
      AND s.ZDEVICEID IS NOT NULL
    ORDER BY o.ZSTARTDATE;
    """
    let process = Process()
    process.executableURL = URL(fileURLWithPath: "/usr/bin/sqlite3")
    process.arguments = ["-readonly", "-separator", "\t", copied.path, query]
    let pipe = Pipe()
    process.standardOutput = pipe
    process.standardError = Pipe()
    do { try process.run() } catch { return 0 }
    let output = pipe.fileHandleForReading.readDataToEndOfFile()
    process.waitUntilExit()
    guard process.terminationStatus == 0,
          let text = String(data: output, encoding: .utf8) else { return 0 }
    let iso = ISO8601DateFormatter()
    var count = 0
    var maxEnd = lastEnd
    for line in text.split(separator: "\n") {
        let parts = line.split(separator: "\t", omittingEmptySubsequences: false)
        guard parts.count >= 3,
              let startCocoa = Double(parts[1]),
              let endCocoa = Double(parts[2]),
              endCocoa > startCocoa else { continue }
        let app = String(parts[0])
        if app.isEmpty { continue }
        let deviceId = parts.count > 3 ? String(parts[3]) : ""
        let device = deviceId.isEmpty ? "iphone" : "ios-\(deviceId.prefix(8))"
        let start = startCocoa + 978307200
        let end = endCocoa + 978307200
        maxEnd = max(maxEnd, end)
        let sid = sha256Hex("\(device)|\(app)|\(Int(start))|\(Int(end))")
        let desc = [
            "device=\(device)", "app=\(app)", "app_id=\(app)",
            "source=ios-knowledgec", "segment_id=\(sid)",
        ].joined(separator: "\n")
        appendQueue([
            "summary": app,
            "description": desc,
            "start": ["dateTime": iso.string(from: Date(timeIntervalSince1970: start))],
            "end": ["dateTime": iso.string(from: Date(timeIntervalSince1970: end))],
            "extendedProperties": ["private": [
                "device": device, "app_id": app,
                "source": "ios-knowledgec", "segment_id": sid]],
        ])
        count += 1
    }
    if maxEnd > lastEnd {
        try? FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
        if let data = try? JSONSerialization.data(
            withJSONObject: ["last_end": maxEnd]) {
            try? data.write(to: stateURL)
        }
    }
    return count
}

// MARK: - Biome SEGB読み取り（iOS取り込み）
// ~/Library/Biome/streams/restricted/App.InFocus/remote/<deviceUUID>/*
// SEGB v1/v2 + protobuf(field3=foreground, field4=CFAbsoluteTime, field6=bundleID)
struct FocusEvent { var bundle: String; var foreground: Bool; var time: Double }

func readUInt32LE(_ data: Data, _ offset: Int) -> UInt32 {
    guard offset + 4 <= data.count else { return 0 }
    return data.withUnsafeBytes {
        UInt32(littleEndian: $0.loadUnaligned(fromByteOffset: offset, as: UInt32.self))
    }
}
func readDoubleLE(_ data: Data, _ offset: Int) -> Double {
    guard offset + 8 <= data.count else { return 0 }
    let bits = data.withUnsafeBytes {
        UInt64(littleEndian: $0.loadUnaligned(fromByteOffset: offset, as: UInt64.self))
    }
    return Double(bitPattern: bits)
}

func parseProtobuf(_ payload: Data) -> FocusEvent? {
    var index = 0
    var bundle = ""
    var foreground = false
    var time = 0.0
    func varint() -> UInt64 {
        var result: UInt64 = 0
        var shift: UInt64 = 0
        while index < payload.count {
            let byte = payload[index]; index += 1
            result |= UInt64(byte & 0x7f) << shift
            if byte & 0x80 == 0 { break }
            shift += 7
            if shift > 63 { break }
        }
        return result
    }
    while index < payload.count {
        let key = varint()
        let field = key >> 3
        let wire = key & 7
        switch wire {
        case 0:
            let value = varint()
            if field == 3 { foreground = value != 0 }
        case 1:
            if index + 8 <= payload.count {
                let value = readDoubleLE(payload, index)
                if field == 4 { time = value }
                index += 8
            } else { return nil }
        case 2:
            let length = Int(varint())
            guard index + length <= payload.count else { return nil }
            if field == 6 {
                bundle = String(data: payload.subdata(in: index..<(index + length)),
                                encoding: .utf8) ?? ""
            }
            index += length
        case 5:
            index += 4
        default:
            return nil
        }
    }
    if bundle.isEmpty || time == 0 { return nil }
    return FocusEvent(bundle: bundle, foreground: foreground, time: time + 978307200)
}

func parseSEGB(_ data: Data) -> [FocusEvent] {
    var events: [FocusEvent] = []
    guard data.count > 56 else { return events }
    let magicStart = String(data: data.subdata(in: 0..<4), encoding: .ascii)
    if magicStart == "SEGB" {
        // v2: trailer at end
        let count = Int(readUInt32LE(data, 4))
        let trailerStart = data.count - count * 16
        guard count > 0, trailerStart >= 32 else { return events }
        var entries: [(end: Int, state: Int)] = []
        for i in 0..<count {
            let base = trailerStart + i * 16
            entries.append((Int(readUInt32LE(data, base)),
                            Int(readUInt32LE(data, base + 4))))
        }
        entries.sort { $0.end < $1.end }
        var offset = 32
        for entry in entries {
            let recordEnd = 32 + entry.end
            guard recordEnd <= trailerStart, offset + 8 <= recordEnd else { break }
            if entry.state == 1 {
                let payload = data.subdata(in: (offset + 8)..<recordEnd)
                if let event = parseProtobuf(payload) { events.append(event) }
            }
            offset = (recordEnd + 3) / 4 * 4
        }
    } else {
        // v1: 56byte header, records 32byte header + payload, 8byte align
        let endOfData = Int(readUInt32LE(data, 0))
        var offset = 56
        while offset + 32 <= min(endOfData, data.count) {
            let length = Int(readUInt32LE(data, offset))
            let state = Int(readUInt32LE(data, offset + 4))
            guard length >= 0, offset + 32 + length <= data.count else { break }
            if state == 1 {
                let payload = data.subdata(in: (offset + 32)..<(offset + 32 + length))
                if let event = parseProtobuf(payload) { events.append(event) }
            }
            offset = (offset + 32 + length + 7) / 8 * 8
        }
    }
    return events
}

func importIOSBiome() -> Int {
    let remoteDir = home.appendingPathComponent(
        "Library/Biome/streams/restricted/App.InFocus/remote")
    guard let devices = try? FileManager.default.contentsOfDirectory(
        at: remoteDir, includingPropertiesForKeys: nil) else { return 0 }
    let stateURL = dataDir.appendingPathComponent("ios-import-state.json")
    var lastEnd = 0.0
    if let data = try? Data(contentsOf: stateURL),
       let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
        lastEnd = obj["last_end"] as? Double ?? 0
    }
    let iso = ISO8601DateFormatter()
    var count = 0
    var maxEnd = lastEnd
    // sync.db DevicePeerからiCloud登録名を引く
    var nameById: [String: String] = [:]
    let syncPath = home.appendingPathComponent("Library/Biome/sync/sync.db").path
    let proc = Process()
    proc.executableURL = URL(fileURLWithPath: "/usr/bin/sqlite3")
    proc.arguments = ["-readonly", "-separator", "\t", syncPath,
        "SELECT device_identifier, name, model FROM DevicePeer;"]
    let pipe = Pipe(); proc.standardOutput = pipe
    if (try? proc.run()) != nil {
        proc.waitUntilExit()
        let out = String(data: pipe.fileHandleForReading.readDataToEndOfFile(),
                         encoding: .utf8) ?? ""
        for line in out.split(separator: "\n") {
            let parts = line.split(separator: "\t", omittingEmptySubsequences: false)
            if parts.count >= 2, !parts[1].isEmpty {
                nameById[String(parts[0]).uppercased()] = String(parts[1])
            }
        }
    }
    // 既定の対応（2026-12-27特定）
    nameById["EED3BDEB-50D6-4CDC-B544-CFACA869A79F"] = "iPhone 12 Pro"
    nameById["3736F5B1-69CB-4851-9108-E3BBFE99F360"] = "iPad Pro M2"
    nameById["BF1D4FA2-61B1-406D-AA74-2D91A184F829"] = "iPhone SE3"
    nameById["3A2B52A1-1C71-425F-A882-79A96B1CBD10"] = "Apple Watch"
    let namesURL = dataDir.appendingPathComponent("device-names.json")
    if let data = try? Data(contentsOf: namesURL),
       let obj = try? JSONSerialization.jsonObject(with: data) as? [String: String] {
        for (k, v) in obj { nameById[k.uppercased()] = v }
    }
    for deviceDir in devices {
        let uuid = deviceDir.lastPathComponent.uppercased()
        let device = nameById[uuid]
            ?? "ios-" + deviceDir.lastPathComponent.prefix(8).lowercased()
        guard let files = try? FileManager.default.contentsOfDirectory(
            at: deviceDir, includingPropertiesForKeys: nil) else { continue }
        var events: [FocusEvent] = []
        for file in files {
            if let data = try? Data(contentsOf: file) {
                events.append(contentsOf: parseSEGB(data))
            }
        }
        events.sort { $0.time < $1.time }
        var open: FocusEvent?
        for event in events {
            if event.foreground {
                if let prev = open, prev.bundle != event.bundle {
                    count += emitIOSSegment(prev, end: event.time, device: device,
                                            iso: iso, after: lastEnd)
                    maxEnd = max(maxEnd, event.time)
                }
                open = event
            } else if let prev = open, prev.bundle == event.bundle {
                count += emitIOSSegment(prev, end: event.time, device: device,
                                        iso: iso, after: lastEnd)
                maxEnd = max(maxEnd, event.time)
                open = nil
            }
        }
    }
    if maxEnd > lastEnd {
        try? FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
        if let data = try? JSONSerialization.data(withJSONObject: ["last_end": maxEnd]) {
            try? data.write(to: stateURL)
        }
    }
    return count
}

func emitIOSSegment(_ startEvent: FocusEvent, end: Double, device: String,
                    iso: ISO8601DateFormatter, after: Double) -> Int {
    let start = startEvent.time
    guard end > start, end > after, end - start < 86400 else { return 0 }
    let app = startEvent.bundle
    let sid = sha256Hex("\(device)|\(app)|\(Int(start))|\(Int(end))")
    let desc = [
        "device=\(device)", "app=\(app)", "app_id=\(app)",
        "source=ios-biome", "segment_id=\(sid)",
    ].joined(separator: "\n")
    appendQueue([
        "summary": app,
        "description": desc,
        "start": ["dateTime": iso.string(from: Date(timeIntervalSince1970: start))],
        "end": ["dateTime": iso.string(from: Date(timeIntervalSince1970: end))],
        "extendedProperties": ["private": [
            "device": device, "app_id": app,
            "source": "ios-biome", "segment_id": sid]],
    ])
    return 1
}

func renameIOSDevices() -> Int {
    let config = jsonFile(configDir.appendingPathComponent("config.json"))
    guard let calendarId = config["calendar_id"] as? String,
          let token = accessToken(config: config) else { return 0 }
    let encoded = calendarId.addingPercentEncoding(
        withAllowedCharacters: .alphanumerics) ?? calendarId
    let mapping = [
        "ios-eed3bdeb": "iPhone 12 Pro",
        "ios-3736f5b1": "iPad Pro M2",
        "ios-bf1d4fa2": "iPhone SE3",
        "ios-3a2b52a1": "Apple Watch",
    ]
    var updated = 0
    for (old, new) in mapping {
        print("\(old) -> \(new) を更新中")
        var pageToken = ""
        repeat {
            var urlString = "https://www.googleapis.com/calendar/v3/calendars/\(encoded)/events"
                + "?privateExtendedProperty=device%3D\(old)&maxResults=2500&singleEvents=true"
            if !pageToken.isEmpty { urlString += "&pageToken=\(pageToken)" }
            let (status, data) = httpJSON(URL(string: urlString)!, method: "GET",
                body: nil, headers: ["Authorization": "Bearer \(token)"])
            guard status == 200,
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let items = obj["items"] as? [[String: Any]] else { break }
            pageToken = obj["nextPageToken"] as? String ?? ""
            for item in items {
                guard let eventId = item["id"] as? String else { continue }
                var desc = item["description"] as? String ?? ""
                desc = desc.replacingOccurrences(of: "device=\(old)",
                                                 with: "device=\(new)")
                var ext = (item["extendedProperties"] as? [String: Any]) ?? [:]
                var priv = (ext["private"] as? [String: String]) ?? [:]
                priv["device"] = new
                ext["private"] = priv
                let patch: [String: Any] = ["description": desc,
                                            "extendedProperties": ext]
                let body = try? JSONSerialization.data(withJSONObject: patch)
                let patchURL = URL(string:
                    "https://www.googleapis.com/calendar/v3/calendars/\(encoded)/events/\(eventId)")!
                let (patchStatus, _) = httpJSON(patchURL, method: "PATCH", body: body,
                    headers: ["Authorization": "Bearer \(token)",
                              "Content-Type": "application/json"])
                if patchStatus == 200 {
                    updated += 1
                    if updated % 50 == 0 { print("更新中: \(updated) 件") }
                }
                if patchStatus == 403 || patchStatus == 429 { return updated }
            }
        } while !pageToken.isEmpty
    }
    return updated
}

// MARK: - メニューバー

final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    var statusItem: NSStatusItem!
    var segmenter: Segmenter!
    var timer: Timer?
    var lastFlush = Date()
    var flushInterval: Double = 1
    var lastIOSImport = Date(timeIntervalSince1970: 0)
    var isFlushing = false
    let defaults = UserDefaults.standard

    var paused: Bool {
        get { defaults.bool(forKey: "paused") }
        set { defaults.set(newValue, forKey: "paused") }
    }
    var recordURL: Bool {
        get { defaults.object(forKey: "recordURL") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "recordURL") }
    }
    var recordTitle: Bool {
        get { defaults.object(forKey: "recordTitle") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "recordTitle") }
    }
    var excludePrivate: Bool {
        get { defaults.object(forKey: "excludePrivate") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "excludePrivate") }
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        let config = jsonFile(configDir.appendingPathComponent("config.json"))
        segmenter = Segmenter(device: config["device_name"] as? String ?? "mac")
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        updateIcon()
        let menu = NSMenu()
        menu.delegate = self
        statusItem.menu = menu
        scheduleTimer(interval: 5)
        let center = NSWorkspace.shared.notificationCenter
        center.addObserver(self, selector: #selector(willSleep),
                           name: NSWorkspace.willSleepNotification, object: nil)
        center.addObserver(self, selector: #selector(didWake),
                           name: NSWorkspace.didWakeNotification, object: nil)
        center.addObserver(self, selector: #selector(appActivated),
                           name: NSWorkspace.didActivateApplicationNotification,
                           object: nil)
        DistributedNotificationCenter.default().addObserver(
            self, selector: #selector(screenLocked),
            name: Notification.Name("com.apple.screenIsLocked"), object: nil)
        DistributedNotificationCenter.default().addObserver(
            self, selector: #selector(screenUnlocked),
            name: Notification.Name("com.apple.screenIsUnlocked"), object: nil)
    }

    @objc func willSleep() {
        if let closed = segmenter.close(end: Date(), lockState: "sleep") {
            appendQueue(closed)
        }
        flushAsync()
    }

    @objc func appActivated() {
        // アプリ切り替えを即時検知する
        tick()
    }

    @objc func didWake() {
        // 復帰直後のサンプルで新しい区間を開始する
        tick()
    }

    @objc func screenLocked() {
        if let closed = segmenter.close(end: Date(), lockState: "locked") {
            appendQueue(closed)
        }
    }

    @objc func screenUnlocked() {
        tick()
    }

    func updateIcon() {
        statusItem.button?.title = paused ? "◎" : "◉"
    }

    var timerInterval: Double = 5
    func scheduleTimer(interval: Double) {
        timerInterval = interval
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            self?.tick()
        }
        timer?.tolerance = interval >= 5 ? 2 : 0.2
    }

    func tick() {
        // 記録は5秒間隔固定。送信間隔だけキュー件数で変える。
        if Date().timeIntervalSince(lastIOSImport) >= 900 {
            lastIOSImport = Date()
            DispatchQueue.global(qos: .utility).async { _ = importIOSBiome() }
        }
        if paused { return }
        if let cur = segmenter.current, Date().timeIntervalSince(cur.start) >= 300 {
            if let closed = segmenter.close(end: Date()) { appendQueue(closed) }
        }
        var sample = takeSample()
        if sample.app == "loginwindow" || sample.appId == "com.apple.loginwindow" {
            if let closed = segmenter.close(end: Date(), lockState: "locked") {
                appendQueue(closed)
            }
            return
        }
        if excludePrivate {
            let markers = ["Private Browsing", "Incognito", "シークレット", "プライベート"]
            if markers.contains(where: { sample.title.contains($0) }) {
                if let closed = segmenter.close(end: Date(), lockState: "private") {
                    appendQueue(closed)
                }
                return
            }
        }
        if !recordURL { sample.url = ""; sample.domain = ""; sample.path = "" }
        if !recordTitle { sample.title = "" }
        if let closed = segmenter.sample(sample, now: Date()) {
            appendQueue(closed)
        }
        let queued = queueCount()
        let desiredInterval: Double = queued > 1000 ? 1 : queued > 100 ? 30 : 900
        if flushInterval < desiredInterval { flushInterval = desiredInterval }
        if queued > 0 && Date().timeIntervalSince(lastFlush) >= flushInterval {
            flushAsync()
        }
    }

    func queueCount() -> Int {
        // 送信判定用は概算でよい。ファイルサイズから推定し、全読みを避ける。
        let size = (try? FileManager.default.attributesOfItem(atPath: queueURL.path)[.size] as? Int) ?? 0
        return size / 400
    }

    func menuWillOpen(_ menu: NSMenu) {
        menu.removeAllItems()
        let status = NSMenuItem(title: isFlushing ? "送信中…" : (paused ? "記録停止中" : "記録中"), action: nil, keyEquivalent: "")
        status.isEnabled = false
        menu.addItem(status)
        let queue = NSMenuItem(title: "未送信キュー: \(queueCount()) 件", action: nil, keyEquivalent: "")
        queue.isEnabled = false
        menu.addItem(queue)
        menu.addItem(.separator())
        menu.addItem(item(paused ? "記録を再開" : "記録を一時停止", #selector(togglePause)))
        menu.addItem(item("今すぐ送信", #selector(flushNow)))
        menu.addItem(item("iOS分を取り込む", #selector(importIOSNow)))
        menu.addItem(.separator())
        let autostart = item("ログイン時に自動起動", #selector(toggleAutostart))
        autostart.state = SMAppService.mainApp.status == .enabled ? .on : .off
        menu.addItem(autostart)
        let urlItem = item("URLを記録", #selector(toggleURL))
        urlItem.state = recordURL ? .on : .off
        menu.addItem(urlItem)
        let titleItem = item("ウィンドウタイトルを記録", #selector(toggleTitle))
        titleItem.state = recordTitle ? .on : .off
        menu.addItem(titleItem)
        let privateItem = item("プライベートブラウズを除外", #selector(togglePrivate))
        privateItem.state = excludePrivate ? .on : .off
        menu.addItem(privateItem)
        menu.addItem(.separator())
        menu.addItem(item("ダッシュボードを開く", #selector(openDashboard)))
        menu.addItem(item("権限を確認", #selector(checkPermissions)))
        menu.addItem(.separator())
        menu.addItem(item("終了", #selector(quit), key: "q"))
    }

    func item(_ title: String, _ action: Selector, key: String = "") -> NSMenuItem {
        let menuItem = NSMenuItem(title: title, action: action, keyEquivalent: key)
        menuItem.target = self
        return menuItem
    }

    @objc func togglePause() {
        if !paused, let closed = segmenter.close(end: Date()) {
            appendQueue(closed)
        }
        paused.toggle()
        updateIcon()
    }

    @objc func flushNow() { flushAsync() }

    @objc func importIOSNow() {
        DispatchQueue.global(qos: .utility).async { [weak self] in
            _ = importIOSBiome()
            DispatchQueue.main.async { self?.flushAsync() }
        }
    }

    func flushAsync() {
        if isFlushing { return }
        isFlushing = true
        lastFlush = Date()
        statusItem.button?.title = "◌"
        DispatchQueue.global(qos: .utility).async { [weak self] in
            let sent = flush()
            DispatchQueue.main.async {
                if sent == 0 {
                    self?.flushInterval = min((self?.flushInterval ?? 1) * 2, 300)
                } else {
                    self?.flushInterval = 1
                }
                self?.isFlushing = false
                self?.updateIcon()
            }
        }
    }

    @objc func toggleAutostart() {
        do {
            if SMAppService.mainApp.status == .enabled {
                try SMAppService.mainApp.unregister()
            } else {
                try SMAppService.mainApp.register()
            }
        } catch {
            NSLog("autostart toggle failed: \(error)")
        }
    }

    @objc func toggleURL() { recordURL.toggle() }
    @objc func toggleTitle() { recordTitle.toggle() }
    @objc func togglePrivate() { excludePrivate.toggle() }

    @objc func openDashboard() {
        NSWorkspace.shared.open(URL(string: "https://now-dashboard.sato-t-5970.workers.dev/usage")!)
    }

    @objc func checkPermissions() { setupPermissions() }

    @objc func quit() {
        if let closed = segmenter.close(end: Date()) {
            appendQueue(closed)
        }
        flush()
        NSApp.terminate(nil)
    }
}

// MARK: - コマンド
