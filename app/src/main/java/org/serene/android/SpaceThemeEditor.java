package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

/** Draft editor. Dismissing its sheet leaves the Space and its sync record untouched. */
final class SpaceThemeEditor {
    record Edits(int[] colors, SpaceTexture texture, boolean clearOverrides) {}

    private static final String[] TEXTURES = {"none", "grain", "sand", "denim", "tweed"};
    private static final String[] TEXTURE_NAMES = {"None", "Grain", "Sand", "Denim", "Tweed"};
    private static final String[] PRESET_NAMES = {"Clay preset", "Lagoon preset", "Iris preset", "Dusk preset"};
    private static final int[][] PRESETS = {{0xffffa37b, 0xffe27083}, {0xff69d3bc, 0xff637bec},
            {0xffc48cf8, 0xffed86b0}, {0xffe3b46b, 0xffb8759e, 0xff637dc8}};
    private static final int MAX_NEW_COLORS = 3;

    private final SereneChrome ui;
    private final FrameLayout preview;
    private final OrbColorPad pad;
    private final View add;
    private final View remove;
    private final WaveSlider brightness;
    private final TextureDial dial;
    private final TextView textureLabel;
    private final TextView save;
    private final ArrayList<Integer> colors = new ArrayList<>();
    private final int[] initialColors;
    private final SpaceTexture initialTexture;
    private final int spacePalette;
    private final WorkspaceStore.Space space;
    private final float[] hsv = new float[3];
    private int selected;
    private int palette;
    private int textureIndex;
    private float textureStrength;
    private boolean clearOverrides;
    private boolean colorsEdited;
    private boolean textureEdited;
    private SpaceTexture paintedTexture;
    private Paint texturePaint;

