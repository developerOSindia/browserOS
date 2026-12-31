import WebKit
import Foundation

// MARK: - Console Error Message Handler (Weak Wrapper prevents retain cycle)

private final class WeakConsoleMessageHandler: NSObject, WKScriptMessageHandler {
    weak var tab: BrowserTab?

    init(tab: BrowserTab) {
        self.tab = tab
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let dict = message.body as? [String: Any] else { return }
        let level = (dict["level"] as? String) ?? "error"
        let text = (dict["message"] as? String) ?? ""
        let source = (dict["source"] as? String) ?? ""
        let line = (dict["line"] as? NSNumber)?.intValue ?? 0
        let column = (dict["column"] as? NSNumber)?.intValue ?? 0
        let url = (dict["url"] as? String) ?? ""
        DispatchQueue.main.async { [weak tab] in
            tab?.appendConsoleError(
                level: level,
                message: text,
                source: source,
                line: line,
                column: column,
                url: url
            )
        }
    }
}

// MARK: - Browser Tab Model

final class BrowserTab: ObservableObject, Identifiable {
    static let consoleHandlerName = "rachanaConsole"
    private static let maxConsoleErrors = 50

    private static let consoleCaptureJS = """
    (function() {
      if (window.__rachanaConsoleInstalled) return;
      window.__rachanaConsoleInstalled = true;
      function safeFormat(val) {
        try {
          if (val === null) return 'null';
          if (val === undefined) return 'undefined';
          if (typeof val === 'string') return val;
          if (val instanceof Error) {
            return (val.name ? val.name + ': ' : '') + (val.message || String(val));
          }
          if (typeof val === 'object') {
            try { return JSON.stringify(val); } catch (_) { return String(val); }
          }
          return String(val);
        } catch (_) {
          return '[value]';
        }
      }
      function emit(level, message, source, line, col) {
        try {
          var mh = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.rachanaConsole;
          if (!mh) return;
          mh.postMessage({
            level: String(level || 'error').slice(0, 32),
            message: String(message || '').slice(0, 1200),
            source: String(source || '').slice(0, 300),
            line: Number(line) || 0,
            column: Number(col) || 0,
            url: String((window.location && window.location.href) || '').slice(0, 500)
          });
        } catch (_) {}
      }
      try {
        if (typeof console !== 'undefined' && console && typeof console.error === 'function') {
          var origError = console.error;
          console.error = function() {
            try {
              var parts = [];
              for (var i = 0; i < arguments.length && i < 8; i++) {
                parts.push(safeFormat(arguments[i]));
              }
              emit('console.error', parts.join(' '), '', 0, 0);
            } catch (_) {}
            return origError.apply(this, arguments);
          };
        }
      } catch (_) {}
      try {
        window.addEventListener('error', function(ev) {
          try {
            if (!ev) return;
            var msg = ev.message ? String(ev.message) : (ev.error ? safeFormat(ev.error) : '');
            if (!msg) return;
            emit('window.onerror', msg, ev.filename || '', ev.lineno || 0, ev.colno || 0);
          } catch (_) {}
        }, false);
      } catch (_) {}
      try {
        window.addEventListener('unhandledrejection', function(ev) {
          try {
            var reason = ev && ev.reason !== undefined ? safeFormat(ev.reason) : 'Unhandled promise rejection';
            emit('unhandledrejection', reason, '', 0, 0);
          } catch (_) {}
        });
      } catch (_) {}
    })();
    """

    let id = UUID()
    let spaceId: String
    let isPrivate: Bool
    let createdAt: Date
    @Published var lastActiveAt: Date
    @Published var isPinned: Bool
    @Published var title: String
    @Published var urlString: String
    @Published var isLoading: Bool = false
    @Published var canGoBack: Bool = false
    @Published var canGoForward: Bool = false
    @Published var showingHome: Bool = true
    @Published var blockedCount: Int = 0
    @Published var statusMessage: String? = nil
    @Published var consoleErrors: [ConsoleLogEntry] = []
    @Published var isAgentControlled: Bool = false

    let webView: WKWebView
    private let coordinator: TabCoordinator
    private let consoleCaptureScript: WKUserScript
    private var onConsoleError: (() -> Void)?

    var isOlderThan24Hours: Bool {
        !isPinned && !isPrivate && Date().timeIntervalSince(lastActiveAt) > 86_400
    }

