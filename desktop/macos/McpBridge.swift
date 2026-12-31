import AppKit
import Foundation

// MARK: - Local Loopback MCP Server Control & Bridge (127.0.0.1 only)

extension BrowserModel {

    var nonPrivateTabsForMcp: [BrowserTab] {
        tabs.filter { !isTabPrivateForMcp($0) }
    }

    var hiddenPrivateTabCountForMcp: Int {
        tabs.filter { isTabPrivateForMcp($0) }.count
    }

    var activePublicTabForMcp: BrowserTab? {
        guard let tab = activeTab, !isTabPrivateForMcp(tab) else { return nil }
        return tab
    }

    var mcpMaskedTokenDisplay: String {
        guard !mcpBearerToken.isEmpty else { return "(none)" }
        if mcpShowToken { return mcpBearerToken }
        return String(repeating: "•", count: min(20, max(12, mcpBearerToken.count)))
    }

    func mcpClientConfigSnippet(masked: Bool) -> String {
        let endpoint = mcpEndpoint.isEmpty ? "http://127.0.0.1:9200/mcp" : mcpEndpoint
        let tokenValue: String
        if mcpBearerToken.isEmpty {
            tokenValue = "<start-mcp-for-token>"
        } else if masked {
            tokenValue = mcpMaskedTokenDisplay
        } else {
            tokenValue = mcpBearerToken
        }
        return """
        {
          "mcpServers": {
            "rachana": {
              "type": "http",
              "url": "\(endpoint)",
              "headers": {
                "Authorization": "Bearer \(tokenValue)"
              }
            }
          }
        }
        """
    }

    func isTabPrivateForMcp(_ tab: BrowserTab) -> Bool {
        if tab.isPrivate || tab.spaceId == "private" { return true }
        return spaces.first(where: { $0.id == tab.spaceId })?.isPrivate == true
    }

    func toggleMcpServer() {
        if mcpRunning {
            stopMcpServer()
        } else {
            startMcpServer()
        }
    }

    func refreshMcpStatus() async {
        let res = await DesktopCoreBridge.shared.call("mcp_status")
        if isUnknownCommandError(res) {
            mcpCoreUnsupported = true
            mcpRunning = false
            mcpStatusMessage = "Local MCP bridge requires updated browseros-core.jar."
            return
        }
        mcpCoreUnsupported = false
        guard (res["ok"] as? Bool) == true else { return }
        let running = (res["running"] as? Bool) ?? false
        let parsedEndpoint = extractMcpEndpoint(from: res)
        let parsedToken = extractMcpToken(from: res)
        mcpRunning = running
        if !parsedEndpoint.isEmpty { mcpEndpoint = parsedEndpoint }
        if !parsedToken.isEmpty { mcpBearerToken = parsedToken }
        if running {
            mcpStatusMessage = "Listening on \(mcpEndpoint)"
            await pushMcpSnapshot()
            startMcpPolling()
        } else {
            mcpStatusMessage = "Local MCP server is stopped."
        }
    }

    func startMcpServer() {
        guard !mcpBusy, !mcpRunning else { return }
        mcpBusy = true
        mcpStatusMessage = "Starting 127.0.0.1 MCP server…"
        Task {
            defer { self.mcpBusy = false }
            let res = await DesktopCoreBridge.shared.call("mcp_start", payload: [:])
            if isUnknownCommandError(res) {
                self.mcpCoreUnsupported = true
                self.mcpRunning = false
                self.mcpStatusMessage = "MCP requires updated browseros-core.jar (mcp_start unavailable)."
                self.appendMcpActivity("mcp_start unavailable in browseros-core.jar", isError: true)
                return
            }
            self.mcpCoreUnsupported = false
            guard (res["ok"] as? Bool) == true else {
                let err = (res["error"] as? String) ?? "Failed to start local MCP server."
                self.mcpRunning = false
                self.mcpStatusMessage = err
                self.appendMcpActivity(err, isError: true)
                return
            }
            let endpoint = self.extractMcpEndpoint(from: res)
            let token = self.extractMcpToken(from: res)
            if !endpoint.isEmpty, !self.isLoopbackEndpoint(endpoint) {
                _ = await DesktopCoreBridge.shared.call("mcp_stop")
                self.mcpRunning = false
                self.mcpStatusMessage = "Blocked non-loopback MCP endpoint."
                self.appendMcpActivity("Blocked non-loopback endpoint: \(endpoint)", isError: true)
                return
            }
            self.mcpEndpoint = endpoint.isEmpty ? "http://127.0.0.1:9200/mcp" : endpoint
            self.mcpBearerToken = token
            self.mcpRunning = true
            self.mcpShowToken = false
            self.mcpStatusMessage = "Listening on \(self.mcpEndpoint)"
            self.appendMcpActivity("Started local MCP server at \(self.mcpEndpoint)", isError: false)
            await self.pushMcpSnapshot()
            self.startMcpPolling()
        }
    }