    SpaceThemeEditor(SereneSheet sheet, int palette, int[] colors, SpaceTexture texture, WorkspaceStore.Space space,
                     boolean hasOverrides, Consumer<View> haptic, Consumer<Edits> onSave) {
        ui = sheet.ui;
        this.palette = palette;
        this.space = space;
        spacePalette = space.color;
        initialColors = colors.clone();
        initialTexture = texture;
        replaceColors(colors);
        setTexture(texture);

        LinearLayout body = sheet.body;
        preview = new FrameLayout(body.getContext());
        preview.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(22));
            }
        });
        preview.setClipToOutline(true);
        body.addView(preview, new LinearLayout.LayoutParams(-1, ui.dp(280)));
        pad = new OrbColorPad(body.getContext(), ui, new OrbColorPad.Listener() {
            @Override public void select(int index) {
                if (selected == index) return;
                selected = index;
                haptic.accept(preview);
                loadColor();
                refresh();
            }
            @Override public void move(int index, float hue, float saturation) {
                hsv[0] = hue;
                hsv[1] = saturation;
                changeColor();
            }
        });
        FrameLayout.LayoutParams padSize = new FrameLayout.LayoutParams(-1, -1);
        padSize.bottomMargin = ui.dp(36);
        preview.addView(pad, padSize);
        LinearLayout actions = ui.row();
        actions.setBackground(ui.surface(ui.light ? 0x9affffff : 0x700f0d16, 24));
        remove = button("−", Color.TRANSPARENT, () -> {
            haptic.accept(preview);
            removeColor();
        });
        remove.setContentDescription("Remove selected color");
        actions.addView(remove, ui.dp(48), ui.dp(46));
        add = ui.icon(R.drawable.ic_plus, TEXT, "Add color", () -> {
            haptic.accept(preview);
            addColor();
        });
        actions.addView(add, ui.dp(48), ui.dp(46));
        FrameLayout.LayoutParams actionsSize = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        actionsSize.bottomMargin = ui.dp(8);
        preview.addView(actions, actionsSize);

        LinearLayout controls = ui.row();
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout colorControls = ui.column();
        controls.addView(colorControls, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout presets = ui.row();
        for (int i = 0; i < PRESETS.length; i++) {
            int[] preset = PRESETS[i];
            FrameLayout target = new FrameLayout(body.getContext());
            View orb = new View(body.getContext());
            GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, preset);
            fill.setShape(GradientDrawable.OVAL);
            fill.setStroke(ui.dp(1), 0x75ffffff);
            orb.setBackground(fill);
            target.addView(orb, new FrameLayout.LayoutParams(ui.dp(27), ui.dp(27), Gravity.CENTER));
            target.setContentDescription(PRESET_NAMES[i]);
            ui.action(target, Color.TRANSPARENT, 20, () -> {
                haptic.accept(target);
                replaceColors(preset);
                colorsEdited = true;
                loadColor();
                refresh();
            });
            presets.addView(target, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        }
        colorControls.addView(presets, -1, ui.dp(48));
        TextView brightnessLabel = ui.text("Brightness", 13, MUTED);
        brightnessLabel.setPadding(ui.dp(9), ui.dp(6), 0, 0);
        colorControls.addView(brightnessLabel);
        brightness = new WaveSlider(body.getContext(), ui, ui.resolve(TEXT));
        brightness.setMax(100);
        brightness.setContentDescription("Brightness");
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private int start;
            private boolean dragging;

            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser) return;
                hsv[2] = value / 100f;
                changeColor();
                if (!dragging) haptic.accept(bar);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
                start = bar.getProgress();
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (bar.getProgress() != start) haptic.accept(bar);
            }
        });
        colorControls.addView(brightness, -1, ui.dp(42));

        LinearLayout textureControls = ui.column();
        textureControls.setGravity(Gravity.CENTER_HORIZONTAL);
        dial = new TextureDial(body.getContext(), ui, haptic, value -> {
            if (textureIndex == 0 && value > 0) textureIndex = 1;
            textureStrength = (float) value;
            textureEdited = true;
            refresh();
        }, step -> {
            textureIndex = Math.floorMod(textureIndex + step, TEXTURES.length);
            if (textureIndex > 0 && textureStrength == 0) textureStrength = .625f;
            textureEdited = true;
            refresh();
        });
        textureControls.addView(dial, ui.dp(106), ui.dp(106));
        textureLabel = ui.text("", 13, MUTED);
        textureLabel.setGravity(Gravity.CENTER);
        textureLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        textureControls.addView(textureLabel, -1, -2);
        controls.addView(textureControls, ui.dp(116), -2);
        LinearLayout.LayoutParams controlsSize = new LinearLayout.LayoutParams(-1, -2);
        controlsSize.topMargin = controlsSize.bottomMargin = ui.dp(9);
        body.addView(controls, controlsSize);

        if (hasOverrides) {
            body.addView(button("Use saved Space theme", TILE, () -> {
                clearOverrides = true;
                colorsEdited = textureEdited = false;
                this.palette = spacePalette;
                replaceColors(space.gradient);
                setTexture(space.texture);
                loadColor();
                refresh();
            }), -1, ui.dp(48));
        }
        save = button("Save theme", SELECTED, () -> {
            Edits edits = new Edits(colorsChanged() ? gradient() : null,
                    textureChanged() ? texture() : null, clearOverrides);
            sheet.dismiss();
            onSave.accept(edits);
        });
        body.addView(save, -1, ui.dp(48));
        loadColor();
        refresh();
    }

    private TextView button(String title, int background, Runnable action) {
        TextView button = ui.title(title, 14);
        button.setGravity(Gravity.CENTER);
        ui.action(button, background, 14, action);
        return button;
    }

    private void replaceColors(int[] source) {
        colors.clear();
        for (int color : source) colors.add(color);
        selected = 0;
    }

    private void loadColor() {
        Color.colorToHSV(colors.isEmpty() ? COLORS[palette] : colors.get(selected), hsv);
    }

    private void changeColor() {
        int color = Color.HSVToColor(hsv);
        if (colors.isEmpty()) colors.add(color);
        else colors.set(selected, color);
        colorsEdited = true;
        refresh();
    }

    private void addColor() {
        if (colors.isEmpty()) colors.add(Color.HSVToColor(hsv));
        else {
            hsv[0] = (hsv[0] + 125) % 360;
            hsv[1] = Math.max(.56f, hsv[1]);
            hsv[2] = Math.max(.65f, hsv[2]);
            selected = colors.size();
            colors.add(Color.HSVToColor(hsv));
        }
        colorsEdited = true;
        refresh();
    }

    private void removeColor() {
        colors.remove(selected);
        selected = Math.max(0, Math.min(selected, colors.size() - 1));
        colorsEdited = true;
        loadColor();
        refresh();
    }

    private void setTexture(SpaceTexture texture) {
        textureIndex = Math.max(0, Arrays.asList(TEXTURES).indexOf(texture.type()));
        textureStrength = texture.strength();
    }

    private SpaceTexture texture() {
        return textureIndex == 0 ? SpaceTexture.NONE : new SpaceTexture(TEXTURES[textureIndex], textureStrength);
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
        SpaceTexture texture = texture();
        if (!texture.equals(paintedTexture)) {
            paintedTexture = texture;
            texturePaint = texture.paint(preview.getResources());
        }
        int[] gradient = gradient();
        int fallback = colorsChanged() ? spacePalette : palette;
        preview.setBackground(new SpaceBackdrop(fallback, gradient, space.theme,
                !colorsChanged(), ui.light, texturePaint));
        pad.showColors(gradient, COLORS[palette], selected, hsv);
        add.setEnabled(colors.size() < MAX_NEW_COLORS);
        remove.setEnabled(!colors.isEmpty());
        add.setAlpha(add.isEnabled() ? 1f : .35f);
        remove.setAlpha(remove.isEnabled() ? 1f : .35f);
        brightness.setProgress(Math.round(hsv[2] * 100));
        brightness.setWaveColor(Color.HSVToColor(new float[]{hsv[0], hsv[1], 1}));
        dial.showTexture(texture, TEXTURE_NAMES[textureIndex]);
        textureLabel.setText(textureIndex == 0 ? "Texture: None"
                : TEXTURE_NAMES[textureIndex] + " · " + Math.round(texture.strength() * 100) + "%");
        save.setEnabled(clearOverrides || colorsChanged() || textureChanged());
        save.setAlpha(save.isEnabled() ? 1f : .45f);
    }

}
