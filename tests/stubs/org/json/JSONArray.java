package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    private final List<Object> items = new ArrayList<>();

    public JSONArray() {}

    public int length() {
        return items.size();
    }

    public JSONObject optJSONObject(int index) {
        if (index < 0 || index >= items.size()) return null;
        Object value = items.get(index);
        return value instanceof JSONObject ? (JSONObject) value : null;
    }

    public JSONArray put(Object value) {
        items.add(value);
        return this;
    }

    @Override
    public String toString() {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) out.append(',');
            Object item = items.get(i);
            if (item instanceof String) out.append('"').append(((String) item).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            else out.append(item);
        }
        return out.append(']').toString();
    }
}
