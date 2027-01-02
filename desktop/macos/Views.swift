import SwiftUI
import AppKit
import WebKit

// MARK: - NSViewRepresentable

struct WebViewContainer: NSViewRepresentable {
    let webView: WKWebView
    func makeNSView(context: Context) -> WKWebView { webView }
    func updateNSView(_ nsView: WKWebView, context: Context) {}
}

// MARK: - Shared R2 Brand Icon

struct RachanaBrandIcon: View {
    let size: CGFloat
    var showShadow: Bool = false
    var accentColor: Color = Color(red: 1.0, green: 0x4D / 255.0, blue: 0x1C / 255.0)

    private var iconImage: NSImage {
        NSImage(named: "AppIcon") ?? NSApp.applicationIconImage
    }

    var body: some View {
        Image(nsImage: iconImage)
            .resizable()
            .interpolation(.high)
            .aspectRatio(contentMode: .fit)
            .frame(width: size, height: size)
            .clipShape(RoundedRectangle(cornerRadius: size * 0.22, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: size * 0.22, style: .continuous)
                    .stroke(Color.white.opacity(0.14), lineWidth: max(0.5, size * 0.015))
            )
            .shadow(
                color: showShadow ? accentColor.opacity(0.28) : Color.black.opacity(0.18),
                radius: showShadow ? size * 0.24 : max(1, size * 0.08),
                x: 0,
                y: showShadow ? size * 0.08 : 1
            )
    }
}

// MARK: - Root Layout

struct ContentView: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    model.activeSpace.accentColor.opacity(model.activeSpace.isPrivate ? 0.28 : 0.20),
                    Color(NSColor.windowBackgroundColor).opacity(0.95)
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .ignoresSafeArea()

            HStack(spacing: 0) {
                if model.showSidebar {
                    ArcSidebar(model: model).frame(width: 256)
                }

                HStack(spacing: 8) {
                    if !model.showSidebar {
                        VStack {
                            Button(action: { model.showSidebar = true }) {
                                Image(systemName: "sidebar.left")
                                    .font(.system(size: 13))
                                    .padding(7)
                                    .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.controlBackgroundColor)))
                            }
                            .buttonStyle(.borderless)
                            Spacer()
                        }
                    }

                    if let tab = model.activeTab {
                        TabPaneView(tab: tab, model: model, isFocused: true, showSplitClose: false)
                    }

                    if let second = model.splitTab {
                        TabPaneView(tab: second, model: model, isFocused: false, showSplitClose: true)
                    }

                    if model.rightPanel != .none {
                        rightPanelView
                            .background(RoundedRectangle(cornerRadius: 12).fill(Color(NSColor.controlBackgroundColor)))
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 8)
                .padding(.trailing, 8)
                .padding(.leading, model.showSidebar ? 2 : 8)
            }

            if model.showCommandPalette {
                CommandPaletteOverlay(model: model)
            }
        }
        .overlay(alignment: .bottom) {
            if let toast = model.statusToastMessage, !toast.isEmpty {
                HStack(spacing: 8) {
                    Image(systemName: model.statusToastIcon)
                        .font(.caption)
                        .foregroundColor(model.activeSpace.accentColor)
                    Text(toast)
                        .font(.caption.weight(.medium))
                        .foregroundColor(.primary)
                    Button(action: { model.dismissToast() }) {
                        Image(systemName: "xmark")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundColor(.secondary)
                    }
                    .buttonStyle(.borderless)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(Capsule().fill(Color(NSColor.controlBackgroundColor)))
                .overlay(Capsule().stroke(model.activeSpace.accentColor.opacity(0.45), lineWidth: 1))
                .shadow(color: .black.opacity(0.22), radius: 10, x: 0, y: 4)
                .padding(.bottom, 18)
            }
        }
        .frame(minWidth: 1080, minHeight: 680)
        .sheet(isPresented: $model.showAboutSheet) {
            AboutRachanaSheet(model: model)
        }
        .sheet(isPresented: $model.showShortcutsSheet) {
            ShortcutsCheatSheet(model: model)
        }
        .onChange(of: model.activeTab?.urlString) { _, newVal in
            if let v = newVal, model.activeTab?.showingHome == false {
                model.addressInput = v
            }
        }
    }

    @ViewBuilder
    private var rightPanelView: some View {
        switch model.rightPanel {
        case .none:
            EmptyView()
        case .bookmarks:
            BookmarksPanel(model: model)
        case .ai:
            AiAndAgentPanel(model: model)
        case .extensions:
            ExtensionsHubPanel(model: model)
        case .history:
            HistoryPanel(model: model)
        case .downloads:
            DownloadsPanel(model: model)
        case .syncPrep:
            DropSyncPrepPanel(model: model)
        case .mcp:
            McpServerPanel(model: model)
        }
    }
}

// MARK: - Arc Sidebar

struct ArcSidebar: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        HStack(spacing: 0) {
            // Space-colored vertical indicator strip
            RoundedRectangle(cornerRadius: 2)
                .fill(model.activeSpace.accentColor)
                .frame(width: 4)
                .padding(.vertical, 12)
                .padding(.leading, 4)

            VStack(alignment: .leading, spacing: 9) {
                HStack(spacing: 6) {
                    Button(action: { model.showSidebar = false }) { Image(systemName: "sidebar.left") }
                        .buttonStyle(.borderless).help("Hide Sidebar (⇧⌘S)")
                    HStack(spacing: 5) {
                        RachanaBrandIcon(size: 18, accentColor: model.activeSpace.accentColor)
                        Text("Rachana")
                            .font(.system(size: 12.5, weight: .semibold))
                            .tracking(-0.2)
                            .foregroundColor(.primary.opacity(0.92))
                            .lineLimit(1)
                    }
                    .padding(.leading, 2)
                    Spacer()
                    Button(action: { model.activeTab?.webView.goBack() }) { Image(systemName: "chevron.left") }
                        .disabled(!(model.activeTab?.canGoBack ?? false)).buttonStyle(.borderless)
                    Button(action: { model.activeTab?.webView.goForward() }) { Image(systemName: "chevron.right") }
                        .disabled(!(model.activeTab?.canGoForward ?? false)).buttonStyle(.borderless)
                    Button(action: { if let t = model.activeTab, !t.showingHome { t.webView.reload() } }) {
                        Image(systemName: (model.activeTab?.isLoading ?? false) ? "xmark" : "arrow.clockwise")
                    }.buttonStyle(.borderless)
                }
                .foregroundColor(.primary.opacity(0.8))
                .padding(.horizontal, 12).padding(.top, 10)

                Button(action: { model.openCommandPalette() }) {
                    HStack(spacing: 6) {
                        Image(systemName: model.activeSpace.isPrivate ? "eye.slash.fill" : "lock.fill")
                            .font(.system(size: 11)).foregroundColor(model.activeSpace.accentColor)
                        Text(sidebarUrlLabel).font(.system(size: 12)).lineLimit(1).foregroundColor(.primary.opacity(0.85))
                        Spacer()
                        Text("⌘K").font(.system(size: 10, weight: .medium, design: .rounded))
                            .foregroundColor(.secondary).padding(.horizontal, 4).padding(.vertical, 1)
                            .background(RoundedRectangle(cornerRadius: 4).fill(Color.primary.opacity(0.08)))
                    }
                    .padding(.horizontal, 10).padding(.vertical, 7)
                    .background(RoundedRectangle(cornerRadius: 9).fill(Color.primary.opacity(0.07)))
                }
                .buttonStyle(.plain).padding(.horizontal, 10)

                LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 4), spacing: 6) {
                    ForEach(model.favorites.prefix(8)) { fav in
                        Button(action: { model.activeTab?.navigate(fav.url) }) {
                            Image(systemName: fav.symbol).font(.system(size: 14, weight: .medium))
                                .foregroundColor(.primary.opacity(0.85)).frame(maxWidth: .infinity).frame(height: 36)
                                .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.08)))
                        }
                        .buttonStyle(.plain).help(fav.title)
                        .contextMenu {
                            Button("Open in Split View") { model.toggleSplitView(); model.splitTab?.navigate(fav.url) }
                            Button("Remove Favorite") { model.removeFavorite(fav.url) }
                        }
                    }
                }
                .padding(.horizontal, 10)

                HStack(spacing: 6) {
                    Circle()
                        .fill(model.activeSpace.accentColor)
                        .frame(width: 8, height: 8)
                    Image(systemName: model.activeSpace.icon).font(.system(size: 11)).foregroundColor(model.activeSpace.accentColor)
                    Text(model.activeSpace.name).font(.system(size: 12, weight: .semibold))
                    Spacer()
                    if !model.activeSpace.isPrivate {
                        Button(action: { model.addCurrentToFavorites() }) { Image(systemName: "star.circle").font(.system(size: 12)) }
                            .buttonStyle(.borderless).help("Add current page to Favorites")
                    }
                }
                .padding(.horizontal, 12).padding(.top, 2)

                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        if !model.pinnedSpaceTabs.isEmpty {
                            Text("PINNED").font(.system(size: 9.5, weight: .bold)).foregroundColor(.secondary).padding(.horizontal, 12)
                            ForEach(model.pinnedSpaceTabs) { tab in SidebarTabRow(tab: tab, model: model) }
                        }

                        HStack {
                            Text(model.activeSpace.isPrivate ? "PRIVATE SESSION" : "TODAY").font(.system(size: 9.5, weight: .bold)).foregroundColor(.secondary)
                            Spacer()
                            if model.todaySpaceTabs.count > 1 {
                                Button("Clear") { model.clearTodayTabs() }.font(.system(size: 10)).foregroundColor(.secondary).buttonStyle(.borderless)
                            }
                        }
                        .padding(.horizontal, 12).padding(.top, 4)

                        if !model.staleTodaySpaceTabs.isEmpty {
                            HStack(spacing: 6) {
                                Image(systemName: "archivebox").font(.system(size: 10)).foregroundColor(.orange)
                                Text("\(model.staleTodaySpaceTabs.count) tab(s) >24h old")
                                    .font(.system(size: 10)).foregroundColor(.secondary)
                                Spacer()
                                Button("Archive") { model.archiveStaleTodayTabs() }
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundColor(.orange)
                                    .buttonStyle(.borderless)
                            }
                            .padding(.horizontal, 9).padding(.vertical, 5)
                            .background(RoundedRectangle(cornerRadius: 7).fill(Color.orange.opacity(0.12)))
                            .padding(.horizontal, 10)
                        }

                        Button(action: { model.newTab(isPrivate: model.activeSpace.isPrivate, inSpace: model.activeSpaceId) }) {
                            HStack(spacing: 8) {
                                Image(systemName: "plus").font(.system(size: 11, weight: .semibold))
                                Text("New Tab").font(.system(size: 12.5))
                                Spacer()
                            }
                            .foregroundColor(.primary.opacity(0.75))
                            .padding(.horizontal, 10).padding(.vertical, 6)
                            .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.05)))
                        }
                        .buttonStyle(.plain).padding(.horizontal, 10)

                        HStack(spacing: 4) {
                            Button(action: { model.reopenClosedTab() }) {
                                HStack(spacing: 7) {
                                    Image(systemName: "arrow.uturn.backward")
                                        .font(.system(size: 11, weight: .semibold))
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text("Reopen Closed Tab")
                                            .font(.system(size: 11.5))
                                        if let latest = model.recentlyClosedTabs.first {
                                            Text(latest.title)
                                                .font(.system(size: 9.5))
                                                .foregroundColor(.secondary)
                                                .lineLimit(1)
                                        }
                                    }
                                    Spacer()
                                    if !model.recentlyClosedTabs.isEmpty {
                                        Text("\(model.recentlyClosedTabs.count)")
                                            .font(.system(size: 9.5, weight: .bold))
                                            .foregroundColor(.secondary)
                                            .padding(.horizontal, 5)
                                            .padding(.vertical, 1)
                                            .background(Capsule().fill(Color.primary.opacity(0.08)))
                                    }
                                }
                                .foregroundColor(.primary.opacity(model.recentlyClosedTabs.isEmpty ? 0.35 : 0.78))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
                            }
                            .buttonStyle(.plain)
                            .disabled(model.recentlyClosedTabs.isEmpty)
                            .help(model.recentlyClosedTabs.first.map { "Reopen “\($0.title)” in \(model.spaceName(for: $0.spaceId)) (⇧⌘T)" } ?? "Reopen Closed Tab (⇧⌘T)")

                            if !model.recentlyClosedTabs.isEmpty {
                                Menu {
                                    ForEach(model.recentlyClosedTabs) { entry in
                                        Button(action: { model.reopenClosedTab(entry) }) {
                                            Text("\(entry.title) · \(model.spaceName(for: entry.spaceId))")
                                        }
                                    }
                                    Divider()
                                    Button("Clear Recently Closed") { model.clearRecentlyClosedTabs() }
                                } label: {
                                    Image(systemName: "chevron.down")
                                        .font(.system(size: 9.5, weight: .semibold))
                                        .foregroundColor(.secondary)
                                        .frame(width: 24, height: 28)
                                        .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
                                }
                                .menuStyle(.borderlessButton)
                                .fixedSize()
                                .help("Recently closed tabs (\(model.recentlyClosedTabs.count)/15)")
                            }
                        }
                        .padding(.horizontal, 10)

                        ForEach(model.todaySpaceTabs) { tab in SidebarTabRow(tab: tab, model: model) }
                    }
                }

                Spacer(minLength: 4)

                // Tools dock
                HStack(spacing: 8) {
                    Button(action: { model.togglePanel(.extensions) }) {
                        Image(systemName: "puzzlepiece.extension")
                            .foregroundColor(model.rightPanel == .extensions ? model.activeSpace.accentColor : .primary.opacity(0.8))
                    }.buttonStyle(.borderless).help("Rachana Extensions (⇧⌘E)")

                    Button(action: { model.togglePanel(.bookmarks) }) {
                        Image(systemName: "book")
                            .foregroundColor(model.rightPanel == .bookmarks ? model.activeSpace.accentColor : .primary.opacity(0.8))
                    }.buttonStyle(.borderless).help("Bookmarks (⇧⌘B)")

                    Button(action: { model.togglePanel(.history) }) {
                        Image(systemName: "clock")
                            .foregroundColor(model.rightPanel == .history ? model.activeSpace.accentColor : .primary.opacity(0.8))
                    }.buttonStyle(.borderless).help("History (⇧⌘H)")

                    Button(action: { model.togglePanel(.downloads) }) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: "arrow.down.circle")
                                .foregroundColor(model.rightPanel == .downloads ? model.activeSpace.accentColor : .primary.opacity(0.8))
                            if model.activeDownloadCount > 0 {
                                Circle().fill(model.activeSpace.accentColor).frame(width: 6, height: 6).offset(x: 3, y: -2)
                            }
                        }
                    }.buttonStyle(.borderless).help("Downloads (⇧⌘J)")

                    Button(action: { model.togglePanel(.mcp) }) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: "network")
                                .foregroundColor(model.rightPanel == .mcp ? model.activeSpace.accentColor : (model.mcpRunning ? .green : .primary.opacity(0.8)))
                            if model.mcpRunning || !model.mcpPendingApprovals.isEmpty {
                                Circle()
                                    .fill(model.mcpPendingApprovals.isEmpty ? Color.green : Color.orange)
                                    .frame(width: 6, height: 6)
                                    .offset(x: 3, y: -2)
                            }
                        }
                    }.buttonStyle(.borderless).help("Local MCP Server (⇧⌘P)")

                    Button(action: { model.toggleSplitView() }) {
                        Image(systemName: model.splitTabID != nil ? "rectangle.split.2x1.fill" : "rectangle.split.2x1")
                            .foregroundColor(model.splitTabID != nil ? model.activeSpace.accentColor : .primary.opacity(0.8))
                    }.buttonStyle(.borderless).help("Split View (⇧⌘D)")

                    Spacer()

                    Button(action: {
                        model.confirmingSitePermReset = false
                        model.showShieldPopover.toggle()
                        if model.showShieldPopover {
                            Task { await model.refreshSitePermissions() }
                        }
                    }) {
                        Image(systemName: model.shieldEnabled ? "shield.checkmark.fill" : "shield.slash")
                            .foregroundColor(model.shieldEnabled ? model.activeSpace.accentColor : .secondary)
                    }
                    .buttonStyle(.borderless)
                    .help("Rachana Shield & Site Permissions")
                    .popover(isPresented: $model.showShieldPopover) {
                        ShieldAndPermissionsPopover(model: model)
                    }

                    Button(action: { model.togglePanel(.ai) }) {
                        Image(systemName: "sparkles")
                            .foregroundColor(model.rightPanel == .ai ? model.activeSpace.accentColor : (model.aiServerOnline ? .green : .secondary))
                    }.buttonStyle(.borderless).help("Rachana AI (⇧⌘A)")
                }
                .padding(.horizontal, 12)

                Divider().opacity(0.2).padding(.horizontal, 10)

                HStack(spacing: 10) {
                    ForEach(model.spaces) { space in
                        Button(action: { model.switchSpace(space.id) }) {
                            Image(systemName: space.icon).font(.system(size: 13))
                                .foregroundColor(space.id == model.activeSpaceId ? space.accentColor : .secondary)
                                .frame(width: 28, height: 28)
                                .background(Circle().fill(space.id == model.activeSpaceId ? space.accentColor.opacity(0.20) : Color.clear))
                                .overlay(Circle().stroke(space.id == model.activeSpaceId ? space.accentColor.opacity(0.65) : Color.clear, lineWidth: 1.5))
                        }
                        .buttonStyle(.plain).help(space.name)
                    }
                    Spacer()
                    Button(action: { model.toggleShortcutsSheet() }) {
                        Image(systemName: "keyboard")
                            .font(.system(size: 12))
                            .foregroundColor(.secondary)
                            .frame(width: 24, height: 24)
                    }
                    .buttonStyle(.plain)
                    .help("Keyboard Shortcuts (⌘/)")
                    Button(action: { model.openAboutSheet() }) {
                        Image(systemName: "info.circle")
                            .font(.system(size: 12.5))
                            .foregroundColor(.secondary)
                            .frame(width: 24, height: 24)
                    }
                    .buttonStyle(.plain)
                    .help("About Rachana")
                }
                .padding(.horizontal, 12).padding(.bottom, 10)
            }
        }
    }

    private var sidebarUrlLabel: String {
        guard let tab = model.activeTab, !tab.showingHome, !tab.urlString.isEmpty else { return "Search or enter URL…" }
        return URL(string: tab.urlString)?.host ?? tab.urlString
    }
}

