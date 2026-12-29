package in.devos.browser.agent;

/**
 * Explicit opt-in extension point for accessibility-tree or visual page observation
 * when Android WebView DOM inspection cannot see content (for example canvas/WebGL apps,
 * embedded PDF viewers, cross-origin iframes, or closed shadow roots).
 *
 * Implementations MUST:
 * - Never request unrestricted system AccessibilityService automation or screen capture without consent.
 * - Never read password fields, OTP inputs, cookies, or hidden secrets.
 * - Return bounded, untrusted observations preserving observationId and page URL bindings.
 */
public interface PageObserverExtension {
    String id();

    boolean supports(PageObservation baseObservation);

    PageObservation augment(PageObservation baseObservation);
}
