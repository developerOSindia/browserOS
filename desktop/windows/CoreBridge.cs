using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace BrowserOS.Windows;

public sealed record CoreResponse(bool Ok, JsonElement Raw, string? Error);

public sealed record PingResult(bool Ok, string Version, int FilterEntries, string DataPath, string? Error);

public sealed record UrlCheckResult(bool Ok, string Url, string Host, bool Secure, bool Blocked, string? Error);

public sealed record StripThinkResult(bool Ok, string Text, string? Error);

public sealed record BookmarkRecord(string Url, string Title, string Folder, bool Favorite);

public sealed record BookmarksResult(bool Ok, IReadOnlyList<BookmarkRecord> Bookmarks, string? Error);

public sealed record BookmarkToggleFavoriteResult(
    bool Ok,
    bool Favorite,
    IReadOnlyList<BookmarkRecord> Bookmarks,
    string? Error);

public sealed record BookmarkJsonExportResult(bool Ok, string Json, string? Error);

public sealed record BookmarkImportResult(
    bool Ok,
    int Imported,
    int SkippedDuplicates,
    int SkippedInvalid,
    IReadOnlyList<BookmarkRecord> Bookmarks,
    string? Error);

public sealed record HistoryRecord(string Url, string Title, long Timestamp);

public sealed record HistoryResult(bool Ok, IReadOnlyList<HistoryRecord> History, string? Error);

public sealed record DownloadInfoResult(bool Ok, string SafeName, string Category, string Eta, string? Error);

public sealed record DownloadProgressResult(bool Ok, int Percent, string Eta, string? Error);

public sealed record OfflineSearchResult(bool Ok, string Result, string? Error);

public sealed record SitePermissionDecisionResult(
    bool Ok,
    string Origin,
    string Type,
    string Decision,
    bool Persisted,
    IReadOnlyList<SitePermissionEntry> Rules,
    string? Error);

public sealed record SitePermissionEntry(string Origin, string Type, string Decision);

public sealed record SitePermissionListResult(
    bool Ok,
    IReadOnlyList<SitePermissionEntry> Rules,
    string? Error);

public sealed record ExtensionManifestValidationResult(
    bool Ok,
    bool Valid,
    string ExtensionId,
    string Name,
    string Version,
    IReadOnlyList<string> Permissions,
    IReadOnlyList<string> Errors,
    string? Error);

public sealed record DropPairingPinResult(bool Ok, string Pin, string? Error);

public sealed record DropSanitizeFileResult(
    bool Ok,
    string SafeName,
    bool Sanitized,
    long SizeBytes,
    string ExpectedSha256,
    bool HasSha256,
    string Status,
    bool RequiresApproval,
    string? Error);

public sealed record SyncBookmarkInput(
    string Url,
    string Title,
    long UpdatedAt,
    bool IsPrivate = false,
    string? Scope = null);

public sealed record SyncBookmarkAction(
    string Url,
    string CanonicalKey,
    string Title,
    string Action,
    string State,
    long LocalUpdatedAt,
    long RemoteUpdatedAt,
    string LocalTitle,
    string RemoteTitle);

public sealed record SyncPlanBookmarksResult(
    bool Ok,
    string Scope,
    bool SyncAllowed,
    long LastSyncMs,
    int Excluded,
    IReadOnlyList<string> ForbiddenScopes,
    IReadOnlyList<SyncBookmarkAction> Actions,
    int UploadCount,
    int DownloadCount,
    int ConflictCount,
    int InSyncCount,
    string? Error);

public sealed record ResearchSourceInput(string Url, string Title, string Text);

public sealed record ResearchCitation(string Url, string Host, string Title, string Excerpt);

public sealed record ResearchRejectedSource(string Url, string Reason);

public sealed record ResearchBriefResult(
    bool Ok,
    int DistinctHosts,
    int SourceCount,
    bool HasSufficientSources,
    IReadOnlyList<string> Conflicts,
    IReadOnlyList<ResearchCitation> Citations,
    IReadOnlyList<ResearchRejectedSource> Rejected,
    string Report,
    string? Error);

public sealed record McpTabSnapshot(
    string Id,
    string Title,
    string Url,
    string SpaceId = "",
    bool IsPrivate = false);

public sealed record McpStatusResult(
    bool Ok,
    bool Running,
    string Host,
    int Port,
    string EndpointUrl,
    string Token,
    long RequestsServed,
    int PendingActions,
    IReadOnlyList<string> Tools,
    int TabCount,
    long SnapshotUpdatedAt,
    string ActiveUrl,
    string ActiveTitle,
    string? Error);

public sealed record McpSnapshotUpdateResult(
    bool Ok,
    int TabCount,
    int ConsoleErrorCount,
    bool HasActivePage,
    long SnapshotUpdatedAt,
    string? Error);

/// <summary>
/// Thread-safe stdin/stdout JSON-lines bridge to the shared pure-Java core (<c>browseros-core.jar</c>).
/// Opens zero TCP ports and terminates cleanly when disposed.
/// </summary>
public sealed class CoreBridge : IDisposable
{
    private static readonly TimeSpan DefaultRequestTimeout = TimeSpan.FromSeconds(15);
    private static readonly UTF8Encoding Utf8NoBom = new(encoderShouldEmitUTF8Identifier: false);

    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private readonly ConcurrentDictionary<long, TaskCompletionSource<JsonElement>> _pending = new();
    private readonly CancellationTokenSource _disposeCts = new();
    private readonly object _stateLock = new();

    private Process? _process;
    private StreamWriter? _stdin;
    private Task? _stdoutTask;
    private Task? _stderrTask;
    private long _nextId;
    private volatile bool _isConnected;
    private bool _disposed;