struct SidebarTabRow: View {
    @ObservedObject var tab: BrowserTab
    @ObservedObject var model: BrowserModel

    var isActive: Bool { tab.id == model.activeTabID }
    var isSplit: Bool { tab.id == model.splitTabID }

    var body: some View {
        HStack(spacing: 7) {
            Circle().fill(isActive ? model.activeSpace.accentColor : (isSplit ? Color.blue : Color.primary.opacity(0.2)))
                .frame(width: 6, height: 6)
            Text(tab.title).font(.system(size: 12.5, weight: isActive ? .semibold : .regular)).lineLimit(1)
            Spacer(minLength: 4)
            if tab.isAgentControlled {
                Text("AGENT")
                    .font(.system(size: 8.5, weight: .bold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 5)
                    .padding(.vertical, 1)
                    .background(Capsule().fill(model.activeSpace.accentColor))
                    .help("Agent-controlled tab")
            }
            if tab.isOlderThan24Hours {
                Text("24h+")
                    .font(.system(size: 8.5, weight: .bold))
                    .foregroundColor(.orange)
                    .padding(.horizontal, 4)
                    .padding(.vertical, 1)
                    .background(RoundedRectangle(cornerRadius: 4).fill(Color.orange.opacity(0.16)))
                    .help("Older than 24h — candidate for auto-archive")
            }
            if tab.isPinned { Image(systemName: "pin.fill").font(.system(size: 9)).foregroundColor(.secondary) }
            Button(action: { model.closeTab(tab.id) }) {
                Image(systemName: "xmark").font(.system(size: 9, weight: .bold)).foregroundColor(.secondary)
            }.buttonStyle(.borderless)
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(RoundedRectangle(cornerRadius: 8).fill(isActive ? Color.primary.opacity(0.12) : (isSplit ? Color.primary.opacity(0.06) : Color.clear)))
        .padding(.horizontal, 10).contentShape(Rectangle())
        .onTapGesture { model.selectTab(tab) }
        .contextMenu {
            if !tab.isPrivate { Button(tab.isPinned ? "Unpin Tab" : "Pin Tab") { model.togglePinTab(tab) } }
            Button("Open in Split View") { model.splitTabID = tab.id }
            if tab.isAgentControlled {
                Button("Clear Agent Badge") { tab.isAgentControlled = false }
            }
            Divider()
            Button("Move Tab Up") { model.moveTab(tab, offset: -1) }
                .disabled(!model.canMoveTab(tab, offset: -1))
            Button("Move Tab Down") { model.moveTab(tab, offset: 1) }
                .disabled(!model.canMoveTab(tab, offset: 1))
            if !tab.isPrivate {
                Menu("Move Tab to Space") {
                    ForEach(model.spaces.filter { !$0.isPrivate && $0.id != tab.spaceId }) { space in
                        Button(action: { model.moveTab(tab, toSpace: space.id) }) {
                            Label(space.name, systemImage: space.icon)
                        }
                    }
                }
            }
            Divider()
            Button("Close Tab") { model.closeTab(tab.id) }
        }
    }
}

// MARK: - Shield & Site Permissions Popover

struct ShieldAndPermissionsPopover: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Rachana Shield").font(.headline)
                Spacer()
                Button(model.shieldEnabled ? "Disable" : "Enable") { model.toggleShield() }.font(.caption)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text("Main-frame rules: \(model.filterCount)").font(.caption)
                Text("WebKit subresource blocker: \(model.subresourceRulesReady ? "Active (\(model.compiledRuleCount.formatted()) rules)" : "Compiling…")").font(.caption)
                Text("Blocked on this tab: \(model.activeTab?.blockedCount ?? 0)").font(.caption)
                HStack(spacing: 6) {
                    Text("Console errors on this tab: \(model.activeTab?.consoleErrors.count ?? 0)").font(.caption)
                    if (model.activeTab?.consoleErrors.count ?? 0) > 0 {
                        Button("View") {
                            model.showShieldPopover = false
                            model.rightPanel = .extensions
                        }
                        .font(.caption2)
                        .buttonStyle(.borderless)
                        .foregroundColor(model.activeSpace.accentColor)
                    }
                }
                Text("Tracking params stripped automatically.").font(.caption2).foregroundColor(.secondary)
            }

            Divider()

            HStack {
                Text("Site Permissions").font(.subheadline.bold())
                Spacer()
                if model.activeSpace.isPrivate {
                    Text("Session only").font(.caption2).foregroundColor(.purple)
                } else if model.sitePermUsingFallback {
                    Text("Local").font(.caption2).foregroundColor(.secondary)
                }
            }

            if let origin = model.activeHttpsOrigin {
                Text(origin).font(.caption2).foregroundColor(.secondary).lineLimit(1)
                ForEach(["CAMERA", "MICROPHONE", "LOCATION"], id: \.self) { perm in
                    let current = model.sitePermissionDecision(forOrigin: origin, permission: perm, isPrivate: model.activeSpace.isPrivate)
                    HStack {
                        Text(perm.capitalized).font(.caption)
                        Spacer()
                        Picker("", selection: Binding(
                            get: { current },
                            set: { newDecision in
                                model.setSitePermission(origin: origin, permission: perm, decision: newDecision)
                            }
                        )) {
                            Text("Ask").tag("ASK")
                            Text("Allow").tag("ALLOW")
                            Text("Block").tag("BLOCK")
                        }
                        .pickerStyle(.segmented)
                        .labelsHidden()
                        .frame(width: 155)
                        .controlSize(.mini)
                    }
                }
            } else {
                Text("Open an HTTPS page to edit per-origin permissions.")
                    .font(.caption2).foregroundColor(.secondary)
            }

