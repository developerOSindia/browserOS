import SwiftUI
import WebKit
import Foundation

// MARK: - Core Data Models

struct BookmarkEntry: Identifiable, Hashable {
    var id: String { url }
    let url: String
    let title: String
    let folder: String
    let favorite: Bool
}

struct HistoryEntry: Identifiable {
    let id = UUID()
    let url: String
    let title: String
    let timestamp: Date
}

struct ClosedTabEntry: Identifiable, Equatable {
    let id = UUID()
    let title: String
    let url: String
    let spaceId: String
    let isPinned: Bool
    let closedAt: Date
}

struct DropSanitizeResult: Equatable {
    let ok: Bool
    let safeName: String
    let sanitized: Bool
    let sizeBytes: Int64
    let expectedSha256: String
    let hasSha256: Bool
    let status: String
    let requiresApproval: Bool
    let error: String
}

struct SyncPlanActionItem: Identifiable, Equatable {
    var id: String { canonicalKey }
    let url: String
    let canonicalKey: String
    let title: String
    let action: String
    let state: String
    let localUpdatedAt: Int64
    let remoteUpdatedAt: Int64
    let localTitle: String
    let remoteTitle: String
}

struct BookmarkSyncPlanResult: Equatable {
    let ok: Bool
    let lastSyncMs: Int64
    let excluded: Int
    let forbiddenScopes: [String]
    let uploadCount: Int
    let downloadCount: Int
    let conflictCount: Int
    let inSyncCount: Int
    let actions: [SyncPlanActionItem]
    let error: String
}

struct DownloadEntry: Identifiable {
    let id: UUID
    let filename: String
    let category: String
    let destination: URL?
    var status: String
    var bytesReceived: Int64
    var totalBytes: Int64
    var bytesPerSecond: Double
    var etaText: String
    var isActive: Bool
    var isCancelled: Bool
    let createdAt: Date

    var progressFraction: Double? {
        guard totalBytes > 0 else { return nil }
        return min(1.0, max(0.0, Double(bytesReceived) / Double(totalBytes)))
    }

    var percentText: String {
        guard let frac = progressFraction else { return "" }
        return "\(Int((frac * 100.0).rounded()))%"
    }

    var formattedProgress: String {
        let got = ByteFormat.string(bytesReceived)
        if totalBytes > 0 {
            return "\(got) / \(ByteFormat.string(totalBytes))"
        }
        return got
    }

    var formattedSpeed: String {
        guard bytesPerSecond > 1 else { return "" }
        return "\(ByteFormat.string(Int64(bytesPerSecond)))/s"
    }
}

enum ByteFormat {
    static func string(_ bytes: Int64) -> String {
        let value = max(0, bytes)
        if value < 1024 { return "\(value) B" }
        let kb = Double(value) / 1024.0
        if kb < 1024 { return String(format: "%.1f KB", kb) }
        let mb = kb / 1024.0
        if mb < 1024 { return String(format: "%.1f MB", mb) }
        let gb = mb / 1024.0
        return String(format: "%.2f GB", gb)
    }

    static func eta(remainingBytes: Int64, bytesPerSecond: Double) -> String {
        guard remainingBytes > 0, bytesPerSecond > 1 else { return "" }
        let seconds = Int((Double(remainingBytes) / bytesPerSecond).rounded(.up))
        if seconds < 60 { return "\(seconds)s left" }
        let mins = seconds / 60
        let secs = seconds % 60
        if mins < 60 { return String(format: "%d:%02d left", mins, secs) }
        return "\(mins / 60)h \(mins % 60)m left"
    }
}

struct ExtensionItem: Identifiable {
    let id: String
    let name: String
    let version: String
    let description: String
    let author: String
    let css: String?
    var enabled: Bool
}

struct ExtensionManifestValidationResult: Equatable {
    let fileName: String
    let ok: Bool
    let name: String
    let id: String
    let version: String
    let format: String
    let compatibilityLevel: String
    let permissions: [String]
    let warnings: [String]
    let unsupported: [String]
    let error: String
}

