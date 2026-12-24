package org.serene.android;

import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Edits the Zen theme fields Android exposes while retaining the other desktop settings. */
final class SpaceTheme {
    static void apply(WorkspaceStore.Space space, int[] colors, SpaceTexture texture) {
        try {
            JSONObject theme = space.theme == null ? new JSONObject() : new JSONObject(space.theme.toString());
            if (colors != null) {
                JSONArray stops = new JSONArray();
                for (int color : colors) {
                    int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
                    stops.put(new JSONObject().put("c", new JSONArray().put(r).put(g).put(b))
                            .put("isCustom", false).put("isPrimary", stops.length() == 0)
                            .put("algorithm", "").put("type", "explicit-lightness")
                            .put("lightness", Math.round(Math.max(r, Math.max(g, b)) * 100f / 255)));
                }
                theme.put("gradientColors", stops);
            }
            if (texture != null) theme.put("textureType", texture.type()).put("texture", texture.strength());
            space.theme = theme;
            if (colors != null) space.gradient = colors;
            if (texture != null) space.texture = texture;
            space.starter = false;
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not encode Space theme", invalid);
        }
    }

    static JSONObject complete(JSONObject theme) throws JSONException {
        JSONObject data = new JSONObject(theme.toString());
        if (!data.has("type")) data.put("type", "gradient");
        if (!data.has("gradientColors")) data.put("gradientColors", new JSONArray());
        if (!data.has("opacity")) data.put("opacity", .5);
        if (!data.has("texture")) data.put("texture", 0);
        if (!data.has("textureType")) data.put("textureType", "grain");
        return data;
    }

    private SpaceTheme() {}
}
