package org.zenandroid;

import static org.zenandroid.ZenChrome.*;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Draft editor. Dismissing its sheet leaves the Space and its sync record untouched. */
final class SpaceThemeEditor {
    record Edits(int[] colors, SpaceTexture texture, boolean clearOverrides) {}

    private static final String[] TEXTURES = {"none", "grain", "sand", "denim", "tweed"};
    private static final String[] TEXTURE_NAMES = {"None", "Grain", "Sand", "Denim", "Tweed"};
    private static final int MAX_NEW_COLORS = 3;

    private final ZenChrome ui;
    private final View preview;
    private final LinearLayout stops;
    private final View add;
    private final View remove;
    private final SeekBar hue;
    private final SeekBar saturation;
    private final SeekBar brightness;
    private final SeekBar strength;
    private final TextView save;
    private final TextView[] textures = new TextView[TEXTURES.length];
    private final ArrayList<Integer> colors = new ArrayList<>();
    private final int[] initialColors;
    private final SpaceTexture initialTexture;
    private final int spacePalette;
    private final float[] hsv = new float[3];
    private int selected;
    private int palette;
    private String textureType;
    private float textureStrength;
    private boolean clearOverrides;
    private boolean colorsEdited;
    private boolean textureEdited;
    private SpaceTexture paintedTexture;
    private Paint texturePaint;