struct ChatItem: Identifiable {
    let id = UUID()
    let isUser: Bool
    var text: String
    var meta: String = ""
}

struct AgentStep: Identifiable {
    let id = UUID()
    let kind: String // OBSERVE, PLAN, NAVIGATE, APPROVAL, PAUSED, DONE, BLOCKED, ERROR
    let detail: String
    let url: String
}

struct ConsoleLogEntry: Identifiable, Equatable {
    let id = UUID()
    let level: String
    let message: String
    let source: String
    let line: Int
    let column: Int
    let url: String
    let timestamp: Date

    var locationLabel: String {
        let src = source.isEmpty ? url : source
        if line > 0 {
            return column > 0 ? "\(src):\(line):\(column)" : "\(src):\(line)"
        }
        return src
    }

    var formattedTime: String {
        timestamp.formatted(date: .omitted, time: .standard)
    }
}

struct AgentPageObservation: Equatable {
    let title: String
    let url: String
    let text: String
    let links: [[String: String]]
    let hasPasswordField: Bool
    let hasCaptchaPhrase: Bool
    let hasLoginPhrase: Bool
    let blockerReason: String

    var requiresManualAction: Bool {
        hasPasswordField || hasCaptchaPhrase || hasLoginPhrase
    }
}

struct DetectedBrowserBookmarks: Identifiable, Equatable {
    var id: String { path }
    let browserName: String
    let profileName: String
    let path: String
    let fileSizeBytes: Int64
}

struct McpPendingAction: Identifiable, Equatable {
    let id: String
    let type: String
    let url: String
    let tabId: String
    let newTab: Bool
    let reason: String
    let createdAt: Date
}

struct McpActivityEntry: Identifiable, Equatable {
    let id = UUID()
    let summary: String
    let isError: Bool
    let timestamp: Date
}

struct OllamaModelInfo: Identifiable, Equatable {
    var id: String { name }
    let name: String
    let sizeBytes: Int64

    var formattedSize: String {
        sizeBytes > 0 ? ByteFormat.string(sizeBytes) : "local"
    }
}

struct SitePermRule: Identifiable, Codable, Equatable {
    var id: String { "\(origin)|\(permission)|\(isSessionOnly ? "s" : "p")" }
    let origin: String
    let permission: String // CAMERA, MICROPHONE, LOCATION
    let decision: String   // ALLOW, BLOCK, ASK
    let isSessionOnly: Bool

    var displayPermission: String {
        switch permission.uppercased() {
        case "CAMERA": return "Camera"
        case "MICROPHONE": return "Microphone"
        case "LOCATION": return "Location"
        default: return permission.capitalized
        }
    }
}

struct BrowserSpace: Identifiable, Equatable {
    let id: String
    let name: String
    let icon: String
    let isPrivate: Bool
    let accentHex: UInt32

    var accentColor: Color {
        Color(
            red: Double((accentHex >> 16) & 0xFF) / 255.0,
            green: Double((accentHex >> 8) & 0xFF) / 255.0,
            blue: Double(accentHex & 0xFF) / 255.0
        )
    }

    static let defaults: [BrowserSpace] = [
        BrowserSpace(id: "personal", name: "Personal", icon: "sparkles", isPrivate: false, accentHex: 0xFF6B1A),
        BrowserSpace(id: "work", name: "Work", icon: "briefcase.fill", isPrivate: false, accentHex: 0x3B82F6),
        BrowserSpace(id: "research", name: "Research", icon: "book.fill", isPrivate: false, accentHex: 0x10B981),
        BrowserSpace(id: "private", name: "Private", icon: "eye.slash.fill", isPrivate: true, accentHex: 0x9333EA)
    ]

