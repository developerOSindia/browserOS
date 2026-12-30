package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

public class JSONObject {
    private final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() {}

    public JSONObject(String source) throws JSONException {
        Object parsed = new JsonParser(source).parse();
        if (!(parsed instanceof JSONObject)) throw new JSONException("Invalid JSON object");
        map.putAll(((JSONObject) parsed).map);
    }

    public JSONObject put(String key, Object value) throws JSONException {
        map.put(key, value);
        return this;
    }

    public JSONObject put(String key, int value) throws JSONException {
        map.put(key, value);
        return this;
    }

    public JSONObject optJSONObject(String key) {
        Object val = map.get(key);
        return val instanceof JSONObject ? (JSONObject) val : null;
    }

    public JSONArray optJSONArray(String key) {
        Object val = map.get(key);
        return val instanceof JSONArray ? (JSONArray) val : null;
    }

    public String optString(String key, String fallback) {
        Object value = map.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    public boolean optBoolean(String key, boolean fallback) {
        Object value = map.get(key);
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    public int optInt(String key, int fallback) {
        Object value = map.get(key);
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    public long optLong(String key, long fallback) {
        Object value = map.get(key);
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number || v instanceof Boolean || v instanceof JSONObject || v instanceof JSONArray) sb.append(v);
            else sb.append('"').append(String.valueOf(v).replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }
}
