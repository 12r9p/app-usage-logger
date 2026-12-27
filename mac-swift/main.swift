import AppKit
import ApplicationServices
import Foundation
import ServiceManagement
import CryptoKit

// app-usage-logger (Swift版)
// アプリバンドルとして動くため、アクセシビリティ/フルディスクアクセスの許可が
// このアプリ自体に付き、launchd経由でも安定する。

let home = FileManager.default.homeDirectoryForCurrentUser
let configDir = home.appendingPathComponent(".config/app-usage-logger")
let dataDir = home.appendingPathComponent(".local/share/app-usage-logger")
let queueURL = dataDir.appendingPathComponent("queue.jsonl")
let source = "app-usage-logger-mac"

struct Sample {
    var app: String
    var appId: String
    var pid: Int32
    var bundlePath: String
    var title: String
    var bounds: [Int]
    var domain: String
    var path: String
    var url: String
    var idle: Double
    var focus: String
    var power: String
    var battery: String
}

func shell(_ path: String, _ args: [String]) -> String {
    let process = Process()
    process.executableURL = URL(fileURLWithPath: path)
    process.arguments = args
    let pipe = Pipe()
    process.standardOutput = pipe
    process.standardError = Pipe()
    do { try process.run() } catch { return "" }
    process.waitUntilExit()
    let data = pipe.fileHandleForReading.readDataToEndOfFile()
    return String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
}

func axString(_ element: AXUIElement, _ attribute: String) -> String {
    var value: CFTypeRef?
    guard AXUIElementCopyAttributeValue(element, attribute as CFString, &value) == .success else { return "" }
    return value as? String ?? ""
}

func frontWindow(_ pid: pid_t) -> (title: String, bounds: [Int]) {
    let appElement = AXUIElementCreateApplication(pid)
    var windowRef: CFTypeRef?
    guard AXUIElementCopyAttributeValue(appElement, kAXFocusedWindowAttribute as CFString, &windowRef) == .success,
          let window = windowRef else { return ("", []) }
    let element = window as! AXUIElement
    let title = axString(element, kAXTitleAttribute)
    var position = CGPoint.zero
    var size = CGSize.zero
    var posRef: CFTypeRef?
    var sizeRef: CFTypeRef?
    if AXUIElementCopyAttributeValue(element, kAXPositionAttribute as CFString, &posRef) == .success,
       let posValue = posRef {
        AXValueGetValue(posValue as! AXValue, .cgPoint, &position)
    }
    if AXUIElementCopyAttributeValue(element, kAXSizeAttribute as CFString, &sizeRef) == .success,
       let sizeValue = sizeRef {
        AXValueGetValue(sizeValue as! AXValue, .cgSize, &size)
    }
    let bounds = [Int(position.x), Int(position.y), Int(size.width), Int(size.height)]
    return (title, bounds[2] > 0 ? bounds : [])
}

let browsers: [String: String] = [
    "safari": "tell application \"Safari\" to get URL of current tab of front window",
    "google chrome": "tell application \"Google Chrome\" to get URL of active tab of front window",
    "arc": "tell application \"Arc\" to get URL of active tab of front window",
    "brave browser": "tell application \"Brave Browser\" to get URL of active tab of front window",
    "microsoft edge": "tell application \"Microsoft Edge\" to get URL of active tab of front window",
    "yab": "tell application \"Yab\" to get URL of active tab of front window",
]

let titleDomains: [(String, String)] = [
    (" - YouTube", "youtube.com"), ("YouTube", "youtube.com"),
    (" / X", "x.com"), ("Instagram", "instagram.com"),
    ("GitHub", "github.com"),
]

let sensitiveParams: Set<String> = ["token", "access_token", "refresh_token", "api_key", "apikey",
                                    "key", "secret", "password", "code", "auth", "session"]

func redact(_ urlString: String) -> String {
    guard var components = URLComponents(string: urlString) else { return urlString }
    if let items = components.queryItems {
        components.queryItems = items.map {
            sensitiveParams.contains($0.name.lowercased())
                ? URLQueryItem(name: $0.name, value: "REDACTED") : $0
        }
    }
    return components.string ?? urlString
}

func pathClass(domain: String, path: String) -> String {
    let parts = path.split(separator: "/").map(String.init)
    guard let first = parts.first else { return "" }
    if (domain == "x.com" || domain == "twitter.com") && first == "i" && parts.count > 1 {
        return "i/" + parts[1]
    }
    return first
}

