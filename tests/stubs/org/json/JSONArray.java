package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    private final List<Object> items = new ArrayList<>();

    public JSONArray() {}

    public int length() {
        return items.size();
    }

    public JSONArray put(Object value) {
        items.add(value);
        return this;
    }

    @Override
    public String toString() {
        return items.toString();
    }
}