            if !model.visibleSitePermissions.isEmpty {
                Divider()
                HStack {
                    Text("Saved Origin Rules").font(.caption.bold())
                    Spacer()
                    if !model.confirmingSitePermReset {
                        Button("Reset All") {
                            model.confirmingSitePermReset = true
                        }
                        .font(.caption2)
                        .foregroundColor(.red)
                        .buttonStyle(.borderless)
                    }
                }
                if model.confirmingSitePermReset {
                    HStack(spacing: 6) {
                        Text(model.activeSpace.isPrivate
                             ? "Clear all \(model.visibleSitePermissions.count) session rule(s)?"
                             : "Reset all \(model.visibleSitePermissions.count) saved rule(s)?")
                            .font(.caption2)
                            .foregroundColor(.red)
                        Spacer()
                        Button("Confirm") {
                            model.resetAllSitePermissions()
                        }
                        .font(.caption2)
                        .tint(.red)
                        .buttonStyle(.borderedProminent)
                        .controlSize(.mini)
                        Button("Cancel") {
                            model.confirmingSitePermReset = false
                        }
                        .font(.caption2)
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    .padding(6)
                    .background(RoundedRectangle(cornerRadius: 6).fill(Color.red.opacity(0.10)))
                }
                ScrollView {
                    VStack(alignment: .leading, spacing: 5) {
                        ForEach(model.visibleSitePermissions) { rule in
                            HStack(spacing: 6) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(rule.origin).font(.caption2.bold()).lineLimit(1)
                                    Text("\(rule.displayPermission) · \(rule.decision.capitalized)\(rule.isSessionOnly ? " (session)" : "")")
                                        .font(.caption2)
                                        .foregroundColor(rule.decision == "ALLOW" ? .green : .red)
                                }
                                Spacer()
                                Button("Revoke") { model.revokeSitePermission(rule) }
                                    .font(.caption2)
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)
                            }
                            .padding(5)
                            .background(RoundedRectangle(cornerRadius: 6).fill(Color.primary.opacity(0.05)))
                        }
                    }
                }
                .frame(maxHeight: 130)
            }

            if !model.sitePermStatusMessage.isEmpty {
                Text(model.sitePermStatusMessage)
                    .font(.caption2)
                    .foregroundColor(model.activeSpace.accentColor)
            }

            Divider()

            Button(action: {
                model.showShieldPopover = false
                model.rightPanel = .syncPrep
            }) {
                HStack(spacing: 6) {
                    Image(systemName: "arrow.triangle.2.circlepath")
                        .font(.caption)
                    Text("Drop & Sync Prep…")
                        .font(.caption.weight(.medium))
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                }
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
        .padding()
        .frame(width: 310)
    }
}

// MARK: - Right Side Panels

struct ExtensionsHubPanel: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "puzzlepiece.extension").foregroundColor(model.activeSpace.accentColor)
                Text("Rachana Extensions").font(.headline)
                Spacer()
                Button(action: { model.rightPanel = .none }) { Image(systemName: "xmark").font(.caption) }.buttonStyle(.borderless)
            }
            Text("All installed declarative Rachana extensions run inside one sandboxed tab.")
                .font(.caption).foregroundColor(.secondary)
            HStack(spacing: 6) {
                Button(action: { model.validateExtensionManifest() }) {
                    Label(
                        model.manifestValidationBusy ? "Validating…" : "Validate Extension Manifest",
                        systemImage: "checkmark.shield"
                    )
                    .font(.caption)
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(model.manifestValidationBusy)
                Spacer()
                if model.manifestValidationResult != nil {
                    Button(action: { model.clearManifestValidation() }) {
                        Image(systemName: "xmark.circle").font(.caption).foregroundColor(.secondary)
                    }
                    .buttonStyle(.borderless)
                    .help("Dismiss validation report")
                }
            }
            if let report = model.manifestValidationResult {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Image(systemName: report.ok ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                            .font(.caption)
                            .foregroundColor(report.ok ? .green : .red)
                        Text(report.fileName).font(.caption.bold()).lineLimit(1)
                        Spacer()
                        if !report.compatibilityLevel.isEmpty {
                            Text(report.compatibilityLevel)
                                .font(.system(size: 9, weight: .bold))
                                .foregroundColor(report.ok ? .green : .orange)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(RoundedRectangle(cornerRadius: 4).fill((report.ok ? Color.green : Color.orange).opacity(0.14)))
                        }
                    }
                    if !report.name.isEmpty || !report.version.isEmpty || !report.format.isEmpty {
                        Text([report.name, report.version.isEmpty ? "" : "v\(report.version)", report.format].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.caption2)
                            .foregroundColor(.primary)
                            .textSelection(.enabled)
                    }
                    if !report.id.isEmpty {
                        Text("ID: \(report.id)")
                            .font(.caption2)
                            .foregroundColor(.secondary)
                            .textSelection(.enabled)
                    }
                    if !report.permissions.isEmpty {
                        Text("Permissions: \(report.permissions.joined(separator: ", "))")
                            .font(.caption2)
                            .foregroundColor(.secondary)
                            .textSelection(.enabled)
                    }
                    if !report.warnings.isEmpty {
                        Text("Warnings: \(report.warnings.joined(separator: " · "))")
                            .font(.caption2)
                            .foregroundColor(.orange)
                            .textSelection(.enabled)
                    }
                    if !report.unsupported.isEmpty {
                        Text("Unsupported: \(report.unsupported.joined(separator: " · "))")
                            .font(.caption2)
                            .foregroundColor(.red)
                            .textSelection(.enabled)
                    }
                    if !report.error.isEmpty {
                        Text(report.error)
                            .font(.caption2)
                            .foregroundColor(.red)
                            .textSelection(.enabled)
                    }
                    Text("Static validation only — untrusted JavaScript is never executed.")
                        .font(.system(size: 9.5))
                        .foregroundColor(.secondary)
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 8).fill((report.ok ? Color.green : Color.red).opacity(0.08)))
            }
            Divider()
            ScrollView {
                VStack(spacing: 8) {
                    ForEach(model.extensions) { ext in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack(alignment: .top, spacing: 8) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(ext.name) · v\(ext.version)").font(.subheadline.bold())
                                    Text(ext.description).font(.caption).foregroundColor(.secondary)
                                }
                                Spacer()
                                Toggle("", isOn: Binding(
                                    get: { ext.enabled },
                                    set: { _ in model.toggleExtension(ext.id) }
                                ))
                                .labelsHidden()
                                .toggleStyle(.switch)
                                .controlSize(.small)
                            }
                            if ext.id == "browseros.web-clipper" {
                                Button(action: { model.clipActivePage() }) {
                                    Label("Clip Page", systemImage: "bookmark.fill").font(.caption)
                                }
                                .buttonStyle(.bordered).controlSize(.small)
                                .tint(model.activeSpace.accentColor)
                            } else if ext.id == "browseros.developer-tools" {
                                HStack(spacing: 8) {
                                    Button(action: { model.inspectActivePage() }) {
                                        Label("Inspect", systemImage: "doc.text.magnifyingglass").font(.caption)
                                    }
                                    .buttonStyle(.bordered).controlSize(.small)
                                    .tint(model.activeSpace.accentColor)
                                    if let active = model.activeTab {
                                        Text("Console: \(active.consoleErrors.count)")
                                            .font(.caption2.bold())
                                            .foregroundColor(active.consoleErrors.isEmpty ? .secondary : .red)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Capsule().fill((active.consoleErrors.isEmpty ? Color.secondary : Color.red).opacity(0.14)))
                                    }
                                }
                                if let active = model.activeTab {
                                    DeveloperToolsConsoleView(tab: active, accentColor: model.activeSpace.accentColor)
                                }
                            } else if ext.id == "browseros.url-cleaner" {
                                Button(action: { model.copyCleanLink() }) {
                                    Label("Copy Clean Link", systemImage: "link").font(.caption)
                                }
                                .buttonStyle(.bordered).controlSize(.small)
                                .tint(model.activeSpace.accentColor)
                            }
                            if let msg = model.extActionResult[ext.id], !msg.isEmpty {
                                Text(msg)
                                    .font(.caption2)
                                    .foregroundColor(model.activeSpace.accentColor)
                                    .textSelection(.enabled)
                            }
                        }
                        .padding(8)
                        .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.windowBackgroundColor)))
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Chrome Extension (.crx / MV3) Note").font(.caption.bold())
                        Text("Apple WKWebView does not expose Chrome's `chrome.*` MV3 APIs. Rachana runs declarative CSS/content extensions safely here without arbitrary remote JS; full MV3 compatibility requires a Chromium/CEF engine.")
                            .font(.caption2).foregroundColor(.secondary)
                    }
                    .padding(8)
                    .background(RoundedRectangle(cornerRadius: 8).fill(model.activeSpace.accentColor.opacity(0.10)))
                }
            }
        }
        .padding(10).frame(width: 300)
    }
}

struct AiAndAgentPanel: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(spacing: 8) {
            HStack {
                Circle().fill(model.aiServerOnline ? Color.green : Color.orange).frame(width: 8, height: 8)
                Text("Rachana AI").font(.headline)
                Spacer()
                Button(action: { Task { await model.detectLocalAi() } }) { Image(systemName: "arrow.clockwise").font(.caption) }
                    .buttonStyle(.borderless).help("Re-scan local LLM servers")
                Button(action: { model.rightPanel = .none }) { Image(systemName: "xmark").font(.caption) }.buttonStyle(.borderless)
            }

            HStack(spacing: 6) {
                Text(model.aiStatusText).font(.caption2).foregroundColor(.secondary).lineLimit(1)
                Spacer()
                if !model.aiServerOnline && model.ollamaBinaryAvailable {
                    Button("Start Ollama") { model.startOllamaServer() }
                        .font(.caption2).controlSize(.mini)
                }
            }

            Picker("", selection: $model.aiMode) {
                Text("Chat").tag(0)
                Text("Agent").tag(1)
                Text("Models").tag(2)
            }
            .pickerStyle(.segmented)

