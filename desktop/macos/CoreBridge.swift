import Foundation

// MARK: - Shared Pure-Java Core Bridge (stdin/stdout JSON-lines, zero TCP ports)

final class DesktopCoreBridge {
    static let shared = DesktopCoreBridge()

    private let lock = NSLock()
    private var process: Process?
    private var stdinHandle: FileHandle?
    private var stdoutBuffer = Data()
    private var nextId: Int64 = 1
    private var pending: [Int64: CheckedContinuation<[String: Any], Never>] = [:]
    private(set) var filterEntries: Int = 0
    private(set) var isConnected: Bool = false

    private init() {
        start()
    }

    private func findJavaExecutable() -> String? {
        let candidates = [
            ProcessInfo.processInfo.environment["JAVA_HOME"].map { "\($0)/bin/java" },
            "/opt/homebrew/opt/openjdk@17/bin/java",
            "/usr/local/opt/openjdk@17/bin/java",
            "/Library/Java/JavaVirtualMachines/amazon-corretto-17.jdk/Contents/Home/bin/java",
            "/private/tmp/amazon-corretto-17.jdk/Contents/Home/bin/java",
            "/usr/bin/java"
        ].compactMap { $0 }
        let fm = FileManager.default
        for path in candidates where fm.isExecutableFile(atPath: path) {
            if path != "/usr/bin/java" {
                let resolved = URL(fileURLWithPath: path).resolvingSymlinksInPath()
                let jvmCfg = resolved.deletingLastPathComponent()
                    .deletingLastPathComponent()
                    .appendingPathComponent("lib/jvm.cfg")
                guard fm.fileExists(atPath: jvmCfg.path) else { continue }
            }
            return path
        }
        return nil
    }

    private func resolveDataDir() -> URL {
        let fm = FileManager.default
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        let rachanaDir = appSupport.appendingPathComponent("rachana", isDirectory: true)
        let legacyDir = appSupport.appendingPathComponent("browserOS", isDirectory: true)

        try? fm.createDirectory(at: rachanaDir, withIntermediateDirectories: true)
        if fm.fileExists(atPath: legacyDir.path) {
            for filename in ["bookmarks.json", "history.json", "site_permissions.json", "arc_favorites.json"] {
                let dst = rachanaDir.appendingPathComponent(filename)
                let src = legacyDir.appendingPathComponent(filename)
                if !fm.fileExists(atPath: dst.path), fm.fileExists(atPath: src.path) {
                    try? fm.copyItem(at: src, to: dst)
                }
            }
        }
        return rachanaDir
    }

    private func start() {
        guard let resURL = Bundle.main.resourceURL else { return }
        let jarURL = resURL.appendingPathComponent("browseros-core.jar")
        let filtersURL = resURL.appendingPathComponent("light.txt")
        guard FileManager.default.fileExists(atPath: jarURL.path),
              let javaPath = findJavaExecutable() else {
            return
        }

        let dataDir = resolveDataDir()
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: javaPath)
        var args = ["-jar", jarURL.path, "--data-dir", dataDir.path]
        if FileManager.default.fileExists(atPath: filtersURL.path) {
            args.append(contentsOf: ["--filters", filtersURL.path])
        }
        proc.arguments = args

        let inPipe = Pipe()
        let outPipe = Pipe()
        let errPipe = Pipe()
        proc.standardInput = inPipe
        proc.standardOutput = outPipe
        proc.standardError = errPipe

        outPipe.fileHandleForReading.readabilityHandler = { [weak self] handle in
            let chunk = handle.availableData
            if chunk.isEmpty {
                handle.readabilityHandler = nil
                return
            }
            self?.consumeStdout(chunk)
        }

        do {
            try proc.run()
            lock.lock()
            self.process = proc
            self.stdinHandle = inPipe.fileHandleForWriting
            self.isConnected = true
            lock.unlock()
        } catch {
            lock.lock()
            self.isConnected = false
            lock.unlock()
        }
    }

    private func consumeStdout(_ chunk: Data) {
        var responses: [(Int64, [String: Any])] = []
        lock.lock()
        stdoutBuffer.append(chunk)
        while let nlIndex = stdoutBuffer.firstIndex(of: 0x0A) {
            let lineData = stdoutBuffer.subdata(in: stdoutBuffer.startIndex..<nlIndex)
            stdoutBuffer.removeSubrange(stdoutBuffer.startIndex...nlIndex)
            guard !lineData.isEmpty,
                  let obj = (try? JSONSerialization.jsonObject(with: lineData)) as? [String: Any],
                  let idNum = obj["id"] as? NSNumber else {
                continue
            }
            responses.append((idNum.int64Value, obj))
        }
        lock.unlock()

        for (id, obj) in responses {
            lock.lock()
            let cont = pending.removeValue(forKey: id)
            lock.unlock()
            cont?.resume(returning: obj)
        }
    }

    private func connectionSnapshot() -> (Bool, FileHandle?) {
        lock.lock()
        defer { lock.unlock() }
        return (isConnected, stdinHandle)
    }

    func call(_ cmd: String, payload: [String: Any] = [:]) async -> [String: Any] {
        let (connected, optHandle) = connectionSnapshot()
        guard connected, let handle = optHandle else {
            return ["ok": false, "error": "Desktop Java core unavailable (install JDK 17)."]
        }
        return await withCheckedContinuation { cont in
            lock.lock()
            let id = nextId
            nextId += 1
            pending[id] = cont
            var body = payload
            body["id"] = id
            body["cmd"] = cmd
            lock.unlock()

            guard let data = try? JSONSerialization.data(withJSONObject: body) else {
                lock.lock()
                pending.removeValue(forKey: id)
                lock.unlock()
                cont.resume(returning: ["ok": false, "error": "JSON encode error"])
                return
            }
            var packet = data
            packet.append(0x0A)
            do {
                try handle.write(contentsOf: packet)
            } catch {
                lock.lock()
                pending.removeValue(forKey: id)
                lock.unlock()
                cont.resume(returning: ["ok": false, "error": error.localizedDescription])
            }
        }
    }

    func bootstrap() async {
        let res = await call("ping")
        if let n = res["filterEntries"] as? Int {
            filterEntries = n
        }
    }

    func shutdown() {
        lock.lock()
        let proc = process
        process = nil
        stdinHandle = nil
        isConnected = false
        let leftovers = pending
        pending.removeAll()
        lock.unlock()

        for (_, cont) in leftovers {
            cont.resume(returning: ["ok": false, "error": "Shutting down"])
        }
        proc?.terminate()
    }
}