    init(
        spaceId: String,
        isPrivate: Bool,
        isPinned: Bool = false,
        ruleList: WKContentRuleList? = nil,
        shieldEnabled: Bool = true,
        onHistoryRecord: ((String, String) -> Void)? = nil,
        onDownloadStart: ((UUID, String, String, URL?, Int64, WKDownload) -> Void)? = nil,
        onDownloadProgress: ((UUID, Int64, Int64, Double) -> Void)? = nil,
        onDownloadFinished: ((UUID, URL?, Int64) -> Void)? = nil,
        onDownloadFailed: ((UUID, String, Bool) -> Void)? = nil,
        onBlocked: ((String) -> Void)? = nil,
        onPermissionQuery: ((String, String, Bool) -> String)? = nil,
        onConsoleError: (() -> Void)? = nil,
        onPageNavigated: (() -> Void)? = nil
    ) {
        let now = Date()
        self.spaceId = spaceId
        self.isPrivate = isPrivate
        self.createdAt = now
        self.lastActiveAt = now
        self.isPinned = isPinned
        self.title = isPrivate ? "Private Tab" : "New Tab"
        self.urlString = ""
        self.onConsoleError = onConsoleError
        self.consoleCaptureScript = WKUserScript(
            source: Self.consoleCaptureJS,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        )

        let cfg = WKWebViewConfiguration()
        if isPrivate {
            cfg.websiteDataStore = .nonPersistent()
        } else if #available(macOS 14.0, *), let spaceUUID = BrowserSpace.dataStoreUUID(for: spaceId) {
            cfg.websiteDataStore = WKWebsiteDataStore(forIdentifier: spaceUUID)
        } else {
            cfg.websiteDataStore = .default()
        }
        cfg.preferences.javaScriptCanOpenWindowsAutomatically = false
        cfg.mediaTypesRequiringUserActionForPlayback = .all
        cfg.userContentController.addUserScript(consoleCaptureScript)
        if shieldEnabled, let ruleList {
            cfg.userContentController.add(ruleList)
        }

        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.allowsBackForwardNavigationGestures = true
        if #available(macOS 13.3, *) {
            wv.isInspectable = true
        }
        self.webView = wv

        let coord = TabCoordinator()
        self.coordinator = coord
        wv.navigationDelegate = coord
        wv.uiDelegate = coord
        coord.tab = self
        coord.onHistoryRecord = onHistoryRecord
        coord.onDownloadStart = onDownloadStart
        coord.onDownloadProgress = onDownloadProgress
        coord.onDownloadFinished = onDownloadFinished
        coord.onDownloadFailed = onDownloadFailed
        coord.onBlocked = onBlocked
        coord.onPermissionQuery = onPermissionQuery
        coord.onPageNavigated = onPageNavigated

        cfg.userContentController.add(WeakConsoleMessageHandler(tab: self), name: Self.consoleHandlerName)
    }

    deinit {
        webView.configuration.userContentController.removeScriptMessageHandler(forName: Self.consoleHandlerName)
    }

    func appendConsoleError(level: String, message: String, source: String, line: Int, column: Int, url: String) {
        let trimmed = message.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let entry = ConsoleLogEntry(
            level: level,
            message: trimmed,
            source: source,
            line: line,
            column: column,
            url: url.isEmpty ? urlString : url,
            timestamp: Date()
        )
        consoleErrors.append(entry)
        if consoleErrors.count > Self.maxConsoleErrors {
            consoleErrors.removeFirst(consoleErrors.count - Self.maxConsoleErrors)
        }
        onConsoleError?()
    }

    func clearConsoleErrors() {
        guard !consoleErrors.isEmpty else { return }
        consoleErrors.removeAll()
        onConsoleError?()
    }

    func applyShield(ruleList: WKContentRuleList?, enabled: Bool) {
        let ucc = webView.configuration.userContentController
        ucc.removeAllContentRuleLists()
        if enabled, let ruleList {
            ucc.add(ruleList)
        }
    }

    func applyDeclarativeStyles(_ cssBlocks: [String]) {
        let ucc = webView.configuration.userContentController
        ucc.removeAllUserScripts()
        ucc.addUserScript(consoleCaptureScript)
        if cssBlocks.isEmpty {
            if !showingHome {
                let removeJs = """
                (function() {
                  var old = document.getElementById('browseros-ext-style');
                  if (old) old.remove();
                })();
                """
                webView.evaluateJavaScript(removeJs, completionHandler: nil)
            }
            return
        }
        let combined = cssBlocks.joined(separator: "\n")
        guard let encoded = try? JSONSerialization.data(withJSONObject: [combined]),
              let arrStr = String(data: encoded, encoding: .utf8) else { return }
        let js = """
        (function() {
          var css = \(arrStr)[0];
          var old = document.getElementById('browseros-ext-style');
          if (old) old.remove();
          var s = document.createElement('style');
          s.id = 'browseros-ext-style';
          s.textContent = css;
          (document.head || document.documentElement).appendChild(s);
        })();
        """
        let script = WKUserScript(source: js, injectionTime: .atDocumentEnd, forMainFrameOnly: false)
        ucc.addUserScript(script)
        if !showingHome {
            webView.evaluateJavaScript(js, completionHandler: nil)
        }
    }

    func navigate(_ rawInput: String) {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }

        lastActiveAt = Date()
        if trimmed == "rachana://home" || trimmed == "browseros://home" {
            showingHome = true
            urlString = ""
            title = isPrivate ? "Private Tab" : "New Tab"
            statusMessage = nil
            clearConsoleErrors()
            return
        }

        let candidate: String
        if trimmed.hasPrefix("https://") {
            candidate = trimmed
        } else if trimmed.hasPrefix("http://") {
            candidate = "https://" + trimmed.dropFirst("http://".count)
        } else if trimmed.contains(".") && !trimmed.contains(" ") {
            candidate = "https://" + trimmed
        } else {
            let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? trimmed
            candidate = "https://duckduckgo.com/?q=\(encoded)"
        }

        Task { @MainActor in
            let check = await DesktopCoreBridge.shared.call("check_url", payload: ["url": candidate])
            let cleanUrl = (check["url"] as? String) ?? candidate
            let blocked = (check["blocked"] as? Bool) ?? false
            let secure = (check["secure"] as? Bool) ?? cleanUrl.hasPrefix("https://")
            let host = (check["host"] as? String) ?? ""

            if blocked {
                self.blockedCount += 1
                self.statusMessage = "Blocked tracker/ad domain: \(host)"
                return
            }
            if !secure {
                self.statusMessage = "Blocked non-public or insecure URL."
                return
            }
            guard let url = URL(string: cleanUrl) else {
                self.statusMessage = "Invalid URL."
                return
            }
            self.statusMessage = nil
            self.showingHome = false
            self.urlString = cleanUrl
            self.clearConsoleErrors()
            self.webView.load(URLRequest(url: url))
        }
    }

    @MainActor
    func observeForAgent() async -> AgentPageObservation {
        guard !showingHome else {
            return AgentPageObservation(
                title: "New Tab",
                url: "",
                text: "",
                links: [],
                hasPasswordField: false,
                hasCaptchaPhrase: false,
                hasLoginPhrase: false,
                blockerReason: ""
            )
        }
        // Strictly read-only inspection: never reads input values or modifies password/form fields.
        let js = """
        (function() {
          var links = [];
          var seen = {};
          var nodes = document.querySelectorAll('a[href]');
          for (var i = 0; i < nodes.length && links.length < 12; i++) {
            var h = nodes[i].href || '';
            var t = (nodes[i].innerText || '').trim().slice(0, 80);
            if (h.indexOf('https://') === 0 && t && !seen[h]) {
              seen[h] = true;
              links.push({title: t, url: h});
            }
          }
          var hasPasswordField = false;
          try {
            hasPasswordField = document.querySelector('input[type="password"]') !== null;
          } catch (_) {}
          var hasCaptchaWidget = false;
          try {
            hasCaptchaWidget = document.querySelector(
              'iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="turnstile"], .g-recaptcha, .h-captcha, .cf-turnstile'
            ) !== null;
          } catch (_) {}
          return JSON.stringify({
            title: document.title || '',
            url: location.href || '',
            text: (document.body ? document.body.innerText : '').replace(/\\s+/g, ' ').trim().slice(0, 3200),
            links: links,
            hasPasswordField: hasPasswordField,
            hasCaptchaWidget: hasCaptchaWidget
          });
        })();
        """
        return await withCheckedContinuation { cont in
            webView.evaluateJavaScript(js) { result, _ in
                guard let raw = result as? String,
                      let data = raw.data(using: .utf8),
                      let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                    cont.resume(returning: AgentPageObservation(
                        title: self.title,
                        url: self.urlString,
                        text: "",
                        links: [],
                        hasPasswordField: false,
                        hasCaptchaPhrase: false,
                        hasLoginPhrase: false,
                        blockerReason: ""
                    ))
                    return
                }
                let t = (obj["title"] as? String) ?? self.title
                let u = (obj["url"] as? String) ?? self.urlString
                let txt = (obj["text"] as? String) ?? ""
                let links = (obj["links"] as? [[String: String]]) ?? []
                let hasPw = (obj["hasPasswordField"] as? Bool) ?? false
                let hasWidget = (obj["hasCaptchaWidget"] as? Bool) ?? false

                let combined = (t + " " + txt.prefix(2500)).lowercased()
                let urlLower = u.lowercased()
                let captchaPhrases = [
                    "recaptcha", "hcaptcha", "turnstile", "captcha",
                    "verify you are human", "are you a robot", "i'm not a robot",
                    "checking your browser before accessing", "please complete the security check"
                ]
                let loginPhrases = [
                    "sign in to continue", "log in to continue",
                    "please sign in", "please log in", "enter your password",
                    "two-factor authentication", "enter verification code"
                ]
                let hasCaptcha = hasWidget || captchaPhrases.contains(where: { combined.contains($0) })
                let loginPath = urlLower.contains("/login") || urlLower.contains("/signin") || urlLower.contains("/auth")
                let hasLogin = loginPhrases.contains(where: { combined.contains($0) }) || (loginPath && combined.contains("password"))

                var reason = ""
                if hasCaptcha {
                    reason = "CAPTCHA / human verification"
                } else if hasPw || hasLogin {
                    reason = "Sign-in / password form"
                }

                cont.resume(returning: AgentPageObservation(
                    title: t,
                    url: u,
                    text: txt,
                    links: links,
                    hasPasswordField: hasPw,
                    hasCaptchaPhrase: hasCaptcha,
                    hasLoginPhrase: hasLogin,
                    blockerReason: reason
                ))
            }
        }
    }
}