            if model.aiMode != 2 {
                VStack(alignment: .leading, spacing: 4) {
                    TextField("Model (e.g. qwen3:0.6b)", text: $model.aiModel).font(.caption).textFieldStyle(.roundedBorder)
                    if !model.detectedModels.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 4) {
                                ForEach(model.detectedModels, id: \.self) { m in
                                    Button(m) { model.aiModel = m }.font(.caption2).buttonStyle(.bordered).controlSize(.mini)
                                }
                            }
                        }
                    }
                }
            }
            Divider()

            if model.aiMode == 0 {
                chatView
            } else if model.aiMode == 1 {
                agentView
            } else {
                modelsView
            }
        }
        .padding(10).frame(width: 332)
    }

    private var chatView: some View {
        VStack(spacing: 8) {
            HStack(spacing: 6) {
                Picker("", selection: $model.aiChatContextMode) {
                    Text("Current Page").tag(0)
                    Text("All Space Tabs (\(model.openContextTabCount))").tag(1)
                }
                .pickerStyle(.segmented)
                .controlSize(.mini)
            }

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 8) {
                    if model.aiMessages.isEmpty {
                        Text("Run local LLMs via Ollama (11434), llama-server (8080), or LM Studio (1234). Qwen3 <think> tags are stripped automatically by the shared Java core.")
                            .font(.caption).foregroundColor(.secondary)
                    }
                    ForEach(model.aiMessages) { item in
                        VStack(alignment: item.isUser ? .trailing : .leading, spacing: 2) {
                            Text(item.text).font(.subheadline).textSelection(.enabled).padding(8)
                                .background(RoundedRectangle(cornerRadius: 10).fill(item.isUser ? model.activeSpace.accentColor.opacity(0.22) : Color(NSColor.windowBackgroundColor)))
                            if !item.meta.isEmpty { Text(item.meta).font(.caption2).foregroundColor(.secondary) }
                        }.frame(maxWidth: .infinity, alignment: item.isUser ? .trailing : .leading)
                    }
                }
            }
            HStack(spacing: 6) {
                TextField("Ask Rachana…", text: $model.aiPrompt).textFieldStyle(.roundedBorder).onSubmit { model.sendAiPrompt() }
                if model.aiGenerating {
                    Button(action: { model.stopAiGeneration() }) {
                        Image(systemName: "stop.circle.fill").font(.title2).foregroundColor(.red)
                    }
                    .buttonStyle(.borderless)
                    .help("Stop streaming response")
                } else {
                    Button(action: { model.sendAiPrompt() }) {
                        Image(systemName: "arrow.up.circle.fill").font(.title2).foregroundColor(model.activeSpace.accentColor)
                    }.buttonStyle(.borderless)
                }
            }
        }
    }

    private var agentView: some View {
        VStack(alignment: .leading, spacing: 8) {
            Picker("", selection: $model.agentSubMode) {
                Text("Comet Steps").tag(0)
                Text("Browse for Me (3+)").tag(1)
            }
            .pickerStyle(.segmented)
            .controlSize(.mini)

            HStack(spacing: 6) {
                TextField(
                    model.agentSubMode == 1 ? "Research question (3+ sources)…" : "Goal: e.g. Summarize this page or find docs",
                    text: $model.agentGoal
                )
                .textFieldStyle(.roundedBorder).onSubmit { model.startAgentTask() }
                if model.agentRunning {
                    Button("Stop") { model.stopAgentTask() }.font(.caption).tint(.red).buttonStyle(.borderedProminent).controlSize(.small)
                } else {
                    Button("Run") { model.startAgentTask() }.font(.caption).tint(model.activeSpace.accentColor).buttonStyle(.borderedProminent).controlSize(.small)
                }
            }

            if model.agentSubMode == 1 {
                Text("Synthesizes open Space tabs plus safe HTTPS links into a brief with citations, conflicts, and evidence gaps.")
                    .font(.caption2).foregroundColor(.secondary)
            }

            if model.agentPausedForManualAction {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        Image(systemName: "person.badge.key.fill").font(.caption).foregroundColor(.orange)
                        Text("Sign-in / Verification Detected").font(.caption.bold()).foregroundColor(.orange)
                    }
                    Text(model.agentPausedMessage.isEmpty
                         ? "Sign-in / verification detected — sign in manually, then click Continue Agent"
                         : model.agentPausedMessage)
                        .font(.caption2)
                    HStack(spacing: 6) {
                        Button("Continue Agent") { model.resumeAgentAfterManualAction() }
                            .buttonStyle(.borderedProminent)
                            .tint(model.activeSpace.accentColor)
                            .controlSize(.mini)
                        Button("Stop") { model.stopAgentTask() }
                            .buttonStyle(.bordered)
                            .controlSize(.mini)
                    }
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 8).fill(Color.orange.opacity(0.14)))
            }

            if let pendingUrl = model.agentPendingApprovalUrl {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Approval Required").font(.caption.bold()).foregroundColor(.orange)
                    Text("Allow agent to navigate to:\n\(pendingUrl)").font(.caption2).lineLimit(3)
                    HStack {
                        Button("Allow Once") { model.resolveAgentApproval(true) }.buttonStyle(.borderedProminent).controlSize(.mini)
                        Button("Deny") { model.resolveAgentApproval(false) }.buttonStyle(.bordered).controlSize(.mini)
                    }
                }
                .padding(8).background(RoundedRectangle(cornerRadius: 8).fill(Color.orange.opacity(0.14)))
            }

            ScrollView {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(model.agentSteps) { step in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(step.kind).font(.system(size: 9.5, weight: .bold))
                                .foregroundColor(step.kind == "BLOCKED" ? .red : (step.kind == "DONE" ? .green : (step.kind == "PAUSED" ? .orange : model.activeSpace.accentColor)))
                            Text(step.detail).font(.caption).textSelection(.enabled)
                        }
                        .padding(6).frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 7).fill(Color(NSColor.windowBackgroundColor)))
                    }
                    if !model.agentReport.isEmpty {
                        Text(model.agentReport).font(.subheadline).textSelection(.enabled)
                            .padding(8).frame(maxWidth: .infinity, alignment: .leading)
                            .background(RoundedRectangle(cornerRadius: 8).fill(model.activeSpace.accentColor.opacity(0.12)))
                    }
                }
            }
        }
    }

    private var modelsView: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 4) {
                Image(systemName: "lock.shield").font(.caption2).foregroundColor(.green)
                Text("Ollama loopback only (127.0.0.1:11434)").font(.caption2).foregroundColor(.secondary)
            }

            HStack(spacing: 6) {
                TextField("Pull tag (e.g. qwen3:0.6b)", text: $model.ollamaPullModelInput)
                    .font(.caption)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit { model.pullOllamaModel() }
                if model.ollamaPulling {
                    Button("Cancel") { model.cancelOllamaPull() }
                        .font(.caption).tint(.red).buttonStyle(.bordered).controlSize(.small)
                } else {
                    Button("Pull") { model.pullOllamaModel() }
                        .font(.caption).tint(model.activeSpace.accentColor).buttonStyle(.borderedProminent).controlSize(.small)
                }
            }

            if model.ollamaPulling || !model.ollamaPullStatus.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    ProgressView(value: model.ollamaPullProgress, total: 1.0)
                        .progressViewStyle(.linear)
                    Text(model.ollamaPullStatus).font(.caption2).foregroundColor(.secondary).lineLimit(2)
                }
                .padding(7)
                .background(RoundedRectangle(cornerRadius: 7).fill(Color(NSColor.windowBackgroundColor)))
            }

            if !model.ollamaModelMessage.isEmpty {
                Text(model.ollamaModelMessage)
                    .font(.caption2)
                    .foregroundColor(model.activeSpace.accentColor)
            }

            ScrollView {
                VStack(alignment: .leading, spacing: 6) {
                    if model.ollamaModelDetails.isEmpty {
                        Text("No Ollama models detected at 127.0.0.1:11434. Start Ollama or pull a compact model such as qwen3:0.6b.")
                            .font(.caption).foregroundColor(.secondary)
                    } else {
                        ForEach(model.ollamaModelDetails) { info in
                            VStack(alignment: .leading, spacing: 5) {
                                HStack(spacing: 6) {
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text(info.name).font(.subheadline.bold()).lineLimit(1)
                                        Text(info.formattedSize).font(.caption2).foregroundColor(.secondary)
                                    }
                                    Spacer()
                                    if model.aiModel == info.name {
                                        Text("Active").font(.caption2.bold()).foregroundColor(.green)
                                    } else {
                                        Button("Use") { model.aiModel = info.name }
                                            .font(.caption2).buttonStyle(.bordered).controlSize(.mini)
                                    }
                                    Button(action: { model.ollamaPendingDeleteModel = info.name }) {
                                        Image(systemName: "trash").font(.caption).foregroundColor(.red)
                                    }
                                    .buttonStyle(.borderless)
                                    .disabled(model.ollamaDeletingModel == info.name)
                                }

                                if model.ollamaPendingDeleteModel == info.name {
                                    HStack(spacing: 6) {
                                        Text("Delete \(info.name)?").font(.caption2).foregroundColor(.red)
                                        Spacer()
                                        Button("Confirm") { model.deleteOllamaModel(info.name) }
                                            .font(.caption2).tint(.red).buttonStyle(.borderedProminent).controlSize(.mini)
                                        Button("Cancel") { model.ollamaPendingDeleteModel = nil }
                                            .font(.caption2).buttonStyle(.bordered).controlSize(.mini)
                                    }
                                }
                            }
                            .padding(8)
                            .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.windowBackgroundColor)))
                        }
                    }
                }
            }
        }
    }
}

struct BookmarksPanel: View {
    @ObservedObject var model: BrowserModel
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Bookmarks").font(.headline)
                Spacer()
                Button(action: { model.rightPanel = .none }) { Image(systemName: "xmark").font(.caption) }.buttonStyle(.borderless)
            }
            VStack(spacing: 4) {
                Button(action: { model.openChromiumImportSheet() }) {
                    HStack(spacing: 5) {
                        Image(systemName: "square.and.arrow.down")
                        Text("From Chrome/Browser...")
                        if !model.detectedChromiumBrowsers.isEmpty {
                            Text("(\(model.detectedChromiumBrowsers.count))")
                                .foregroundColor(model.activeSpace.accentColor)
                        }
                    }
                    .font(.caption2.weight(.medium))
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                HStack(spacing: 6) {
                    Button("Import HTML") { model.importBookmarksHtml() }
                        .font(.caption2).buttonStyle(.bordered).controlSize(.mini).frame(maxWidth: .infinity)
                    Button("Export HTML") { model.exportBookmarksHtml() }
                        .font(.caption2).buttonStyle(.bordered).controlSize(.mini).frame(maxWidth: .infinity)
                }
                HStack(spacing: 6) {
                    Button("Backup JSON") { model.exportBookmarksJson() }
                        .font(.caption2).buttonStyle(.bordered).controlSize(.mini).frame(maxWidth: .infinity)
                    Button("Restore JSON") { model.importBookmarksJson() }
                        .font(.caption2).buttonStyle(.bordered).controlSize(.mini).frame(maxWidth: .infinity)
                }
            }
            Text("Imports bookmarks only — never reads passwords, cookies, or history.")
                .font(.system(size: 10))
                .foregroundColor(.secondary)
            if !model.bookmarkStatusMessage.isEmpty {
                Text(model.bookmarkStatusMessage)
                    .font(.caption2)
                    .foregroundColor(model.activeSpace.accentColor)
            }
            Divider()
            List(model.bookmarks) { bm in
                HStack(spacing: 6) {
                    Button(action: { model.toggleBookmarkFavorite(bm.url) }) {
                        Image(systemName: bm.favorite ? "star.fill" : "star")
                            .font(.caption)
                            .foregroundColor(bm.favorite ? model.activeSpace.accentColor : .secondary)
                    }
                    .buttonStyle(.borderless)
                    .help(bm.favorite ? "Remove from Favorites" : "Mark as Favorite")
                    VStack(alignment: .leading, spacing: 2) {
                        Text(bm.title).font(.subheadline).lineLimit(1)
                        Text(bm.url).font(.caption2).foregroundColor(.secondary).lineLimit(1)
                    }
                    Spacer()
                    Button(action: { model.removeBookmark(bm.url) }) { Image(systemName: "trash").font(.caption) }.buttonStyle(.borderless)
                }
                .contentShape(Rectangle()).onTapGesture { model.activeTab?.navigate(bm.url) }
            }.scrollContentBackground(.hidden)
        }
        .padding(10)
        .frame(width: 296)
        .sheet(isPresented: $model.showChromiumImportSheet) {
            ChromiumBookmarkImportSheet(model: model)
        }
    }
}

struct HistoryPanel: View {
    @ObservedObject var model: BrowserModel
    var filtered: [HistoryEntry] {
        let q = model.historyQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return model.history }
        return model.history.filter { $0.title.lowercased().contains(q) || $0.url.lowercased().contains(q) }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("History").font(.headline)
                Spacer()
                Button("Clear") { model.clearHistory() }.font(.caption).buttonStyle(.borderless)
                Button(action: { model.rightPanel = .none }) { Image(systemName: "xmark").font(.caption) }.buttonStyle(.borderless)
            }
            TextField("Search history…", text: $model.historyQuery).textFieldStyle(.roundedBorder).font(.caption)
            List(filtered) { h in
                VStack(alignment: .leading, spacing: 2) {
                    Text(h.title).font(.subheadline).lineLimit(1)
                    Text(h.url).font(.caption2).foregroundColor(.secondary).lineLimit(1)
                }
                .contentShape(Rectangle()).onTapGesture { model.activeTab?.navigate(h.url) }
            }.scrollContentBackground(.hidden)
        }.padding(10).frame(width: 268)
    }
}

struct DownloadsPanel: View {
    @ObservedObject var model: BrowserModel
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Downloads").font(.headline)
                Spacer()
                if model.downloads.contains(where: { !$0.isActive }) {
                    Button("Clear") { model.clearFinishedDownloads() }.font(.caption).buttonStyle(.borderless)
                }
                Button(action: { model.rightPanel = .none }) { Image(systemName: "xmark").font(.caption) }.buttonStyle(.borderless)
            }
            Divider()
            if model.downloads.isEmpty {
                Text("No downloads yet. Files saved from pages appear here with live progress and safe filenames.").font(.caption).foregroundColor(.secondary)
                Spacer()
            } else {
                ScrollView {
                    VStack(spacing: 8) {
                        ForEach(model.downloads) { d in
                            VStack(alignment: .leading, spacing: 5) {
                                HStack(alignment: .top) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(d.filename).font(.subheadline.bold()).lineLimit(1)
                                        Text("\(d.category) · \(d.status)").font(.caption2).foregroundColor(d.isCancelled ? .orange : .secondary).lineLimit(2)
                                    }
                                    Spacer()
                                    if d.isActive {
                                        Button("Cancel") { model.cancelDownload(d.id) }
                                            .font(.caption2).tint(.red).buttonStyle(.bordered).controlSize(.mini)
                                    } else if d.destination != nil {
                                        Button(action: { model.revealDownload(d) }) {
                                            Image(systemName: "folder").font(.caption)
                                        }
                                        .buttonStyle(.borderless)
                                        .help("Reveal in Finder")
                                    }
                                }
                                if d.isActive {
                                    if let frac = d.progressFraction {
                                        ProgressView(value: frac, total: 1.0)
                                            .progressViewStyle(.linear)
                                    } else {
                                        ProgressView()
                                            .progressViewStyle(.linear)
                                    }
                                    HStack(spacing: 6) {
                                        Text(d.formattedProgress).font(.caption2).foregroundColor(.secondary)
                                        if !d.percentText.isEmpty {
                                            Text(d.percentText).font(.caption2.bold()).foregroundColor(model.activeSpace.accentColor)
                                        }
                                        Spacer()
                                        if !d.formattedSpeed.isEmpty {
                                            Text(d.formattedSpeed).font(.caption2).foregroundColor(.secondary)
                                        }
                                        if !d.etaText.isEmpty {
                                            Text(d.etaText).font(.caption2).foregroundColor(.secondary)
                                        }
                                    }
                                }
                            }
                            .padding(8)
                            .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.windowBackgroundColor)))
                        }
                    }
                }
            }
        }.padding(10).frame(width: 296)
    }
}