func browserInfo(app: String, title: String) -> (domain: String, path: String, url: String) {
    guard let script = browsers[app.lowercased()] else { return ("", "", "") }
    let raw = shell("/usr/bin/osascript", ["-e", script])
    if let url = URL(string: raw), let host = url.host {
        let domain = host.lowercased().replacingOccurrences(of: "www.", with: "", options: .anchored)
        return (domain, pathClass(domain: domain, path: url.path), redact(raw))
    }
    for (suffix, domain) in titleDomains where title == suffix || title.hasSuffix(suffix) {
        return (domain, "", "")
    }
    return ("", "", "")
}

let focusNames: [String: String] = [
    "com.apple.focus.work": "仕事",
    "com.apple.focus.personal-time": "パーソナル",
    "com.apple.focus.sleep-mode": "睡眠",
    "com.apple.donotdisturb.mode.default": "おやすみモード",
    "com.apple.focus.driving": "運転",
    "com.apple.focus.fitness": "フィットネス",
    "com.apple.focus.gaming": "ゲーム",
    "com.apple.focus.mindfulness": "マインドフルネス",
    "com.apple.focus.reading": "読書",
]

func focusMode() -> String {
    let url = home.appendingPathComponent("Library/DoNotDisturb/DB/Assertions.json")
    guard let data = try? Data(contentsOf: url),
          let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let records = ((json["data"] as? [[String: Any]])?.first?["storeAssertionRecords"] as? [[String: Any]])
    else { return "" }
    guard let last = records.last else { return "off" }
    let details = last["assertionDetails"] as? [String: Any]
    var modeId = details?["assertionModeIdentifier"] as? String ?? ""
    if modeId.isEmpty, let text = String(data: (try? JSONSerialization.data(withJSONObject: last)) ?? Data(), encoding: .utf8),
       let range = text.range(of: #"com\.apple\.(focus|donotdisturb)[\w.-]*"#, options: .regularExpression) {
        modeId = String(text[range])
    }
    return focusNames[modeId] ?? (modeId.isEmpty ? "on" : modeId)
}

func powerState() -> (String, String) {
    let raw = shell("/usr/bin/pmset", ["-g", "batt"])
    let source = raw.contains("AC Power") ? "ac" : (raw.contains("Battery Power") ? "battery" : "")
    var percent = ""
    if let range = raw.range(of: #"\d+%"#, options: .regularExpression) {
        percent = String(raw[range])
    }
    return (source, percent)
}

private var cachedPower: (at: Date, value: (String, String))?
private var cachedFocus: (at: Date, value: String)?
private var cachedURL: (at: Date, app: String, title: String, value: (String, String, String))?

func takeSample() -> Sample {
    let front = NSWorkspace.shared.frontmostApplication
    let app = front?.localizedName ?? "Unknown"
    let pid = front?.processIdentifier ?? 0
    let (title, bounds) = pid > 0 ? frontWindow(pid) : ("", [])
    let now = Date()
    let domain: String, path: String, url: String
    if let cached = cachedURL, cached.app == app, cached.title == title,
       now.timeIntervalSince(cached.at) < 15 {
        (domain, path, url) = cached.value
    } else {
        let value = browserInfo(app: app, title: title)
        cachedURL = (now, app, title, value)
        (domain, path, url) = value
    }
    let power: String, battery: String
    if let cached = cachedPower, now.timeIntervalSince(cached.at) < 60 {
        (power, battery) = cached.value
    } else {
        let value = powerState()
        cachedPower = (now, value)
        (power, battery) = value
    }
    let focus: String
    if let cached = cachedFocus, now.timeIntervalSince(cached.at) < 15 {
        focus = cached.value
    } else {
        focus = focusMode()
        cachedFocus = (now, focus)
    }
    return Sample(
        app: app,
        appId: front?.bundleIdentifier ?? "",
        pid: pid,
        bundlePath: front?.bundleURL?.path ?? "",
        title: title,
        bounds: bounds,
        domain: domain,
        path: path,
        url: url,
        idle: CGEventSource.secondsSinceLastEventType(.combinedSessionState, eventType: CGEventType(rawValue: UInt32.max)!),
        focus: focus,
        power: power,
        battery: battery
    )
}

// MARK: - 区間とカレンダー書き込み

func sha256Hex(_ text: String) -> String {
    SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
}

func eventId(segmentId: String) -> String {
    // Google CalendarのイベントIDはbase32hex（a-v, 0-9）。ハッシュの先頭を変換する。
    let hex = sha256Hex(segmentId)
    let alphabet = Array("0123456789abcdefghijklmnopqrstuv")
    var result = ""
    var buffer = 0; var bits = 0
    for char in hex.prefix(52) {
        guard let value = Int(String(char), radix: 16) else { continue }
        buffer = (buffer << 4) | value; bits += 4
        while bits >= 5 {
            bits -= 5
            result.append(alphabet[(buffer >> bits) & 31])
        }
    }
    return result
}

