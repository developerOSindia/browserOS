package in.devos.browser.agent;

import in.devos.browser.privacy.PrivacyEngine;
import java.net.URI;
import java.util.*;

/**
 * Request-generation and tab-scoped navigation state tracker.
 * Prevents stale callbacks, old finish callbacks from the same tab, unrelated tabs,
 * fast pre-wait finishes, unverified partial loads, or out-of-scope redirects from
 * being misreported as successful navigation.
 *
 * Supports one-time exact-URL approval ({@code exactApprovedUrl}) without expanding
 * the persistent task domain scope.
 *
 * Limitation: Android System WebView does not expose per-navigation request IDs or
 * connection-level DNS-rebinding pinning, so same-URL reload verification relies on
 * observing fresh {@code onPageStarted}, {@code onProgress(0 <= p < 100)} strictly after
 * {@code onPageStarted}, and {@code onPageFinished} callbacks after dispatch initiation.
 * If an earlier load was still in flight when a same-URL navigation was dispatched
 * (e.g., {@code WebView.getProgress() < 100}), ownership cannot be proven on Android WebView
 * and the tracker reports {@link Status#PARTIAL_UNVERIFIED} instead of {@link Status#SUCCESS}.
 */
public final class NavigationTracker {
    public static final String AMBIGUOUS_SAME_URL_DETAIL =
        "Same-URL navigation ownership cannot be verified on Android WebView while an earlier load was still in flight.";

    public enum Status {
        PENDING,
        SUCCESS,
        REDIRECTED_OK,
        BLOCKED_UNSAFE,
        BLOCKED_SCOPE,
        PAUSED_SAFETY_GATE,
        FAILED,
        CANCELLED,
        TIMED_OUT,
        PARTIAL_UNVERIFIED
    }

    public static final class Outcome {
        public final long requestId;
        public final String tabId;
        public final Status status;
        public final String finalUrl;
        public final String detail;
        public final List<String> redirects;
        /** True when WebView could not establish ownership (e.g., overlapping same-URL load). */
        public final boolean ambiguous;

        public Outcome(long requestId, String tabId, Status status, String finalUrl,
                       String detail, List<String> redirects) {
            this(requestId, tabId, status, finalUrl, detail, redirects, false);
        }

        public Outcome(long requestId, String tabId, Status status, String finalUrl,
                       String detail, List<String> redirects, boolean ambiguous) {
            this.requestId = requestId;
            this.tabId = tabId;
            this.status = status;
            this.finalUrl = finalUrl == null ? "" : finalUrl;
            this.detail = detail == null ? "" : detail;
            this.redirects = Collections.unmodifiableList(new ArrayList<>(redirects));
            this.ambiguous = ambiguous;
        }

        public boolean isOk() {
            return status == Status.SUCCESS || status == Status.REDIRECTED_OK;
        }

        public ToolResult toToolResult(String pageTitle) {
            switch (status) {
                case SUCCESS:
                    return ToolResult.okUntrusted("Loaded " + finalUrl, finalUrl, pageTitle, "", false);
                case REDIRECTED_OK:
                    return ToolResult.okUntrusted(
                        "Loaded " + finalUrl + " (after " + redirects.size() + " redirect(s))",
                        finalUrl, pageTitle, "", false);
                case PAUSED_SAFETY_GATE:
                    return ToolResult.pausedForUser("LINK_SAFETY_GATE",
                        detail.isEmpty() ? "Navigation paused for Link Safety Gate review." : detail,
                        finalUrl, pageTitle);
                case BLOCKED_UNSAFE:
                case BLOCKED_SCOPE:
                    return ToolResult.denied(detail.isEmpty() ? status.name() : detail);
                case CANCELLED:
                    return ToolResult.error(detail.isEmpty() ? "Navigation cancelled." : detail, false);
                case PARTIAL_UNVERIFIED:
                    // Never auto-retry an unverified or ambiguous navigation while an earlier load may still be in flight.
                    return ToolResult.error(detail.isEmpty() ? "Page did not finish loading (partial/unverified)." : detail, false);
                case TIMED_OUT:
                    return ToolResult.error(detail.isEmpty() ? "Page load timed out." : detail, true);
                case FAILED:
                default:
                    return ToolResult.error(detail.isEmpty() ? "Navigation failed." : detail, true);
            }
        }
    }