// MARK: - Tab Pane & Command Palette & Home

struct TabPaneView: View {
    @ObservedObject var tab: BrowserTab
    @ObservedObject var model: BrowserModel
    let isFocused: Bool
    let showSplitClose: Bool

    var body: some View {
        VStack(spacing: 0) {
            if showSplitClose {
                HStack(spacing: 6) {
                    Text(tab.title).font(.caption.bold()).lineLimit(1)
                    Spacer()
                    Button(action: { model.splitTabID = nil }) { Image(systemName: "xmark.circle.fill").font(.caption) }
                        .buttonStyle(.borderless)
                }
                .padding(.horizontal, 10).padding(.vertical, 5)
                .background(Color(NSColor.controlBackgroundColor))
            }
            if isFocused && model.agentPausedForManualAction {
                HStack(spacing: 8) {
                    Image(systemName: "person.badge.key.fill").foregroundColor(.orange)
                    Text(model.agentPausedMessage.isEmpty
                         ? "Sign-in / verification detected — sign in manually, then click Continue Agent"
                         : model.agentPausedMessage)
                        .font(.caption.weight(.medium))
                        .lineLimit(2)
                    Spacer()
                    Button("Continue Agent") { model.resumeAgentAfterManualAction() }
                        .font(.caption.bold())
                        .buttonStyle(.borderedProminent)
                        .tint(model.activeSpace.accentColor)
                        .controlSize(.small)
                    Button("Stop") { model.stopAgentTask() }
                        .font(.caption)
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                }
                .padding(.horizontal, 12).padding(.vertical, 7)
                .background(Color.orange.opacity(0.16))
            }
            if isFocused, let pendingMcp = model.mcpPendingApprovals.first {
                HStack(spacing: 8) {
                    Image(systemName: "network").foregroundColor(model.activeSpace.accentColor)
                    Text("MCP agent wants to open: \(pendingMcp.url)")
                        .font(.caption.weight(.medium))
                        .lineLimit(1)
                    Spacer()
                    Button("Allow") { model.resolveMcpPendingApproval(pendingMcp, allow: true) }
                        .font(.caption.bold())
                        .buttonStyle(.borderedProminent)
                        .tint(model.activeSpace.accentColor)
                        .controlSize(.small)
                    Button("Deny") { model.resolveMcpPendingApproval(pendingMcp, allow: false) }
                        .font(.caption)
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                }
                .padding(.horizontal, 12).padding(.vertical, 7)
                .background(model.activeSpace.accentColor.opacity(0.14))
            }
            if tab.showingHome {
                HomeView(
                    tab: tab,
                    bookmarks: model.bookmarks,
                    accentColor: model.activeSpace.accentColor,
                    spaceName: model.activeSpace.name,
                    filterRuleCount: model.displayFilterRuleCount,
                    shieldEnabled: model.shieldEnabled,
                    aiServerOnline: model.aiServerOnline,
                    mcpRunning: model.mcpRunning,
                    query: $model.homeQuery,
                    onNavigate: { q in model.addressInput = q; model.homeQuery = ""; tab.navigate(q) },
                    onAskAi: { q in model.sendAiPrompt(overridePrompt: q, includePageContext: false) },
                    onRunAgent: { q in model.agentGoal = q; model.aiMode = 1; model.rightPanel = .ai; model.startAgentTask() },
                    onOpenShortcuts: { model.toggleShortcutsSheet() }
                )
            } else {
                if let msg = tab.statusMessage {
                    HStack {
                        Image(systemName: "shield.slash").foregroundColor(model.activeSpace.accentColor)
                        Text(msg).font(.caption)
                        Spacer()
                        Button("Dismiss") { tab.statusMessage = nil }.buttonStyle(.borderless).font(.caption)
                    }
                    .padding(.horizontal, 12).padding(.vertical, 5)
                    .background(model.activeSpace.accentColor.opacity(0.14))
                }
                ZStack(alignment: .topTrailing) {
                    WebViewContainer(webView: tab.webView)
                    if isFocused && model.showFindBar {
                        FindBarOverlay(model: model)
                            .padding(.top, 10)
                            .padding(.trailing, 12)
                    }
                }
            }
            if isFocused, let activeDl = model.primaryActiveDownload {
                HStack(spacing: 8) {
                    Image(systemName: "arrow.down.circle.fill").foregroundColor(model.activeSpace.accentColor).font(.caption)
                    Text(activeDl.filename).font(.caption.bold()).lineLimit(1)
                    if let frac = activeDl.progressFraction {
                        ProgressView(value: frac, total: 1.0).progressViewStyle(.linear).frame(maxWidth: 160)
                        Text(activeDl.percentText).font(.caption2.bold()).foregroundColor(model.activeSpace.accentColor)
                    } else {
                        ProgressView().progressViewStyle(.linear).frame(maxWidth: 120)
                    }
                    if !activeDl.formattedSpeed.isEmpty {
                        Text(activeDl.formattedSpeed).font(.caption2).foregroundColor(.secondary)
                    }
                    Spacer()
                    Button("Show") { model.rightPanel = .downloads }.font(.caption2).buttonStyle(.borderless)
                    Button("Cancel") { model.cancelDownload(activeDl.id) }.font(.caption2).foregroundColor(.red).buttonStyle(.borderless)
                }
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Color(NSColor.controlBackgroundColor))
            }
        }
        .background(Color(NSColor.windowBackgroundColor))
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(isFocused && model.splitTab != nil ? model.activeSpace.accentColor.opacity(0.55) : Color.primary.opacity(0.10), lineWidth: 1))
        .shadow(color: Color.black.opacity(0.14), radius: 6, x: 0, y: 2)
    }
}

struct FindBarOverlay: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "magnifyingglass")
                .font(.caption)
                .foregroundColor(.secondary)
            TextField("Find in page…", text: $model.findQuery)
                .textFieldStyle(.plain)
                .font(.subheadline)
                .frame(width: 190)
                .onSubmit { model.findInPage(forward: true) }
            if !model.findStatus.isEmpty {
                Text(model.findStatus)
                    .font(.caption2)
                    .foregroundColor(.secondary)
            }
            Button(action: { model.findInPage(forward: false) }) {
                Image(systemName: "chevron.up").font(.caption)
            }
            .buttonStyle(.borderless)
            .help("Previous match")
            Button(action: { model.findInPage(forward: true) }) {
                Image(systemName: "chevron.down").font(.caption)
            }
            .buttonStyle(.borderless)
            .help("Next match")
            Button(action: { model.closeFindBar() }) {
                Image(systemName: "xmark").font(.caption)
            }
            .buttonStyle(.borderless)
            .keyboardShortcut(.escape, modifiers: [])
            .help("Close Find bar (Esc)")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(RoundedRectangle(cornerRadius: 10).fill(Color(NSColor.controlBackgroundColor)))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(model.activeSpace.accentColor.opacity(0.35), lineWidth: 1))
        .shadow(color: .black.opacity(0.18), radius: 8, x: 0, y: 3)
    }
}

struct CommandPaletteOverlay: View {
    @ObservedObject var model: BrowserModel
    var matchingTabs: [BrowserTab] {
        let q = model.commandQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return Array(model.tabs.prefix(5)) }
        return model.tabs.filter { $0.title.lowercased().contains(q) || $0.urlString.lowercased().contains(q) }.prefix(5).map { $0 }
    }
    var body: some View {
        ZStack {
            Color.black.opacity(0.35).ignoresSafeArea().onTapGesture { model.showCommandPalette = false }
            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").foregroundColor(model.activeSpace.accentColor)
                    TextField("Search, enter URL, jump to tab, or run Agent…", text: $model.commandQuery)
                        .textFieldStyle(.plain).font(.title3).onSubmit { model.executeCommandInput() }
                    Button("Esc") { model.showCommandPalette = false }.font(.caption).buttonStyle(.borderless)
                }.padding(.horizontal, 14).padding(.vertical, 12)
                Divider()
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        let trimmed = model.commandQuery.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmed.isEmpty {
                            CommandRow(icon: "arrow.right.circle.fill", color: model.activeSpace.accentColor, title: "Open or Search “\(trimmed)”") { model.executeCommandInput(trimmed) }
                            CommandRow(icon: "sparkles", color: model.activeSpace.accentColor, title: "Ask Local AI: “\(trimmed)”") {
                                model.showCommandPalette = false; model.commandQuery = ""; model.sendAiPrompt(overridePrompt: trimmed)
                            }
                            CommandRow(icon: "bolt.fill", color: .green, title: "Run Comet Agent: “\(trimmed)”") {
                                model.showCommandPalette = false; model.commandQuery = ""
                                model.agentGoal = trimmed; model.agentSubMode = 0; model.aiMode = 1; model.rightPanel = .ai; model.startAgentTask()
                            }
                            CommandRow(icon: "doc.text.magnifyingglass", color: .blue, title: "Browse for Me (3+ sources): “\(trimmed)”") {
                                model.showCommandPalette = false; model.commandQuery = ""
                                model.agentGoal = trimmed; model.agentSubMode = 1; model.aiMode = 1; model.rightPanel = .ai; model.startBrowseForMe()
                            }
                        }
                        if !matchingTabs.isEmpty {
                            Text("OPEN TABS").font(.system(size: 10, weight: .bold)).foregroundColor(.secondary).padding(.horizontal, 12).padding(.top, 4)
                            ForEach(matchingTabs) { tab in
                                CommandRow(icon: tab.isPrivate ? "eye.slash" : "globe", color: .secondary, title: tab.title, subtitle: tab.urlString) {
                                    model.selectTab(tab); model.showCommandPalette = false
                                }
                            }
                        }
                        let qLower = trimmed.lowercased()
                        let quickItems: [(id: String, icon: String, color: Color, title: String, subtitle: String, action: () -> Void)] = {
                            var items: [(id: String, icon: String, color: Color, title: String, subtitle: String, action: () -> Void)] = []
                            if let latest = model.recentlyClosedTabs.first {
                                items.append((
                                    "reopen",
                                    "arrow.uturn.backward",
                                    model.activeSpace.accentColor,
                                    "Reopen Closed Tab (⇧⌘T)",
                                    "\(latest.title) · \(model.spaceName(for: latest.spaceId))",
                                    { model.reopenClosedTab(); model.showCommandPalette = false }
                                ))
                            }
                            items.append((
                                "dark-pages",
                                model.isDarkPagesEnabled ? "sun.max.fill" : "moon.fill",
                                model.activeSpace.accentColor,
                                "Toggle Dark Pages (⇧⌘M)",
                                model.isDarkPagesEnabled ? "Currently ON (browseros.dark-mode) — turn off" : "Currently OFF — apply browseros.dark-mode CSS",
                                { model.toggleDarkPages(); model.showCommandPalette = false }
                            ))
                            items.append((
                                "mcp",
                                "network",
                                model.mcpRunning ? .green : .secondary,
                                "Local MCP Server (⇧⌘P)",
                                model.mcpRunning ? "Running at \(model.mcpEndpoint) — inspect or stop" : "Start loopback 127.0.0.1 MCP server for coding agents",
                                { model.rightPanel = .mcp; model.showCommandPalette = false }
                            ))
                            items.append((
                                "sync-prep",
                                "arrow.triangle.2.circlepath",
                                .secondary,
                                "Drop & Sync Prep",
                                "Pairing PIN, file offer check & bookmark sync plan",
                                { model.rightPanel = .syncPrep; model.showCommandPalette = false }
                            ))
                            items.append((
                                "extensions",
                                "puzzlepiece.extension",
                                .secondary,
                                "Rachana Extensions (⇧⌘E)",
                                "",
                                { model.rightPanel = .extensions; model.showCommandPalette = false }
                            ))
                            items.append((
                                "history",
                                "clock",
                                .secondary,
                                "History (⇧⌘H)",
                                "",
                                { model.rightPanel = .history; model.showCommandPalette = false }
                            ))
                            items.append((
                                "downloads",
                                "arrow.down.circle",
                                .secondary,
                                "Downloads (⇧⌘J)",
                                "",
                                { model.rightPanel = .downloads; model.showCommandPalette = false }
                            ))
                            items.append((
                                "split",
                                "rectangle.split.2x1",
                                .secondary,
                                model.splitTabID != nil ? "Close Split View" : "Open Split View (⇧⌘D)",
                                "",
                                { model.toggleSplitView(); model.showCommandPalette = false }
                            ))
                            items.append((
                                "private",
                                "plus.rectangle.on.rectangle",
                                .secondary,
                                "New Private Tab (⇧⌘N)",
                                "",
                                { model.newTab(isPrivate: true, inSpace: "private"); model.showCommandPalette = false }
                            ))
                            items.append((
                                "shortcuts",
                                "keyboard",
                                .secondary,
                                "Keyboard Shortcuts (⌘/)",
                                "View all Rachana shortcuts",
                                { model.showCommandPalette = false; model.toggleShortcutsSheet() }
                            ))
                            items.append((
                                "about",
                                "info.circle",
                                model.activeSpace.accentColor,
                                "About Rachana",
                                "Version 1.0.0-alpha.1 · Stats & GitHub",
                                { model.showCommandPalette = false; model.openAboutSheet() }
                            ))
                            if qLower.isEmpty { return items }
                            return items.filter {
                                $0.title.lowercased().contains(qLower) || $0.subtitle.lowercased().contains(qLower)
                            }
                        }()
                        if !quickItems.isEmpty {
                            Text("QUICK ACTIONS").font(.system(size: 10, weight: .bold)).foregroundColor(.secondary).padding(.horizontal, 12).padding(.top, 4)
                            ForEach(quickItems, id: \.id) { item in
                                CommandRow(icon: item.icon, color: item.color, title: item.title, subtitle: item.subtitle, action: item.action)
                            }
                        }
                    }.padding(.bottom, 8)
                }.frame(maxHeight: 330)
            }
            .frame(width: 560)
            .background(RoundedRectangle(cornerRadius: 14).fill(Color(NSColor.windowBackgroundColor)))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(model.activeSpace.accentColor.opacity(0.4), lineWidth: 1))
            .shadow(color: .black.opacity(0.35), radius: 24, x: 0, y: 10)
            .padding(.bottom, 120)
        }
    }
}