// MARK: - WebKit Navigation, UI & Live Download Coordinator

private final class DownloadTracker {
    let id: UUID
    weak var download: WKDownload?
    var destination: URL?
    var totalBytes: Int64
    var lastBytes: Int64 = 0
    var lastSampleTime: Date = Date()
    var lastEmitTime: Date = .distantPast
    var smoothedSpeed: Double = 0
    var observations: [NSKeyValueObservation] = []

    init(id: UUID, download: WKDownload, destination: URL?, totalBytes: Int64) {
        self.id = id
        self.download = download
        self.destination = destination
        self.totalBytes = totalBytes
    }

    func invalidate() {
        for obs in observations { obs.invalidate() }
        observations.removeAll()
    }
}

final class TabCoordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKDownloadDelegate {
    weak var tab: BrowserTab?
    var onHistoryRecord: ((String, String) -> Void)?
    var onDownloadStart: ((UUID, String, String, URL?, Int64, WKDownload) -> Void)?
    var onDownloadProgress: ((UUID, Int64, Int64, Double) -> Void)?
    var onDownloadFinished: ((UUID, URL?, Int64) -> Void)?
    var onDownloadFailed: ((UUID, String, Bool) -> Void)?
    var onBlocked: ((String) -> Void)?
    var onPermissionQuery: ((String, String, Bool) -> String)?
    var onPageNavigated: (() -> Void)?