    private static final class ActiveRequest {
        final long id;
        final String tabId;
        final String expectedUrl;
        final String priorUrl;
        final boolean restrictDomains;
        final Set<String> allowedDomains;
        final String exactApprovedUrl;
        final String exactApprovedCleanUrl;
        final boolean requirePublicHttps;
        boolean isSameUrlReload;
        boolean priorLoadMayBeInFlight;
        boolean ownershipAmbiguous;
        String ambiguousDetail = "";
        final List<String> priorInFlightUrls = new ArrayList<>();
        boolean dispatchInitiated = true;
        boolean started;
        String startedUrl = "";
        String lastUrl = "";
        String latestRedirectUrl = "";
        boolean isRedirect;
        boolean sawMainFrameError;
        String errorDetail = "";
        boolean sawProgressAfterStart;
        boolean sawProgress100AfterStart;
        int lastProgressAfterStart = -1;
        int progress;
        final List<String> redirects = new ArrayList<>();
        Outcome terminal;

        ActiveRequest(long id, String tabId, String expectedUrl, String priorUrl,
                      boolean restrictDomains, Set<String> allowedDomains,
                      String exactApprovedUrl, boolean requirePublicHttps,
                      boolean priorLoadMayBeInFlight) {
            this.id = id;
            this.tabId = tabId;
            this.expectedUrl = expectedUrl == null ? "" : expectedUrl.trim();
            this.priorUrl = priorUrl == null ? "" : priorUrl.trim();
            this.restrictDomains = restrictDomains;
            this.allowedDomains = normalizeDomains(allowedDomains);
            this.exactApprovedUrl = exactApprovedUrl == null ? "" : exactApprovedUrl.trim();
            this.exactApprovedCleanUrl = this.exactApprovedUrl.isEmpty()
                ? ""
                : PrivacyEngine.stripTrackingParams(this.exactApprovedUrl);
            this.requirePublicHttps = requirePublicHttps;
            this.isSameUrlReload = !this.priorUrl.isEmpty() && !this.expectedUrl.isEmpty()
                && sameWithoutFragment(this.priorUrl, this.expectedUrl);
            this.priorLoadMayBeInFlight = priorLoadMayBeInFlight;
            if (this.priorLoadMayBeInFlight && this.isSameUrlReload) {
                this.ownershipAmbiguous = true;
                this.ambiguousDetail = AMBIGUOUS_SAME_URL_DETAIL;
            }
        }

        void markInFlight(String inFlightUrl) {
            this.priorLoadMayBeInFlight = true;
            String trimmed = inFlightUrl == null ? "" : inFlightUrl.trim();
            if (!trimmed.isEmpty()) {
                if (!matchesPriorInFlightUrl(trimmed)) {
                    priorInFlightUrls.add(trimmed);
                }
                if (!expectedUrl.isEmpty() && sameWithoutFragment(trimmed, expectedUrl)) {
                    isSameUrlReload = true;
                }
                if (!latestRedirectUrl.isEmpty() && sameWithoutFragment(trimmed, latestRedirectUrl)) {
                    isSameUrlReload = true;
                }
            }
            if (isSameUrlReload) {
                ownershipAmbiguous = true;
                if (ambiguousDetail.isEmpty()) ambiguousDetail = AMBIGUOUS_SAME_URL_DETAIL;
            }
        }

        boolean matchesPriorInFlightUrl(String url) {
            if (url == null || url.trim().isEmpty()) return false;
            for (String u : priorInFlightUrls) {
                if (sameWithoutFragment(u, url)) return true;
            }
            return false;
        }

        boolean matchesTab(String eventTabId) {
            return tabId.equals(eventTabId);
        }

        boolean matchesExactApproved(String url) {
            if (exactApprovedUrl.isEmpty() || url == null || url.trim().isEmpty()) return false;
            return sameWithoutFragment(exactApprovedUrl, url)
                || sameWithoutFragment(exactApprovedCleanUrl, url);
        }