struct CommandRow: View {
    let icon: String
    let color: Color
    let title: String
    var subtitle: String = ""
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: icon).foregroundColor(color).frame(width: 18)
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).font(.subheadline).foregroundColor(.primary).lineLimit(1)
                    if !subtitle.isEmpty { Text(subtitle).font(.caption2).foregroundColor(.secondary).lineLimit(1) }
                }
                Spacer()
            }.padding(.horizontal, 12).padding(.vertical, 7).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
}

struct HomeView: View {
    @ObservedObject var tab: BrowserTab
    let bookmarks: [BookmarkEntry]
    let accentColor: Color
    let spaceName: String
    let filterRuleCount: String
    let shieldEnabled: Bool
    let aiServerOnline: Bool
    let mcpRunning: Bool
    @Binding var query: String
    let onNavigate: (String) -> Void
    let onAskAi: (String) -> Void
    let onRunAgent: (String) -> Void
    let onOpenShortcuts: () -> Void

    var body: some View {
        VStack(spacing: 20) {
            Spacer()

            VStack(spacing: 12) {
                RachanaBrandIcon(size: 68, showShadow: true, accentColor: accentColor)

                HStack(spacing: 4) {
                    Text("Rachana")
                        .font(.system(size: 40, weight: .bold))
                        .tracking(-0.8)
                    Circle().fill(accentColor).frame(width: 9, height: 9).offset(y: 10)
                }

                Text(tab.isPrivate ? "Private Space · Non-persistent WKWebsiteDataStore" : "\(spaceName) Space · Agentic Browser by developerOS")
                    .font(.subheadline)
                    .foregroundColor(.secondary)

                HStack(spacing: 8) {
                    homeStatusPill(
                        icon: shieldEnabled ? "shield.checkmark.fill" : "shield.slash",
                        label: shieldEnabled ? "\(filterRuleCount) rules" : "Shield off",
                        tint: shieldEnabled ? accentColor : .secondary
                    )
                    homeStatusPill(
                        icon: "sparkles",
                        label: aiServerOnline ? "Local AI ready" : "Local AI offline",
                        tint: aiServerOnline ? .green : .secondary
                    )
                    if mcpRunning {
                        homeStatusPill(icon: "network", label: "MCP active", tint: .green)
                    }
                }
                .padding(.top, 2)
            }

            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundColor(accentColor)
                TextField("Search DuckDuckGo, enter HTTPS URL, or give an Agent goal…", text: $query)
                    .textFieldStyle(.plain).font(.body).onSubmit { onNavigate(query) }
                Button(action: { onAskAi(query) }) { Label("Ask", systemImage: "sparkles").font(.caption.bold()) }
                    .buttonStyle(.bordered).controlSize(.small)
                    .disabled(query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                Button(action: { onRunAgent(query) }) { Label("Agent", systemImage: "bolt.fill").font(.caption.bold()) }
                    .buttonStyle(.borderedProminent).tint(accentColor).controlSize(.small)
                    .disabled(query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.horizontal, 14).padding(.vertical, 12)
            .frame(maxWidth: 620)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(NSColor.controlBackgroundColor)))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(accentColor.opacity(0.28), lineWidth: 1))
            .shadow(color: Color.black.opacity(0.10), radius: 14, x: 0, y: 6)

            if !bookmarks.isEmpty && !tab.isPrivate {
                VStack(spacing: 8) {
                    Text("BOOKMARKS").font(.caption2.weight(.semibold)).foregroundColor(.secondary)
                    HStack(spacing: 10) {
                        ForEach(bookmarks.prefix(5)) { bm in
                            Button(bm.title) { onNavigate(bm.url) }.buttonStyle(.bordered).controlSize(.small)
                        }
                    }
                }
            }

            Spacer()

            HStack(spacing: 14) {
                homeKeyHint("⌘K", label: "Palette")
                homeKeyHint("⌘T", label: "New Tab")
                homeKeyHint("⇧⌘A", label: "AI")
                homeKeyHint("⇧⌘P", label: "MCP")
                Button(action: onOpenShortcuts) {
                    homeKeyHint("⌘/", label: "Shortcuts")
                }
                .buttonStyle(.plain)
            }
            .padding(.bottom, 10)
        }
        .padding().frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LinearGradient(colors: [accentColor.opacity(0.11), Color(NSColor.windowBackgroundColor)], startPoint: .topLeading, endPoint: .bottomTrailing))
    }

    private func homeStatusPill(icon: String, label: String, tint: Color) -> some View {
        HStack(spacing: 5) {
            Image(systemName: icon)
                .font(.system(size: 10, weight: .semibold))
                .foregroundColor(tint)
            Text(label)
                .font(.system(size: 11, weight: .medium))
                .foregroundColor(.primary.opacity(0.82))
        }
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(Capsule().fill(Color(NSColor.controlBackgroundColor).opacity(0.9)))
        .overlay(Capsule().stroke(tint.opacity(0.28), lineWidth: 1))
    }

    private func homeKeyHint(_ key: String, label: String) -> some View {
        HStack(spacing: 4) {
            Text(key)
                .font(.system(size: 10, weight: .semibold, design: .rounded))
                .foregroundColor(.primary.opacity(0.75))
                .padding(.horizontal, 5)
                .padding(.vertical, 2)
                .background(RoundedRectangle(cornerRadius: 4).fill(Color.primary.opacity(0.08)))
            Text(label)
                .font(.system(size: 11))
                .foregroundColor(.secondary)
        }
    }
}

// MARK: - Drop & Sync Prep Panel

