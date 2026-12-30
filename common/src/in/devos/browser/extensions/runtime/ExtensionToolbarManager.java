package in.devos.browser.extensions.runtime;

import in.devos.browser.extensions.registry.ExtensionRegistry;
import java.util.*;

/**
 * Exposes pinned extension shortcuts and active-site badge counts without crowding the toolbar.
 */
public final class ExtensionToolbarManager {
    private final ExtensionRegistry registry;
    private final ExtensionRuntime runtime;

    public ExtensionToolbarManager(ExtensionRegistry registry, ExtensionRuntime runtime) {
        this.registry = registry;
        this.runtime = runtime;
    }

    public List<ExtensionRegistry.Record> pinnedExtensions() {
        List<ExtensionRegistry.Record> out = new ArrayList<>();
        for (ExtensionRegistry.Record r : registry.all()) {
            if (r.enabled && r.pinned) out.add(r);
        }
        return out;
    }

    public int activeStyleCount(String url, boolean isPrivate) {
        return runtime.stylesForPage(url, isPrivate).size();
    }
}