final class Segmenter {
    var device: String
    var current: (key: String, start: Date, sample: Sample, titleChanges: Int, maxIdle: Int)?

    init(device: String) { self.device = device }

    func sample(_ s: Sample, now: Date) -> [String: Any]? {
        let key = [s.app, s.appId, s.domain, s.path, s.idle >= 120 ? "idle" : "active"].joined(separator: "\0")
        var closed: [String: Any]?
        if let cur = current, cur.key != key {
            closed = close(end: now)
        }
        if current == nil {
            current = (key, now, s, 0, max(0, Int(s.idle)))
        } else {
            if !s.title.isEmpty && s.title != current!.sample.title {
                if !current!.sample.title.isEmpty { current!.titleChanges += 1 }
                current!.sample.title = s.title
            }
            if !s.url.isEmpty { current!.sample.url = s.url }
            current!.sample.bounds = s.bounds
            current!.sample.focus = s.focus
            current!.sample.power = s.power
            current!.sample.battery = s.battery
            current!.maxIdle = max(current!.maxIdle, max(0, Int(s.idle)))
        }
        return closed
    }

    func close(end: Date, lockState: String = "unknown") -> [String: Any]? {
        guard let cur = current else { return nil }
        current = nil
        guard end.timeIntervalSince(cur.start) >= 1 else { return nil }
        let formatter = ISO8601DateFormatter()
        let startText = formatter.string(from: cur.start)
        let segmentId = sha256Hex([startText, cur.sample.app, cur.sample.appId, cur.sample.domain].joined(separator: "\0"))
        var details: [(String, String)] = [
            ("device", device), ("app", cur.sample.app), ("app_id", cur.sample.appId),
            ("domain", cur.sample.domain), ("path", cur.sample.path), ("url", cur.sample.url),
            ("window_title", cur.sample.title), ("title_changes", String(cur.titleChanges)),
            ("idle_sec", String(cur.maxIdle)), ("lock_state", lockState),
            ("source", source), ("segment_id", segmentId),
            ("pid", String(cur.sample.pid)), ("bundle_path", cur.sample.bundlePath),
            ("focus_mode", cur.sample.focus), ("power_source", cur.sample.power),
            ("tz_offset_min", String(TimeZone.current.secondsFromGMT() / 60)),
            ("screen_w", String(Int(NSScreen.main?.frame.width ?? 0))),
            ("screen_h", String(Int(NSScreen.main?.frame.height ?? 0))),
            ("battery", cur.sample.battery),
        ]
        if cur.sample.bounds.count == 4 {
            details += [("window_x", String(cur.sample.bounds[0])), ("window_y", String(cur.sample.bounds[1])),
                        ("window_w", String(cur.sample.bounds[2])), ("window_h", String(cur.sample.bounds[3]))]
        }
        return [
            "id": eventId(segmentId: segmentId),
            "summary": cur.sample.domain.isEmpty ? cur.sample.app : cur.sample.domain,
            "description": details.map { "\($0.0)=\($0.1)" }.joined(separator: "\n"),
            "start": ["dateTime": startText],
            "end": ["dateTime": formatter.string(from: end)],
            "extendedProperties": ["private": [
                "device": device, "app_id": cur.sample.appId, "domain": cur.sample.domain,
                "path": cur.sample.path, "source": source, "segment_id": segmentId,
                "focus_mode": cur.sample.focus, "battery": cur.sample.battery,
                "idle_sec": String(cur.maxIdle),
            ]],
        ]
    }
}

func appendQueue(_ event: [String: Any]) {
    try? FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)
    guard let data = try? JSONSerialization.data(withJSONObject: event) else { return }
    if let handle = try? FileHandle(forWritingTo: queueURL) {
        handle.seekToEndOfFile()
        handle.write(data); handle.write(Data("\n".utf8))
        try? handle.close()
    } else {
        try? (data + Data("\n".utf8)).write(to: queueURL)
    }
}

func jsonFile(_ url: URL) -> [String: Any] {
    guard let data = try? Data(contentsOf: url),
          let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
    return json
}

func httpJSON(_ url: URL, method: String, body: Data?, headers: [String: String]) -> (Int, Data) {
    var request = URLRequest(url: url)
    request.httpMethod = method
    request.httpBody = body
    for (key, value) in headers { request.setValue(value, forHTTPHeaderField: key) }
    let semaphore = DispatchSemaphore(value: 0)
    var status = 0; var result = Data()
    URLSession.shared.dataTask(with: request) { data, response, _ in
        status = (response as? HTTPURLResponse)?.statusCode ?? 0
        result = data ?? Data()
        semaphore.signal()
    }.resume()
    semaphore.wait()
    return (status, result)
}