struct DropSyncPrepPanel: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "arrow.triangle.2.circlepath")
                    .foregroundColor(model.activeSpace.accentColor)
                Text("Drop & Sync Prep").font(.headline)
                Spacer()
                Button(action: { model.rightPanel = .none }) {
                    Image(systemName: "xmark").font(.caption)
                }
                .buttonStyle(.borderless)
            }

            HStack(alignment: .top, spacing: 7) {
                Image(systemName: "lock.shield.fill")
                    .font(.caption)
                    .foregroundColor(model.activeSpace.accentColor)
                    .padding(.top, 1)
                Text("Protocol & integrity verification active via shared core; live LAN sockets & WebDAV network sync coming soon.")
                    .font(.caption2)
                    .foregroundColor(.primary.opacity(0.85))
            }
            .padding(8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 8).fill(model.activeSpace.accentColor.opacity(0.12)))

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    pairingPinSection
                    fileOfferSection
                    bookmarkSyncPlanSection
                }
            }
        }
        .padding(10)
        .frame(width: 344)
    }

    private var pairingPinSection: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text("Pairing PIN").font(.subheadline.bold())
                Spacer()
                Button(model.dropPairingBusy ? "Generating…" : "Pairing PIN") {
                    model.generateDropPairingPin()
                }
                .font(.caption)
                .buttonStyle(.borderedProminent)
                .tint(model.activeSpace.accentColor)
                .controlSize(.small)
                .disabled(model.dropPairingBusy)
            }
            Text("Generates a 6-digit single-session pairing PIN via DropProtocol without exposing persistent secrets.")
                .font(.caption2)
                .foregroundColor(.secondary)

            if !model.dropPairingPin.isEmpty {
                HStack {
                    Text(model.dropPairingPin)
                        .font(.system(size: 20, weight: .bold, design: .monospaced))
                        .foregroundColor(model.activeSpace.accentColor)
                        .textSelection(.enabled)
                    Spacer()
                    Button(action: { model.copyDropPairingPin() }) {
                        Label("Copy", systemImage: "doc.on.doc").font(.caption2)
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.mini)
                }
                .padding(8)
                .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.windowBackgroundColor)))
            }

            if !model.dropPairingPinError.isEmpty {
                Text(model.dropPairingPinError)
                    .font(.caption2)
                    .foregroundColor(.red)
            }
        }
        .padding(9)
        .background(RoundedRectangle(cornerRadius: 9).fill(Color.primary.opacity(0.04)))
    }

    private var fileOfferSection: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text("Verify Incoming File Offer").font(.subheadline.bold())
                Spacer()
                Button("Pick File…") {
                    model.pickLocalFileForDropCheck()
                }
                .font(.caption2)
                .buttonStyle(.bordered)
                .controlSize(.mini)
                .disabled(model.dropSanitizeBusy)
            }

            TextField("Filename (e.g. ../../report?.pdf)", text: $model.dropFilenameInput)
                .font(.caption)
                .textFieldStyle(.roundedBorder)
            TextField("Size in bytes (e.g. 4096)", text: $model.dropFileSizeInput)
                .font(.caption)
                .textFieldStyle(.roundedBorder)
            TextField("Expected SHA-256 (64 hex chars, optional)", text: $model.dropSha256Input)
                .font(.system(size: 11, design: .monospaced))
                .textFieldStyle(.roundedBorder)

            HStack {
                Button(model.dropSanitizeBusy ? "Verifying…" : "Verify Offer") {
                    model.verifyDropFileOffer()
                }
                .font(.caption)
                .buttonStyle(.borderedProminent)
                .tint(model.activeSpace.accentColor)
                .controlSize(.small)
                .disabled(model.dropSanitizeBusy)
                Spacer()
                if model.dropSanitizeResult != nil {
                    Button("Clear") { model.dropSanitizeResult = nil }
                        .font(.caption2)
                        .buttonStyle(.borderless)
                }
            }

            if let res = model.dropSanitizeResult {
                VStack(alignment: .leading, spacing: 4) {
                    if !res.ok {
                        HStack(spacing: 5) {
                            Image(systemName: "exclamationmark.triangle.fill").font(.caption).foregroundColor(.red)
                            Text(res.error).font(.caption2).foregroundColor(.red).textSelection(.enabled)
                        }
                    } else {
                        HStack(spacing: 6) {
                            Image(systemName: "checkmark.shield.fill").font(.caption).foregroundColor(.green)
                            Text(res.safeName).font(.caption.bold()).lineLimit(1).textSelection(.enabled)
                            Spacer()
                            if res.sanitized {
                                Text("SANITIZED")
                                    .font(.system(size: 8.5, weight: .bold))
                                    .foregroundColor(.orange)
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 1)
                                    .background(RoundedRectangle(cornerRadius: 4).fill(Color.orange.opacity(0.16)))
                            }
                        }
                        Text("Size: \(ByteFormat.string(res.sizeBytes)) (\(res.sizeBytes) B)")
                            .font(.caption2).foregroundColor(.secondary)
                        Text("Status: \(res.status)\(res.requiresApproval ? " · Approval required" : "")")
                            .font(.caption2).foregroundColor(.secondary)
                        if res.hasSha256 {
                            Text("SHA-256 valid: \(res.expectedSha256.prefix(16))…")
                                .font(.system(size: 10, design: .monospaced))
                                .foregroundColor(.green)
                        } else {
                            Text("SHA-256: Not provided")
                                .font(.caption2).foregroundColor(.secondary)
                        }
                    }
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 8).fill(Color(NSColor.windowBackgroundColor)))
            }
        }
        .padding(9)
        .background(RoundedRectangle(cornerRadius: 9).fill(Color.primary.opacity(0.04)))
    }

    private var bookmarkSyncPlanSection: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text("Bookmark Sync Plan Preview").font(.subheadline.bold())
            Text("Compares \(model.bookmarks.count) regular bookmark(s) against an imported JSON snapshot. Secrets & private items are excluded.")
                .font(.caption2)
                .foregroundColor(.secondary)

            HStack(spacing: 6) {
                Button("Import JSON…") { model.importSyncSnapshotJson() }
                    .font(.caption2).buttonStyle(.bordered).controlSize(.small)
                Button(model.syncShowJsonEditor ? "Hide JSON" : "Paste JSON") {
                    model.syncShowJsonEditor.toggle()
                }
                .font(.caption2).buttonStyle(.bordered).controlSize(.small)
                Spacer()
                Button(model.syncPlanBusy ? "Planning…" : "Preview") {
                    model.previewBookmarkSyncPlan()
                }
                .font(.caption2)
                .buttonStyle(.borderedProminent)
                .tint(model.activeSpace.accentColor)
                .controlSize(.small)
                .disabled(model.syncPlanBusy || model.syncSnapshotRawJson.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }

            if !model.syncSnapshotFileName.isEmpty {
                Text("Snapshot: \(model.syncSnapshotFileName)")
                    .font(.caption2)
                    .foregroundColor(.secondary)
                    .lineLimit(1)
            }

            HStack(spacing: 6) {
                Text("Last Sync (ms):")
                    .font(.caption2)
                    .foregroundColor(.secondary)
                TextField("0", text: $model.syncLastSyncMsInput)
                    .font(.system(size: 11, design: .monospaced))
                    .textFieldStyle(.roundedBorder)
            }

            if model.syncShowJsonEditor {
                TextEditor(text: $model.syncSnapshotRawJson)
                    .font(.system(size: 10.5, design: .monospaced))
                    .frame(height: 104)
                    .padding(4)
                    .background(RoundedRectangle(cornerRadius: 6).fill(Color(NSColor.windowBackgroundColor)))
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(Color.primary.opacity(0.12), lineWidth: 1))
            }

            if let plan = model.syncPlanResult {
                if !plan.ok {
                    Text(plan.error)
                        .font(.caption2)
                        .foregroundColor(.red)
                        .padding(7)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 8).fill(Color.red.opacity(0.08)))
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 5) {
                            syncCountBadge("UPLOAD", count: plan.uploadCount, color: .blue)
                            syncCountBadge("DOWNLOAD", count: plan.downloadCount, color: .green)
                            syncCountBadge("CONFLICT", count: plan.conflictCount, color: .orange)
                            syncCountBadge("IN_SYNC", count: plan.inSyncCount, color: .secondary)
                        }

                        if plan.excluded > 0 || !plan.forbiddenScopes.isEmpty {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Excluded secret/private/invalid items: \(plan.excluded)")
                                    .font(.caption2.bold())
                                    .foregroundColor(plan.excluded > 0 ? .orange : .secondary)
                                if !plan.forbiddenScopes.isEmpty {
                                    Text("Forbidden scopes: \(plan.forbiddenScopes.joined(separator: ", "))")
                                        .font(.system(size: 9.5))
                                        .foregroundColor(.secondary)
                                }
                            }
                            .padding(6)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(RoundedRectangle(cornerRadius: 6).fill(Color.orange.opacity(0.10)))
                        }

                        if plan.actions.isEmpty {
                            Text("No regular bookmarks in local or imported snapshot.")
                                .font(.caption2)
                                .foregroundColor(.secondary)
                        } else {
                            ForEach(plan.actions) { item in
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 5) {
                                        Text(item.action)
                                            .font(.system(size: 8.5, weight: .bold))
                                            .foregroundColor(colorForSyncAction(item.action))
                                            .padding(.horizontal, 5)
                                            .padding(.vertical, 1)
                                            .background(RoundedRectangle(cornerRadius: 4).fill(colorForSyncAction(item.action).opacity(0.15)))
                                        Text(item.title).font(.caption2.bold()).lineLimit(1)
                                    }
                                    Text(item.url)
                                        .font(.system(size: 9.5))
                                        .foregroundColor(.secondary)
                                        .lineLimit(1)
                                    if item.action == "CONFLICT" && (!item.localTitle.isEmpty || !item.remoteTitle.isEmpty) {
                                        Text("Local: “\(item.localTitle)” vs Snapshot: “\(item.remoteTitle)”")
                                            .font(.system(size: 9.5))
                                            .foregroundColor(.orange)
                                            .lineLimit(2)
                                    }
                                }
                                .padding(6)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(RoundedRectangle(cornerRadius: 6).fill(Color(NSColor.windowBackgroundColor)))
                            }
                        }
                    }
                    .padding(7)
                    .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.03)))
                }
            }
        }
        .padding(9)
        .background(RoundedRectangle(cornerRadius: 9).fill(Color.primary.opacity(0.04)))
    }

    private func syncCountBadge(_ label: String, count: Int, color: Color) -> some View {
        VStack(spacing: 1) {
            Text("\(count)").font(.caption.bold()).foregroundColor(color)
            Text(label).font(.system(size: 8, weight: .bold)).foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 6).fill(color.opacity(0.10)))
    }

    private func colorForSyncAction(_ action: String) -> Color {
        switch action {
        case "UPLOAD": return .blue
        case "DOWNLOAD": return .green
        case "CONFLICT": return .orange
        default: return .secondary
        }
    }
}

// MARK: - Developer Tools Console Log View

struct DeveloperToolsConsoleView: View {
    @ObservedObject var tab: BrowserTab
    let accentColor: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                Text("Console Log (\(tab.consoleErrors.count)/50)")
                    .font(.caption2.bold())
                Spacer()
                if !tab.consoleErrors.isEmpty {
                    Button("Clear") { tab.clearConsoleErrors() }
                        .font(.caption2)
                        .buttonStyle(.borderless)
                        .foregroundColor(accentColor)
                }
            }
            if tab.isPrivate {
                Text("Private tab — console errors stay local and are never exposed to MCP.")
                    .font(.system(size: 10))
                    .foregroundColor(.purple)
            }
            if tab.consoleErrors.isEmpty {
                Text("No console.error or window.onerror entries captured.")
                    .font(.caption2)
                    .foregroundColor(.secondary)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(tab.consoleErrors.reversed()) { entry in
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 4) {
                                    Text(entry.level)
                                        .font(.system(size: 9, weight: .bold, design: .monospaced))
                                        .foregroundColor(.red)
                                    Spacer()
                                    Text(entry.formattedTime)
                                        .font(.system(size: 9, design: .monospaced))
                                        .foregroundColor(.secondary)
                                }
                                Text(entry.message)
                                    .font(.system(size: 10.5, design: .monospaced))
                                    .foregroundColor(.primary)
                                    .textSelection(.enabled)
                                    .lineLimit(4)
                                if !entry.locationLabel.isEmpty {
                                    Text(entry.locationLabel)
                                        .font(.system(size: 9))
                                        .foregroundColor(.secondary)
                                        .lineLimit(1)
                                }
                            }
                            .padding(6)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(RoundedRectangle(cornerRadius: 6).fill(Color.red.opacity(0.08)))
                        }
                    }
                }
                .frame(maxHeight: 150)
            }
        }
        .padding(7)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 7).fill(Color.primary.opacity(0.04)))
    }
}

// MARK: - Chromium / Chrome / Brave / Arc / Edge Bookmark Import Sheet

