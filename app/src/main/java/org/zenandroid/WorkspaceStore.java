package org.zenandroid;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.UUID;

final class WorkspaceStore {
    record Container(String id, String name) {}
    record Shortcut(String title, String url, String containerId) {}

    static final class Space {
        final String id;
        String name;
        String containerId;
        int color;
        final ArrayList<Shortcut> essentials = new ArrayList<>();
        final ArrayList<Shortcut> pins = new ArrayList<>();

        Space(String name, String containerId, int color) {
            this(UUID.randomUUID().toString(), name, containerId, color);
        }

        private Space(String id, String name, String containerId, int color) {
            this.id = id;
            this.name = name;
            this.containerId = containerId;
            this.color = color;
        }
    }

    final ArrayList<Container> containers = new ArrayList<>();
    final ArrayList<Space> spaces = new ArrayList<>();
    Space active;
    private final SharedPreferences preferences;

    WorkspaceStore(SharedPreferences preferences) {
        this.preferences = preferences;
        restore();
    }

    String containerName(String id) {
        for (Container container : containers) {
            if (container.id().equals(id)) return container.name();
        }
        return "Default";
    }

    private void restore() {
        try {
            JSONObject data = new JSONObject(preferences.getString("layout", "{}"));
            JSONArray savedContainers = data.optJSONArray("containers");
            for (int i = 0; savedContainers != null && i < savedContainers.length(); i++) {
                JSONObject item = savedContainers.getJSONObject(i);
                containers.add(new Container(item.getString("id"), item.getString("name")));
            }
            JSONArray savedSpaces = data.optJSONArray("spaces");
            for (int i = 0; savedSpaces != null && i < savedSpaces.length(); i++) {
                JSONObject item = savedSpaces.getJSONObject(i);
                Space space = new Space(item.optString("id", UUID.randomUUID().toString()),
                        item.getString("name"), item.getString("container"),
                        item.optInt("color", i % ZenChrome.COLORS.length));
                loadShortcuts(space.essentials, item.optJSONArray("essentials"));
                loadShortcuts(space.pins, item.optJSONArray("pins"));
                spaces.add(space);
            }
            if (!spaces.isEmpty() && !containers.isEmpty()) {
                active = spaces.get(Math.max(0, Math.min(spaces.size() - 1, data.optInt("active"))));
                return;
            }
        } catch (JSONException invalidLayout) {
            android.util.Log.w("ZenAndroid", "Could not read local Spaces", invalidLayout);
        }
        containers.clear();
        spaces.clear();
        containers.add(new Container("personal", "Personal"));
        containers.add(new Container("work", "Work"));
        spaces.add(new Space("Personal", "personal", 0));
        spaces.add(new Space("Work", "work", 1));
        active = spaces.get(0);
    }

    private void loadShortcuts(ArrayList<Shortcut> destination, JSONArray source) throws JSONException {
        for (int i = 0; source != null && i < source.length(); i++) {
            JSONObject item = source.getJSONObject(i);
            destination.add(new Shortcut(item.getString("title"), item.getString("url"),
                    item.getString("container")));
        }
    }

    void save() {
        try {
            JSONArray savedContainers = new JSONArray();
            for (Container container : containers) {
                savedContainers.put(new JSONObject().put("id", container.id()).put("name", container.name()));
            }
            JSONArray savedSpaces = new JSONArray();
            for (Space space : spaces) {
                savedSpaces.put(new JSONObject().put("id", space.id).put("name", space.name)
                        .put("container", space.containerId).put("color", space.color)
                        .put("essentials", saveShortcuts(space.essentials))
                        .put("pins", saveShortcuts(space.pins)));
            }
            preferences.edit().putString("layout", new JSONObject().put("containers", savedContainers)
                    .put("spaces", savedSpaces).put("active", spaces.indexOf(active)).toString()).apply();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not encode local Spaces", failure);
        }
    }

    private JSONArray saveShortcuts(ArrayList<Shortcut> shortcuts) throws JSONException {
        JSONArray result = new JSONArray();
        for (Shortcut item : shortcuts) {
            result.put(new JSONObject().put("title", item.title())
                    .put("url", item.url()).put("container", item.containerId()));
        }
        return result;
    }
}