    static func dataStoreUUID(for spaceId: String) -> UUID? {
        switch spaceId {
        case "personal": return UUID(uuidString: "B05E0001-1111-4000-8000-000000000001")
        case "work": return UUID(uuidString: "B05E0002-2222-4000-8000-000000000002")
        case "research": return UUID(uuidString: "B05E0003-3333-4000-8000-000000000003")
        default: return nil
        }
    }
}

struct FavoriteTile: Identifiable, Codable, Equatable {
    var id: String { url }
    let title: String
    let url: String
    let symbol: String

    static let defaults: [FavoriteTile] = [
        FavoriteTile(title: "DuckDuckGo", url: "https://duckduckgo.com", symbol: "magnifyingglass"),
        FavoriteTile(title: "Wikipedia", url: "https://en.wikipedia.org", symbol: "book.closed"),
        FavoriteTile(title: "GitHub", url: "https://github.com", symbol: "chevron.left.forwardslash.chevron.right"),
        FavoriteTile(title: "MDN", url: "https://developer.mozilla.org", symbol: "doc.text")
    ]
}

enum RightPanel: Equatable {
    case none
    case bookmarks
    case ai
    case extensions
    case history
    case downloads
    case syncPrep
    case mcp
}

// MARK: - Native WebKit Content Rule Compiler (Brave-style subresource blocking, up to 10,000 rules)

final class ContentBlockerCompiler {
    static let shared = ContentBlockerCompiler()
    private(set) var compiledRuleList: WKContentRuleList?
    private(set) var compiledRuleCount: Int = 0

    func compile(completion: @escaping (WKContentRuleList?) -> Void) {
        if let existing = compiledRuleList {
            completion(existing)
            return
        }
        DispatchQueue.global(qos: .userInitiated).async {
            var domains: [String] = [
                "doubleclick.net", "googlesyndication.com", "google-analytics.com",
                "googletagmanager.com", "googleadservices.com", "connect.facebook.net",
                "appsflyer.com", "scorecardresearch.com", "hotjar.com", "clarity.ms",
                "mixpanel.com", "taboola.com", "outbrain.com", "adsrvr.org",
                "criteo.com", "criteo.net", "segment.io", "adnxs.com",
                "popads.net", "popcash.net", "propellerads.com", "adsterra.com",
                "exoclick.com", "juicyads.com", "clickadu.com", "hilltopads.com",
                "monetag.com", "mgid.com", "revcontent.com", "bidvertiser.com"
            ]
            var seen = Set(domains)
            if let resURL = Bundle.main.resourceURL {
                let filtersURL = resURL.appendingPathComponent("light.txt")
                if let raw = try? String(contentsOf: filtersURL, encoding: .utf8) {
                    for line in raw.split(separator: "\n") {
                        let d = line.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                        if d.isEmpty || d.hasPrefix("#") || d.contains(" ") || !d.contains(".") { continue }
                        if seen.insert(d).inserted {
                            domains.append(d)
                            if domains.count >= 10000 { break }
                        }
                    }
                }
            }

            let ruleCount = domains.count
            let rules: [[String: Any]] = domains.map { host in
                let escaped = host.replacingOccurrences(of: ".", with: "\\.")
                return [
                    "trigger": [
                        "url-filter": "^https?://([a-z0-9-]+\\.)*\(escaped)(/|:|$)",
                        "load-type": ["third-party"]
                    ],
                    "action": ["type": "block"]
                ]
            }

            guard let data = try? JSONSerialization.data(withJSONObject: rules),
                  let json = String(data: data, encoding: .utf8) else {
                DispatchQueue.main.async { completion(nil) }
                return
            }
            DispatchQueue.main.async {
                WKContentRuleListStore.default().compileContentRuleList(
                    forIdentifier: "browseros.light.shield",
                    encodedContentRuleList: json
                ) { list, _ in
                    self.compiledRuleList = list
                    self.compiledRuleCount = list != nil ? ruleCount : 0
                    completion(list)
                }
            }
        }
    }
}