        boolean isUrlInScope(String url) {
            if (matchesExactApproved(url)) return true;
            if (!restrictDomains) return true;
            if (allowedDomains.isEmpty()) return false;
            String h = PrivacyEngine.hostOf(url);
            if (h.isEmpty()) return false;
            if (PrivacyEngine.isPrivateOrLocalHost(h)) return false;
            boolean hostIsIp = PermissionGateway.isDottedIpv4(h);
            for (String d : allowedDomains) {
                if (PermissionGateway.isDottedIpv4(d)) {
                    if (hostIsIp && h.equals(d)) return true;
                } else if (!hostIsIp) {
                    if (h.equals(d) || h.endsWith("." + d)) return true;
                }
            }
            return false;
        }

        boolean hasRecordedRedirect(String url) {
            for (String r : redirects) {
                if (sameWithoutFragment(r, url)) return true;
            }
            return false;
        }

        void recordRedirect(String url) {
            if (url == null || url.isEmpty()) return;
            String trimmed = url.trim();
            if (trimmed.isEmpty()) return;
            if (!sameWithoutFragment(expectedUrl, trimmed)) {
                if (!hasRecordedRedirect(trimmed)) {
                    redirects.add(trimmed);
                }
                latestRedirectUrl = trimmed;
                isRedirect = true;
                lastUrl = trimmed;
            } else if (!latestRedirectUrl.isEmpty() && sameWithoutFragment(expectedUrl, trimmed)) {
                // Redirected back to expected URL explicitly
                latestRedirectUrl = trimmed;
                isRedirect = true;
                lastUrl = trimmed;
            }
        }
    }

    private long seq;
    private ActiveRequest active;

    /** Backward-compatible registration: {@code allowedDomains == null} means unrestricted; non-null empty means fail-closed. */
    public synchronized long begin(String tabId, String expectedUrl, Set<String> allowedDomains, boolean requirePublicHttps) {
        return begin(tabId, expectedUrl, "", allowedDomains != null, allowedDomains, "", requirePublicHttps, false);
    }

    /** Registers the expected navigation BEFORE triggering loadUrl/search/goBack so fast callbacks cannot be missed. */
    public synchronized long begin(
            String tabId,
            String expectedUrl,
            String priorUrl,
            boolean restrictDomains,
            Set<String> allowedDomains,
            String exactApprovedUrl,
            boolean requirePublicHttps
    ) {
        return begin(tabId, expectedUrl, priorUrl, restrictDomains, allowedDomains, exactApprovedUrl, requirePublicHttps, false);
    }

    /**
     * Registers the expected navigation with explicit awareness of whether an earlier load on the
     * target tab may still be in flight at dispatch time.
     */
    public synchronized long begin(
            String tabId,
            String expectedUrl,
            String priorUrl,
            boolean restrictDomains,
            Set<String> allowedDomains,
            String exactApprovedUrl,
            boolean requirePublicHttps,
            boolean priorLoadMayBeInFlight
    ) {
        if (active != null && active.terminal == null) {
            complete(active, Status.CANCELLED, "", "Navigation superseded by newer request.");
        }
        long id = ++seq;
        active = new ActiveRequest(
            id,
            tabId == null ? "" : tabId,
            expectedUrl,
            priorUrl,
            restrictDomains,
            allowedDomains,
            exactApprovedUrl,
            requirePublicHttps,
            priorLoadMayBeInFlight
        );
        notifyAll();
        return id;
    }

    /**
     * Marks a request as awaiting UI-thread dispatch. Any WebView callbacks arriving before
     * {@link #markDispatchInitiated(long)} are guaranteed stale from an earlier navigation and ignored.
     */
    public synchronized void awaitDispatch(long requestId) {
        if (active != null && active.id == requestId && active.terminal == null) {
            active.dispatchInitiated = false;
        }
    }

    /**
     * Records that the target WebView already had a load in flight (e.g. {@code getProgress() < 100})
     * when this navigation was dispatched. Same-URL navigations become ownership-ambiguous and report
     * {@link Status#PARTIAL_UNVERIFIED} rather than falsely claiming {@link Status#SUCCESS}.
     */
    public synchronized void markPriorLoadInFlight(long requestId) {
        markPriorLoadInFlight(requestId, "");
    }

    /**
     * Overload carrying the live or last-dispatched URL of the in-flight load so same-URL collisions
     * are detected even before the earlier load commits to {@code WebView.getUrl()}.
     */
    public synchronized void markPriorLoadInFlight(long requestId, String inFlightUrl) {
        if (active != null && active.id == requestId && active.terminal == null) {
            active.markInFlight(inFlightUrl);
            notifyAll();
        }
    }

