import Foundation

enum AppGroup {
    static let identifier = "group.com.partofcosmos.lookout"
    static let broadcastBundleIdentifier = "com.partofcosmos.lookout.broadcast"

    static let frameCapturedNotification = "com.partofcosmos.lookout.frameCaptured"
    static let broadcastStateNotification = "com.partofcosmos.lookout.broadcastState"

    private enum Keys {
        static let activeToken = "lookout.activeToken"
        static let intervalSeconds = "lookout.intervalSeconds"
        static let frameCount = "lookout.frameCount"
        static let uploadedCount = "lookout.uploadedCount"
        static let isBroadcastActive = "lookout.isBroadcastActive"
    }

    static var defaults: UserDefaults {
        UserDefaults(suiteName: identifier) ?? .standard
    }

    static var containerURL: URL {
        if let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: identifier) {
            return url
        }
        return FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    }

    static var framesDirectoryURL: URL {
        let dir = containerURL.appendingPathComponent("frames", isDirectory: true)
        if !FileManager.default.fileExists(atPath: dir.path) {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        return dir
    }

    static var activeToken: String {
        get { defaults.string(forKey: Keys.activeToken) ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: Keys.activeToken) }
    }

    static var intervalSeconds: Int {
        get {
            let stored = defaults.integer(forKey: Keys.intervalSeconds)
            return stored > 0 ? stored : 10
        }
        set {
            defaults.set(max(2, newValue), forKey: Keys.intervalSeconds)
        }
    }

    static var frameCount: Int {
        get { defaults.integer(forKey: Keys.frameCount) }
        set { defaults.set(max(0, newValue), forKey: Keys.frameCount) }
    }

    static var uploadedCount: Int {
        get { defaults.integer(forKey: Keys.uploadedCount) }
        set { defaults.set(max(0, newValue), forKey: Keys.uploadedCount) }
    }

    static var isBroadcastActive: Bool {
        get { defaults.bool(forKey: Keys.isBroadcastActive) }
        set { defaults.set(newValue, forKey: Keys.isBroadcastActive) }
    }

    static func listFrameURLs() -> [URL] {
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: framesDirectoryURL,
            includingPropertiesForKeys: [.creationDateKey],
            options: [.skipsHiddenFiles]
        ) else {
            return []
        }
        return urls
            .filter { $0.pathExtension.lowercased() == "jpg" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    static func clearFrames() {
        for url in listFrameURLs() {
            try? FileManager.default.removeItem(at: url)
        }
        frameCount = 0
        uploadedCount = 0
    }
}

enum DarwinNotifier {
    static let didReceiveNotification = Notification.Name("com.partofcosmos.lookout.darwinBridge")
    static let nameUserInfoKey = "darwinName"

    static func post(_ name: String) {
        let center = CFNotificationCenterGetDarwinNotifyCenter()
        CFNotificationCenterPostNotification(
            center,
            CFNotificationName(name as CFString),
            nil,
            nil,
            true
        )
    }

    static func startObserving(_ name: String) {
        let center = CFNotificationCenterGetDarwinNotifyCenter()
        let callback: CFNotificationCallback = { _, _, cfName, _, _ in
            guard let rawName = cfName?.rawValue as String? else { return }
            DispatchQueue.main.async {
                NotificationCenter.default.post(
                    name: DarwinNotifier.didReceiveNotification,
                    object: nil,
                    userInfo: [DarwinNotifier.nameUserInfoKey: rawName]
                )
            }
        }
        CFNotificationCenterAddObserver(
            center,
            Unmanaged.passUnretained(NotificationCenter.default).toOpaque(),
            callback,
            name as CFString,
            nil,
            .deliverImmediately
        )
    }

    static func stopObserving(_ name: String) {
        let center = CFNotificationCenterGetDarwinNotifyCenter()
        CFNotificationCenterRemoveObserver(
            center,
            Unmanaged.passUnretained(NotificationCenter.default).toOpaque(),
            CFNotificationName(name as CFString),
            nil
        )
    }
}