    SpaceThemeEditor(ZenSheet sheet, int palette, int[] colors, SpaceTexture texture, WorkspaceStore.Space space,
                     boolean hasOverrides, Consumer<Edits> onSave) {
        ui = sheet.ui;
        this.palette = palette;
        spacePalette = space.color;
        initialColors = colors.clone();
        initialTexture = texture;
        replaceColors(colors);
        textureType = texture.type();
        textureStrength = texture.strength();

        LinearLayout body = sheet.body;
        preview = new View(body.getContext());
        clip(preview, 14);
        body.addView(preview, new LinearLayout.LayoutParams(-1, ui.dp(82)));

        body.addView(heading("Gradient colors"));
        LinearLayout row = ui.row();
        HorizontalScrollView swatches = new HorizontalScrollView(body.getContext());
        swatches.setHorizontalScrollBarEnabled(false);
        stops = ui.row();
        swatches.addView(stops);
        row.addView(swatches, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        add = ui.icon(R.drawable.ic_plus, TEXT, "Add color", this::addColor);
        remove = ui.icon(R.drawable.ic_close, TEXT, "Remove selected color", this::removeColor);
        row.addView(add, ui.dp(48), ui.dp(48));
        row.addView(remove, ui.dp(48), ui.dp(48));
        body.addView(row);
        hue = slider(body, "Hue", 359, sheet.accent, value -> changeColor(0, value));
        int[] spectrum = {Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED};
        GradientDrawable track = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, spectrum);
        track.setCornerRadius(ui.dp(3));
        LayerDrawable hueTrack = new LayerDrawable(new Drawable[]{track});
        hueTrack.setLayerHeight(0, ui.dp(5));
        hueTrack.setLayerGravity(0, Gravity.FILL_HORIZONTAL | Gravity.CENTER_VERTICAL);
        hue.setProgressTintList(null);
        hue.setProgressDrawable(hueTrack);
        saturation = slider(body, "Saturation", 100, sheet.accent, value -> changeColor(1, value / 100f));
        brightness = slider(body, "Brightness", 100, sheet.accent, value -> changeColor(2, value / 100f));

        body.addView(heading("Texture"));
        LinearLayout samples = ui.row();
        for (int i = 0; i < TEXTURES.length; i++) {
            String type = TEXTURES[i];
            LinearLayout tile = ui.column();
            tile.setGravity(Gravity.CENTER);
            View swatch = new View(body.getContext());
            swatch.setBackground(new SpaceBackdrop(palette, colors, ui.light, false,
                    new SpaceTexture(type, .9f).paint(body.getResources())));
            clip(swatch, 8);
            tile.addView(swatch, new LinearLayout.LayoutParams(-1, ui.dp(24)));
            TextView label = ui.text(TEXTURE_NAMES[i], 12, TEXT);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, ui.dp(5), 0, 0);
            tile.addView(label);
            textures[i] = label;
            tile.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
            tile.setContentDescription(TEXTURE_NAMES[i] + " texture");
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ui.action(tile, TILE, 10, () -> chooseTexture(type));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ui.dp(62), 1);
            if (i > 0) size.setMarginStart(ui.dp(4));
            samples.addView(tile, size);
        }
        body.addView(samples);
        strength = slider(body, "Strength", 100, sheet.accent, value -> {
            textureStrength = value / 100f;
            textureEdited = true;
            refresh();
        });

        if (hasOverrides) {
            TextView reset = button("Use saved Space theme", TILE, () -> {
                clearOverrides = true;
                colorsEdited = textureEdited = false;
                this.palette = spacePalette;
                replaceColors(space.gradient);
                textureType = space.texture.type();
                textureStrength = space.texture.strength();
                rebuildStops();
                loadColor();
                refreshTextureSelection();
                refresh();
            });
            body.addView(reset, -1, ui.dp(48));
        }
        save = button("Save theme", SELECTED, () -> {
            Edits edits = new Edits(colorsChanged() ? gradient() : null,
                    textureChanged() ? texture() : null, clearOverrides);
            sheet.dismiss();
            onSave.accept(edits);
        });
        body.addView(save, -1, ui.dp(48));
        rebuildStops();
        loadColor();
        refreshTextureSelection();
        refresh();
    }

    private TextView heading(String label) {
        TextView title = ui.title(label, 14);
        title.setPadding(0, ui.dp(14), 0, ui.dp(5));
        return title;
    }

    private TextView button(String title, int background, Runnable action) {
        TextView button = ui.title(title, 14);
        button.setGravity(Gravity.CENTER);
        ui.action(button, background, 14, action);
        return button;
    }

    private SeekBar slider(LinearLayout body, String label, int max, int tint, IntConsumer changed) {
        LinearLayout row = ui.row();
        TextView title = ui.text(label, 13, MUTED);
        title.setMinWidth(ui.dp(76));
        row.addView(title);
        SeekBar slider = new SeekBar(body.getContext());
        slider.setMax(max);
        slider.setKeyProgressIncrement(max == 359 ? 5 : 1);
        slider.setContentDescription(label);
        slider.setThumbTintList(ColorStateList.valueOf(tint));
        slider.setProgressTintList(ColorStateList.valueOf(tint));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) changed.accept(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        row.addView(slider, new LinearLayout.LayoutParams(0, -1, 1));
        body.addView(row, -1, ui.dp(42));
        return slider;
    }

    private void replaceColors(int[] source) {
        colors.clear();
        for (int color : source) colors.add(color);
        selected = 0;
    }

    private void rebuildStops() {
        stops.removeAllViews();
        for (int i = 0; i < Math.max(1, colors.size()); i++) {
            int index = i;
            TextView swatch = ui.title("", 13);
            swatch.setGravity(Gravity.CENTER);
            ui.action(swatch, TILE, 18, () -> {
                selected = index;
                loadColor();
                refreshStops();
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(46), ui.dp(42));
            size.setMarginEnd(ui.dp(4));
            stops.addView(swatch, size);
        }
    }

    private void refreshStops() {
        for (int i = 0; i < stops.getChildCount(); i++) {
            TextView swatch = (TextView) stops.getChildAt(i);
            int color = colors.isEmpty() ? COLORS[palette] : colors.get(i);
            boolean active = selected == i;
            GradientDrawable fill = (GradientDrawable) ui.surface(color, 18);
            fill.setStroke(ui.dp(active ? 2 : 1), active ? ui.resolve(TEXT) : ui.resolve(LINE));
            swatch.setBackground(fill);
            swatch.setSelected(active);
            swatch.setText(active ? "✓" : "");
            swatch.setTextColor(Color.luminance(color) > .3f ? 0xff161124 : Color.WHITE);
            swatch.setContentDescription(colors.isEmpty() ? "Default color"
                    : String.format(Locale.ROOT, "Color %d, #%06X", i + 1, color & 0xffffff));
        }
        add.setEnabled(colors.size() < MAX_NEW_COLORS);
        remove.setEnabled(!colors.isEmpty());
        add.setAlpha(add.isEnabled() ? 1f : .35f);
        remove.setAlpha(remove.isEnabled() ? 1f : .35f);
    }

    private void loadColor() {
        Color.colorToHSV(colors.isEmpty() ? COLORS[palette] : colors.get(selected), hsv);
        hue.setProgress(Math.min(359, Math.round(hsv[0])));
        saturation.setProgress(Math.round(hsv[1] * 100));
        brightness.setProgress(Math.round(hsv[2] * 100));
    }

    private void changeColor(int channel, float value) {
        hsv[channel] = value;
        int color = Color.HSVToColor(hsv);
        if (colors.isEmpty()) colors.add(color);
        else colors.set(selected, color);
        colorsEdited = true;
        refresh();
    }

    private void addColor() {
        float[] next = hsv.clone();
        if (!colors.isEmpty()) {
            next[0] = (next[0] + 85) % 360;
            next[1] = Math.max(.4f, next[1]);
            next[2] = Math.max(.55f, next[2]);
        }
        selected = colors.size();
        colors.add(Color.HSVToColor(next));
        colorsEdited = true;
        rebuildStops();
        loadColor();
        refresh();
    }

    private void removeColor() {
        colors.remove(selected);
        selected = Math.max(0, Math.min(selected, colors.size() - 1));
        colorsEdited = true;
        rebuildStops();
        loadColor();
        refresh();
    }

    private void chooseTexture(String type) {
        if (textureType.equals(type)) return;
        if (textureType.equals("none") && textureStrength == 0) textureStrength = .625f;
        textureType = type;
        textureEdited = true;
        refreshTextureSelection();
        refresh();
    }

    private SpaceTexture texture() {
        return textureType.equals("none") ? SpaceTexture.NONE : new SpaceTexture(textureType, textureStrength);
    }

    private int[] gradient() {
        return colors.stream().mapToInt(Integer::intValue).toArray();
    }

    private boolean colorsChanged() {
        return colorsEdited && (clearOverrides || !Arrays.equals(initialColors, gradient()));
    }

    private boolean textureChanged() {
        return textureEdited && (clearOverrides || !initialTexture.equals(texture()));
    }

    private void refresh() {
        int[] gradient = gradient();
        int fallback = colorsChanged() ? spacePalette : palette;
        SpaceTexture texture = texture();
        if (!texture.equals(paintedTexture)) {
            paintedTexture = texture;
            texturePaint = texture.paint(preview.getResources());
        }
        preview.setBackground(new SpaceBackdrop(fallback, gradient, ui.light, false, texturePaint));
        refreshStops();
        strength.setProgress(Math.round(texture.strength() * 100));
        save.setEnabled(clearOverrides || colorsChanged() || textureChanged());
        save.setAlpha(save.isEnabled() ? 1f : .45f);
    }

    private void refreshTextureSelection() {
        for (int i = 0; i < textures.length; i++) {
            boolean active = textureType.equals(TEXTURES[i]);
            TextView label = textures[i];
            View tile = (View) label.getParent();
            tile.setSelected(active);
            tile.setBackground(ui.ripple(active ? SELECTED : TILE, 10));
            label.setTextColor(ui.resolve(active ? TEXT : MUTED));
        }
        strength.setEnabled(!textureType.equals("none"));
    }

    private void clip(View view, int radius) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(radius));
            }
        });
        view.setClipToOutline(true);
    }
}