    func stopMcpServer() {
        mcpPollTask?.cancel()
        mcpPollTask = nil
        mcpSnapshotDebounceTask?.cancel()
        mcpSnapshotDebounceTask = nil
        mcpPendingApprovals.removeAll()
        mcpHandledActionIds.removeAll()
        guard !mcpBusy else { return }
        mcpBusy = true
        Task {
            defer { self.mcpBusy = false }
            _ = await DesktopCoreBridge.shared.call("mcp_stop")
            self.mcpRunning = false
            self.mcpEndpoint = ""
            self.mcpBearerToken = ""
            self.mcpShowToken = false
            self.mcpStatusMessage = "Local MCP server is stopped."
            self.appendMcpActivity("Stopped local MCP server", isError: false)
        }
    }

    func stopMcpServerSync() {
        mcpPollTask?.cancel()
        mcpPollTask = nil
        mcpSnapshotDebounceTask?.cancel()
        mcpSnapshotDebounceTask = nil
        if mcpRunning {
            mcpRunning = false
            Task {
                _ = await DesktopCoreBridge.shared.call("mcp_stop")
            }
        }
    }

    func scheduleMcpSnapshotUpdate() {
        guard mcpRunning else { return }
        mcpSnapshotDebounceTask?.cancel()
        mcpSnapshotDebounceTask = Task {
            try? await Task.sleep(nanoseconds: 350_000_000)
            guard !Task.isCancelled, self.mcpRunning else { return }
            await self.pushMcpSnapshot()
        }
    }

    func pushMcpSnapshot() async {
        guard mcpRunning else { return }
        let publicTabs = nonPrivateTabsForMcp
        let activePublic = activePublicTabForMcp

        var activePageText = ""
        if let active = activePublic, !active.showingHome {
            let obs = await active.observeForAgent()
            activePageText = obs.text
        }

        let serializedTabs: [[String: Any]] = publicTabs.map { tab in
            var dict: [String: Any] = [
                "id": tab.id.uuidString,
                "tabId": tab.id.uuidString,
                "isPrivate": false,
                "spaceId": tab.spaceId,
                "space": spaceName(for: tab.spaceId),
                "title": tab.showingHome ? "New Tab" : tab.title,
                "url": tab.showingHome ? "" : tab.urlString,
                "active": (tab.id == activePublic?.id),
                "pinned": tab.isPinned,
                "isAgentControlled": tab.isAgentControlled,
                "blockedCount": tab.blockedCount,
                "consoleErrorCount": tab.consoleErrors.count
            ]
            if tab.id == activePublic?.id {
                dict["text"] = activePageText
            }
            return dict
        }

        var payload: [String: Any] = [
            "tabs": serializedTabs,
            "consoleErrors": activePublic.map { serializeConsoleErrors($0.consoleErrors, tabId: $0.id.uuidString) } ?? []
        ]
        if let active = activePublic, !active.showingHome, !active.urlString.isEmpty {
            payload["activePage"] = [
                "tabId": active.id.uuidString,
                "isPrivate": false,
                "url": active.urlString,
                "title": active.title,
                "text": activePageText
            ]
        }
        _ = await DesktopCoreBridge.shared.call("mcp_update_snapshot", payload: payload)
    }