    public bool IsConnected
    {
        get => _isConnected;
        private set => _isConnected = value;
    }
    public int FilterEntries { get; private set; }
    public string? FiltersFilePath { get; private set; }
    public string? CoreJarPath { get; private set; }
    public string? LastError { get; private set; }

    public CoreBridge()
    {
        StartProcess();
    }

    private static string FindJavaExecutable()
    {
        string? javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(javaHome))
        {
            string exeName = OperatingSystem.IsWindows() ? "java.exe" : "java";
            string candidate = Path.Combine(javaHome, "bin", exeName);
            if (File.Exists(candidate))
            {
                return candidate;
            }
        }
        return OperatingSystem.IsWindows() ? "java.exe" : "java";
    }

    private static string? ResolveBundledFile(string filename, string relativeFallback, string repoRelativeFallback)
    {
        string basePath = Path.Combine(AppContext.BaseDirectory, filename);
        if (File.Exists(basePath))
        {
            return Path.GetFullPath(basePath);
        }

        string fallbackPath = Path.Combine(AppContext.BaseDirectory, relativeFallback);
        if (File.Exists(fallbackPath))
        {
            return Path.GetFullPath(fallbackPath);
        }

        foreach (string start in new[] { AppContext.BaseDirectory, Directory.GetCurrentDirectory() })
        {
            DirectoryInfo? dir = new(start);
            for (int depth = 0; depth < 7 && dir is not null; depth++, dir = dir.Parent)
            {
                string candidate = Path.Combine(dir.FullName, repoRelativeFallback);
                if (File.Exists(candidate))
                {
                    return Path.GetFullPath(candidate);
                }
            }
        }

        return null;
    }

    private void StartProcess()
    {
        CoreJarPath = ResolveBundledFile(
                "browseros-core.jar",
                Path.Combine("..", "build", "browseros-core.jar"),
                Path.Combine("desktop", "build", "browseros-core.jar"))
            ?? ResolveBundledFile(
                "rachana-core.jar",
                Path.Combine("..", "build", "rachana-core.jar"),
                Path.Combine("desktop", "build", "rachana-core.jar"));
        FiltersFilePath = ResolveBundledFile(
            "light.txt",
            Path.Combine("..", "..", "common", "assets", "light.txt"),
            Path.Combine("common", "assets", "light.txt"));

        if (CoreJarPath is null)
        {
            LastError = "browseros-core.jar not found beside executable. Run build-windows-core.bat first.";
            IsConnected = false;
            return;
        }

        string javaPath = FindJavaExecutable();
        var psi = new ProcessStartInfo
        {
            FileName = javaPath,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardInputEncoding = Utf8NoBom,
            StandardOutputEncoding = Utf8NoBom,
            StandardErrorEncoding = Utf8NoBom
        };

        psi.ArgumentList.Add("-jar");
        psi.ArgumentList.Add(CoreJarPath);
        if (FiltersFilePath is not null)
        {
            psi.ArgumentList.Add("--filters");
            psi.ArgumentList.Add(FiltersFilePath);
        }

        try
        {
            var process = new Process { StartInfo = psi, EnableRaisingEvents = true };
            process.Exited += OnProcessExited;
            if (!process.Start())
            {
                LastError = "Failed to start Java core process.";
                process.Dispose();
                IsConnected = false;
                return;
            }

            _process = process;
            _stdin = process.StandardInput;
            _stdin.NewLine = "\n";
            IsConnected = true;
            LastError = null;

            _stdoutTask = Task.Run(() => ReadStdoutLoopAsync(process.StandardOutput, _disposeCts.Token));
            _stderrTask = Task.Run(() => DrainStderrLoopAsync(process.StandardError, _disposeCts.Token));
        }
        catch (Exception ex)
        {
            LastError = $"Unable to launch Java core (install JDK 17+): {ex.Message}";
            IsConnected = false;
        }
    }

    private void OnProcessExited(object? sender, EventArgs e)
    {
        IsConnected = false;
        FailAllPending("Desktop Java core exited.");
    }

    private async Task ReadStdoutLoopAsync(StreamReader reader, CancellationToken ct)
    {
        try
        {
            while (!ct.IsCancellationRequested)
            {
                string? line = await reader.ReadLineAsync(ct).ConfigureAwait(false);
                if (line is null)
                {
                    break;
                }
                if (string.IsNullOrWhiteSpace(line))
                {
                    continue;
                }

                try
                {
                    using JsonDocument doc = JsonDocument.Parse(line);
                    JsonElement root = doc.RootElement;
                    if (root.TryGetProperty("id", out JsonElement idElem) && idElem.TryGetInt64(out long id))
                    {
                        if (_pending.TryRemove(id, out TaskCompletionSource<JsonElement>? tcs))
                        {
                            tcs.TrySetResult(root.Clone());
                        }
                    }
                }
                catch (JsonException)
                {
                    // Ignore malformed stdout lines rather than stalling subsequent requests.
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Normal shutdown.
        }
        catch (IOException)
        {
            // Child process closed stdout.
        }
        finally
        {
            IsConnected = false;
            FailAllPending("Desktop Java core disconnected.");
        }
    }

    private async Task DrainStderrLoopAsync(StreamReader reader, CancellationToken ct)
    {
        try
        {
            while (!ct.IsCancellationRequested)
            {
                string? line = await reader.ReadLineAsync(ct).ConfigureAwait(false);
                if (line is null)
                {
                    break;
                }
                LastError = line;
            }
        }
        catch (Exception)
        {
            // Ignore stream teardown errors.
        }
    }

    private void FailAllPending(string reason)
    {
        foreach (KeyValuePair<long, TaskCompletionSource<JsonElement>> pair in _pending)
        {
            if (_pending.TryRemove(pair.Key, out TaskCompletionSource<JsonElement>? tcs))
            {
                tcs.TrySetException(new IOException(reason));
            }
        }
    }

    public async Task<CoreResponse> CallAsync(
        string cmd,
        IDictionary<string, object?>? payload = null,
        CancellationToken cancellationToken = default)
    {
        StreamWriter? stdin;
        lock (_stateLock)
        {
            if (_disposed || !IsConnected || _stdin is null)
            {
                return ErrorResponse(LastError ?? "Desktop Java core unavailable (install JDK 17+).");
            }
            stdin = _stdin;
        }

        long id = Interlocked.Increment(ref _nextId);
        var tcs = new TaskCompletionSource<JsonElement>(TaskCreationOptions.RunContinuationsAsynchronously);
        _pending[id] = tcs;

        var body = new Dictionary<string, object?>();
        if (payload is not null)
        {
            foreach (KeyValuePair<string, object?> kv in payload)
            {
                body[kv.Key] = kv.Value;
            }
        }
        body["id"] = id;
        body["cmd"] = cmd;

        string jsonLine;
        try
        {
            jsonLine = JsonSerializer.Serialize(body);
        }
        catch (Exception ex)
        {
            _pending.TryRemove(id, out _);
            return ErrorResponse($"JSON encode error: {ex.Message}");
        }

        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, _disposeCts.Token);
        timeoutCts.CancelAfter(DefaultRequestTimeout);

        bool lockTaken = false;
        try
        {
            await _writeLock.WaitAsync(timeoutCts.Token).ConfigureAwait(false);
            lockTaken = true;
            await stdin.WriteLineAsync(jsonLine.AsMemory(), timeoutCts.Token).ConfigureAwait(false);
            await stdin.FlushAsync(timeoutCts.Token).ConfigureAwait(false);
        }
        catch (Exception ex)
        {
            _pending.TryRemove(id, out _);
            return ErrorResponse($"Failed to send command '{cmd}': {ex.Message}");
        }
        finally
        {
            if (lockTaken)
            {
                _writeLock.Release();
            }
        }

        try
        {
            using CancellationTokenRegistration reg = timeoutCts.Token.Register(() =>
            {
                if (_pending.TryRemove(id, out TaskCompletionSource<JsonElement>? removed))
                {
                    removed.TrySetCanceled(timeoutCts.Token);
                }
            });

            JsonElement root = await tcs.Task.ConfigureAwait(false);
            bool ok = GetBool(root, "ok", false);
            string? err = GetStringOrNull(root, "error");
            return new CoreResponse(ok, root, err);
        }
        catch (OperationCanceledException)
        {
            _pending.TryRemove(id, out _);
            return ErrorResponse(cancellationToken.IsCancellationRequested
                ? $"Command '{cmd}' canceled."
                : $"Command '{cmd}' timed out.");
        }
        catch (Exception ex)
        {
            _pending.TryRemove(id, out _);
            return ErrorResponse(ex.Message);
        }
    }

    public async Task<PingResult> PingAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("ping", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new PingResult(false, "", 0, "", res.Error);
        }

        int filters = GetInt(res.Raw, "filterEntries", 0);
        FilterEntries = filters;
        return new PingResult(
            true,
            GetString(res.Raw, "version", ""),
            filters,
            GetString(res.Raw, "dataPath", ""),
            null);
    }

    public async Task<UrlCheckResult> CheckUrlAsync(string url, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("check_url", new Dictionary<string, object?>
        {
            ["url"] = url
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new UrlCheckResult(false, url, "", false, false, res.Error);
        }

        return new UrlCheckResult(
            true,
            GetString(res.Raw, "url", url),
            GetString(res.Raw, "host", ""),
            GetBool(res.Raw, "secure", false),
            GetBool(res.Raw, "blocked", false),
            null);
    }

    public async Task<StripThinkResult> StripThinkAsync(string text, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("strip_think", new Dictionary<string, object?>
        {
            ["text"] = text
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new StripThinkResult(false, text, res.Error);
        }

        return new StripThinkResult(true, GetString(res.Raw, "text", ""), null);
    }

    public async Task<BookmarksResult> ListBookmarksAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_list", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new BookmarksResult(false, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarksResult(true, ParseBookmarks(res.Raw), null);
    }

    public async Task<BookmarksResult> AddBookmarkAsync(
        string url,
        string title,
        string folder = "",
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_add", new Dictionary<string, object?>
        {
            ["url"] = url,
            ["title"] = title,
            ["folder"] = folder
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new BookmarksResult(false, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarksResult(true, ParseBookmarks(res.Raw), null);
    }

    public async Task<BookmarksResult> RemoveBookmarkAsync(string url, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_remove", new Dictionary<string, object?>
        {
            ["url"] = url
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new BookmarksResult(false, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarksResult(true, ParseBookmarks(res.Raw), null);
    }

    public async Task<BookmarkToggleFavoriteResult> ToggleBookmarkFavoriteAsync(string url, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_toggle_favorite", new Dictionary<string, object?>
        {
            ["url"] = url
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new BookmarkToggleFavoriteResult(false, false, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarkToggleFavoriteResult(
            true,
            GetBool(res.Raw, "favorite", false),
            ParseBookmarks(res.Raw),
            null);
    }

    public async Task<BookmarkJsonExportResult> ExportBookmarksJsonAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_export_json", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new BookmarkJsonExportResult(false, "", res.Error);
        }
        return new BookmarkJsonExportResult(true, GetString(res.Raw, "json", ""), null);
    }

    public async Task<BookmarkImportResult> ImportBookmarksJsonAsync(string json, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_import_json", new Dictionary<string, object?>
        {
            ["json"] = json
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new BookmarkImportResult(false, 0, 0, 0, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarkImportResult(
            true,
            GetInt(res.Raw, "imported", 0),
            GetInt(res.Raw, "skippedDuplicates", 0),
            GetInt(res.Raw, "skippedInvalid", 0),
            ParseBookmarks(res.Raw),
            null);
    }

    public async Task<(bool Ok, string Html, string? Error)> ExportBookmarksHtmlAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("export_bookmarks_html", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return (false, "", res.Error);
        }
        return (true, GetString(res.Raw, "html", ""), null);
    }

    public async Task<BookmarkImportResult> ImportBookmarksHtmlAsync(string html, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("bookmarks_import_html", new Dictionary<string, object?>
        {
            ["html"] = html
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new BookmarkImportResult(false, 0, 0, 0, Array.Empty<BookmarkRecord>(), res.Error);
        }
        return new BookmarkImportResult(
            true,
            GetInt(res.Raw, "imported", 0),
            GetInt(res.Raw, "skippedDuplicates", 0),
            GetInt(res.Raw, "skippedInvalid", 0),
            ParseBookmarks(res.Raw),
            null);
    }

    /// <summary>
    /// Imports bookmarks from a Chromium-family <c>Bookmarks</c> JSON payload via <c>bookmarks_import_chromium</c>.
    /// </summary>
    public async Task<BookmarkImportResult> ImportChromiumBookmarksAsync(
        string json,
        string source = "Chromium",
        CancellationToken ct = default)
    {
        var payload = new Dictionary<string, object?>
        {
            ["json"] = json
        };
        if (!string.IsNullOrWhiteSpace(source))
        {
            payload["source"] = source;
        }

        CoreResponse res = await CallAsync("bookmarks_import_chromium", payload, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new BookmarkImportResult(false, 0, 0, 0, Array.Empty<BookmarkRecord>(), res.Error);
        }

        int imported = GetInt(res.Raw, "imported", GetInt(res.Raw, "count", 0));
        return new BookmarkImportResult(
            true,
            imported,
            GetInt(res.Raw, "skippedDuplicates", 0),
            GetInt(res.Raw, "skippedInvalid", 0),
            ParseBookmarks(res.Raw),
            null);
    }

    public async Task<HistoryResult> ListHistoryAsync(string query = "", CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("history_list", new Dictionary<string, object?>
        {
            ["query"] = query
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new HistoryResult(false, Array.Empty<HistoryRecord>(), res.Error);
        }
        return new HistoryResult(true, ParseHistory(res.Raw), null);
    }

    public async Task<HistoryResult> AddHistoryAsync(string url, string title, CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("history_add", new Dictionary<string, object?>
        {
            ["url"] = url,
            ["title"] = title
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new HistoryResult(false, Array.Empty<HistoryRecord>(), res.Error);
        }
        return new HistoryResult(true, ParseHistory(res.Raw), null);
    }

    public async Task<HistoryResult> ClearHistoryAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("history_clear", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new HistoryResult(false, Array.Empty<HistoryRecord>(), res.Error);
        }
        return new HistoryResult(true, ParseHistory(res.Raw), null);
    }

    public async Task<DownloadInfoResult> GetDownloadInfoAsync(
        string filename,
        string mime,
        long totalBytes,
        long downloadedBytes,
        long speedBytesPerSec,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("download_info", new Dictionary<string, object?>
        {
            ["filename"] = filename,
            ["mime"] = mime,
            ["totalBytes"] = totalBytes,
            ["downloadedBytes"] = downloadedBytes,
            ["speedBytesPerSec"] = speedBytesPerSec
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new DownloadInfoResult(false, filename, "OTHER", "", res.Error);
        }
        return new DownloadInfoResult(
            true,
            GetString(res.Raw, "safeName", filename),
            GetString(res.Raw, "category", "OTHER"),
            GetString(res.Raw, "eta", ""),
            null);
    }

    public async Task<DownloadProgressResult> GetDownloadProgressAsync(
        long totalBytes,
        long downloadedBytes,
        long speedBytesPerSec,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("download_progress", new Dictionary<string, object?>
        {
            ["totalBytes"] = totalBytes,
            ["downloadedBytes"] = downloadedBytes,
            ["speedBytesPerSec"] = speedBytesPerSec
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new DownloadProgressResult(false, -1, "", res.Error);
        }
        return new DownloadProgressResult(
            true,
            GetInt(res.Raw, "percent", -1),
            GetString(res.Raw, "eta", ""),
            null);
    }

    public async Task<OfflineSearchResult> SearchOfflineAsync(
        string query,
        string text,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("search_offline", new Dictionary<string, object?>
        {
            ["query"] = query,
            ["text"] = text
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new OfflineSearchResult(false, "", res.Error);
        }
        return new OfflineSearchResult(true, GetString(res.Raw, "result", ""), null);
    }

    /// <summary>
    /// Resolves the stored site permission decision for an HTTPS origin and permission type
    /// (<c>CAMERA</c>, <c>MICROPHONE</c>, or <c>LOCATION</c>) by querying <c>site_perm_list</c>.
    /// Defaults to <c>"ASK"</c> when no matching rule exists or the core is unavailable.
    /// </summary>
    public async Task<SitePermissionDecisionResult> GetSitePermissionAsync(
        string origin,
        string type,
        bool isPrivate,
        CancellationToken ct = default)
    {
        SitePermissionListResult list = await ListSitePermissionsAsync(isPrivate, ct).ConfigureAwait(false);
        if (!list.Ok)
        {
            return new SitePermissionDecisionResult(false, origin, type, "ASK", false, Array.Empty<SitePermissionEntry>(), list.Error);
        }

        string normalizedTarget = origin.Trim().TrimEnd('/');
        foreach (SitePermissionEntry entry in list.Rules)
        {
            if (string.Equals(entry.Origin.TrimEnd('/'), normalizedTarget, StringComparison.OrdinalIgnoreCase)
                && string.Equals(entry.Type, type, StringComparison.OrdinalIgnoreCase))
            {
                return new SitePermissionDecisionResult(true, entry.Origin, entry.Type, entry.Decision, !isPrivate, list.Rules, null);
            }
        }
        return new SitePermissionDecisionResult(true, origin, type, "ASK", false, list.Rules, null);
    }

    /// <summary>
    /// Persists (or stores in session memory when <paramref name="isPrivate"/> is true) a site permission rule
    /// via <c>site_perm_set</c>. Matches <c>DesktopCoreMain.java</c> (<c>origin</c>, <c>type</c>, <c>decision</c>, <c>isPrivate</c>).
    /// </summary>
    public async Task<SitePermissionDecisionResult> SetSitePermissionAsync(
        string origin,
        string type,
        string decision,
        bool isPrivate,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("site_perm_set", new Dictionary<string, object?>
        {
            ["origin"] = origin,
            ["type"] = type,
            ["decision"] = decision,
            ["isPrivate"] = isPrivate
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new SitePermissionDecisionResult(false, origin, type, "ASK", false, Array.Empty<SitePermissionEntry>(), res.Error);
        }
        return new SitePermissionDecisionResult(
            true,
            GetString(res.Raw, "origin", origin),
            GetString(res.Raw, "type", type),
            GetString(res.Raw, "decision", decision),
            GetBool(res.Raw, "persisted", false),
            ParseSitePermissions(res.Raw),
            null);
    }

    /// <summary>
    /// Lists site permission rules via <c>site_perm_list</c> (<c>isPrivate</c> -&gt; <c>rules</c>).
    /// </summary>
    public async Task<SitePermissionListResult> ListSitePermissionsAsync(
        bool isPrivate,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("site_perm_list", new Dictionary<string, object?>
        {
            ["isPrivate"] = isPrivate
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new SitePermissionListResult(false, Array.Empty<SitePermissionEntry>(), res.Error);
        }

        return new SitePermissionListResult(true, ParseSitePermissions(res.Raw), null);
    }

    /// <summary>
    /// Revokes one permission type or all rules for an HTTPS origin via <c>site_perm_revoke</c>.
    /// </summary>
    public async Task<SitePermissionListResult> RevokeSitePermissionAsync(
        string origin,
        string? type,
        bool isPrivate,
        CancellationToken ct = default)
    {
        var payload = new Dictionary<string, object?>
        {
            ["origin"] = origin,
            ["isPrivate"] = isPrivate
        };
        if (!string.IsNullOrWhiteSpace(type))
        {
            payload["type"] = type;
        }

        CoreResponse res = await CallAsync("site_perm_revoke", payload, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new SitePermissionListResult(false, Array.Empty<SitePermissionEntry>(), res.Error);
        }
        return new SitePermissionListResult(true, ParseSitePermissions(res.Raw), null);
    }

    /// <summary>
    /// Clears all persistent rules (or session rules when <paramref name="isPrivate"/> is true)
    /// via <c>site_perm_reset_all</c>.
    /// </summary>
    public async Task<SitePermissionListResult> ResetAllSitePermissionsAsync(
        bool isPrivate,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("site_perm_reset_all", new Dictionary<string, object?>
        {
            ["isPrivate"] = isPrivate
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new SitePermissionListResult(false, Array.Empty<SitePermissionEntry>(), res.Error);
        }
        return new SitePermissionListResult(true, ParseSitePermissions(res.Raw), null);
    }

    /// <summary>
    /// Validates an extension manifest JSON statically via <c>extension_validate_manifest</c>.
    /// </summary>
    public async Task<ExtensionManifestValidationResult> ValidateExtensionManifestAsync(
        string manifestJson,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("extension_validate_manifest", new Dictionary<string, object?>
        {
            ["manifestJson"] = manifestJson
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new ExtensionManifestValidationResult(
                false,
                false,
                "",
                "",
                "",
                Array.Empty<string>(),
                Array.Empty<string>(),
                res.Error);
        }

        return new ExtensionManifestValidationResult(
            true,
            GetBool(res.Raw, "valid", false),
            GetString(res.Raw, "extensionId", ""),
            GetString(res.Raw, "name", ""),
            GetString(res.Raw, "version", ""),
            ParseStringArray(res.Raw, "permissions"),
            ParseStringArray(res.Raw, "errors"),
            null);
    }

    /// <summary>
    /// Generates a 6-digit pairing PIN via <c>drop_pairing_pin</c>.
    /// </summary>
    public async Task<DropPairingPinResult> GenerateDropPairingPinAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("drop_pairing_pin", null, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new DropPairingPinResult(false, "", res.Error);
        }
        return new DropPairingPinResult(true, GetString(res.Raw, "pin", ""), null);
    }

    /// <summary>
    /// Sanitizes an incoming Drop transfer filename and validates metadata via <c>drop_sanitize_file</c>.
    /// </summary>
    public async Task<DropSanitizeFileResult> SanitizeDropFileAsync(
        string filename,
        long sizeBytes = 0L,
        string expectedSha256 = "",
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("drop_sanitize_file", new Dictionary<string, object?>
        {
            ["filename"] = filename,
            ["sizeBytes"] = sizeBytes,
            ["expectedSha256"] = expectedSha256
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new DropSanitizeFileResult(false, filename, false, sizeBytes, "", false, "FAILED", true, res.Error);
        }

        return new DropSanitizeFileResult(
            true,
            GetString(res.Raw, "safeName", filename),
            GetBool(res.Raw, "sanitized", false),
            GetLong(res.Raw, "sizeBytes", sizeBytes),
            GetString(res.Raw, "expectedSha256", ""),
            GetBool(res.Raw, "hasSha256", false),
            GetString(res.Raw, "status", "PENDING_APPROVAL"),
            GetBool(res.Raw, "requiresApproval", true),
            null);
    }

    /// <summary>
    /// Computes a selective WebDAV bookmark sync plan via <c>sync_plan_bookmarks</c>.
    /// </summary>
    public async Task<SyncPlanBookmarksResult> PlanBookmarksSyncAsync(
        IReadOnlyList<SyncBookmarkInput> local,
        IReadOnlyList<SyncBookmarkInput> remote,
        long lastSyncMs = 0L,
        CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("sync_plan_bookmarks", new Dictionary<string, object?>
        {
            ["lastSyncMs"] = lastSyncMs,
            ["local"] = SerializeSyncBookmarkInputs(local),
            ["remote"] = SerializeSyncBookmarkInputs(remote)
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new SyncPlanBookmarksResult(
                false,
                "BOOKMARKS",
                false,
                lastSyncMs,
                0,
                Array.Empty<string>(),
                Array.Empty<SyncBookmarkAction>(),
                0,
                0,
                0,
                0,
                res.Error);
        }

        return new SyncPlanBookmarksResult(
            true,
            GetString(res.Raw, "scope", "BOOKMARKS"),
            GetBool(res.Raw, "syncAllowed", true),
            GetLong(res.Raw, "lastSyncMs", lastSyncMs),
            GetInt(res.Raw, "excluded", 0),
            ParseStringArray(res.Raw, "forbiddenScopes"),
            ParseSyncActions(res.Raw),
            GetInt(res.Raw, "uploadCount", 0),
            GetInt(res.Raw, "downloadCount", 0),
            GetInt(res.Raw, "conflictCount", 0),
            GetInt(res.Raw, "inSyncCount", 0),
            null);
    }

    /// <summary>
    /// Synthesizes a multi-source cited research brief via <c>research_brief</c>.
    /// </summary>
    public async Task<ResearchBriefResult> ResearchBriefAsync(
        string goal,
        IReadOnlyList<ResearchSourceInput> sources,
        CancellationToken ct = default)
    {
        var sourcePayloads = new List<Dictionary<string, object?>>(sources.Count);
        foreach (ResearchSourceInput src in sources)
        {
            sourcePayloads.Add(new Dictionary<string, object?>
            {
                ["url"] = src.Url,
                ["title"] = src.Title,
                ["text"] = src.Text
            });
        }

        CoreResponse res = await CallAsync("research_brief", new Dictionary<string, object?>
        {
            ["goal"] = goal,
            ["sources"] = sourcePayloads
        }, ct).ConfigureAwait(false);

        if (!res.Ok)
        {
            return new ResearchBriefResult(
                false,
                0,
                0,
                false,
                Array.Empty<string>(),
                Array.Empty<ResearchCitation>(),
                Array.Empty<ResearchRejectedSource>(),
                "",
                res.Error);
        }

        return new ResearchBriefResult(
            true,
            GetInt(res.Raw, "distinctHosts", 0),
            GetInt(res.Raw, "sourceCount", 0),
            GetBool(res.Raw, "hasSufficientSources", false),
            ParseStringArray(res.Raw, "conflicts"),
            ParseResearchCitations(res.Raw),
            ParseResearchRejected(res.Raw),
            GetString(res.Raw, "report", ""),
            null);
    }

    /// <summary>
    /// Starts the loopback-only (<c>127.0.0.1</c>) local MCP server in the Java core via <c>mcp_start</c>.
    /// </summary>
    public async Task<McpStatusResult> StartMcpServerAsync(int? port = null, CancellationToken ct = default)
    {
        Dictionary<string, object?>? payload = port is > 0
            ? new Dictionary<string, object?> { ["port"] = port.Value }
            : null;
        CoreResponse res = await CallAsync("mcp_start", payload, ct).ConfigureAwait(false);
        return ParseMcpStatus(res, defaultRunning: true);
    }

    /// <summary>
    /// Stops the loopback-only local MCP server via <c>mcp_stop</c>.
    /// </summary>
    public async Task<McpStatusResult> StopMcpServerAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("mcp_stop", null, ct).ConfigureAwait(false);
        return ParseMcpStatus(res, defaultRunning: false);
    }

    /// <summary>
    /// Queries the loopback-only local MCP server status via <c>mcp_status</c>.
    /// </summary>
    public async Task<McpStatusResult> GetMcpStatusAsync(CancellationToken ct = default)
    {
        CoreResponse res = await CallAsync("mcp_status", null, ct).ConfigureAwait(false);
        return ParseMcpStatus(res, defaultRunning: null);
    }

    /// <summary>
    /// Pushes sanitized non-private tab and active page context to the local MCP server via <c>mcp_update_snapshot</c>.
    /// </summary>
    public async Task<McpSnapshotUpdateResult> UpdateMcpSnapshotAsync(
        string activeTabId,
        string activeUrl,
        string activeTitle,
        string activeText,
        IReadOnlyList<McpTabSnapshot> tabs,
        CancellationToken ct = default)
    {
        var tabPayloads = new List<Dictionary<string, object?>>(tabs.Count);
        foreach (McpTabSnapshot tab in tabs)
        {
            if (tab.IsPrivate)
            {
                continue;
            }
            tabPayloads.Add(new Dictionary<string, object?>
            {
                ["id"] = tab.Id,
                ["title"] = tab.Title,
                ["url"] = tab.Url,
                ["spaceId"] = tab.SpaceId,
                ["isPrivate"] = false
            });
        }

        var payload = new Dictionary<string, object?>
        {
            ["tabs"] = tabPayloads,
            ["consoleErrors"] = Array.Empty<object>()
        };
        if (!string.IsNullOrEmpty(activeUrl) || !string.IsNullOrEmpty(activeText))
        {
            payload["activePage"] = new Dictionary<string, object?>
            {
                ["tabId"] = activeTabId,
                ["url"] = activeUrl,
                ["title"] = activeTitle,
                ["text"] = activeText,
                ["isPrivate"] = false
            };
        }

        CoreResponse res = await CallAsync("mcp_update_snapshot", payload, ct).ConfigureAwait(false);
        if (!res.Ok)
        {
            return new McpSnapshotUpdateResult(false, 0, 0, false, 0L, res.Error);
        }

        return new McpSnapshotUpdateResult(
            true,
            GetInt(res.Raw, "tabCount", tabPayloads.Count),
            GetInt(res.Raw, "consoleErrorCount", 0),
            GetBool(res.Raw, "hasActivePage", !string.IsNullOrEmpty(activeUrl) || !string.IsNullOrEmpty(activeText)),
            GetLong(res.Raw, "snapshotUpdatedAt", GetLong(res.Raw, "updatedAt", 0L)),
            null);
    }

    public void Dispose()
    {
        Process? proc;
        StreamWriter? stdin;
        lock (_stateLock)
        {
            if (_disposed)
            {
                return;
            }
            _disposed = true;
            IsConnected = false;
            proc = _process;
            stdin = _stdin;
            _process = null;
            _stdin = null;
        }

        _disposeCts.Cancel();
        FailAllPending("CoreBridge disposed.");

        if (stdin is not null)
        {
            try
            {
                stdin.Close();
            }
            catch (Exception)
            {
                // Ignore close failures during exit.
            }
        }

        if (proc is not null)
        {
            try
            {
                proc.Exited -= OnProcessExited;
                if (!proc.HasExited && !proc.WaitForExit(1500))
                {
                    proc.Kill(entireProcessTree: true);
                    proc.WaitForExit(1000);
                }
            }
            catch (Exception)
            {
                // Ignore termination race conditions.
            }
            finally
            {
                proc.Dispose();
            }
        }

        try
        {
            _stdoutTask?.Wait(250);
            _stderrTask?.Wait(250);
        }
        catch (Exception)
        {
            // Ignore reader teardown exceptions.
        }

        _writeLock.Dispose();
        _disposeCts.Dispose();
    }

    private static CoreResponse ErrorResponse(string message)
    {
        using JsonDocument doc = JsonDocument.Parse(
            JsonSerializer.Serialize(new Dictionary<string, object?> { ["ok"] = false, ["error"] = message }));
        return new CoreResponse(false, doc.RootElement.Clone(), message);
    }

    private static IReadOnlyList<BookmarkRecord> ParseBookmarks(JsonElement root)
    {
        var list = new List<BookmarkRecord>();
        if (root.TryGetProperty("bookmarks", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                string url = GetString(item, "url", "");
                if (string.IsNullOrEmpty(url)) continue;
                list.Add(new BookmarkRecord(
                    url,
                    GetString(item, "title", url),
                    GetString(item, "folder", ""),
                    GetBool(item, "favorite", false)));
            }
        }
        return list;
    }

    private static IReadOnlyList<HistoryRecord> ParseHistory(JsonElement root)
    {
        var list = new List<HistoryRecord>();
        if (root.TryGetProperty("history", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                string url = GetString(item, "url", "");
                if (string.IsNullOrEmpty(url)) continue;
                list.Add(new HistoryRecord(
                    url,
                    GetString(item, "title", url),
                    GetLong(item, "timestamp", 0L)));
            }
        }
        return list;
    }

    private static List<Dictionary<string, object?>> SerializeSyncBookmarkInputs(IReadOnlyList<SyncBookmarkInput> inputs)
    {
        var list = new List<Dictionary<string, object?>>(inputs.Count);
        foreach (SyncBookmarkInput item in inputs)
        {
            var dict = new Dictionary<string, object?>
            {
                ["url"] = item.Url,
                ["title"] = item.Title,
                ["updatedAt"] = item.UpdatedAt,
                ["isPrivate"] = item.IsPrivate
            };
            if (!string.IsNullOrWhiteSpace(item.Scope))
            {
                dict["scope"] = item.Scope;
            }
            list.Add(dict);
        }
        return list;
    }

    private static IReadOnlyList<SyncBookmarkAction> ParseSyncActions(JsonElement root)
    {
        var list = new List<SyncBookmarkAction>();
        if (root.TryGetProperty("actions", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                string url = GetString(item, "url", "");
                string key = GetString(item, "canonicalKey", "");
                if (string.IsNullOrEmpty(url) && string.IsNullOrEmpty(key)) continue;
                list.Add(new SyncBookmarkAction(
                    url,
                    key,
                    GetString(item, "title", url),
                    GetString(item, "action", "IN_SYNC"),
                    GetString(item, "state", "IN_SYNC"),
                    GetLong(item, "localUpdatedAt", 0L),
                    GetLong(item, "remoteUpdatedAt", 0L),
                    GetString(item, "localTitle", ""),
                    GetString(item, "remoteTitle", "")));
            }
        }
        return list;
    }

    private static IReadOnlyList<ResearchCitation> ParseResearchCitations(JsonElement root)
    {
        var list = new List<ResearchCitation>();
        if (root.TryGetProperty("citations", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                string url = GetString(item, "url", "");
                if (string.IsNullOrEmpty(url)) continue;
                list.Add(new ResearchCitation(
                    url,
                    GetString(item, "host", ""),
                    GetString(item, "title", url),
                    GetString(item, "excerpt", "")));
            }
        }
        return list;
    }

    private static IReadOnlyList<ResearchRejectedSource> ParseResearchRejected(JsonElement root)
    {
        var list = new List<ResearchRejectedSource>();
        if (root.TryGetProperty("rejected", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                list.Add(new ResearchRejectedSource(
                    GetString(item, "url", ""),
                    GetString(item, "reason", "")));
            }
        }
        return list;
    }

    private static IReadOnlyList<string> ParseStringArray(JsonElement root, string prop)
    {
        var list = new List<string>();
        if (root.TryGetProperty(prop, out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                if (item.ValueKind == JsonValueKind.String)
                {
                    string? val = item.GetString();
                    if (val is not null)
                    {
                        list.Add(val);
                    }
                }
            }
        }
        return list;
    }

    private static IReadOnlyList<SitePermissionEntry> ParseSitePermissions(JsonElement root)
    {
        var list = new List<SitePermissionEntry>();
        if (root.TryGetProperty("rules", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                string origin = GetString(item, "origin", "");
                string type = GetString(item, "type", "");
                if (string.IsNullOrEmpty(origin) || string.IsNullOrEmpty(type)) continue;
                list.Add(new SitePermissionEntry(
                    origin,
                    type,
                    GetString(item, "decision", "ASK")));
            }
        }
        return list;
    }

    private static McpStatusResult ParseMcpStatus(CoreResponse res, bool? defaultRunning)
    {
        if (!res.Ok)
        {
            return new McpStatusResult(
                false,
                false,
                "127.0.0.1",
                0,
                "",
                "",
                0L,
                0,
                Array.Empty<string>(),
                0,
                0L,
                "",
                "",
                res.Error);
        }

        string host = GetString(res.Raw, "host", "127.0.0.1");
        if (string.IsNullOrWhiteSpace(host)) host = "127.0.0.1";
        int port = GetInt(res.Raw, "port", 0);
        string endpoint = GetStringOrNull(res.Raw, "endpoint")
            ?? GetStringOrNull(res.Raw, "url")
            ?? GetStringOrNull(res.Raw, "endpointUrl")
            ?? "";
        if (!string.IsNullOrEmpty(endpoint) && Uri.TryCreate(endpoint, UriKind.Absolute, out Uri? epUri))
        {
            if (!string.IsNullOrWhiteSpace(epUri.Host)) host = epUri.Host;
            if (port <= 0 && epUri.Port > 0) port = epUri.Port;
        }
        bool running = GetBool(res.Raw, "running", defaultRunning ?? (!string.IsNullOrEmpty(endpoint) || port > 0));
        if (string.IsNullOrEmpty(endpoint) && running && port > 0)
        {
            endpoint = $"http://{host}:{port}/mcp";
        }

        var tools = new List<string>();
        if (res.Raw.TryGetProperty("tools", out JsonElement toolsArr) && toolsArr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in toolsArr.EnumerateArray())
            {
                if (item.ValueKind == JsonValueKind.String)
                {
                    string? val = item.GetString();
                    if (!string.IsNullOrWhiteSpace(val)) tools.Add(val);
                }
                else if (item.ValueKind == JsonValueKind.Object)
                {
                    string toolName = GetString(item, "name", "");
                    if (!string.IsNullOrWhiteSpace(toolName)) tools.Add(toolName);
                }
            }
        }

        return new McpStatusResult(
            true,
            running,
            host,
            port,
            endpoint,
            GetString(res.Raw, "token", ""),
            GetLong(res.Raw, "requestsServed", 0L),
            GetInt(res.Raw, "pendingActions", 0),
            tools,
            GetInt(res.Raw, "tabCount", 0),
            GetLong(res.Raw, "snapshotUpdatedAt", GetLong(res.Raw, "updatedAt", 0L)),
            GetString(res.Raw, "activeUrl", GetString(res.Raw, "urlActive", "")),
            GetString(res.Raw, "activeTitle", ""),
            null);
    }

    private static bool GetBool(JsonElement obj, string prop, bool fallback)
    {
        return obj.ValueKind == JsonValueKind.Object
               && obj.TryGetProperty(prop, out JsonElement val)
               && (val.ValueKind == JsonValueKind.True || val.ValueKind == JsonValueKind.False)
            ? val.GetBoolean()
            : fallback;
    }

    private static int GetInt(JsonElement obj, string prop, int fallback)
    {
        return obj.ValueKind == JsonValueKind.Object
               && obj.TryGetProperty(prop, out JsonElement val)
               && val.TryGetInt32(out int num)
            ? num
            : fallback;
    }

    private static long GetLong(JsonElement obj, string prop, long fallback)
    {
        return obj.ValueKind == JsonValueKind.Object
               && obj.TryGetProperty(prop, out JsonElement val)
               && val.TryGetInt64(out long num)
            ? num
            : fallback;
    }

    private static string GetString(JsonElement obj, string prop, string fallback)
    {
        return GetStringOrNull(obj, prop) ?? fallback;
    }

    private static string? GetStringOrNull(JsonElement obj, string prop)
    {
        return obj.ValueKind == JsonValueKind.Object
               && obj.TryGetProperty(prop, out JsonElement val)
               && val.ValueKind == JsonValueKind.String
            ? val.GetString()
            : null;
    }
}
