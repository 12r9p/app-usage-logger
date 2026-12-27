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
