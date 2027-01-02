import SwiftUI
import AppKit
import WebKit
import Foundation
import UniformTypeIdentifiers
import CryptoKit

// MARK: - App State

@MainActor
final class BrowserModel: ObservableObject {
    let spaces: [BrowserSpace] = BrowserSpace.defaults
    @Published var activeSpaceId: String = "personal"
    @Published var tabs: [BrowserTab] = []
    @Published var activeTabID: UUID?
    @Published var splitTabID: UUID? = nil

    @Published var favorites: [FavoriteTile] = FavoriteTile.defaults
    @Published var bookmarks: [BookmarkEntry] = []
    @Published var bookmarkStatusMessage: String = ""
    @Published var history: [HistoryEntry] = []
    @Published var recentlyClosedTabs: [ClosedTabEntry] = []
    @Published var downloads: [DownloadEntry] = []
    @Published var extensions: [ExtensionItem] = []

    // Per-origin site permissions (core-backed with local fallback when core command unavailable)
    @Published var sitePermissions: [SitePermRule] = []
    @Published var sessionSitePermissions: [SitePermRule] = []
    @Published var sitePermStatusMessage: String = ""
    @Published var sitePermUsingFallback: Bool = false
    @Published var confirmingSitePermReset: Bool = false

    @Published var showSidebar: Bool = true
    @Published var showCommandPalette: Bool = false
    @Published var showAboutSheet: Bool = false
    @Published var showShortcutsSheet: Bool = false
    @Published var rightPanel: RightPanel = .none
    @Published var showShieldPopover: Bool = false
    @Published var shieldEnabled: Bool = true
    @Published var subresourceRulesReady: Bool = false
    @Published var compiledRuleCount: Int = 0
    @Published var filterCount: Int = 0

    @Published var showFindBar: Bool = false
    @Published var findQuery: String = ""
    @Published var findStatus: String = ""
    @Published var currentZoomPercent: Int = 100
    @Published var extActionResult: [String: String] = [:]
    @Published var manifestValidationResult: ExtensionManifestValidationResult? = nil
    @Published var manifestValidationBusy: Bool = false

    @Published var statusToastMessage: String? = nil
    @Published var statusToastIcon: String = "info.circle.fill"

    // Drop & Sync Prep (shared core protocol & integrity verification; no live LAN/WebDAV sockets yet)
    @Published var dropPairingPin: String = ""
    @Published var dropPairingPinError: String = ""
    @Published var dropPairingBusy: Bool = false
    @Published var dropFilenameInput: String = ""
    @Published var dropFileSizeInput: String = ""
    @Published var dropSha256Input: String = ""
    @Published var dropSanitizeResult: DropSanitizeResult? = nil
    @Published var dropSanitizeBusy: Bool = false

    @Published var syncSnapshotFileName: String = ""
    @Published var syncSnapshotRawJson: String = ""
    @Published var syncLastSyncMsInput: String = "0"
    @Published var syncPlanResult: BookmarkSyncPlanResult? = nil
    @Published var syncPlanBusy: Bool = false
    @Published var syncShowJsonEditor: Bool = false

    @Published var commandQuery: String = ""
    @Published var historyQuery: String = ""
    @Published var homeQuery: String = ""
    @Published var addressInput: String = ""

    // Local AI / Ollama / llama-server / Model Manager
    @Published var aiMode: Int = 0 // 0 = Chat, 1 = Agent, 2 = Models
    @Published var aiChatContextMode: Int = 0 // 0 = Current Page, 1 = All Space Tabs
    @Published var aiEndpoint: String = "http://127.0.0.1:11434/v1/chat/completions"
    @Published var aiModel: String = ""
    @Published var detectedModels: [String] = []
    @Published var ollamaModelDetails: [OllamaModelInfo] = []
    @Published var aiServerOnline: Bool = false
    @Published var aiStatusText: String = "Checking local LLM…"
    @Published var ollamaBinaryAvailable: Bool = FileManager.default.isExecutableFile(atPath: "/opt/homebrew/bin/ollama")
        || FileManager.default.isExecutableFile(atPath: "/usr/local/bin/ollama")
    @Published var aiPrompt: String = ""
    @Published var aiGenerating: Bool = false
    @Published var aiMessages: [ChatItem] = []

    // Ollama Model Manager state (strictly 127.0.0.1:11434)
    @Published var ollamaPullModelInput: String = ""
    @Published var ollamaPulling: Bool = false
    @Published var ollamaPullProgress: Double = 0
    @Published var ollamaPullStatus: String = ""
    @Published var ollamaPendingDeleteModel: String? = nil
    @Published var ollamaDeletingModel: String? = nil
    @Published var ollamaModelMessage: String = ""

    // Comet-style Agent & Browse for Me state
    @Published var agentSubMode: Int = 0 // 0 = Comet Steps, 1 = Browse for Me (3+ sources)
    @Published var agentGoal: String = ""
    @Published var agentRunning: Bool = false
    @Published var agentSteps: [AgentStep] = []
    @Published var agentReport: String = ""
    @Published var agentPendingApprovalUrl: String? = nil
    @Published var agentPausedForManualAction: Bool = false
    @Published var agentPausedMessage: String = ""

    // Chromium Bookmark Import state (bookmarks only)
    @Published var detectedChromiumBrowsers: [DetectedBrowserBookmarks] = []
    @Published var showChromiumImportSheet: Bool = false
    @Published var chromiumImportBusy: Bool = false

    // Local Loopback MCP Server & Bridge state (127.0.0.1 only; Private Space never exposed)
    @Published var mcpRunning: Bool = false
    @Published var mcpBusy: Bool = false
    @Published var mcpEndpoint: String = ""
    @Published var mcpBearerToken: String = ""
    @Published var mcpShowToken: Bool = false
    @Published var mcpStatusMessage: String = "Local MCP server is stopped."
    @Published var mcpPendingApprovals: [McpPendingAction] = []
    @Published var mcpActivityLog: [McpActivityEntry] = []
    @Published var mcpCoreUnsupported: Bool = false

    var activeAiStreamTask: Task<Void, Never>? = nil
    var ollamaPullTask: Task<Void, Never>? = nil
    var agentCancelFlag: Bool = false
    var agentApprovalContinuation: CheckedContinuation<Bool, Never>? = nil
    var agentManualResumeContinuation: CheckedContinuation<Bool, Never>? = nil
    var agentTask: Task<Void, Never>? = nil
    var mcpPollTask: Task<Void, Never>? = nil
    var mcpSnapshotDebounceTask: Task<Void, Never>? = nil
    var mcpHandledActionIds: Set<String> = []

    private var activeDownloadHandles: [UUID: WKDownload] = [:]
    private var statusToastTask: Task<Void, Never>? = nil
    private let localSitePermsKey = "site_perm_rules_v1"
    private let maxRecentlyClosedTabs = 15

