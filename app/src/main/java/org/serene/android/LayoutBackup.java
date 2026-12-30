package org.serene.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class LayoutBackup {
    static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int VERSION = 1;
    private static final Map<String, Integer> CHOICES = Map.of(
            "theme", 2, "workspaceSidebar", 2, "columns", 2, "toolbar", 1, BrowserPreferences.SIDEBAR_TOOLBAR, 1,
            "websiteTheme", 2, "textSize", 5, "startup", 1);
    private static final Map<String, Boolean> SWITCHES = Map.of(
            "fullUrl", false, "zoom", false, "backgroundAudio", true, "folderLongPress", true);

    record Import(WorkspaceStore layout, JSONObject settings, HardwareShortcuts hardware) {
        void applySettings(BrowserPreferences prefs) throws JSONException {
            for (String key : CHOICES.keySet()) prefs.choose(key, settings.getInt(key));
            for (String key : SWITCHES.keySet()) prefs.enable(key, settings.getBoolean(key));
            for (var provider : PinIntegrations.Provider.values())
                prefs.enable(provider.pref, settings.optBoolean(provider.pref, false));
            prefs.choose("readerSize", settings.getInt("readerSize"));
            prefs.enable("readerDark", settings.getBoolean("readerDark"));
            prefs.saveHardwareShortcuts(hardware);
            JSONObject appearance = settings.getJSONObject("spaceAppearance");
            for (var space : layout.spaces) {
                var options = appearance.getJSONObject(space.id);
                prefs.choose("palette." + space.id, options.getInt("palette"));
                prefs.choose("texture." + space.id, options.getInt("texture"));
            }
        }
    }

    private LayoutBackup() {}

    static byte[] export(WorkspaceStore store, BrowserPreferences prefs, HardwareShortcuts hardware, boolean dark)
            throws JSONException, IOException {
        JSONObject settings = new JSONObject();
        for (String key : CHOICES.keySet()) settings.put(key, prefs.choice(key));
        for (var entry : SWITCHES.entrySet()) settings.put(entry.getKey(), prefs.enabled(entry.getKey(), entry.getValue()));
        // Older version 1 readers require both legacy art fields.
        settings.put("art", false);
        for (var provider : PinIntegrations.Provider.values())
            settings.put(provider.pref, prefs.enabled(provider.pref, false));
        settings.put("readerSize", prefs.choice("readerSize")).put("readerDark", prefs.enabled("readerDark", dark))
                .put("hardware", new JSONObject(hardware.write()));
        JSONObject appearance = new JSONObject();
        for (var space : store.spaces) {
            appearance.put(space.id, new JSONObject().put("palette", prefs.choice("palette." + space.id))
                    .put("texture", prefs.choice("texture." + space.id))
                    .put("art", false));
        }
        settings.put("spaceAppearance", appearance);
        JSONObject data = new JSONObject().put("version", VERSION).put("layout", store.backupLayout())
                .put("settings", settings);
        byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Backup is larger than 16 MB");
        return bytes;
    }

    static Import read(InputStream input) throws IOException, JSONException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (bytes.size() + count > MAX_BYTES) throw new IOException("Backup is larger than 16 MB");
            bytes.write(buffer, 0, count);
        }
        JSONObject data = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        if (data.getInt("version") != VERSION) throw new IOException("Unsupported backup version");
        JSONObject settings = data.getJSONObject("settings");
        if (!settings.has(BrowserPreferences.SIDEBAR_TOOLBAR)) settings.put(BrowserPreferences.SIDEBAR_TOOLBAR, 0);
        for (var entry : CHOICES.entrySet()) {
            int value = settings.getInt(entry.getKey());
            if (value < 0 || value > entry.getValue()) throw new JSONException("Invalid browser setting");
        }
        if (!settings.has("folderLongPress")) settings.put("folderLongPress", true);
        for (String key : SWITCHES.keySet()) settings.getBoolean(key);
        for (var provider : PinIntegrations.Provider.values())
            if (settings.has(provider.pref)) settings.getBoolean(provider.pref);
        int readerSize = settings.getInt("readerSize");
        if (readerSize < -2 || readerSize > 4) throw new JSONException("Invalid reader text size");
        settings.getBoolean("readerDark");
        HardwareShortcuts hardware = new HardwareShortcuts();
        JSONObject mappings = settings.getJSONObject("hardware");
        hardware.read(mappings.toString());
        if (new JSONObject(hardware.write()).length() != mappings.length())
            throw new JSONException("Invalid hardware shortcuts");
        WorkspaceStore layout = WorkspaceStore.readBackupLayout(data.getJSONObject("layout"));
        JSONObject appearance = settings.getJSONObject("spaceAppearance");
        for (var space : layout.spaces) {
            JSONObject options = appearance.getJSONObject(space.id);
            int palette = options.getInt("palette"), texture = options.getInt("texture");
            if (palette < 0 || palette > SereneChrome.COLORS.length || texture < 0 || texture > 5)
                throw new JSONException("Invalid Space appearance");
        }
        return new Import(layout, settings, hardware);
    }
}