    func startMcpPolling() {
        mcpPollTask?.cancel()
        mcpPollTask = Task {
            var tickCount = 0
            while !Task.isCancelled && self.mcpRunning {
                let res = await DesktopCoreBridge.shared.call("mcp_poll_actions")
                if self.isUnknownCommandError(res) {
                    self.mcpCoreUnsupported = true
                    self.mcpRunning = false
                    self.mcpStatusMessage = "MCP polling stopped (unknown command in core)."
                    break
                }
                if (res["ok"] as? Bool) == true {
                    let actions = (res["actions"] as? [[String: Any]])
                        ?? (res["requests"] as? [[String: Any]])
                        ?? (res["pending"] as? [[String: Any]])
                        ?? []
                    for action in actions {
                        await self.handleMcpAction(action)
                    }
                }
                tickCount += 1
                if tickCount % 4 == 0 && self.mcpRunning {
                    await self.pushMcpSnapshot()
                }
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
        }
    }

    private func handleMcpAction(_ dict: [String: Any]) async {
        let rawId = (dict["actionId"] as? String)
            ?? (dict["requestId"] as? String)
            ?? (dict["id"] as? String)
            ?? ((dict["id"] as? NSNumber)?.stringValue ?? "")
        guard !rawId.isEmpty, mcpHandledActionIds.insert(rawId).inserted else { return }

        let type = ((dict["type"] as? String)
            ?? (dict["action"] as? String)
            ?? (dict["tool"] as? String)
            ?? (dict["method"] as? String)
            ?? "").lowercased()
        let params = (dict["params"] as? [String: Any])
            ?? (dict["arguments"] as? [String: Any])
            ?? dict

        switch type {
        case "open_tab", "open_url", "navigate", "browser_open_tab", "rachana_open_tab":
            let rawUrl = ((params["url"] as? String) ?? (dict["url"] as? String) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let check = await DesktopCoreBridge.shared.call("check_url", payload: ["url": rawUrl])
            let cleanUrl = (check["url"] as? String) ?? rawUrl
            let secure = (check["secure"] as? Bool) ?? false
            let blocked = (check["blocked"] as? Bool) ?? false
            guard secure, !blocked else {
                await resolveMcpAction(
                    actionId: rawId,
                    ok: false,
                    approved: false,
                    error: "Blocked unsafe, tracker, or non-HTTPS URL."
                )
                appendMcpActivity("Blocked MCP open_tab: \(rawUrl)", isError: true)
                return
            }
            let reason = (params["reason"] as? String) ?? (dict["reason"] as? String) ?? "External MCP agent request"
            let openNewTab = (dict["newTab"] as? Bool) ?? (params["newTab"] as? Bool) ?? (type != "navigate")
            let pending = McpPendingAction(
                id: rawId,
                type: type,
                url: cleanUrl,
                tabId: (params["tabId"] as? String) ?? "",
                newTab: openNewTab,
                reason: reason,
                createdAt: Date()
            )
            mcpPendingApprovals.append(pending)
            appendMcpActivity("Approval requested to open \(cleanUrl)", isError: false)
            showToast("MCP approval needed to open \(URL(string: cleanUrl)?.host ?? cleanUrl)", icon: "network")

        case "list_tabs", "get_tabs", "tabs":
            let list = nonPrivateTabsForMcp.map { tab -> [String: Any] in
                [
                    "id": tab.id.uuidString,
                    "tabId": tab.id.uuidString,
                    "spaceId": tab.spaceId,
                    "title": tab.showingHome ? "New Tab" : tab.title,
                    "url": tab.showingHome ? "" : tab.urlString,
                    "active": (tab.id == activeTabID),
                    "isAgentControlled": tab.isAgentControlled,
                    "consoleErrorCount": tab.consoleErrors.count
                ]
            }
            await resolveMcpAction(actionId: rawId, ok: true, approved: true, extra: ["tabs": list])
            appendMcpActivity("Listed \(list.count) non-private tab(s) for MCP", isError: false)

        case "get_page_text", "read_page", "inspect_page", "get_page_content", "page_text":
            let requestedTabId = (params["tabId"] as? String) ?? (dict["tabId"] as? String) ?? ""
            guard let target = resolvePublicMcpTab(requestedTabId: requestedTabId) else {
                await resolveMcpAction(
                    actionId: rawId,
                    ok: false,
                    approved: false,
                    error: "Private Space tabs cannot be accessed via MCP."
                )
                appendMcpActivity("Denied MCP page inspection on Private/unavailable tab", isError: true)
                return
            }
            if target.showingHome {
                await resolveMcpAction(actionId: rawId, ok: true, approved: true, extra: [
                    "tabId": target.id.uuidString,
                    "title": "New Tab",
                    "url": "",
                    "text": ""
                ])
                return
            }
            let obs = await target.observeForAgent()
            await resolveMcpAction(actionId: rawId, ok: true, approved: true, extra: [
                "tabId": target.id.uuidString,
                "title": obs.title,
                "url": obs.url,
                "text": obs.text,
                "links": obs.links
            ])
            appendMcpActivity("Shared non-private page text: \(obs.title)", isError: false)

        case "get_console_errors", "console_errors", "read_console", "get_console":
            let requestedTabId = (params["tabId"] as? String) ?? (dict["tabId"] as? String) ?? ""
            guard let target = resolvePublicMcpTab(requestedTabId: requestedTabId) else {
                await resolveMcpAction(
                    actionId: rawId,
                    ok: false,
                    approved: false,
                    error: "Private Space console logs cannot be accessed via MCP."
                )
                appendMcpActivity("Denied MCP console access on Private/unavailable tab", isError: true)
                return
            }
            let serialized = serializeConsoleErrors(target.consoleErrors, tabId: target.id.uuidString)
            await resolveMcpAction(actionId: rawId, ok: true, approved: true, extra: [
                "tabId": target.id.uuidString,
                "url": target.urlString,
                "count": serialized.count,
                "errors": serialized
            ])
            appendMcpActivity("Shared \(serialized.count) console error(s) for \(target.title)", isError: false)

        default:
            await resolveMcpAction(actionId: rawId, ok: false, approved: false, error: "Unsupported MCP action: \(type)")
            appendMcpActivity("Rejected unsupported MCP action: \(type)", isError: true)
        }
    }

    func resolveMcpPendingApproval(_ pending: McpPendingAction, allow: Bool) {
        mcpPendingApprovals.removeAll(where: { $0.id == pending.id })
        Task {
            if !allow {
                await resolveMcpAction(
                    actionId: pending.id,
                    ok: false,
                    approved: false,
                    error: "Denied by user."
                )
                appendMcpActivity("Denied MCP open_tab: \(pending.url)", isError: true)
                return
            }

            let check = await DesktopCoreBridge.shared.call("check_url", payload: ["url": pending.url])
            let cleanUrl = (check["url"] as? String) ?? pending.url
            let secure = (check["secure"] as? Bool) ?? false
            let blocked = (check["blocked"] as? Bool) ?? false
            guard secure, !blocked else {
                await resolveMcpAction(
                    actionId: pending.id,
                    ok: false,
                    approved: false,
                    error: "Blocked unsafe or tracker URL."
                )
                appendMcpActivity("Blocked MCP open_tab after recheck: \(pending.url)", isError: true)
                return
            }

            let targetSpace = activeSpace.isPrivate ? "personal" : activeSpaceId
            if pending.newTab || activePublicTabForMcp == nil {
                newTab(isPrivate: false, inSpace: targetSpace, url: cleanUrl)
            } else if let current = activePublicTabForMcp {
                current.navigate(cleanUrl)
                addressInput = cleanUrl
            }
            if let opened = activePublicTabForMcp {
                opened.isAgentControlled = true
                await resolveMcpAction(actionId: pending.id, ok: true, approved: true, extra: [
                    "tabId": opened.id.uuidString,
                    "url": cleanUrl
                ])
            } else {
                await resolveMcpAction(actionId: pending.id, ok: false, approved: false, error: "Failed to open tab.")
            }
            appendMcpActivity("Opened approved HTTPS tab for MCP: \(cleanUrl)", isError: false)
            await pushMcpSnapshot()
        }
    }

    private func resolvePublicMcpTab(requestedTabId: String) -> BrowserTab? {
        let trimmed = requestedTabId.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            guard let found = tabs.first(where: { $0.id.uuidString.caseInsensitiveCompare(trimmed) == .orderedSame }),
                  !isTabPrivateForMcp(found) else {
                return nil
            }
            return found
        }
        return activePublicTabForMcp
    }

    private func resolveMcpAction(
        actionId: String,
        ok: Bool,
        approved: Bool,
        error: String? = nil,
        extra: [String: Any] = [:]
    ) async {
        var payload: [String: Any] = [
            "actionId": actionId,
            "requestId": actionId,
            "ok": ok,
            "approved": approved
        ]
        if let error { payload["error"] = error }
        if !extra.isEmpty {
            payload["result"] = extra
            for (k, v) in extra {
                payload[k] = v
            }
        }
        _ = await DesktopCoreBridge.shared.call("mcp_resolve_action", payload: payload)
    }

    private func serializeConsoleErrors(_ entries: [ConsoleLogEntry], tabId: String) -> [[String: Any]] {
        entries.map { entry in
            [
                "tabId": tabId,
                "isPrivate": false,
                "level": entry.level,
                "message": entry.message,
                "source": entry.source,
                "line": entry.line,
                "column": entry.column,
                "url": entry.url,
                "timestamp": Int64(entry.timestamp.timeIntervalSince1970 * 1000)
            ]
        }
    }

    private func extractMcpEndpoint(from res: [String: Any]) -> String {
        if let endpoint = res["endpoint"] as? String, !endpoint.isEmpty { return endpoint }
        if let url = res["url"] as? String, !url.isEmpty { return url }
        if let endpointUrl = res["endpointUrl"] as? String, !endpointUrl.isEmpty { return endpointUrl }
        if let port = (res["port"] as? NSNumber)?.intValue, port > 0 {
            let path = (res["path"] as? String) ?? "/mcp"
            return "http://127.0.0.1:\(port)\(path.hasPrefix("/") ? path : "/\(path)")"
        }
        return ""
    }

    private func extractMcpToken(from res: [String: Any]) -> String {
        (res["token"] as? String)
            ?? (res["bearerToken"] as? String)
            ?? (res["authToken"] as? String)
            ?? ""
    }

    private func isLoopbackEndpoint(_ raw: String) -> Bool {
        guard let url = URL(string: raw),
              let scheme = url.scheme?.lowercased(),
              scheme == "http",
              let host = url.host?.lowercased() else {
            return false
        }
        return host == "127.0.0.1" || host == "localhost"
    }

    private func appendMcpActivity(_ summary: String, isError: Bool) {
        mcpActivityLog.insert(McpActivityEntry(summary: summary, isError: isError, timestamp: Date()), at: 0)
        if mcpActivityLog.count > 20 {
            mcpActivityLog.removeLast(mcpActivityLog.count - 20)
        }
    }

    func copyMcpEndpoint() {
        guard !mcpEndpoint.isEmpty else { return }
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(mcpEndpoint, forType: .string)
        showToast("Copied MCP endpoint URL", icon: "doc.on.doc")
    }

    func copyMcpToken() {
        guard !mcpBearerToken.isEmpty else { return }
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(mcpBearerToken, forType: .string)
        showToast("Copied MCP Bearer token", icon: "key.fill")
    }

    func copyMcpConfigSnippet() {
        let snippet = mcpClientConfigSnippet(masked: false)
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(snippet, forType: .string)
        showToast("Copied MCP client JSON config", icon: "doc.on.doc")
    }
}