    private var stateFileURL: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        return base.appendingPathComponent("rachana", isDirectory: true).appendingPathComponent("arc_favorites.json")
    }

    private var legacyStateFileURL: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        return base.appendingPathComponent("browserOS", isDirectory: true).appendingPathComponent("arc_favorites.json")
    }

    var activeSpace: BrowserSpace {
        spaces.first(where: { $0.id == activeSpaceId }) ?? spaces[0]
    }

    var activeTab: BrowserTab? {
        tabs.first(where: { $0.id == activeTabID })
    }

    var splitTab: BrowserTab? {
        guard let sid = splitTabID, sid != activeTabID else { return nil }
        return tabs.first(where: { $0.id == sid })
    }

    var spaceTabs: [BrowserTab] {
        tabs.filter { $0.spaceId == activeSpaceId }
    }

    var pinnedSpaceTabs: [BrowserTab] {
        spaceTabs.filter { $0.isPinned }
    }

    var todaySpaceTabs: [BrowserTab] {
        spaceTabs.filter { !$0.isPinned }
    }

    var staleTodaySpaceTabs: [BrowserTab] {
        todaySpaceTabs.filter { $0.isOlderThan24Hours }
    }

    var openContextTabCount: Int {
        spaceTabs.filter { !$0.showingHome && !$0.urlString.isEmpty }.count
    }

    var activeDownloadCount: Int {
        downloads.filter(\.isActive).count
    }

    var primaryActiveDownload: DownloadEntry? {
        downloads.first(where: \.isActive)
    }

    var activeHttpsOrigin: String? {
        guard let tab = activeTab, !tab.showingHome else { return nil }
        return normalizeHttpsOrigin(tab.urlString)
    }

    var visibleSitePermissions: [SitePermRule] {
        activeSpace.isPrivate ? sessionSitePermissions : sitePermissions
    }

    init() {
        loadFavorites()
        loadBuiltInExtensions()
        loadLocalSitePermissionsFallback()
        detectChromiumBrowsers()
        let first = makeTab(spaceId: "personal", isPrivate: false)
        tabs = [first]
        activeTabID = first.id

        ContentBlockerCompiler.shared.compile { [weak self] list in
            guard let self else { return }
            self.subresourceRulesReady = (list != nil)
            self.compiledRuleCount = ContentBlockerCompiler.shared.compiledRuleCount
            for tab in self.tabs {
                tab.applyShield(ruleList: list, enabled: self.shieldEnabled)
            }
        }

        Task {
            await DesktopCoreBridge.shared.bootstrap()
            self.filterCount = DesktopCoreBridge.shared.filterEntries
            await self.refreshBookmarks()
            await self.refreshHistory()
            await self.refreshSitePermissions()
            await self.detectLocalAi()
            await self.refreshMcpStatus()
        }
    }

    func makeTab(spaceId: String, isPrivate: Bool, isPinned: Bool = false) -> BrowserTab {
        let tab = BrowserTab(
            spaceId: spaceId,
            isPrivate: isPrivate,
            isPinned: isPinned,
            ruleList: ContentBlockerCompiler.shared.compiledRuleList,
            shieldEnabled: shieldEnabled,
            onHistoryRecord: { [weak self] url, title in
                Task { @MainActor in self?.recordHistory(url: url, title: title) }
            },
            onDownloadStart: { [weak self] id, name, cat, dest, expectedBytes, wkDownload in
                Task { @MainActor in
                    self?.registerDownloadStart(
                        id: id,
                        filename: name,
                        category: cat,
                        destination: dest,
                        expectedBytes: expectedBytes,
                        download: wkDownload
                    )
                }
            },
            onDownloadProgress: { [weak self] id, received, total, speed in
                Task { @MainActor in
                    self?.updateDownloadProgress(id: id, received: received, total: total, speed: speed)
                }
            },
            onDownloadFinished: { [weak self] id, dest, finalBytes in
                Task { @MainActor in
                    self?.finishDownload(id: id, destination: dest, finalBytes: finalBytes)
                }
            },
            onDownloadFailed: { [weak self] id, errorMsg, cancelled in
                Task { @MainActor in
                    self?.failDownload(id: id, errorMessage: errorMsg, cancelled: cancelled)
                }
            },
            onPermissionQuery: { [weak self] origin, permission, isPriv in
                guard let self else { return "ASK" }
                return self.sitePermissionDecision(forOrigin: origin, permission: permission, isPrivate: isPriv)
            },
            onConsoleError: { [weak self] in
                Task { @MainActor in
                    self?.objectWillChange.send()
                    self?.scheduleMcpSnapshotUpdate()
                }
            },
            onPageNavigated: { [weak self] in
                Task { @MainActor in
                    self?.scheduleMcpSnapshotUpdate()
                }
            }
        )
        tab.applyDeclarativeStyles(activeCssStyles())
        return tab
    }

    // MARK: Live Downloads

    private func registerDownloadStart(
        id: UUID,
        filename: String,
        category: String,
        destination: URL?,
        expectedBytes: Int64,
        download: WKDownload
    ) {
        activeDownloadHandles[id] = download
        let entry = DownloadEntry(
            id: id,
            filename: filename,
            category: category,
            destination: destination,
            status: "Downloading…",
            bytesReceived: 0,
            totalBytes: expectedBytes,
            bytesPerSecond: 0,
            etaText: "",
            isActive: true,
            isCancelled: false,
            createdAt: Date()
        )
        downloads.insert(entry, at: 0)
        rightPanel = .downloads
    }

    private func updateDownloadProgress(id: UUID, received: Int64, total: Int64, speed: Double) {
        guard let idx = downloads.firstIndex(where: { $0.id == id }), downloads[idx].isActive else { return }
        downloads[idx].bytesReceived = received
        if total > 0 { downloads[idx].totalBytes = total }
        downloads[idx].bytesPerSecond = speed
        if downloads[idx].totalBytes > 0 {
            let remaining = max(0, downloads[idx].totalBytes - received)
            downloads[idx].etaText = ByteFormat.eta(remainingBytes: remaining, bytesPerSecond: speed)
            let pct = min(100, Int((Double(received) / Double(downloads[idx].totalBytes) * 100.0).rounded()))
            downloads[idx].status = "Downloading \(pct)%"
        } else {
            downloads[idx].etaText = ""
            downloads[idx].status = "Downloading \(ByteFormat.string(received))"
        }
    }

    private func finishDownload(id: UUID, destination: URL?, finalBytes: Int64) {
        activeDownloadHandles.removeValue(forKey: id)
        guard let idx = downloads.firstIndex(where: { $0.id == id }) else { return }
        downloads[idx].isActive = false
        downloads[idx].bytesPerSecond = 0
        downloads[idx].etaText = ""
        downloads[idx].bytesReceived = max(downloads[idx].bytesReceived, finalBytes)
        if downloads[idx].totalBytes <= 0 && finalBytes > 0 {
            downloads[idx].totalBytes = finalBytes
        }
        downloads[idx].status = "Completed · \(ByteFormat.string(downloads[idx].bytesReceived))"
    }

    private func failDownload(id: UUID, errorMessage: String, cancelled: Bool) {
        activeDownloadHandles.removeValue(forKey: id)
        guard let idx = downloads.firstIndex(where: { $0.id == id }) else { return }
        downloads[idx].isActive = false
        downloads[idx].bytesPerSecond = 0
        downloads[idx].etaText = ""
        if cancelled || downloads[idx].isCancelled {
            downloads[idx].isCancelled = true
            downloads[idx].status = "Cancelled"
        } else {
            downloads[idx].status = "Failed: \(errorMessage)"
        }
    }

    func cancelDownload(_ id: UUID) {
        guard let idx = downloads.firstIndex(where: { $0.id == id }) else { return }
        downloads[idx].isCancelled = true
        downloads[idx].isActive = false
        downloads[idx].bytesPerSecond = 0
        downloads[idx].etaText = ""
        downloads[idx].status = "Cancelled"
        let handle = activeDownloadHandles.removeValue(forKey: id)
        handle?.cancel { _ in }
    }

    func revealDownload(_ entry: DownloadEntry) {
        guard let dest = entry.destination else { return }
        if FileManager.default.fileExists(atPath: dest.path) {
            NSWorkspace.shared.activateFileViewerSelecting([dest])
        } else {
            NSWorkspace.shared.open(dest.deletingLastPathComponent())
        }
    }

    func clearFinishedDownloads() {
        downloads.removeAll(where: { !$0.isActive })
    }

    // MARK: Extensions

    private func loadBuiltInExtensions() {
        guard let resURL = Bundle.main.resourceURL else { return }
        let extDir = resURL.appendingPathComponent("extensions")
        guard let entries = try? FileManager.default.contentsOfDirectory(at: extDir, includingPropertiesForKeys: nil) else {
            return
        }
        var loaded: [ExtensionItem] = []
        for dir in entries.sorted(by: { $0.lastPathComponent < $1.lastPathComponent }) {
            let manifestURL = dir.appendingPathComponent("manifest.json")
            guard let data = try? Data(contentsOf: manifestURL),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let id = obj["id"] as? String,
                  let name = obj["name"] as? String else { continue }
            var cssText: String? = nil
            if let styles = obj["content_styles"] as? [[String: Any]],
               let first = styles.first,
               let cssFiles = first["css"] as? [String],
               let cssName = cssFiles.first {
                cssText = try? String(contentsOf: dir.appendingPathComponent(cssName), encoding: .utf8)
            }
            let defaultEnabled = (id == "browseros.privacy-shield" || id == "browseros.url-cleaner")
            let saved = UserDefaults.standard.object(forKey: "ext_enabled_\(id)") as? Bool
            loaded.append(ExtensionItem(
                id: id,
                name: name,
                version: (obj["version"] as? String) ?? "1.0.0",
                description: (obj["description"] as? String) ?? "",
                author: (obj["author"] as? String) ?? "developerOS",
                css: cssText,
                enabled: saved ?? defaultEnabled
            ))
        }
        extensions = loaded
    }

    func toggleExtension(_ id: String) {
        guard let idx = extensions.firstIndex(where: { $0.id == id }) else { return }
        extensions[idx].enabled.toggle()
        UserDefaults.standard.set(extensions[idx].enabled, forKey: "ext_enabled_\(id)")
        if id == "browseros.privacy-shield" {
            shieldEnabled = extensions[idx].enabled
            for t in tabs { t.applyShield(ruleList: ContentBlockerCompiler.shared.compiledRuleList, enabled: shieldEnabled) }
        }
        if id == "browseros.dark-mode" {
            extActionResult[id] = extensions[idx].enabled
                ? "Dark Pages ON across open tabs."
                : "Dark Pages OFF across open tabs."
        }
        let styles = activeCssStyles()
        for t in tabs { t.applyDeclarativeStyles(styles) }
    }

    var isDarkPagesEnabled: Bool {
        extensions.first(where: { $0.id == "browseros.dark-mode" })?.enabled ?? false
    }

    func toggleDarkPages() {
        guard extensions.contains(where: { $0.id == "browseros.dark-mode" }) else {
            showToast("Dark Mode extension unavailable.", icon: "exclamationmark.triangle.fill")
            return
        }
        toggleExtension("browseros.dark-mode")
        let enabled = isDarkPagesEnabled
        let openPageCount = tabs.filter { !$0.showingHome }.count
        let scopeText = openPageCount > 0 ? "across \(openPageCount) tab(s)" : "for web pages"
        showToast(
            enabled ? "Dark Pages ON \(scopeText)" : "Dark Pages OFF \(scopeText)",
            icon: enabled ? "moon.fill" : "sun.max.fill"
        )
    }

    func showToast(_ message: String, icon: String = "info.circle.fill") {
        statusToastTask?.cancel()
        statusToastIcon = icon
        statusToastMessage = message
        statusToastTask = Task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled {
                self.statusToastMessage = nil
            }
        }
    }

    func dismissToast() {
        statusToastTask?.cancel()
        statusToastTask = nil
        statusToastMessage = nil
    }

    private func activeCssStyles() -> [String] {
        extensions.compactMap { $0.enabled ? $0.css : nil }
    }

    func toggleShield() {
        shieldEnabled.toggle()
        for t in tabs { t.applyShield(ruleList: ContentBlockerCompiler.shared.compiledRuleList, enabled: shieldEnabled) }
    }

    // MARK: Per-Origin Site Permissions

    func normalizeHttpsOrigin(_ rawUrl: String) -> String? {
        let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let comps = URLComponents(string: trimmed),
              comps.scheme?.lowercased() == "https",
              let host = comps.host?.lowercased(),
              !host.isEmpty else {
            return nil
        }
        if let port = comps.port, port != 443 {
            return "https://\(host):\(port)"
        }
        return "https://\(host)"
    }

    func sitePermissionDecision(forOrigin origin: String, permission: String, isPrivate: Bool) -> String {
        guard let norm = normalizeHttpsOrigin(origin) else { return "BLOCK" }
        let upperPerm = permission.uppercased()
        let pool = isPrivate ? sessionSitePermissions : sitePermissions
        if let match = pool.first(where: { $0.origin == norm && $0.permission.uppercased() == upperPerm }) {
            return match.decision.uppercased()
        }
        return "ASK"
    }

    func refreshSitePermissions() async {
        let isPriv = activeSpace.isPrivate
        let res = await DesktopCoreBridge.shared.call("site_perm_list", payload: ["isPrivate": isPriv])
        if (res["ok"] as? Bool) == true {
            sitePermUsingFallback = false
            let rawList = (res["rules"] as? [[String: Any]])
                ?? (res["permissions"] as? [[String: Any]])
                ?? (res["grants"] as? [[String: Any]])
                ?? []
            let parsed: [SitePermRule] = rawList.compactMap { dict in
                guard let origin = dict["origin"] as? String,
                      let norm = normalizeHttpsOrigin(origin) else { return nil }
                let perm = ((dict["permission"] as? String) ?? (dict["type"] as? String) ?? "").uppercased()
                let decision = ((dict["decision"] as? String) ?? "ASK").uppercased()
                guard !perm.isEmpty, decision != "ASK" else { return nil }
                let sessionOnly = (dict["privateMode"] as? Bool) ?? isPriv
                return SitePermRule(origin: norm, permission: perm, decision: decision, isSessionOnly: sessionOnly)
            }
            if isPriv {
                sessionSitePermissions = parsed
            } else {
                sitePermissions = parsed
            }
            return
        }
        sitePermUsingFallback = true
    }

    func setSitePermission(origin: String, permission: String, decision: String) {
        guard let norm = normalizeHttpsOrigin(origin) else {
            sitePermStatusMessage = "Site permissions require a valid HTTPS origin."
            return
        }
        let perm = permission.uppercased()
        let dec = decision.uppercased()
        let isPriv = activeSpace.isPrivate
        sitePermStatusMessage = ""

        Task {
            let res = await DesktopCoreBridge.shared.call("site_perm_set", payload: [
                "origin": norm,
                "permission": perm,
                "type": perm,
                "decision": dec,
                "isPrivate": isPriv
            ])
            if (res["ok"] as? Bool) == true {
                sitePermUsingFallback = false
                await refreshSitePermissions()
            } else {
                sitePermUsingFallback = true
                upsertLocalSitePerm(origin: norm, permission: perm, decision: dec, isPrivate: isPriv)
            }
            sitePermStatusMessage = "\(perm.capitalized) set to \(dec.capitalized) for \(norm)."
        }
    }

    func revokeSitePermission(_ rule: SitePermRule) {
        let isPriv = rule.isSessionOnly || activeSpace.isPrivate
        sitePermStatusMessage = ""
        confirmingSitePermReset = false
        Task {
            let res = await DesktopCoreBridge.shared.call("site_perm_revoke", payload: [
                "origin": rule.origin,
                "permission": rule.permission,
                "type": rule.permission,
                "isPrivate": isPriv
            ])
            if (res["ok"] as? Bool) == true {
                sitePermUsingFallback = false
                await refreshSitePermissions()
            } else {
                sitePermUsingFallback = true
                removeLocalSitePerm(origin: rule.origin, permission: rule.permission, isPrivate: isPriv)
            }
            sitePermStatusMessage = "Revoked \(rule.displayPermission) for \(rule.origin)."
        }
    }

    func resetAllSitePermissions() {
        let isPriv = activeSpace.isPrivate
        confirmingSitePermReset = false
        sitePermStatusMessage = ""
        Task {
            let res = await DesktopCoreBridge.shared.call("site_perm_reset_all", payload: [
                "isPrivate": isPriv
            ])
            if (res["ok"] as? Bool) == true {
                sitePermUsingFallback = false
                if isPriv {
                    sessionSitePermissions.removeAll()
                } else {
                    sitePermissions.removeAll()
                    saveLocalSitePermissionsFallback()
                }
                await refreshSitePermissions()
                sitePermStatusMessage = isPriv
                    ? "Cleared all session site permissions."
                    : "Reset all saved site permissions."
            } else if isUnknownCommandError(res) {
                if sitePermUsingFallback {
                    if isPriv {
                        sessionSitePermissions.removeAll()
                    } else {
                        sitePermissions.removeAll()
                        saveLocalSitePermissionsFallback()
                    }
                    sitePermStatusMessage = isPriv
                        ? "Cleared local session site permissions."
                        : "Cleared local site permissions."
                } else {
                    sitePermStatusMessage = "Reset All requires updated browseros-core.jar."
                }
            } else {
                sitePermStatusMessage = (res["error"] as? String) ?? "Failed to reset site permissions."
            }
        }
    }

    func isUnknownCommandError(_ res: [String: Any]) -> Bool {
        guard let err = res["error"] as? String else { return false }
        let lower = err.lowercased()
        return lower.contains("unknown command") || lower.contains("not supported") || lower.contains("unavailable")
    }

    private func upsertLocalSitePerm(origin: String, permission: String, decision: String, isPrivate: Bool) {
        if isPrivate {
            sessionSitePermissions.removeAll(where: { $0.origin == origin && $0.permission == permission })
            if decision != "ASK" {
                sessionSitePermissions.append(SitePermRule(origin: origin, permission: permission, decision: decision, isSessionOnly: true))
                sessionSitePermissions.sort { ($0.origin, $0.permission) < ($1.origin, $1.permission) }
            }
        } else {
            sitePermissions.removeAll(where: { $0.origin == origin && $0.permission == permission })
            if decision != "ASK" {
                sitePermissions.append(SitePermRule(origin: origin, permission: permission, decision: decision, isSessionOnly: false))
                sitePermissions.sort { ($0.origin, $0.permission) < ($1.origin, $1.permission) }
            }
            saveLocalSitePermissionsFallback()
        }
    }

    private func removeLocalSitePerm(origin: String, permission: String, isPrivate: Bool) {
        if isPrivate {
            sessionSitePermissions.removeAll(where: { $0.origin == origin && $0.permission == permission })
        } else {
            sitePermissions.removeAll(where: { $0.origin == origin && $0.permission == permission })
            saveLocalSitePermissionsFallback()
        }
    }

    private func loadLocalSitePermissionsFallback() {
        guard let data = UserDefaults.standard.data(forKey: localSitePermsKey),
              let decoded = try? JSONDecoder().decode([SitePermRule].self, from: data) else {
            return
        }
        sitePermissions = decoded.filter { !$0.isSessionOnly }
    }

    private func saveLocalSitePermissionsFallback() {
        if let data = try? JSONEncoder().encode(sitePermissions.filter { !$0.isSessionOnly }) {
            UserDefaults.standard.set(data, forKey: localSitePermsKey)
        }
    }

    // MARK: Live Extension Actions

    func clipActivePage() {
        guard let tab = activeTab, !tab.isPrivate, !tab.showingHome, !tab.urlString.isEmpty else {
            extActionResult["browseros.web-clipper"] = "Open a regular webpage to clip."
            return
        }
        let url = tab.urlString
        let title = tab.title
        Task {
            let res = await DesktopCoreBridge.shared.call("bookmarks_add", payload: [
                "url": url,
                "title": title,
                "folder": "Clipped"
            ])
            if (res["ok"] as? Bool) == true {
                extActionResult["browseros.web-clipper"] = "Clipped “\(title.prefix(32))” to Bookmarks (Clipped)."
                await refreshBookmarks()
            } else {
                let err = (res["error"] as? String) ?? "Failed to clip page."
                extActionResult["browseros.web-clipper"] = err
            }
        }
    }

    func inspectActivePage() {
        guard let tab = activeTab, !tab.showingHome else {
            extActionResult["browseros.developer-tools"] = "Open a webpage first to inspect DOM stats."
            return
        }
        let js = """
        (function() {
          var text = (document.body ? document.body.innerText : '').trim();
          var words = text ? text.split(/\\s+/).length : 0;
          return JSON.stringify({
            links: document.querySelectorAll('a').length,
            images: document.querySelectorAll('img').length,
            scripts: document.querySelectorAll('script').length,
            headings: document.querySelectorAll('h1,h2,h3,h4,h5,h6').length,
            words: words
          });
        })();
        """
        tab.webView.evaluateJavaScript(js) { [weak self] result, error in
            Task { @MainActor in
                guard let self else { return }
                if let error {
                    self.extActionResult["browseros.developer-tools"] = "Inspect failed: \(error.localizedDescription)"
                    return
                }
                guard let raw = result as? String,
                      let data = raw.data(using: .utf8),
                      let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                    self.extActionResult["browseros.developer-tools"] = "No DOM stats available."
                    return
                }
                let links = (obj["links"] as? Int) ?? 0
                let images = (obj["images"] as? Int) ?? 0
                let scripts = (obj["scripts"] as? Int) ?? 0
                let headings = (obj["headings"] as? Int) ?? 0
                let words = (obj["words"] as? Int) ?? 0
                self.extActionResult["browseros.developer-tools"] =
                    "Links: \(links) · Images: \(images) · Scripts: \(scripts) · Headings: \(headings) · Words: \(words)"
            }
        }
    }

    func copyCleanLink() {
        guard let tab = activeTab, !tab.showingHome, !tab.urlString.isEmpty else {
            extActionResult["browseros.url-cleaner"] = "Open a webpage first to copy a clean link."
            return
        }
        let raw = tab.urlString
        Task {
            let res = await DesktopCoreBridge.shared.call("check_url", payload: ["url": raw])
            let clean = (res["url"] as? String) ?? raw
            let pb = NSPasteboard.general
            pb.clearContents()
            pb.setString(clean, forType: .string)
            let changed = (clean != raw)
            extActionResult["browseros.url-cleaner"] = changed
                ? "Copied cleaned link (tracking params stripped)."
                : "Copied clean link (already clean)."
        }
    }

    func clearManifestValidation() {
        manifestValidationResult = nil
    }

    func validateExtensionManifest() {
        guard !manifestValidationBusy else { return }
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.json]
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Validate"
        panel.message = "Select a local manifest.json file to validate (no JavaScript is executed)."
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }

        let fileName = fileURL.lastPathComponent
        let maxBytes = 1_048_576
        if let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
           let size = attrs[.size] as? NSNumber,
           size.intValue > maxBytes {
            manifestValidationResult = ExtensionManifestValidationResult(
                fileName: fileName,
                ok: false,
                name: "",
                id: "",
                version: "",
                format: "",
                compatibilityLevel: "REJECTED",
                permissions: [],
                warnings: [],
                unsupported: [],
                error: "Manifest exceeds the 1 MB validation limit."
            )
            return
        }

        guard let rawJson = try? String(contentsOf: fileURL, encoding: .utf8) else {
            manifestValidationResult = ExtensionManifestValidationResult(
                fileName: fileName,
                ok: false,
                name: "",
                id: "",
                version: "",
                format: "",
                compatibilityLevel: "ERROR",
                permissions: [],
                warnings: [],
                unsupported: [],
                error: "Could not read selected manifest as UTF-8 text."
            )
            return
        }

        manifestValidationBusy = true
        Task {
            let res = await DesktopCoreBridge.shared.call("extension_validate_manifest", payload: [
                "manifestJson": rawJson
            ])
            manifestValidationBusy = false

            if isUnknownCommandError(res) {
                manifestValidationResult = ExtensionManifestValidationResult(
                    fileName: fileName,
                    ok: false,
                    name: "",
                    id: "",
                    version: "",
                    format: "",
                    compatibilityLevel: "UNAVAILABLE",
                    permissions: [],
                    warnings: [],
                    unsupported: [],
                    error: "Manifest validation requires updated browseros-core.jar."
                )
                return
            }

            let rpcOk = (res["ok"] as? Bool) ?? false
            let validFlag = (res["valid"] as? Bool) ?? rpcOk
            let isValid = rpcOk && validFlag

            let manifestObj = res["manifest"] as? [String: Any]
            let reportObj = res["report"] as? [String: Any]

            let name = (res["name"] as? String) ?? (manifestObj?["name"] as? String) ?? ""
            let extId = (res["extId"] as? String)
                ?? (res["extensionId"] as? String)
                ?? (manifestObj?["id"] as? String)
                ?? (res["manifestId"] as? String)
                ?? ""
            let version = (res["version"] as? String) ?? (manifestObj?["version"] as? String) ?? ""
            let format = (res["format"] as? String) ?? (reportObj?["format"] as? String) ?? ""
            let level = (res["compatibility"] as? String)
                ?? (res["level"] as? String)
                ?? (reportObj?["level"] as? String)
                ?? (isValid ? "VALID" : "INVALID")

            let permissions = (res["permissions"] as? [String])
                ?? (manifestObj?["permissions"] as? [String])
                ?? []
            let warnings = (res["warnings"] as? [String])
                ?? (reportObj?["warnings"] as? [String])
                ?? []
            let unsupported = (res["unsupported"] as? [String])
                ?? (reportObj?["unsupported"] as? [String])
                ?? []

            var errorText = (res["error"] as? String) ?? ""
            if errorText.isEmpty, let errorsArr = res["errors"] as? [String], !errorsArr.isEmpty {
                errorText = errorsArr.joined(separator: "\n")
            }
            if errorText.isEmpty && !isValid {
                errorText = "Manifest failed validation."
            }

            manifestValidationResult = ExtensionManifestValidationResult(
                fileName: fileName,
                ok: isValid,
                name: name,
                id: extId,
                version: version,
                format: format,
                compatibilityLevel: level,
                permissions: permissions,
                warnings: warnings,
                unsupported: unsupported,
                error: errorText
            )
        }
    }

    // MARK: Tabs / Spaces / History / Find / Zoom

    func refreshHistory() async {
        let res = await DesktopCoreBridge.shared.call("history_list")
        guard (res["ok"] as? Bool) == true else { return }
        let arr = (res["history"] as? [[String: Any]])
            ?? (res["entries"] as? [[String: Any]])
            ?? (res["items"] as? [[String: Any]])
            ?? []
        history = arr.compactMap { dict in
            guard let url = dict["url"] as? String, !url.isEmpty else { return nil }
            let title = (dict["title"] as? String) ?? url
            let rawTs = (dict["timestamp"] as? NSNumber)?.doubleValue
                ?? (dict["ts"] as? NSNumber)?.doubleValue
                ?? (dict["visitedAt"] as? NSNumber)?.doubleValue
            let date: Date
            if let rawTs, rawTs > 0 {
                date = Date(timeIntervalSince1970: rawTs > 1_000_000_000_000 ? rawTs / 1000.0 : rawTs)
            } else {
                date = Date()
            }
            return HistoryEntry(url: url, title: title, timestamp: date)
        }
    }

    func recordHistory(url: String, title: String) {
        guard activeSpaceId != "private", activeSpace.isPrivate == false else { return }
        if history.first?.url == url { return }
        history.insert(HistoryEntry(url: url, title: title, timestamp: Date()), at: 0)
        if history.count > 200 { history.removeLast() }
        Task {
            _ = await DesktopCoreBridge.shared.call("history_add", payload: ["url": url, "title": title])
        }
    }

    func clearHistory() {
        history.removeAll()
        Task {
            _ = await DesktopCoreBridge.shared.call("history_clear")
        }
    }

    func openFindBar() {
        guard let tab = activeTab, !tab.showingHome else { return }
        showFindBar = true
        findStatus = ""
    }

    func closeFindBar() {
        showFindBar = false
        findStatus = ""
    }

    func findInPage(forward: Bool = true) {
        guard let tab = activeTab, !tab.showingHome else { return }
        let q = findQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { findStatus = ""; return }
        guard let encoded = try? JSONSerialization.data(withJSONObject: [q]),
              let arrStr = String(data: encoded, encoding: .utf8) else { return }
        let backwards = forward ? "false" : "true"
        let js = "window.find(\(arrStr)[0], false, \(backwards), true, false, false, false);"
        tab.webView.evaluateJavaScript(js) { [weak self] result, _ in
            Task { @MainActor in
                let found = (result as? Bool) ?? false
                self?.findStatus = found ? "" : "No matches"
            }
        }
    }

    func zoomIn() {
        guard let tab = activeTab, !tab.showingHome else { return }
        let next = min(3.0, (tab.webView.pageZoom * 10.0).rounded() / 10.0 + 0.1)
        tab.webView.pageZoom = next
        currentZoomPercent = Int((next * 100.0).rounded())
    }

    func zoomOut() {
        guard let tab = activeTab, !tab.showingHome else { return }
        let next = max(0.5, (tab.webView.pageZoom * 10.0).rounded() / 10.0 - 0.1)
        tab.webView.pageZoom = next
        currentZoomPercent = Int((next * 100.0).rounded())
    }

    func zoomReset() {
        guard let tab = activeTab else { return }
        tab.webView.pageZoom = 1.0
        currentZoomPercent = 100
    }

    func switchToSpaceIndex(_ index: Int) {
        guard index >= 0 && index < spaces.count else { return }
        switchSpace(spaces[index].id)
    }

    func selectSpaceTabIndex(_ index: Int) {
        let list = spaceTabs
        guard index >= 0 && index < list.count else { return }
        selectTab(list[index])
    }

    func switchSpace(_ spaceId: String) {
        guard let space = spaces.first(where: { $0.id == spaceId }) else { return }
        activeSpaceId = spaceId
        if let existing = tabs.first(where: { $0.spaceId == spaceId }) {
            selectTab(existing)
        } else {
            newTab(isPrivate: space.isPrivate, inSpace: spaceId)
        }
        Task { await refreshSitePermissions() }
    }

    func newTab(isPrivate: Bool = false, inSpace: String? = nil, url: String? = nil, pinned: Bool = false) {
        let targetSpaceId = inSpace ?? (isPrivate ? "private" : activeSpaceId)
        let spaceIsPrivate = spaces.first(where: { $0.id == targetSpaceId })?.isPrivate ?? isPrivate
        if targetSpaceId != activeSpaceId { activeSpaceId = targetSpaceId }
        let tab = makeTab(spaceId: targetSpaceId, isPrivate: spaceIsPrivate, isPinned: pinned)
        tabs.append(tab)
        activeTabID = tab.id
        addressInput = ""
        if let url, !url.isEmpty {
            tab.navigate(url)
            addressInput = url
        }
        scheduleMcpSnapshotUpdate()
    }

    func spaceName(for spaceId: String) -> String {
        spaces.first(where: { $0.id == spaceId })?.name ?? "Personal"
    }

    func closeTab(_ id: UUID) {
        guard let idx = tabs.firstIndex(where: { $0.id == id }) else { return }
        let closing = tabs[idx]
        let removedSpace = closing.spaceId
        let spaceIsPrivate = spaces.first(where: { $0.id == removedSpace })?.isPrivate ?? false
        let trimmedUrl = closing.urlString.trimmingCharacters(in: .whitespacesAndNewlines)

        // Record only non-private, non-empty-Home tabs (capped at 15).
        if !closing.isPrivate,
           !spaceIsPrivate,
           removedSpace != "private",
           !closing.showingHome,
           !trimmedUrl.isEmpty,
           trimmedUrl != "browseros://home",
           trimmedUrl != "rachana://home",
           URL(string: trimmedUrl) != nil {
            let fallbackTitle = URL(string: trimmedUrl)?.host ?? trimmedUrl
            let cleanTitle = closing.title.trimmingCharacters(in: .whitespacesAndNewlines)
            let entry = ClosedTabEntry(
                title: cleanTitle.isEmpty ? fallbackTitle : cleanTitle,
                url: trimmedUrl,
                spaceId: removedSpace,
                isPinned: closing.isPinned,
                closedAt: Date()
            )
            recentlyClosedTabs.insert(entry, at: 0)
            if recentlyClosedTabs.count > maxRecentlyClosedTabs {
                recentlyClosedTabs.removeLast(recentlyClosedTabs.count - maxRecentlyClosedTabs)
            }
        }

        if splitTabID == id { splitTabID = nil }
        tabs.remove(at: idx)
        if activeTabID == id {
            if let sameSpace = tabs.last(where: { $0.spaceId == removedSpace }) {
                selectTab(sameSpace)
            } else {
                newTab(isPrivate: spaceIsPrivate, inSpace: removedSpace)
            }
        }
        scheduleMcpSnapshotUpdate()
    }

    func reopenClosedTab(_ entry: ClosedTabEntry? = nil) {
        let item: ClosedTabEntry?
        if let entry, let idx = recentlyClosedTabs.firstIndex(where: { $0.id == entry.id }) {
            item = recentlyClosedTabs.remove(at: idx)
        } else if !recentlyClosedTabs.isEmpty {
            item = recentlyClosedTabs.removeFirst()
        } else {
            item = nil
        }
        guard let target = item else { return }

        let targetSpace = spaces.first(where: { $0.id == target.spaceId && !$0.isPrivate })
            ?? spaces.first(where: { !$0.isPrivate })
        let targetSpaceId = targetSpace?.id ?? "personal"
        let switchedSpace = (targetSpaceId != activeSpaceId)

        newTab(isPrivate: false, inSpace: targetSpaceId, url: target.url, pinned: target.isPinned)
        if let reopened = activeTab, !target.title.isEmpty {
            reopened.title = target.title
        }
        currentZoomPercent = 100
        if switchedSpace {
            Task { await refreshSitePermissions() }
        }
        showToast("Reopened “\(target.title)” in \(targetSpace?.name ?? "Personal")", icon: "arrow.uturn.backward.circle.fill")
    }

    func clearRecentlyClosedTabs() {
        recentlyClosedTabs.removeAll()
    }

    func clearTodayTabs() {
        for id in todaySpaceTabs.map({ $0.id }) { closeTab(id) }
    }

    func archiveStaleTodayTabs() {
        for id in staleTodaySpaceTabs.map({ $0.id }) { closeTab(id) }
    }

    func togglePinTab(_ tab: BrowserTab) {
        guard !tab.isPrivate else { return }
        tab.isPinned.toggle()
        objectWillChange.send()
    }

    func canMoveTab(_ tab: BrowserTab, offset: Int) -> Bool {
        let peers = tabs.filter { $0.spaceId == tab.spaceId && $0.isPinned == tab.isPinned }
        guard let pos = peers.firstIndex(where: { $0.id == tab.id }) else { return false }
        let target = pos + offset
        return target >= 0 && target < peers.count
    }

    func moveTab(_ tab: BrowserTab, offset: Int) {
        let peers = tabs.filter { $0.spaceId == tab.spaceId && $0.isPinned == tab.isPinned }
        guard let pos = peers.firstIndex(where: { $0.id == tab.id }) else { return }
        let target = pos + offset
        guard target >= 0 && target < peers.count else { return }
        let other = peers[target]
        guard let i = tabs.firstIndex(where: { $0.id == tab.id }),
              let j = tabs.firstIndex(where: { $0.id == other.id }) else { return }
        tabs.swapAt(i, j)
    }

    func moveTab(_ tab: BrowserTab, toSpace targetSpaceId: String) {
        // Strictly block private tabs from moving into regular spaces (and vice versa).
        guard !tab.isPrivate,
              let targetSpace = spaces.first(where: { $0.id == targetSpaceId }),
              !targetSpace.isPrivate,
              tab.spaceId != targetSpaceId,
              let idx = tabs.firstIndex(where: { $0.id == tab.id }) else {
            return
        }

        let wasActive = (activeTabID == tab.id)
        let wasSplit = (splitTabID == tab.id)
        let preservedUrl = tab.showingHome ? nil : tab.urlString
        let preservedTitle = tab.title
        let preservedPinned = tab.isPinned

        // Recreate inside the target Space's isolated WKWebsiteDataStore.
        let moved = makeTab(spaceId: targetSpaceId, isPrivate: false, isPinned: preservedPinned)
        if let url = preservedUrl, !url.isEmpty {
            moved.title = preservedTitle
            moved.navigate(url)
        }

        if wasSplit { splitTabID = nil }
        tabs.remove(at: idx)
        tabs.append(moved)

        if wasActive {
            activeSpaceId = targetSpaceId
            activeTabID = moved.id
            addressInput = preservedUrl ?? ""
            currentZoomPercent = Int((moved.webView.pageZoom * 100.0).rounded())
            Task { await refreshSitePermissions() }
        }
    }

    func toggleSplitView() {
        if splitTabID != nil { splitTabID = nil; return }
        if let other = spaceTabs.first(where: { $0.id != activeTabID }) {
            splitTabID = other.id
        } else {
            let second = makeTab(spaceId: activeSpaceId, isPrivate: activeSpace.isPrivate)
            tabs.append(second)
            splitTabID = second.id
        }
    }

    func selectTab(_ tab: BrowserTab) {
        tab.lastActiveAt = Date()
        activeSpaceId = tab.spaceId
        activeTabID = tab.id
        addressInput = tab.showingHome ? "" : tab.urlString
        currentZoomPercent = Int((tab.webView.pageZoom * 100.0).rounded())
        scheduleMcpSnapshotUpdate()
    }

    func togglePanel(_ panel: RightPanel) {
        rightPanel = (rightPanel == panel) ? .none : panel
    }

    func openCommandPalette() {
        commandQuery = activeTab?.showingHome == false ? (activeTab?.urlString ?? "") : ""
        showCommandPalette = true
    }

    func openAboutSheet() {
        showShortcutsSheet = false
        showAboutSheet = true
    }

    func toggleShortcutsSheet() {
        if showShortcutsSheet {
            showShortcutsSheet = false
        } else {
            showAboutSheet = false
            showShortcutsSheet = true
        }
    }

    var displayFilterRuleCount: String {
        (filterCount > 0 ? filterCount : 100_899).formatted()
    }

    func executeCommandInput(_ raw: String? = nil) {
        let q = (raw ?? commandQuery).trimmingCharacters(in: .whitespacesAndNewlines)
        showCommandPalette = false
        commandQuery = ""
        guard !q.isEmpty else { return }
        activeTab?.navigate(q)
        addressInput = q
    }

    // MARK: Favorites

    func addCurrentToFavorites() {
        guard let tab = activeTab, !tab.isPrivate, !tab.showingHome, !tab.urlString.isEmpty else { return }
        guard !favorites.contains(where: { $0.url == tab.urlString }) else { return }
        favorites.append(FavoriteTile(title: String(tab.title.prefix(16)), url: tab.urlString, symbol: "globe"))
        saveFavorites()
    }

    func removeFavorite(_ url: String) {
        favorites.removeAll(where: { $0.url == url })
        saveFavorites()
    }

    private func loadFavorites() {
        if let data = try? Data(contentsOf: stateFileURL),
           let decoded = try? JSONDecoder().decode([FavoriteTile].self, from: data),
           !decoded.isEmpty {
            favorites = decoded
            return
        }
        // Fallback check for legacy Application Support/browserOS favorites data.
        if let legacyData = try? Data(contentsOf: legacyStateFileURL),
           let decoded = try? JSONDecoder().decode([FavoriteTile].self, from: legacyData),
           !decoded.isEmpty {
            favorites = decoded
            saveFavorites()
        }
    }

    private func saveFavorites() {
        let dir = stateFileURL.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(favorites) {
            try? data.write(to: stateFileURL, options: .atomic)
        }
    }

    // MARK: Bookmarks (+ HTML Import / Export)

    func refreshBookmarks() async {
        let res = await DesktopCoreBridge.shared.call("bookmarks_list")
        if let arr = res["bookmarks"] as? [[String: Any]] {
            applyBookmarkArray(arr)
        }
    }

    private func applyBookmarkArray(_ arr: [[String: Any]]) {
        bookmarks = arr.compactMap { dict in
            guard let url = dict["url"] as? String else { return nil }
            return BookmarkEntry(
                url: url,
                title: (dict["title"] as? String) ?? url,
                folder: (dict["folder"] as? String) ?? "",
                favorite: (dict["favorite"] as? Bool) ?? false
            )
        }
    }

    func toggleBookmarkCurrentPage() {
        guard let tab = activeTab, !tab.isPrivate, !tab.showingHome, !tab.urlString.isEmpty else { return }
        let exists = bookmarks.contains(where: { $0.url == tab.urlString })
        Task {
            if exists {
                _ = await DesktopCoreBridge.shared.call("bookmarks_remove", payload: ["url": tab.urlString])
            } else {
                _ = await DesktopCoreBridge.shared.call("bookmarks_add", payload: [
                    "url": tab.urlString,
                    "title": tab.title,
                    "folder": activeSpace.name
                ])
            }
            await refreshBookmarks()
        }
    }

    func removeBookmark(_ url: String) {
        Task {
            _ = await DesktopCoreBridge.shared.call("bookmarks_remove", payload: ["url": url])
            await refreshBookmarks()
        }
    }

    func toggleBookmarkFavorite(_ url: String) {
        Task {
            let res = await DesktopCoreBridge.shared.call("bookmarks_toggle_favorite", payload: ["url": url])
            if (res["ok"] as? Bool) == true {
                if let arr = res["bookmarks"] as? [[String: Any]] {
                    applyBookmarkArray(arr)
                } else {
                    await refreshBookmarks()
                }
                let isFav = (res["favorite"] as? Bool)
                    ?? bookmarks.first(where: { $0.url == url })?.favorite
                    ?? false
                bookmarkStatusMessage = isFav ? "Added to favorites." : "Removed from favorites."
            } else if isUnknownCommandError(res) {
                bookmarkStatusMessage = "Favorite toggle requires updated browseros-core.jar."
            } else {
                bookmarkStatusMessage = (res["error"] as? String) ?? "Failed to update favorite."
            }
        }
    }

    func exportBookmarksJson() {
        Task {
            let res = await DesktopCoreBridge.shared.call("bookmarks_export_json")
            if (res["ok"] as? Bool) == false {
                if isUnknownCommandError(res) {
                    bookmarkStatusMessage = "JSON backup requires updated browseros-core.jar."
                } else {
                    bookmarkStatusMessage = (res["error"] as? String) ?? "JSON backup failed."
                }
                return
            }
            guard let json = res["json"] as? String else {
                bookmarkStatusMessage = isUnknownCommandError(res)
                    ? "JSON backup requires updated browseros-core.jar."
                    : ((res["error"] as? String) ?? "JSON backup returned empty payload.")
                return
            }
            let panel = NSSavePanel()
            panel.nameFieldStringValue = "rachana-bookmarks.json"
            panel.allowedContentTypes = [.json]
            panel.prompt = "Backup"
            if panel.runModal() == .OK, let dest = panel.url {
                do {
                    try json.write(to: dest, atomically: true, encoding: .utf8)
                    let count = (res["count"] as? Int) ?? bookmarks.count
                    bookmarkStatusMessage = "Backed up \(count) bookmark(s) to JSON."
                } catch {
                    bookmarkStatusMessage = "JSON backup failed: \(error.localizedDescription)"
                }
            }
        }
    }

    func importBookmarksJson() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.json]
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Restore"
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }

        let maxBytes = 8 * 1024 * 1024
        if let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
           let size = attrs[.size] as? NSNumber,
           size.intValue > maxBytes {
            bookmarkStatusMessage = "JSON backup exceeds the 8 MB limit."
            return
        }

        guard let json = try? String(contentsOf: fileURL, encoding: .utf8) else {
            bookmarkStatusMessage = "Could not read selected JSON file."
            return
        }

        Task {
            let res = await DesktopCoreBridge.shared.call("bookmarks_import_json", payload: ["json": json])
            if (res["ok"] as? Bool) == true {
                if let arr = res["bookmarks"] as? [[String: Any]] {
                    applyBookmarkArray(arr)
                } else {
                    await refreshBookmarks()
                }
                let imported = (res["imported"] as? Int) ?? 0
                let dupes = (res["skippedDuplicates"] as? Int) ?? 0
                let invalid = (res["skippedInvalid"] as? Int) ?? 0
                bookmarkStatusMessage = "Restored \(imported), skipped \(dupes) dup, \(invalid) invalid."
            } else if isUnknownCommandError(res) {
                bookmarkStatusMessage = "JSON restore requires updated browseros-core.jar."
            } else {
                bookmarkStatusMessage = (res["error"] as? String) ?? "JSON restore failed."
            }
        }
    }

    func importBookmarksHtml() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.html]
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Import"
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }

        guard let html = (try? String(contentsOf: fileURL, encoding: .utf8))
                ?? (try? String(contentsOf: fileURL, encoding: .isoLatin1)) else {
            bookmarkStatusMessage = "Could not read selected HTML file."
            return
        }

        Task {
            let res = await DesktopCoreBridge.shared.call("bookmarks_import_html", payload: ["html": html])
            if (res["ok"] as? Bool) == true {
                if let arr = res["bookmarks"] as? [[String: Any]] {
                    applyBookmarkArray(arr)
                } else {
                    await refreshBookmarks()
                }
                let imported = (res["imported"] as? Int) ?? 0
                let dupes = (res["skippedDuplicates"] as? Int) ?? 0
                let invalid = (res["skippedInvalid"] as? Int) ?? 0
                bookmarkStatusMessage = "Imported \(imported), skipped \(dupes) dup, \(invalid) invalid."
            } else {
                bookmarkStatusMessage = (res["error"] as? String) ?? "Bookmark import failed."
            }
        }
    }

    func exportBookmarksHtml() {
        Task {
            let res = await DesktopCoreBridge.shared.call("export_bookmarks_html")
            guard let html = res["html"] as? String else {
                bookmarkStatusMessage = (res["error"] as? String) ?? "Export failed."
                return
            }
            let panel = NSSavePanel()
            panel.nameFieldStringValue = "rachana-bookmarks.html"
            panel.allowedContentTypes = [.html]
            if panel.runModal() == .OK, let dest = panel.url {
                do {
                    try html.write(to: dest, atomically: true, encoding: .utf8)
                    bookmarkStatusMessage = "Exported \(bookmarks.count) bookmark(s)."
                } catch {
                    bookmarkStatusMessage = "Export failed: \(error.localizedDescription)"
                }
            }
        }
    }

    // MARK: Chromium / Chrome / Brave / Arc / Edge Bookmark Import (Bookmarks Only)

    func detectChromiumBrowsers() {
        let fm = FileManager.default
        guard let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            detectedChromiumBrowsers = []
            return
        }
        let candidates: [(browser: String, profile: String, relPath: String)] = [
            ("Google Chrome", "Default", "Google/Chrome/Default/Bookmarks"),
            ("Brave", "Default", "BraveSoftware/Brave-Browser/Default/Bookmarks"),
            ("Arc", "Default", "Arc/User Data/Default/Bookmarks"),
            ("Microsoft Edge", "Default", "Microsoft Edge/Default/Bookmarks")
        ]
        var found: [DetectedBrowserBookmarks] = []
        for item in candidates {
            let fileURL = appSupport.appendingPathComponent(item.relPath)
            if fm.isReadableFile(atPath: fileURL.path) {
                let attrs = try? fm.attributesOfItem(atPath: fileURL.path)
                let sizeBytes = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
                found.append(DetectedBrowserBookmarks(
                    browserName: item.browser,
                    profileName: item.profile,
                    path: fileURL.path,
                    fileSizeBytes: sizeBytes
                ))
            }
        }
        detectedChromiumBrowsers = found
    }

    func openChromiumImportSheet() {
        detectChromiumBrowsers()
        showChromiumImportSheet = true
    }

    func importChromiumBookmarks(fromDetected item: DetectedBrowserBookmarks) {
        importChromiumBookmarks(fromFileURL: URL(fileURLWithPath: item.path), sourceName: item.browserName)
    }

    func pickAndImportChromiumBookmarks() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Import Bookmarks"
        panel.message = "Select a Chromium Bookmarks file. Imports bookmarks only — never reads passwords, cookies, or history."
        if let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first {
            panel.directoryURL = appSupport
        }
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }
        let parentFolder = fileURL.deletingLastPathComponent().deletingLastPathComponent().lastPathComponent
        let sourceLabel = parentFolder.isEmpty ? "Browser" : parentFolder
        importChromiumBookmarks(fromFileURL: fileURL, sourceName: sourceLabel)
    }

    private func importChromiumBookmarks(fromFileURL fileURL: URL, sourceName: String) {
        guard !chromiumImportBusy else { return }
        let maxBytes = 8 * 1024 * 1024
        if let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
           let size = attrs[.size] as? NSNumber,
           size.intValue > maxBytes {
            bookmarkStatusMessage = "Selected Bookmarks file exceeds the 8 MB limit."
            return
        }
        guard let rawJson = try? String(contentsOf: fileURL, encoding: .utf8) else {
            bookmarkStatusMessage = "Could not read \(sourceName) Bookmarks file."
            return
        }

        chromiumImportBusy = true
        Task {
            defer { self.chromiumImportBusy = false }
            let res = await DesktopCoreBridge.shared.call("bookmarks_import_chromium", payload: [
                "json": rawJson,
                "browser": sourceName,
                "source": sourceName
            ])
            if (res["ok"] as? Bool) == true {
                if let arr = res["bookmarks"] as? [[String: Any]] {
                    applyBookmarkArray(arr)
                } else {
                    await refreshBookmarks()
                }
                let imported = (res["imported"] as? Int) ?? 0
                let dupes = (res["skippedDuplicates"] as? Int) ?? 0
                let invalid = (res["skippedInvalid"] as? Int) ?? 0
                bookmarkStatusMessage = "Imported \(imported) from \(sourceName), skipped \(dupes) dup, \(invalid) invalid."
                showToast("Imported \(imported) bookmark(s) from \(sourceName)", icon: "bookmark.fill")
                return
            }

            if isUnknownCommandError(res) {
                // Graceful fallback when browseros-core.jar does not yet include bookmarks_import_chromium.
                guard let convertedJson = convertChromiumBookmarksJsonToStoreFormat(rawJson) else {
                    bookmarkStatusMessage = "Could not parse \(sourceName) Bookmarks JSON."
                    return
                }
                let fallbackRes = await DesktopCoreBridge.shared.call("bookmarks_import_json", payload: [
                    "json": convertedJson
                ])
                if (fallbackRes["ok"] as? Bool) == true {
                    if let arr = fallbackRes["bookmarks"] as? [[String: Any]] {
                        applyBookmarkArray(arr)
                    } else {
                        await refreshBookmarks()
                    }
                    let imported = (fallbackRes["imported"] as? Int) ?? 0
                    let dupes = (fallbackRes["skippedDuplicates"] as? Int) ?? 0
                    let invalid = (fallbackRes["skippedInvalid"] as? Int) ?? 0
                    bookmarkStatusMessage = "Imported \(imported) from \(sourceName), skipped \(dupes) dup, \(invalid) invalid."
                    showToast("Imported \(imported) bookmark(s) from \(sourceName)", icon: "bookmark.fill")
                } else {
                    bookmarkStatusMessage = (fallbackRes["error"] as? String) ?? "Chromium bookmark import failed."
                }
                return
            }

            bookmarkStatusMessage = (res["error"] as? String) ?? "Chromium bookmark import failed."
        }
    }

    private func convertChromiumBookmarksJsonToStoreFormat(_ rawJson: String) -> String? {
        guard let data = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let roots = root["roots"] as? [String: Any] else {
            return nil
        }
        var extracted: [[String: Any]] = []
        var seen = Set<String>()

        func walk(node: [String: Any], folderParts: [String], depth: Int) {
            if depth > 8 || extracted.count >= 10_000 { return }
            let type = (node["type"] as? String)?.lowercased() ?? ""
            if type == "url", let rawUrl = node["url"] as? String {
                let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
                guard trimmed.hasPrefix("https://"), seen.insert(trimmed).inserted else { return }
                let title = ((node["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let folder = folderParts.prefix(5).joined(separator: "/")
                extracted.append([
                    "url": trimmed,
                    "title": title.isEmpty ? trimmed : title,
                    "folder": folder,
                    "favorite": false
                ])
                return
            }
            if let children = node["children"] as? [[String: Any]] {
                let name = ((node["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                var nextParts = folderParts
                if !name.isEmpty {
                    nextParts.append(name)
                }
                for child in children {
                    walk(node: child, folderParts: nextParts, depth: depth + 1)
                }
            }
        }

        for key in roots.keys.sorted() {
            if let rootNode = roots[key] as? [String: Any] {
                walk(node: rootNode, folderParts: [], depth: 0)
            }
        }
        let wrapper: [String: Any] = ["bookmarks": extracted]
        guard let outData = try? JSONSerialization.data(withJSONObject: wrapper),
              let outStr = String(data: outData, encoding: .utf8) else {
            return nil
        }
        return outStr
    }

    // MARK: Drop & Sync Prep (Pure-Java Core Verification)

    func generateDropPairingPin() {
        guard !dropPairingBusy else { return }
        dropPairingBusy = true
        dropPairingPinError = ""
        Task {
            defer { self.dropPairingBusy = false }
            let res = await DesktopCoreBridge.shared.call("drop_pairing_pin")
            if (res["ok"] as? Bool) == true, let pin = res["pin"] as? String, !pin.isEmpty {
                self.dropPairingPin = pin
            } else if isUnknownCommandError(res) {
                self.dropPairingPinError = "drop_pairing_pin requires updated browseros-core.jar."
            } else {
                self.dropPairingPinError = (res["error"] as? String) ?? "Failed to generate pairing PIN."
            }
        }
    }

    func copyDropPairingPin() {
        guard !dropPairingPin.isEmpty else { return }
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(dropPairingPin, forType: .string)
        showToast("Copied 6-digit Pairing PIN", icon: "doc.on.doc")
    }

    func pickLocalFileForDropCheck() {
        guard !dropSanitizeBusy else { return }
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Select"
        panel.message = "Select a local file to compute byte size & SHA-256 and verify via DropProtocol."
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }

        dropFilenameInput = fileURL.lastPathComponent
        dropSanitizeBusy = true
        Task {
            let computed: (size: Int64, sha: String)? = await Task.detached(priority: .userInitiated) {
                guard let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
                      let sizeNum = attrs[.size] as? NSNumber,
                      let fh = try? FileHandle(forReadingFrom: fileURL) else {
                    return nil
                }
                defer { try? fh.close() }
                var hasher = SHA256()
                do {
                    while let chunk = try fh.read(upToCount: 65_536), !chunk.isEmpty {
                        hasher.update(data: chunk)
                    }
                } catch {
                    return nil
                }
                let hex = hasher.finalize().map { String(format: "%02x", $0) }.joined()
                return (sizeNum.int64Value, hex)
            }.value

            self.dropSanitizeBusy = false
            guard let computed else {
                self.dropSanitizeResult = DropSanitizeResult(
                    ok: false, safeName: "", sanitized: false, sizeBytes: 0,
                    expectedSha256: "", hasSha256: false, status: "ERROR",
                    requiresApproval: false, error: "Could not read selected file to compute SHA-256."
                )
                return
            }
            self.dropFileSizeInput = "\(computed.size)"
            self.dropSha256Input = computed.sha
            self.verifyDropFileOffer()
        }
    }

    func verifyDropFileOffer() {
        guard !dropSanitizeBusy else { return }
        let sizeTrimmed = dropFileSizeInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let sizeBytes: Int64
        if sizeTrimmed.isEmpty {
            sizeBytes = 0
        } else if let parsed = Int64(sizeTrimmed) {
            sizeBytes = parsed
        } else {
            dropSanitizeResult = DropSanitizeResult(
                ok: false, safeName: "", sanitized: false, sizeBytes: 0,
                expectedSha256: "", hasSha256: false, status: "INVALID",
                requiresApproval: false, error: "File size must be a valid integer byte count."
            )
            return
        }

        let sha = dropSha256Input.trimmingCharacters(in: .whitespacesAndNewlines)
        dropSanitizeBusy = true
        Task {
            defer { self.dropSanitizeBusy = false }
            let res = await DesktopCoreBridge.shared.call("drop_sanitize_file", payload: [
                "filename": dropFilenameInput,
                "sizeBytes": sizeBytes,
                "expectedSha256": sha
            ])
            if isUnknownCommandError(res) {
                self.dropSanitizeResult = DropSanitizeResult(
                    ok: false, safeName: "", sanitized: false, sizeBytes: sizeBytes,
                    expectedSha256: sha, hasSha256: !sha.isEmpty, status: "UNAVAILABLE",
                    requiresApproval: false, error: "drop_sanitize_file requires updated browseros-core.jar."
                )
                return
            }
            guard (res["ok"] as? Bool) == true else {
                self.dropSanitizeResult = DropSanitizeResult(
                    ok: false, safeName: "", sanitized: false, sizeBytes: sizeBytes,
                    expectedSha256: sha, hasSha256: !sha.isEmpty, status: "REJECTED",
                    requiresApproval: false, error: (res["error"] as? String) ?? "Offer verification failed."
                )
                return
            }
            self.dropSanitizeResult = DropSanitizeResult(
                ok: true,
                safeName: (res["safeName"] as? String) ?? "shared-file",
                sanitized: (res["sanitized"] as? Bool) ?? false,
                sizeBytes: (res["sizeBytes"] as? NSNumber)?.int64Value ?? sizeBytes,
                expectedSha256: (res["expectedSha256"] as? String) ?? "",
                hasSha256: (res["hasSha256"] as? Bool) ?? false,
                status: (res["status"] as? String) ?? "PENDING_APPROVAL",
                requiresApproval: (res["requiresApproval"] as? Bool) ?? true,
                error: ""
            )
        }
    }

    func importSyncSnapshotJson() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.json]
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.prompt = "Load Snapshot"
        panel.message = "Select a bookmarks JSON snapshot to compare against your current regular bookmarks."
        guard panel.runModal() == .OK, let fileURL = panel.url else { return }

        let maxBytes = 8 * 1024 * 1024
        if let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
           let size = attrs[.size] as? NSNumber,
           size.intValue > maxBytes {
            syncPlanResult = BookmarkSyncPlanResult(
                ok: false, lastSyncMs: 0, excluded: 0, forbiddenScopes: [],
                uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                actions: [], error: "Snapshot JSON exceeds the 8 MB limit."
            )
            return
        }

        guard let raw = try? String(contentsOf: fileURL, encoding: .utf8) else {
            syncPlanResult = BookmarkSyncPlanResult(
                ok: false, lastSyncMs: 0, excluded: 0, forbiddenScopes: [],
                uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                actions: [], error: "Could not read selected snapshot JSON as UTF-8 text."
            )
            return
        }

        syncSnapshotFileName = fileURL.lastPathComponent
        syncSnapshotRawJson = raw
        if let data = raw.data(using: .utf8),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let lastMs = (root["lastSyncMs"] as? NSNumber)?.int64Value,
           lastMs >= 0 {
            syncLastSyncMsInput = "\(lastMs)"
        }
        previewBookmarkSyncPlan()
    }

    func previewBookmarkSyncPlan() {
        guard !syncPlanBusy else { return }
        let lastSyncTrimmed = syncLastSyncMsInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let lastSyncMs: Int64
        if lastSyncTrimmed.isEmpty {
            lastSyncMs = 0
        } else if let parsed = Int64(lastSyncTrimmed), parsed >= 0 {
            lastSyncMs = parsed
        } else {
            syncPlanResult = BookmarkSyncPlanResult(
                ok: false, lastSyncMs: 0, excluded: 0, forbiddenScopes: [],
                uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                actions: [], error: "Last Sync (ms) must be a non-negative integer."
            )
            return
        }

        let trimmedJson = syncSnapshotRawJson.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedJson.isEmpty,
              let rawData = trimmedJson.data(using: .utf8),
              let parsedRoot = try? JSONSerialization.jsonObject(with: rawData) else {
            syncPlanResult = BookmarkSyncPlanResult(
                ok: false, lastSyncMs: lastSyncMs, excluded: 0, forbiddenScopes: [],
                uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                actions: [], error: "Import or paste a valid JSON bookmark snapshot first."
            )
            return
        }

        let remoteAnyArray: [Any]
        if let arr = parsedRoot as? [Any] {
            remoteAnyArray = arr
        } else if let dict = parsedRoot as? [String: Any] {
            if let arr = dict["bookmarks"] as? [Any] {
                remoteAnyArray = arr
            } else if let arr = dict["remote"] as? [Any] {
                remoteAnyArray = arr
            } else if let arr = dict["items"] as? [Any] {
                remoteAnyArray = arr
            } else {
                syncPlanResult = BookmarkSyncPlanResult(
                    ok: false, lastSyncMs: lastSyncMs, excluded: 0, forbiddenScopes: [],
                    uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                    actions: [], error: "JSON object must contain a 'bookmarks', 'remote', or 'items' array."
                )
                return
            }
        } else {
            syncPlanResult = BookmarkSyncPlanResult(
                ok: false, lastSyncMs: lastSyncMs, excluded: 0, forbiddenScopes: [],
                uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                actions: [], error: "Snapshot JSON must be an array or an object with a 'bookmarks' array."
            )
            return
        }

        let remotePayload: [[String: Any]] = remoteAnyArray.map { item in
            if let dict = item as? [String: Any] {
                return normalizeSyncBookmarkDict(dict)
            }
            return ["url": ""]
        }

        syncPlanBusy = true
        Task {
            defer { self.syncPlanBusy = false }
            let expRes = await DesktopCoreBridge.shared.call("bookmarks_export_json")
            var localPayload: [[String: Any]] = []
            if (expRes["ok"] as? Bool) == true,
               let expJson = expRes["json"] as? String,
               let expData = expJson.data(using: .utf8),
               let expObj = try? JSONSerialization.jsonObject(with: expData) as? [String: Any],
               let expArr = expObj["bookmarks"] as? [[String: Any]] {
                localPayload = expArr.map { self.normalizeSyncBookmarkDict($0) }
            } else {
                localPayload = self.bookmarks.map { ["url": $0.url, "title": $0.title, "updatedAt": 0] }
            }

            let res = await DesktopCoreBridge.shared.call("sync_plan_bookmarks", payload: [
                "lastSyncMs": lastSyncMs,
                "local": localPayload,
                "remote": remotePayload
            ])
            if isUnknownCommandError(res) {
                self.syncPlanResult = BookmarkSyncPlanResult(
                    ok: false, lastSyncMs: lastSyncMs, excluded: 0, forbiddenScopes: [],
                    uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                    actions: [], error: "sync_plan_bookmarks requires updated browseros-core.jar."
                )
                return
            }
            guard (res["ok"] as? Bool) == true else {
                self.syncPlanResult = BookmarkSyncPlanResult(
                    ok: false, lastSyncMs: lastSyncMs, excluded: 0, forbiddenScopes: [],
                    uploadCount: 0, downloadCount: 0, conflictCount: 0, inSyncCount: 0,
                    actions: [], error: (res["error"] as? String) ?? "Sync plan calculation failed."
                )
                return
            }

            let rawActions = (res["actions"] as? [[String: Any]]) ?? []
            let items: [SyncPlanActionItem] = rawActions.compactMap { d in
                guard let key = d["canonicalKey"] as? String else { return nil }
                let url = (d["url"] as? String) ?? key
                let title = (d["title"] as? String) ?? url
                let action = (d["action"] as? String) ?? "IN_SYNC"
                let state = (d["state"] as? String) ?? action
                let localUpdatedAt = (d["localUpdatedAt"] as? NSNumber)?.int64Value ?? 0
                let remoteUpdatedAt = (d["remoteUpdatedAt"] as? NSNumber)?.int64Value ?? 0
                let localTitle = (d["localTitle"] as? String) ?? ""
                let remoteTitle = (d["remoteTitle"] as? String) ?? ""
                return SyncPlanActionItem(
                    url: url,
                    canonicalKey: key,
                    title: title,
                    action: action,
                    state: state,
                    localUpdatedAt: localUpdatedAt,
                    remoteUpdatedAt: remoteUpdatedAt,
                    localTitle: localTitle,
                    remoteTitle: remoteTitle
                )
            }

            self.syncPlanResult = BookmarkSyncPlanResult(
                ok: true,
                lastSyncMs: (res["lastSyncMs"] as? NSNumber)?.int64Value ?? lastSyncMs,
                excluded: (res["excluded"] as? NSNumber)?.intValue ?? 0,
                forbiddenScopes: (res["forbiddenScopes"] as? [String]) ?? [],
                uploadCount: (res["uploadCount"] as? NSNumber)?.intValue ?? 0,
                downloadCount: (res["downloadCount"] as? NSNumber)?.intValue ?? 0,
                conflictCount: (res["conflictCount"] as? NSNumber)?.intValue ?? 0,
                inSyncCount: (res["inSyncCount"] as? NSNumber)?.intValue ?? 0,
                actions: items,
                error: ""
            )
        }
    }

    private func normalizeSyncBookmarkDict(_ dict: [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:]
        if let url = dict["url"] as? String { out["url"] = url }
        if let title = dict["title"] as? String { out["title"] = title }
        if let updatedAt = (dict["updatedAt"] as? NSNumber)?.int64Value {
            out["updatedAt"] = updatedAt
        } else if let createdAt = (dict["createdAt"] as? NSNumber)?.int64Value {
            out["updatedAt"] = createdAt
        } else {
            out["updatedAt"] = 0
        }
        for key in ["isPrivate", "scope", "password", "apiKey", "privateKey", "sessionCookie", "secret", "token"] {
            if let val = dict[key] {
                out[key] = val
            }
        }
        return out
    }
}