    /** Called on the UI thread immediately before invoking loadUrl/search/goBack. */
    public synchronized void markDispatchInitiated(long requestId) {
        if (active != null && active.id == requestId && active.terminal == null) {
            active.dispatchInitiated = true;
            notifyAll();
        }
    }

    /**
     * Updates redirect tracking when Browser normalizes tracking parameters via a fresh loadUrl.
     *
     * @return {@code true} if allowed/unchanged (or no matching active request); {@code false} if
     *         blocked as unsafe or out-of-scope so callers skip {@code loadUrl(cleanedUrl)}.
     */
    public synchronized boolean onUrlNormalized(String tabId, String originalUrl, String cleanedUrl) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId) || !active.dispatchInitiated) {
            return true;
        }
        String target = cleanedUrl == null ? "" : cleanedUrl.trim();
        if (target.isEmpty() || sameWithoutFragment(originalUrl, target)) {
            return true;
        }
        if (active.requirePublicHttps && !PrivacyEngine.isPublicHttpsUrl(target)) {
            complete(active, Status.BLOCKED_UNSAFE, target, "Normalized URL is non-public or insecure: " + target);
            return false;
        }
        if (!active.isUrlInScope(target)) {
            complete(active, Status.BLOCKED_SCOPE, target, "Normalized URL left allowed scope: " + target);
            return false;
        }
        active.recordRedirect(target);
        if ((!active.priorUrl.isEmpty() && sameWithoutFragment(active.priorUrl, target))
                || active.matchesPriorInFlightUrl(target)) {
            active.isSameUrlReload = true;
            if (active.priorLoadMayBeInFlight) {
                active.ownershipAmbiguous = true;
                if (active.ambiguousDetail.isEmpty()) active.ambiguousDetail = AMBIGUOUS_SAME_URL_DETAIL;
            }
        }
        return true;
    }

    /** Reassigns the tabId for openNewTab once the new WebView instance is created (before loadUrl fires). */
    public synchronized void bindTab(long requestId, String tabId) {
        if (active != null && active.id == requestId && active.terminal == null) {
            ActiveRequest prev = active;
            ActiveRequest next = new ActiveRequest(
                prev.id,
                tabId == null ? "" : tabId,
                prev.expectedUrl,
                prev.priorUrl,
                prev.restrictDomains,
                prev.allowedDomains,
                prev.exactApprovedUrl,
                prev.requirePublicHttps,
                prev.priorLoadMayBeInFlight
            );
            next.isSameUrlReload = prev.isSameUrlReload;
            next.ownershipAmbiguous = prev.ownershipAmbiguous;
            next.ambiguousDetail = prev.ambiguousDetail;
            next.priorInFlightUrls.addAll(prev.priorInFlightUrls);
            next.dispatchInitiated = prev.dispatchInitiated;
            next.started = prev.started;
            next.startedUrl = prev.startedUrl;
            next.lastUrl = prev.lastUrl;
            next.latestRedirectUrl = prev.latestRedirectUrl;
            next.isRedirect = prev.isRedirect;
            next.sawMainFrameError = prev.sawMainFrameError;
            next.errorDetail = prev.errorDetail;
            next.sawProgressAfterStart = prev.sawProgressAfterStart;
            next.sawProgress100AfterStart = prev.sawProgress100AfterStart;
            next.lastProgressAfterStart = prev.lastProgressAfterStart;
            next.progress = prev.progress;
            next.redirects.addAll(prev.redirects);
            active = next;
            notifyAll();
        }
    }

    public synchronized boolean isActiveForTab(String tabId) {
        return active != null && active.terminal == null && active.matchesTab(tabId);
    }

    public synchronized boolean isActive() {
        return active != null && active.terminal == null;
    }

    public synchronized boolean isRedirectAllowed(String tabId, String url) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return true;
        if (!active.dispatchInitiated) return true;
        String target = url == null ? "" : url.trim();
        if (active.requirePublicHttps && !PrivacyEngine.isPublicHttpsUrl(target)) {
            complete(active, Status.BLOCKED_UNSAFE, target, "Blocked redirect to non-public or insecure URL: " + target);
            return false;
        }
        if (!active.isUrlInScope(target)) {
            String msg = !active.exactApprovedUrl.isEmpty()
                ? "Blocked redirect outside one-time approved destination: " + target
                : "Blocked redirect outside task domain scope: " + PrivacyEngine.hostOf(target);
            complete(active, Status.BLOCKED_SCOPE, target, msg);
            return false;
        }
        active.recordRedirect(target);
        return true;
    }

    public synchronized void onPageStarted(String tabId, String url) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated) return;
        String startUrl = url == null ? "" : url.trim();
        if (startUrl.isEmpty()) return;
        // Validate every started URL (covers server-side redirects that skipped shouldOverrideUrlLoading)
        if (active.requirePublicHttps && !PrivacyEngine.isPublicHttpsUrl(startUrl)) {
            complete(active, Status.BLOCKED_UNSAFE, startUrl, "Navigation started on non-public URL: " + startUrl);
            return;
        }
        if (!active.isUrlInScope(startUrl)) {
            String msg = !active.exactApprovedUrl.isEmpty()
                ? "Navigation redirected outside one-time approved destination: " + startUrl
                : "Navigation redirected outside task domain scope: " + PrivacyEngine.hostOf(startUrl);
            complete(active, Status.BLOCKED_SCOPE, startUrl, msg);
            return;
        }
        // If a repeated onPageStarted fires on a same-URL reload before finish,
        // require fresh post-start progress (<100%) again so an earlier finish cannot slip through.
        if (active.started && active.isSameUrlReload && sameWithoutFragment(active.startedUrl, startUrl)
                && !active.isRedirect) {
            active.sawProgressAfterStart = false;
            active.lastProgressAfterStart = -1;
        }
        active.started = true;
        active.startedUrl = startUrl;
        active.lastUrl = startUrl;
        if (active.priorLoadMayBeInFlight && active.expectedUrl.isEmpty()
                && ((!active.priorUrl.isEmpty() && sameWithoutFragment(active.priorUrl, startUrl))
                    || active.matchesPriorInFlightUrl(startUrl))) {
            active.isSameUrlReload = true;
            active.ownershipAmbiguous = true;
            if (active.ambiguousDetail.isEmpty()) active.ambiguousDetail = AMBIGUOUS_SAME_URL_DETAIL;
        }
        if (active.progress < 5) active.progress = 5;
        if (!active.expectedUrl.isEmpty() && !sameWithoutFragment(active.expectedUrl, startUrl)) {
            active.recordRedirect(startUrl);
            active.sawProgressAfterStart = false;
            active.lastProgressAfterStart = -1;
            active.sawProgress100AfterStart = false;
        } else if (!active.latestRedirectUrl.isEmpty() && !sameWithoutFragment(active.latestRedirectUrl, startUrl)) {
            // A fresh redirect start superseded an earlier hop
            active.recordRedirect(startUrl);
            active.sawProgressAfterStart = false;
            active.lastProgressAfterStart = -1;
            active.sawProgress100AfterStart = false;
        }
        notifyAll();
    }

    public synchronized void onProgress(String tabId, int progress) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated) return;
        if (progress < 0) return;
        int clamped = Math.min(100, progress);
        if (!active.started && clamped >= 100) {
            // Do not advance progress to 100 from a stale pre-start load
            return;
        }
        if (active.started) {
            if (clamped >= 100) {
                active.sawProgress100AfterStart = true;
                active.lastProgressAfterStart = 100;
            } else {
                if (active.isSameUrlReload && !active.isRedirect) {
                    if (active.sawProgress100AfterStart) {
                        active.ownershipAmbiguous = true;
                        if (active.ambiguousDetail.isEmpty()) {
                            active.ambiguousDetail = "Same-URL reload unverified: progress regressed after reaching 100%.";
                        }
                    } else if (active.lastProgressAfterStart >= 0 && clamped < active.lastProgressAfterStart) {
                        active.ownershipAmbiguous = true;
                        if (active.ambiguousDetail.isEmpty()) {
                            active.ambiguousDetail = "Same-URL reload unverified: progress regressed from "
                                + active.lastProgressAfterStart + "% to " + clamped + "% after page start.";
                        }
                    } else {
                        active.sawProgressAfterStart = true;
                    }
                } else {
                    active.sawProgressAfterStart = true;
                }
                active.lastProgressAfterStart = clamped;
            }
        }
        active.progress = Math.max(active.progress, clamped);
        notifyAll();
    }

    /** Same-document hash/history updates do NOT satisfy a full navigation to a new URL. */
    public synchronized void onSameDocumentUpdate(String tabId, String url) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated || !active.started || active.sawMainFrameError) return;
        if (active.isSameUrlReload || active.ownershipAmbiguous) return;
        String target = !active.latestRedirectUrl.isEmpty() ? active.latestRedirectUrl : active.expectedUrl;
        if (target.isEmpty() || !sameWithoutFragment(target, url)) {
            return;
        }
        if (active.progress >= 100) {
            finishIfValid(active, url);
        }
    }

    public synchronized void onError(String tabId, String url, String errorMessage) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated) return;
        String errUrl = url == null ? "" : url.trim();
        // Ignore late error callbacks for the prior page when a new page has already started
        if (!errUrl.isEmpty() && !active.priorUrl.isEmpty() && sameWithoutFragment(active.priorUrl, errUrl)
                && !active.startedUrl.isEmpty() && !sameWithoutFragment(active.startedUrl, errUrl)) {
            return;
        }
        // Ignore stale error callbacks from an earlier hop after a redirect target is active
        if (!errUrl.isEmpty() && !active.latestRedirectUrl.isEmpty()
                && !sameWithoutFragment(active.latestRedirectUrl, errUrl)
                && ((!active.expectedUrl.isEmpty() && sameWithoutFragment(active.expectedUrl, errUrl))
                    || active.hasRecordedRedirect(errUrl))) {
            return;
        }
        active.sawMainFrameError = true;
        active.errorDetail = errorMessage == null ? "unknown error" : errorMessage;
        complete(active, Status.FAILED, errUrl, "Navigation failed: " + active.errorDetail);
    }

    public synchronized void onPageFinished(String tabId, String url) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated) return;
        String finalUrl = url == null ? "" : url.trim();
        if (finalUrl.isEmpty()) return;

        // If a redirect target has been recorded (distinct from expectedUrl), reject stale finish
        // callbacks for the original URL or any earlier hop.
        if (!active.latestRedirectUrl.isEmpty() && !sameWithoutFragment(active.latestRedirectUrl, finalUrl)) {
            return;
        }

        if (!active.started) {
            // Same-URL reload MUST observe fresh onPageStarted before any finish can be trusted.
            if (active.isSameUrlReload) {
                if (active.ownershipAmbiguous && !active.expectedUrl.isEmpty()
                        && (sameWithoutFragment(active.expectedUrl, finalUrl)
                            || (!active.latestRedirectUrl.isEmpty() && sameWithoutFragment(active.latestRedirectUrl, finalUrl)))) {
                    active.lastUrl = finalUrl;
                    finishIfValid(active, finalUrl);
                }
                return;
            }
            boolean matchesExpected = !active.expectedUrl.isEmpty() && sameWithoutFragment(active.expectedUrl, finalUrl);
            boolean matchesRedirect = !active.latestRedirectUrl.isEmpty() && sameWithoutFragment(active.latestRedirectUrl, finalUrl);
            boolean matchesPrior = !active.priorUrl.isEmpty() && sameWithoutFragment(active.priorUrl, finalUrl);
            // Ignore stale finish callbacks arriving BEFORE the new request starts
            if (matchesPrior && !matchesRedirect) return;
            if (!matchesExpected && !matchesRedirect) return;
        } else {
            if (active.sawMainFrameError) {
                complete(active, Status.FAILED, finalUrl,
                    "Navigation failed: " + (active.errorDetail.isEmpty() ? "main-frame load error" : active.errorDetail));
                return;
            }
            boolean matchesStarted = !active.startedUrl.isEmpty() && sameWithoutFragment(active.startedUrl, finalUrl);
            boolean matchesExpected = !active.expectedUrl.isEmpty() && sameWithoutFragment(active.expectedUrl, finalUrl);
            boolean matchesRedirect = !active.latestRedirectUrl.isEmpty() && sameWithoutFragment(active.latestRedirectUrl, finalUrl);
            // Ignore stale finish callback for an older page on the same tab after new load already started
            if (!matchesStarted && !matchesExpected && !matchesRedirect) {
                return;
            }
            if (active.ownershipAmbiguous) {
                active.lastUrl = finalUrl;
                finishIfValid(active, finalUrl);
                return;
            }
            if (active.isSameUrlReload) {
                if (!active.sawProgressAfterStart) return;
                String requiredTarget = !active.latestRedirectUrl.isEmpty()
                    ? active.latestRedirectUrl : active.expectedUrl;
                if (!requiredTarget.isEmpty() && !sameWithoutFragment(requiredTarget, finalUrl)) {
                    return;
                }
            }
        }

        active.progress = 100;
        active.lastUrl = finalUrl;
        finishIfValid(active, finalUrl);
    }

    private void finishIfValid(ActiveRequest req, String finalUrl) {
        if (req.requirePublicHttps && !PrivacyEngine.isPublicHttpsUrl(finalUrl)) {
            complete(req, Status.BLOCKED_UNSAFE, finalUrl, "Navigation landed on non-public or insecure URL: " + finalUrl);
            return;
        }
        if (!req.isUrlInScope(finalUrl)) {
            String msg = !req.exactApprovedUrl.isEmpty()
                ? "Navigation landed outside one-time approved destination: " + finalUrl
                : "Navigation landed outside task domain scope: " + PrivacyEngine.hostOf(finalUrl);
            complete(req, Status.BLOCKED_SCOPE, finalUrl, msg);
            return;
        }
        // Re-verify entire recorded redirect chain before reporting success
        for (String hop : req.redirects) {
            if (req.requirePublicHttps && !PrivacyEngine.isPublicHttpsUrl(hop)) {
                complete(req, Status.BLOCKED_UNSAFE, hop, "Redirect chain contained non-public URL: " + hop);
                return;
            }
            if (!req.isUrlInScope(hop)) {
                complete(req, Status.BLOCKED_SCOPE, hop, "Redirect chain left allowed scope: " + hop);
                return;
            }
        }
        if (req.ownershipAmbiguous) {
            complete(req, Status.PARTIAL_UNVERIFIED, finalUrl,
                req.ambiguousDetail.isEmpty() ? AMBIGUOUS_SAME_URL_DETAIL : req.ambiguousDetail);
            return;
        }
        boolean redirected = req.isRedirect
            || !req.redirects.isEmpty()
            || (!req.expectedUrl.isEmpty() && !sameWithoutFragment(req.expectedUrl, finalUrl));
        complete(req, redirected ? Status.REDIRECTED_OK : Status.SUCCESS, finalUrl, "");
    }

    public synchronized void fail(long requestId, String url, String reason) {
        if (active != null && active.id == requestId && active.terminal == null) {
            complete(active, Status.FAILED, url, reason == null ? "Navigation failed." : reason);
        }
    }

    public synchronized void pauseForSafetyGate(long requestId, String url, String reason) {
        if (active != null && active.id == requestId && active.terminal == null) {
            complete(active, Status.PAUSED_SAFETY_GATE, url,
                reason == null ? "Link Safety Gate paused navigation for user review." : reason);
        }
    }

    public synchronized void cancel(long requestId) {
        if (active != null && active.id == requestId && active.terminal == null) {
            complete(active, Status.CANCELLED, "", "Navigation cancelled.");
        }
    }

    public synchronized void finishAndClear(long requestId) {
        if (active != null && active.id == requestId) {
            active = null;
            notifyAll();
        }
    }

    public synchronized Outcome await(long requestId, long timeoutMs, AgentCancellationToken token) {
        long clamped = Math.max(100L, Math.min(timeoutMs, 25_000L));
        long deadline = System.currentTimeMillis() + clamped;
        Runnable wake = () -> {
            synchronized (NavigationTracker.this) {
                if (active != null && active.id == requestId && active.terminal == null) {
                    complete(active, Status.CANCELLED, "", "Navigation wait cancelled.");
                }
                NavigationTracker.this.notifyAll();
            }
        };
        if (token != null) token.onCancel(wake);
        try {
            while (true) {
                if (active == null || active.id != requestId) {
                    return new Outcome(requestId, "", Status.CANCELLED, "", "Navigation superseded.", Collections.emptyList());
                }
                if (active.terminal != null) {
                    return active.terminal;
                }
                if (token != null && token.isCancelled()) {
                    complete(active, Status.CANCELLED, "", "Navigation wait cancelled.");
                    return active.terminal;
                }
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    if (active.ownershipAmbiguous) {
                        complete(active, Status.PARTIAL_UNVERIFIED, "",
                            active.ambiguousDetail.isEmpty() ? AMBIGUOUS_SAME_URL_DETAIL : active.ambiguousDetail);
                        return active.terminal;
                    }
                    boolean hasPartial = active.progress >= 25 || active.started || !active.latestRedirectUrl.isEmpty();
                    Status end = hasPartial ? Status.PARTIAL_UNVERIFIED : Status.TIMED_OUT;
                    String msg;
                    if (end == Status.PARTIAL_UNVERIFIED && active.isSameUrlReload && !active.sawProgressAfterStart) {
                        msg = "Same-URL reload unverified: missing fresh progress (<100%) after page start before timeout.";
                    } else if (end == Status.PARTIAL_UNVERIFIED) {
                        msg = "Page load incomplete or unverified (reached " + active.progress + "%) before timeout; cannot confirm target loaded.";
                    } else {
                        msg = "Page load timed out after " + clamped + "ms.";
                    }
                    complete(active, end, "", msg);
                    return active.terminal;
                }
                try {
                    wait(Math.min(remaining, 250L));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    complete(active, Status.CANCELLED, "", "Navigation wait interrupted.");
                    return active.terminal;
                }
            }
        } finally {
            if (token != null) token.removeCancelListener(wake);
        }
    }

    /**
     * Fails an active navigation on {@code onReceivedSslError} ONLY when {@code errorUrl}
     * matches the active expected, redirect, or started URL, because Android WebView does not
     * expose {@code isForMainFrame()} on {@code onReceivedSslError}.
     */
    public synchronized void onMainFrameSslError(String tabId, String errorUrl, String errorMessage) {
        if (active == null || active.terminal != null || !active.matchesTab(tabId)) return;
        if (!active.dispatchInitiated) return;
        String errUrl = errorUrl == null ? "" : errorUrl.trim();
        if (errUrl.isEmpty()) return;
        boolean matchesTarget = (!active.latestRedirectUrl.isEmpty() && sameWithoutFragment(active.latestRedirectUrl, errUrl))
            || (!active.startedUrl.isEmpty() && sameWithoutFragment(active.startedUrl, errUrl))
            || (!active.expectedUrl.isEmpty() && sameWithoutFragment(active.expectedUrl, errUrl));
        if (!matchesTarget) return;
        active.sawMainFrameError = true;
        active.errorDetail = errorMessage == null ? "SSL certificate error" : errorMessage;
        complete(active, Status.FAILED, errUrl, "Navigation blocked: " + active.errorDetail);
    }

    private void complete(ActiveRequest req, Status status, String finalUrl, String detail) {
        req.terminal = new Outcome(req.id, req.tabId, status, finalUrl, detail, req.redirects, req.ownershipAmbiguous);
        notifyAll();
    }

    static boolean sameWithoutFragment(String a, String b) {
        if (a == null || b == null) return false;
        String na = canonicalNoFragment(a);
        String nb = canonicalNoFragment(b);
        return !na.isEmpty() && na.equals(nb);
    }

    private static String canonicalNoFragment(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) return "";
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        try {
            URI u = URI.create(s);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            int port = u.getPort();
            String portPart = (port == -1 || ("https".equals(scheme) && port == 443) || ("http".equals(scheme) && port == 80))
                ? "" : (":" + port);
            String path = u.getRawPath() == null ? "" : u.getRawPath();
            if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            String query = u.getRawQuery() == null ? "" : ("?" + u.getRawQuery());
            if (scheme.isEmpty() || host.isEmpty()) return fallbackStrip(s);
            return scheme + "://" + host + portPart + path + query;
        } catch (IllegalArgumentException e) {
            return fallbackStrip(s);
        }
    }

    private static String fallbackStrip(String s) {
        String out = s;
        if (out.endsWith("/")) out = out.substring(0, out.length() - 1);
        return out.toLowerCase(Locale.ROOT);
    }

    private static Set<String> normalizeDomains(Set<String> input) {
        if (input == null || input.isEmpty()) return Collections.emptySet();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String d : input) {
            if (d == null) continue;
            String t = d.trim().toLowerCase(Locale.ROOT);
            if ("scope-disjoint.invalid".equals(t)) {
                out.add(t);
            } else {
                String norm = PermissionGateway.normalizeAndValidateDomain(t);
                if (norm != null) out.add(norm);
            }
        }
        return out;
    }
}