    private var activeDownloads: [ObjectIdentifier: DownloadTracker] = [:]

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if navigationAction.shouldPerformDownload {
            decisionHandler(.download)
            return
        }
        guard let url = navigationAction.request.url else {
            decisionHandler(.cancel)
            return
        }
        let scheme = url.scheme?.lowercased() ?? ""
        if scheme == "about" {
            decisionHandler(.allow)
            return
        }
        if scheme != "https" {
            if scheme == "http", navigationAction.targetFrame?.isMainFrame == true,
               let upgraded = URL(string: "https://" + url.absoluteString.dropFirst("http://".count)) {
                decisionHandler(.cancel)
                webView.load(URLRequest(url: upgraded))
                return
            }
            decisionHandler(.cancel)
            return
        }

        let raw = url.absoluteString
        if navigationAction.targetFrame?.isMainFrame == true {
            Task { @MainActor in
                let check = await DesktopCoreBridge.shared.call("check_url", payload: ["url": raw])
                if (check["blocked"] as? Bool) == true {
                    let host = (check["host"] as? String) ?? url.host ?? raw
                    self.tab?.blockedCount += 1
                    self.tab?.statusMessage = "Blocked: \(host)"
                    self.onBlocked?(host)
                    decisionHandler(.cancel)
                } else {
                    decisionHandler(.allow)
                }
            }
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse, decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        if navigationResponse.canShowMIMEType {
            decisionHandler(.allow)
        } else {
            decisionHandler(.download)
        }
    }