func accessToken(config: [String: Any]) -> String? {
    var token = jsonFile(configDir.appendingPathComponent("token.json"))
    if let expires = token["expires_at"] as? Double, expires > Date().timeIntervalSince1970 + 60,
       let access = token["access_token"] as? String { return access }
    guard let refresh = token["refresh_token"] as? String else { return nil }
    let body = ["client_id", "client_secret"].map { "\($0)=\(config[$0] as? String ?? "")" }
        + ["refresh_token=\(refresh)", "grant_type=refresh_token"]
    let (status, data) = httpJSON(URL(string: "https://oauth2.googleapis.com/token")!, method: "POST",
        body: Data(body.joined(separator: "&").utf8),
        headers: ["Content-Type": "application/x-www-form-urlencoded"])
    guard status == 200,
          let fresh = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let access = fresh["access_token"] as? String else { return nil }
    for (key, value) in fresh { token[key] = value }
    token["expires_at"] = Date().timeIntervalSince1970 + (fresh["expires_in"] as? Double ?? 3600)
    if let saved = try? JSONSerialization.data(withJSONObject: token) {
        try? saved.write(to: configDir.appendingPathComponent("token.json"))
    }
    return access
}

@discardableResult
func flush() -> Int {
    let config = jsonFile(configDir.appendingPathComponent("config.json"))
    guard let calendarId = config["calendar_id"] as? String,
          let token = accessToken(config: config),
          let text = try? String(contentsOf: queueURL, encoding: .utf8) else { return 0 }
    var lines = text.split(separator: "\n").map(String.init).filter { !$0.isEmpty }
    let renames = ["ios-eed3bdeb": "iPhone 12 Pro", "ios-3736f5b1": "iPad Pro M2",
                   "ios-bf1d4fa2": "iPhone SE3", "ios-3a2b52a1": "Apple Watch"]
    lines = lines.map { line in
        var result = line
        for (old, new) in renames {
            result = result.replacingOccurrences(of: old, with: new)
        }
        return result
    }
    // 新しい区間を先に送る（start時刻の降順）
    func startKey(_ line: String) -> String {
        guard let range = line.range(of: "\"dateTime\":\"") else { return "" }
        return String(line[range.upperBound...].prefix(25))
    }
    lines.sort { startKey($0) > startKey($1) }
    var remaining: [String] = []
    let encoded = calendarId.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? calendarId
    // 並列送信（同時10件）。上限に当たったら残りを次回へ。
    let lock = NSLock()
    var stop = false
    let group = DispatchGroup()
    let sema = DispatchSemaphore(value: 10)
    for line in lines {
        lock.lock(); let shouldStop = stop; lock.unlock()
        if shouldStop { lock.lock(); remaining.append(line); lock.unlock(); continue }
        sema.wait()
        group.enter()
        DispatchQueue.global(qos: .utility).async {
            defer { sema.signal(); group.leave() }
            lock.lock(); let stopped = stop; lock.unlock()
            if stopped {
                lock.lock(); remaining.append(line); lock.unlock()
                return
            }
            let url = URL(string: "https://www.googleapis.com/calendar/v3/calendars/\(encoded)/events")!
            let (status, _) = httpJSON(url, method: "POST", body: Data(line.utf8),
                headers: ["Authorization": "Bearer \(token)", "Content-Type": "application/json"])
            if status != 200 && status != 409 {
                if status == 400 || status == 404 {
                    // 恒久エラーは隔離して再送ループを防ぐ
                    let dead = dataDir.appendingPathComponent("queue-dead.jsonl")
                    lock.lock()
                    if let h = try? FileHandle(forWritingTo: dead) {
                        h.seekToEndOfFile()
                        h.write(Data((line + "\n").utf8)); try? h.close()
                    } else {
                        try? Data((line + "\n").utf8).write(to: dead)
                    }
                    lock.unlock()
                } else {
                    lock.lock()
                    remaining.append(line)
                    if status == 403 || status == 429 || status >= 500 { stop = true }
                    lock.unlock()
                }
                NSLog("flush error status=%d", status)
            }
        }
    }
    group.wait()
    let keep = remaining
    try? keep.joined(separator: "\n").appending(keep.isEmpty ? "" : "\n")
        .write(to: queueURL, atomically: true, encoding: .utf8)
    return lines.count - (remaining.count)
}



// MARK: - iOSスクリーンタイム取り込み
// iPhoneとMacで「デバイス間で共有」がオンなら、iPhoneの使用区間が
// MacのknowledgeC.dbへ同期される。15分ごとに取り込んでキューへ積む。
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
