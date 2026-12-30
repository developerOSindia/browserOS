package in.devos.browser.extensions.runtime;

import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.permissions.ExtensionPermissionManager;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.sandbox.ExtensionSandbox;
import java.util.*;

/**
 * Evaluates active declarative extensions for a given page URL and privacy mode.
 * Returns sanitized CSS payloads ready for safe <style> injection.
 */
public final class ExtensionRuntime {
    public static final class StyleInjection {
        public final String extensionId;
        public final String css;

        public StyleInjection(String extensionId, String css) {
            this.extensionId = extensionId;
            this.css = css;
        }
    }

    private final ExtensionRegistry registry;
    private final ExtensionPermissionManager permissions;

    public ExtensionRuntime(ExtensionRegistry registry, ExtensionPermissionManager permissions) {
        this.registry = registry;
        this.permissions = permissions;
    }

    public List<StyleInjection> stylesForPage(String url, boolean isPrivate) {
        List<StyleInjection> out = new ArrayList<>();
        for (ExtensionRegistry.Record rec : registry.all()) {
            if (!rec.enabled) continue;
            if (!permissions.isAllowedOnUrl(rec.manifest, url, isPrivate)) continue;
            for (ExtensionManifest.ContentStyle style : rec.manifest.contentStyles) {
                boolean matched = false;
                for (String pattern : style.matches) {
                    if (ExtensionSandbox.matchesUrl(pattern, url)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) continue;
                StringBuilder css = new StringBuilder();
                for (String cssPath : style.cssFiles) {
                    String content = rec.cssByPath.get(cssPath);
                    if (content != null && !content.isEmpty()) {
                        css.append(ExtensionSandbox.sanitizeCss(content)).append('\n');
                    }
                }
                if (css.length() > 0) {
                    out.add(new StyleInjection(rec.manifest.id, css.toString().trim()));
                }
            }
        }
        return out;
    }
}
