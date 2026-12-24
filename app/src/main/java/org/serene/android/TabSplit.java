package org.serene.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.UUID;

record TabSplit(String id, String first, String second, String grid, float ratio) {
    TabSplit {
        ratio = Float.isFinite(ratio) ? Math.max(.25f, Math.min(.75f, ratio)) : .5f;
    }

    TabSplit(String first, String second, String grid) {
        this(UUID.randomUUID().toString(), first, second, grid, .5f);
    }

    boolean contains(String tab) {
        return first.equals(tab) || second.equals(tab);
    }

    boolean stacked() {
        return "hsep".equals(grid);
    }

    TabSplit resize(float fraction) {
        return new TabSplit(id, first, second, grid, fraction);
    }

    TabSplit orient(String layout) {
        return new TabSplit(id, first, second, layout, ratio);
    }

    static void pair(ArrayList<TabSplit> splits, String first, String second, String grid) {
        TabSplit previous = splits.stream().filter(split -> split.contains(first) && split.contains(second))
                .findFirst().orElse(null);
        splits.removeIf(split -> split.contains(first) || split.contains(second));
        if (previous == null) splits.add(new TabSplit(first, second, grid));
        else splits.add(new TabSplit(previous.id(), first, second, grid,
                previous.first().equals(first) ? previous.ratio() : 1f - previous.ratio()));
    }

    static boolean supported(String grid) {
        return "grid".equals(grid) || "vsep".equals(grid) || "hsep".equals(grid);
    }

    static void read(JSONArray array, ArrayList<TabSplit> splits) {
        for (int i = 0; array != null && i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id"), first = item.optString("first"), second = item.optString("second");
            String grid = item.optString("grid");
            if (id.isEmpty() || first.isEmpty() || second.isEmpty() || first.equals(second) || !supported(grid)
                    || splits.stream().anyMatch(split -> split.id.equals(id) || split.contains(first)
                            || split.contains(second))) continue;
            splits.add(new TabSplit(id, first, second, grid, (float) item.optDouble("ratio", .5)));
        }
    }

    static JSONArray write(Iterable<TabSplit> splits) throws JSONException {
        JSONArray array = new JSONArray();
        for (TabSplit split : splits) array.put(new JSONObject().put("id", split.id)
                .put("first", split.first).put("second", split.second).put("grid", split.grid).put("ratio", split.ratio));
        return array;
    }
}