struct ChromiumBookmarkImportSheet: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Image(systemName: "square.and.arrow.down.on.square")
                    .foregroundColor(model.activeSpace.accentColor)
                Text("Import Bookmarks from Chrome / Browser")
                    .font(.headline)
                Spacer()
                Button("Done") { model.showChromiumImportSheet = false }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
            }

            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "lock.shield.fill")
                    .foregroundColor(.green)
                    .font(.caption)
                    .padding(.top, 1)
                Text("Imports bookmarks only — never reads passwords, cookies, or history.")
                    .font(.caption.weight(.medium))
            }
            .padding(9)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 8).fill(Color.green.opacity(0.10)))

            HStack {
                Text("Detected Browsers (~/Library/Application Support/)")
                    .font(.subheadline.bold())
                Spacer()
                Button("Rescan") { model.detectChromiumBrowsers() }
                    .font(.caption2)
                    .buttonStyle(.borderless)
            }

            if model.detectedChromiumBrowsers.isEmpty {
                Text("No default Chrome, Brave, Arc, or Microsoft Edge Bookmarks files found. Use the file picker below for custom profiles.")
                    .font(.caption)
                    .foregroundColor(.secondary)
                    .padding(10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
            } else {
                VStack(spacing: 6) {
                    ForEach(model.detectedChromiumBrowsers) { item in
                        HStack(spacing: 8) {
                            Image(systemName: "bookmark.square.fill")
                                .foregroundColor(model.activeSpace.accentColor)
                            VStack(alignment: .leading, spacing: 1) {
                                Text("\(item.browserName) (\(item.profileName))")
                                    .font(.subheadline.bold())
                                Text("\(item.path) · \(ByteFormat.string(item.fileSizeBytes))")
                                    .font(.caption2)
                                    .foregroundColor(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Button(model.chromiumImportBusy ? "Importing…" : "Import") {
                                model.importChromiumBookmarks(fromDetected: item)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(model.activeSpace.accentColor)
                            .controlSize(.small)
                            .disabled(model.chromiumImportBusy)
                        }
                        .padding(8)
                        .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
                    }
                }
            }

            Divider()

            HStack {
                Button(action: { model.pickAndImportChromiumBookmarks() }) {
                    Label("Choose Bookmarks File…", systemImage: "folder")
                }
                .buttonStyle(.bordered)
                .disabled(model.chromiumImportBusy)
                Spacer()
            }

            if !model.bookmarkStatusMessage.isEmpty {
                Text(model.bookmarkStatusMessage)
                    .font(.caption)
                    .foregroundColor(model.activeSpace.accentColor)
                    .textSelection(.enabled)
            }
        }
        .padding(16)
        .frame(width: 480)
    }
}

// MARK: - Local Loopback MCP Server Panel

struct McpServerPanel: View {
    @ObservedObject var model: BrowserModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "network")
                    .foregroundColor(model.mcpRunning ? .green : model.activeSpace.accentColor)
                Text("Local MCP Server").font(.headline)
                Spacer()
                Text(model.mcpRunning ? "RUNNING" : "STOPPED")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundColor(model.mcpRunning ? .green : .secondary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Capsule().fill((model.mcpRunning ? Color.green : Color.secondary).opacity(0.16)))
                Button(action: { model.rightPanel = .none }) {
                    Image(systemName: "xmark").font(.caption)
                }
                .buttonStyle(.borderless)
            }

            HStack(spacing: 8) {
                Button(action: { model.toggleMcpServer() }) {
                    Label(
                        model.mcpRunning ? "Stop MCP Server" : "Start MCP Server",
                        systemImage: model.mcpRunning ? "stop.fill" : "play.fill"
                    )
                    .font(.caption.bold())
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .tint(model.mcpRunning ? .red : model.activeSpace.accentColor)
                .controlSize(.small)
                .disabled(model.mcpBusy)
            }

            Text(model.mcpStatusMessage)
                .font(.caption2)
                .foregroundColor(model.mcpCoreUnsupported ? .orange : .secondary)

            HStack(alignment: .top, spacing: 6) {
                Image(systemName: "lock.shield.fill")
                    .font(.caption)
                    .foregroundColor(.green)
                    .padding(.top, 1)
                Text("Loopback 127.0.0.1 only. Private Space tabs are never exposed. Opening tabs requires your explicit approval.")
                    .font(.caption2)
                    .foregroundColor(.secondary)
            }
            .padding(7)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 8).fill(Color.green.opacity(0.08)))

            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    if !model.mcpPendingApprovals.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Pending Tab Approvals (\(model.mcpPendingApprovals.count))")
                                .font(.caption.bold())
                                .foregroundColor(.orange)
                            ForEach(model.mcpPendingApprovals) { item in
                                VStack(alignment: .leading, spacing: 5) {
                                    Text("Open HTTPS Tab Request").font(.caption2.bold())
                                    Text(item.url)
                                        .font(.caption2)
                                        .foregroundColor(.primary)
                                        .textSelection(.enabled)
                                    Text(item.reason)
                                        .font(.system(size: 10))
                                        .foregroundColor(.secondary)
                                    HStack(spacing: 6) {
                                        Button("Allow") { model.resolveMcpPendingApproval(item, allow: true) }
                                            .font(.caption2)
                                            .buttonStyle(.borderedProminent)
                                            .tint(model.activeSpace.accentColor)
                                            .controlSize(.mini)
                                        Button("Deny") { model.resolveMcpPendingApproval(item, allow: false) }
                                            .font(.caption2)
                                            .buttonStyle(.bordered)
                                            .controlSize(.mini)
                                    }
                                }
                                .padding(7)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(RoundedRectangle(cornerRadius: 7).fill(Color.orange.opacity(0.14)))
                            }
                        }
                    }

                    if model.mcpRunning {
                        VStack(alignment: .leading, spacing: 7) {
                            Text("Connection & Credentials").font(.subheadline.bold())

                            HStack(spacing: 6) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text("Endpoint").font(.caption2).foregroundColor(.secondary)
                                    Text(model.mcpEndpoint)
                                        .font(.system(size: 10.5, design: .monospaced))
                                        .textSelection(.enabled)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Button(action: { model.copyMcpEndpoint() }) {
                                    Image(systemName: "doc.on.doc").font(.caption)
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.mini)
                                .help("Copy endpoint")
                            }

                            HStack(spacing: 6) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text("Bearer Token").font(.caption2).foregroundColor(.secondary)
                                    Text(model.mcpMaskedTokenDisplay)
                                        .font(.system(size: 10.5, design: .monospaced))
                                        .lineLimit(1)
                                }
                                Spacer()
                                Button(action: { model.mcpShowToken.toggle() }) {
                                    Image(systemName: model.mcpShowToken ? "eye.slash" : "eye").font(.caption)
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.mini)
                                .help(model.mcpShowToken ? "Hide token" : "Reveal token")
                                Button(action: { model.copyMcpToken() }) {
                                    Image(systemName: "doc.on.doc").font(.caption)
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.mini)
                                .help("Copy Bearer token")
                            }

                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text("Claude Code / Cursor Config").font(.caption2.bold())
                                    Spacer()
                                    Button("Copy Config") { model.copyMcpConfigSnippet() }
                                        .font(.caption2)
                                        .buttonStyle(.bordered)
                                        .controlSize(.mini)
                                }
                                Text(model.mcpClientConfigSnippet(masked: !model.mcpShowToken))
                                    .font(.system(size: 9.5, design: .monospaced))
                                    .textSelection(.enabled)
                                    .padding(7)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .background(RoundedRectangle(cornerRadius: 6).fill(Color(NSColor.windowBackgroundColor)))
                            }
                        }
                        .padding(8)
                        .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
                    }

                    VStack(alignment: .leading, spacing: 5) {
                        Text("Shared Workspace & Console").font(.subheadline.bold())
                        Text("Exposed non-private tabs: \(model.nonPrivateTabsForMcp.count) · Hidden Private tabs: \(model.hiddenPrivateTabCountForMcp)")
                            .font(.caption2)
                            .foregroundColor(.secondary)

                        if let publicTab = model.activePublicTabForMcp {
                            DeveloperToolsConsoleView(tab: publicTab, accentColor: model.activeSpace.accentColor)
                        } else {
                            Text("Active tab is in Private Space — hidden from MCP.")
                                .font(.caption2)
                                .foregroundColor(.purple)
                                .padding(6)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(RoundedRectangle(cornerRadius: 6).fill(Color.purple.opacity(0.10)))
                        }
                    }
                    .padding(8)
                    .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))

                    if !model.mcpActivityLog.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Recent MCP Activity").font(.caption.bold())
                            ForEach(model.mcpActivityLog) { entry in
                                HStack(alignment: .top, spacing: 5) {
                                    Circle()
                                        .fill(entry.isError ? Color.red : Color.green)
                                        .frame(width: 6, height: 6)
                                        .padding(.top, 4)
                                    Text(entry.summary)
                                        .font(.caption2)
                                        .foregroundColor(entry.isError ? .red : .primary)
                                }
                            }
                        }
                        .padding(8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 8).fill(Color.primary.opacity(0.04)))
                    }
                }
            }
        }
        .padding(10)
        .frame(width: 336)
    }
}

// MARK: - About Rachana Sheet

struct AboutRachanaSheet: View {
    @ObservedObject var model: BrowserModel

    private let repoURL = URL(string: "https://github.com/developerOSindia/rachana")!
    private let brandVermilion = Color(red: 1.0, green: 0x4D / 255.0, blue: 0x1C / 255.0)

    var body: some View {
        VStack(spacing: 16) {
            VStack(spacing: 10) {
                RachanaBrandIcon(size: 76, showShadow: true, accentColor: brandVermilion)
                VStack(spacing: 3) {
                    Text("Rachana 1.0.0-alpha.1 (formerly browserOS)")
                        .font(.title3.weight(.bold))
                        .multilineTextAlignment(.center)
                    Text("by developerOS")
                        .font(.subheadline)
                        .foregroundColor(.secondary)
                }
            }

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                statTile(
                    icon: "macwindow.on.rectangle",
                    label: "Open Tabs",
                    value: "\(model.tabs.count)",
                    tint: brandVermilion
                )
                statTile(
                    icon: "square.grid.2x2.fill",
                    label: "Spaces",
                    value: "\(model.spaces.count)",
                    tint: .blue
                )
                statTile(
                    icon: "shield.checkmark.fill",
                    label: "HaGeZi Filter Rules",
                    value: model.displayFilterRuleCount,
                    tint: .green
                )
                statTile(
                    icon: "network",
                    label: "MCP Server",
                    value: model.mcpRunning ? "Running" : "Stopped",
                    tint: model.mcpRunning ? .green : .secondary
                )
            }

            VStack(spacing: 6) {
                if model.mcpRunning && !model.mcpEndpoint.isEmpty {
                    Text("MCP Loopback: \(model.mcpEndpoint)")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundColor(.green)
                }
                Link(destination: repoURL) {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.up.right.square")
                            .font(.caption.weight(.semibold))
                        Text("https://github.com/developerOSindia/rachana")
                            .font(.caption.weight(.medium))
                    }
                    .foregroundColor(brandVermilion)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(brandVermilion.opacity(0.11)))
                }
            }

            Divider()

            HStack {
                Text("Native SwiftUI · WKWebView · Pure-Java Core")
                    .font(.caption2)
                    .foregroundColor(.secondary)
                Spacer()
                Button("Done") { model.showAboutSheet = false }
                    .keyboardShortcut(.defaultAction)
                    .buttonStyle(.borderedProminent)
                    .tint(brandVermilion)
                    .controlSize(.small)
            }
        }
        .padding(22)
        .frame(width: 440)
        .background(
            LinearGradient(
                colors: [brandVermilion.opacity(0.08), Color(NSColor.windowBackgroundColor)],
                startPoint: .top,
                endPoint: .bottom
            )
        )
    }

    private func statTile(icon: String, label: String, value: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.caption)
                    .foregroundColor(tint)
                Text(label)
                    .font(.caption2.weight(.medium))
                    .foregroundColor(.secondary)
                    .lineLimit(1)
            }
            Text(value)
                .font(.system(size: 18, weight: .bold, design: .rounded))
                .foregroundColor(.primary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(11)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color(NSColor.controlBackgroundColor)))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
    }
}

// MARK: - Keyboard Shortcuts Cheat-Sheet

struct ShortcutsCheatSheet: View {
    @ObservedObject var model: BrowserModel

    private let groups: [(title: String, items: [(keys: String, desc: String)])] = [
        ("Navigation & Tabs", [
            ("⌘K", "Command Palette"),
            ("⌘L", "Focus Address Bar"),
            ("⌘T", "New Tab"),
            ("⇧⌘T", "Reopen Closed Tab"),
            ("⇧⌘N", "New Private Tab"),
            ("⌘W", "Close Active Tab"),
            ("⌘F", "Find in Page"),
            ("⌘R", "Reload Page")
        ]),
        ("Workspace & Panels", [
            ("⇧⌘S", "Toggle Sidebar"),
            ("⇧⌘D", "Toggle Split View"),
            ("⇧⌘A", "Rachana AI"),
            ("⇧⌘E", "Rachana Extensions"),
            ("⇧⌘B", "Bookmarks Panel"),
            ("⌘D", "Toggle Bookmark"),
            ("⇧⌘H", "History Panel"),
            ("⇧⌘J", "Downloads Panel"),
            ("⇧⌘P", "Local MCP Server"),
            ("⇧⌘M", "Toggle Dark Pages")
        ]),
        ("Spaces & Zoom", [
            ("⌃1–4", "Switch Spaces"),
            ("⌘1–9", "Select Tab in Space"),
            ("⌘= / - / 0", "Zoom In / Out / Reset"),
            ("⌘/", "Keyboard Shortcuts")
        ])
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 10) {
                RachanaBrandIcon(size: 28, accentColor: model.activeSpace.accentColor)
                VStack(alignment: .leading, spacing: 1) {
                    Text("Keyboard Shortcuts")
                        .font(.headline)
                    Text("Rachana macOS quick reference")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                }
                Spacer()
                Button("Done") { model.showShortcutsSheet = false }
                    .keyboardShortcut(.defaultAction)
                    .buttonStyle(.borderedProminent)
                    .tint(model.activeSpace.accentColor)
                    .controlSize(.small)
            }

            HStack(alignment: .top, spacing: 14) {
                shortcutColumn(groups[0])
                shortcutColumn(groups[1])
                shortcutColumn(groups[2])
            }
        }
        .padding(20)
        .frame(width: 760)
    }

    private func shortcutColumn(_ group: (title: String, items: [(keys: String, desc: String)])) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(group.title.uppercased())
                .font(.system(size: 10, weight: .bold))
                .foregroundColor(model.activeSpace.accentColor)
                .padding(.bottom, 2)

            ForEach(group.items, id: \.keys) { item in
                HStack(spacing: 6) {
                    Text(item.desc)
                        .font(.system(size: 11.5))
                        .foregroundColor(.primary.opacity(0.88))
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(item.keys)
                        .font(.system(size: 10.5, weight: .semibold, design: .rounded))
                        .foregroundColor(.primary)
                        .fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(RoundedRectangle(cornerRadius: 5).fill(Color.primary.opacity(0.08)))
                        .overlay(RoundedRectangle(cornerRadius: 5).stroke(Color.primary.opacity(0.10), lineWidth: 0.5))
                }
                .padding(.vertical, 2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color(NSColor.controlBackgroundColor)))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
    }
}