    func webView(_ webView: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {
        download.delegate = self
    }

    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {
        download.delegate = self
    }

    func download(_ download: WKDownload, decideDestinationUsing response: URLResponse, suggestedFilename: String, completionHandler: @escaping (URL?) -> Void) {
        let downloadsDir = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        let expectedBytes = response.expectedContentLength > 0 ? response.expectedContentLength : -1

        Task { @MainActor in
            let info = await DesktopCoreBridge.shared.call("download_info", payload: [
                "filename": suggestedFilename,
                "mime": response.mimeType ?? "",
                "totalBytes": expectedBytes
            ])
            let safeName = (info["safeName"] as? String) ?? "download.bin"
            let cat = (info["category"] as? String) ?? "OTHER"
            let dest = self.uniqueDestination(in: downloadsDir, filename: safeName)
            let downloadId = UUID()

            let tracker = DownloadTracker(id: downloadId, download: download, destination: dest, totalBytes: expectedBytes)
            let key = ObjectIdentifier(download)
            self.activeDownloads[key] = tracker

            self.onDownloadStart?(downloadId, dest.lastPathComponent, cat, dest, expectedBytes, download)

            let completedObs = download.progress.observe(\.completedUnitCount, options: [.new]) { [weak coordinator = self, weak target = download] progress, _ in
                guard let target else { return }
                let completed = progress.completedUnitCount
                let total = progress.totalUnitCount > 0 ? progress.totalUnitCount : expectedBytes
                DispatchQueue.main.async {
                    coordinator?.reportProgress(for: target, completed: completed, total: total)
                }
            }
            let totalObs = download.progress.observe(\.totalUnitCount, options: [.new]) { [weak coordinator = self, weak target = download] progress, _ in
                guard let target else { return }
                let completed = progress.completedUnitCount
                let total = progress.totalUnitCount > 0 ? progress.totalUnitCount : expectedBytes
                DispatchQueue.main.async {
                    coordinator?.reportProgress(for: target, completed: completed, total: total)
                }
            }
            tracker.observations = [completedObs, totalObs]

            completionHandler(dest)
        }
    }

    func downloadDidFinish(_ download: WKDownload) {
        DispatchQueue.main.async {
            let key = ObjectIdentifier(download)
            let tracker = self.activeDownloads.removeValue(forKey: key)
            let completed = download.progress.completedUnitCount
            let finalBytes: Int64
            if completed > 0 {
                finalBytes = completed
            } else if let path = tracker?.destination?.path,
                      let attrs = try? FileManager.default.attributesOfItem(atPath: path),
                      let size = attrs[.size] as? NSNumber {
                finalBytes = size.int64Value
            } else {
                finalBytes = max(0, tracker?.totalBytes ?? 0)
            }
            tracker?.invalidate()
            if let tracker {
                self.onDownloadFinished?(tracker.id, tracker.destination, finalBytes)
            }
        }
    }

    func download(_ download: WKDownload, didFailWithError error: Error, resumeData: Data?) {
        DispatchQueue.main.async {
            let key = ObjectIdentifier(download)
            let tracker = self.activeDownloads.removeValue(forKey: key)
            tracker?.invalidate()
            let nsErr = error as NSError
            let cancelled = (nsErr.domain == NSURLErrorDomain && nsErr.code == NSURLErrorCancelled)
            if let tracker {
                self.onDownloadFailed?(tracker.id, error.localizedDescription, cancelled)
            }
        }
    }

    private func reportProgress(for download: WKDownload, completed: Int64, total: Int64) {
        let key = ObjectIdentifier(download)
        guard let tracker = activeDownloads[key] else { return }
        let now = Date()
        if total > 0 { tracker.totalBytes = total }

        let dt = now.timeIntervalSince(tracker.lastSampleTime)
        if dt >= 0.25 {
            let delta = max(0, completed - tracker.lastBytes)
            let instant = Double(delta) / dt
            if tracker.smoothedSpeed <= 0 {
                tracker.smoothedSpeed = instant
            } else {
                tracker.smoothedSpeed = (tracker.smoothedSpeed * 0.65) + (instant * 0.35)
            }
            tracker.lastSampleTime = now
            tracker.lastBytes = completed
        }

        let isDone = (tracker.totalBytes > 0 && completed >= tracker.totalBytes)
        if isDone || now.timeIntervalSince(tracker.lastEmitTime) >= 0.15 {
            tracker.lastEmitTime = now
            onDownloadProgress?(tracker.id, completed, tracker.totalBytes, tracker.smoothedSpeed)
        }
    }

    private func uniqueDestination(in dir: URL, filename: String) -> URL {
        let fm = FileManager.default
        let candidate = dir.appendingPathComponent(filename)
        if !fm.fileExists(atPath: candidate.path) { return candidate }
        let ns = filename as NSString
        let stem = ns.deletingPathExtension
        let ext = ns.pathExtension
        for idx in 1...999 {
            let name = ext.isEmpty ? "\(stem) (\(idx))" : "\(stem) (\(idx)).\(ext)"
            let next = dir.appendingPathComponent(name)
            if !fm.fileExists(atPath: next.path) { return next }
        }
        return candidate
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        DispatchQueue.main.async {
            self.tab?.isLoading = true
            self.tab?.clearConsoleErrors()
            self.syncNavState(webView)
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        DispatchQueue.main.async {
            self.tab?.isLoading = false
            let pageTitle = (webView.title?.isEmpty == false ? webView.title! : webView.url?.host) ?? "Page"
            self.tab?.title = pageTitle
            if let u = webView.url?.absoluteString {
                self.tab?.urlString = u
                if self.tab?.isPrivate == false {
                    self.onHistoryRecord?(u, pageTitle)
                }
            }
            self.syncNavState(webView)
            self.onPageNavigated?()
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        DispatchQueue.main.async {
            self.tab?.isLoading = false
            self.tab?.statusMessage = error.localizedDescription
            self.syncNavState(webView)
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        DispatchQueue.main.async {
            self.tab?.isLoading = false
            self.tab?.statusMessage = error.localizedDescription
            self.syncNavState(webView)
        }
    }

    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let url = navigationAction.request.url, url.scheme?.lowercased() == "https" {
            webView.load(URLRequest(url: url))
        }
        return nil
    }

    func webView(
        _ webView: WKWebView,
        requestMediaCapturePermissionFor origin: WKSecurityOrigin,
        initiatedByFrame frame: WKFrameInfo,
        type: WKMediaCaptureType,
        decisionHandler: @escaping (WKPermissionDecision) -> Void
    ) {
        guard origin.protocol.lowercased() == "https" else {
            decisionHandler(.deny)
            return
        }
        let portPart = (origin.port == 0 || origin.port == 443) ? "" : ":\(origin.port)"
        let originStr = "https://\(origin.host.lowercased())\(portPart)"
        let isPriv = tab?.isPrivate ?? false
        let query = onPermissionQuery

        func resolve(_ perm: String) -> String {
            query?(originStr, perm, isPriv) ?? "ASK"
        }

        let decisions: [String]
        switch type {
        case .camera:
            decisions = [resolve("CAMERA")]
        case .microphone:
            decisions = [resolve("MICROPHONE")]
        case .cameraAndMicrophone:
            decisions = [resolve("CAMERA"), resolve("MICROPHONE")]
        @unknown default:
            decisions = ["ASK"]
        }

        if decisions.contains("BLOCK") {
            decisionHandler(.deny)
        } else if decisions.allSatisfy({ $0 == "ALLOW" }) {
            decisionHandler(.grant)
        } else {
            decisionHandler(.prompt)
        }
    }

    private func syncNavState(_ webView: WKWebView) {
        tab?.canGoBack = webView.canGoBack
        tab?.canGoForward = webView.canGoForward
    }
}
