import SwiftUI
import AppKit

// MARK: - App Entry

@main
struct RachanaDesktopApp: App {
    @StateObject private var model = BrowserModel()

    var body: some Scene {
        WindowGroup("Rachana") {
            ContentView(model: model)
                .onDisappear {
                    model.stopMcpServerSync()
                    DesktopCoreBridge.shared.shutdown()
                }
        }
        .defaultSize(width: 1280, height: 800)
        .commands {
            CommandGroup(replacing: .appInfo) {
                Button("About Rachana") { model.openAboutSheet() }
            }
            CommandGroup(replacing: .newItem) {
                Button("Command Palette") { model.openCommandPalette() }.keyboardShortcut("k", modifiers: .command)
                Button("Focus Address Bar") { model.openCommandPalette() }.keyboardShortcut("l", modifiers: .command)
                Button("New Tab") { model.newTab(isPrivate: model.activeSpace.isPrivate, inSpace: model.activeSpaceId) }.keyboardShortcut("t", modifiers: .command)
                Button("New Private Tab") { model.newTab(isPrivate: true, inSpace: "private") }.keyboardShortcut("n", modifiers: [.command, .shift])
                Button("Close Tab") { if let id = model.activeTabID { model.closeTab(id) } }.keyboardShortcut("w", modifiers: .command)
            }
            CommandMenu("View") {
                Button("Toggle Sidebar") { model.showSidebar.toggle() }.keyboardShortcut("s", modifiers: [.command, .shift])
                Button("Toggle Split View") { model.toggleSplitView() }.keyboardShortcut("d", modifiers: [.command, .shift])
                Button("Reopen Closed Tab") { model.reopenClosedTab() }
                    .keyboardShortcut("t", modifiers: [.command, .shift])
                    .disabled(model.recentlyClosedTabs.isEmpty)
                Button("Toggle Dark Pages (\(model.isDarkPagesEnabled ? "On" : "Off"))") { model.toggleDarkPages() }
                    .keyboardShortcut("m", modifiers: [.command, .shift])
                Divider()
                Button("Rachana Extensions") { model.togglePanel(.extensions) }.keyboardShortcut("e", modifiers: [.command, .shift])
                Button("Bookmarks") { model.togglePanel(.bookmarks) }.keyboardShortcut("b", modifiers: [.command, .shift])
                Button("History") { model.togglePanel(.history) }.keyboardShortcut("h", modifiers: [.command, .shift])
                Button("Downloads") { model.togglePanel(.downloads) }.keyboardShortcut("j", modifiers: [.command, .shift])
                Button("Rachana AI") { model.togglePanel(.ai) }.keyboardShortcut("a", modifiers: [.command, .shift])
                Button("MCP Server") { model.togglePanel(.mcp) }.keyboardShortcut("p", modifiers: [.command, .shift])
                Button("Toggle Bookmark") { model.toggleBookmarkCurrentPage() }.keyboardShortcut("d", modifiers: .command)
                Button("Find in Page…") { model.openFindBar() }.keyboardShortcut("f", modifiers: .command)
                Button("Reload Page") { model.activeTab?.webView.reload() }.keyboardShortcut("r", modifiers: .command)
                Divider()
                Button("Zoom In") { model.zoomIn() }.keyboardShortcut("=", modifiers: .command)
                Button("Zoom Out") { model.zoomOut() }.keyboardShortcut("-", modifiers: .command)
                Button("Actual Size (\(model.currentZoomPercent)%)") { model.zoomReset() }.keyboardShortcut("0", modifiers: .command)
            }
            CommandMenu("Spaces") {
                Button("Personal") { model.switchToSpaceIndex(0) }.keyboardShortcut("1", modifiers: .control)
                Button("Work") { model.switchToSpaceIndex(1) }.keyboardShortcut("2", modifiers: .control)
                Button("Research") { model.switchToSpaceIndex(2) }.keyboardShortcut("3", modifiers: .control)
                Button("Private") { model.switchToSpaceIndex(3) }.keyboardShortcut("4", modifiers: .control)
            }
            CommandMenu("Tabs") {
                ForEach(0..<9, id: \.self) { idx in
                    Button("Tab \(idx + 1)") { model.selectSpaceTabIndex(idx) }
                        .keyboardShortcut(KeyEquivalent(Character("\(idx + 1)")), modifiers: .command)
                }
            }
            CommandGroup(replacing: .help) {
                Button("Keyboard Shortcuts") { model.toggleShortcutsSheet() }
                    .keyboardShortcut("/", modifiers: .command)
                Divider()
                Button("Rachana on GitHub") {
                    if let url = URL(string: "https://github.com/developerOSindia/rachana") {
                        NSWorkspace.shared.open(url)
                    }
                }
            }
        }
    }
}
