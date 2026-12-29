package org.serene.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

import java.util.Locale;

/** Hue runs around the pad, and distance from its center controls saturation. */
final class OrbColorPad extends FrameLayout {
    interface Listener {
        void select(int index);
        void move(int index, float hue, float saturation);
    }

    private final SereneChrome ui;
    private final Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] hsv = new float[3];
    private Bitmap grid;
    private int selected;
    private boolean dragging;

    OrbColorPad(android.content.Context context, SereneChrome ui, Listener listener) {
        super(context);
        this.ui = ui;
        this.listener = listener;
        setWillNotDraw(false);
        setChildrenDrawingOrderEnabled(true);
    }

    void removeSelected() {
        removeOrb(getChildAt(selected));
    }

    private void removeOrb(View orb) {
        orb.animate().cancel();
        if (!orb.isShown() || !orb.isLaidOut() || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            removeView(orb);
            return;
        }
        getOverlay().add(orb);
        orb.animate().scaleX(.45f).scaleY(.45f).alpha(0f).setDuration(185)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> getOverlay().remove(orb)).start();
    }

    void showColors(int[] colors, int fallback, int selected, float[] selectedHsv) {
        this.selected = selected;
        int count = Math.max(1, colors.length);
        while (getChildCount() > count) removeOrb(getChildAt(getChildCount() - 1));
        while (getChildCount() < count) {
            Orb orb = new Orb(getChildCount());
            addView(orb, new LayoutParams(ui.dp(54), ui.dp(54)));
            orb.setScaleX(.7f);
            orb.setScaleY(.7f);
            orb.animate().scaleX(1).scaleY(1).setDuration(310).setInterpolator(new OvershootInterpolator());
        }
        for (int i = 0; i < count; i++) {
            Orb orb = (Orb) getChildAt(i);
            orb.index = i;
            orb.update(colors.length == 0 ? fallback : colors[i], i == selected,
                    i == selected ? selectedHsv : null);
        }
    }

    private float radius() {
        return Math.max(1f, (Math.min(getWidth(), getHeight()) - ui.dp(62)) / 2f);
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        super.onSizeChanged(w, h, oldWidth, oldHeight);
        if (w == 0 || h == 0) return;
        grid = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(grid);
        int step = ui.dp(7);
        paint.setColor(ui.light ? 0x30000000 : 0x38ffffff);
        for (int y = h / 2 % step; y < h; y += step) {
            for (int x = w / 2 % step; x < w; x += step) {
                canvas.drawCircle(x, y, ui.dp(1), paint);
            }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        if (grid != null) {
            paint.setColor(Color.WHITE);
            canvas.drawBitmap(grid, 0, 0, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ui.dp(1));
        paint.setColor(ui.light ? 0x30000000 : 0x3affffff);
        canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, radius(), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        for (int i = 0; i < getChildCount(); i++) ((Orb) getChildAt(i)).position();
    }

    @Override protected int getChildDrawingOrder(int count, int position) {
        if (position == count - 1) return selected;
        return position < selected ? position : position + 1;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return drag(event, selected, event.getX(), event.getY(), false);
    }

    private boolean drag(MotionEvent event, int index, float x, float y, boolean onOrb) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                getParent().requestDisallowInterceptTouchEvent(true);
                listener.select(index);
                dragging = !onOrb;
                if (dragging) move(index, x, y);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                dragging = true;
                move(index, x, y);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                getParent().requestDisallowInterceptTouchEvent(false);
                dragging = false;
                Orb orb = (Orb) getChildAt(index);
                orb.describe();
                orb.invalidate();
                return true;
            }
            default -> { return true; }
        }
    }

    private void move(int index, float x, float y) {
        float dx = x - getWidth() / 2f;
        float dy = y - getHeight() / 2f;
        float hue = (float) ((Math.toDegrees(Math.atan2(dy, dx)) + 360) % 360);
        listener.move(index, hue, Math.min(1, (float) Math.hypot(dx, dy) / radius()));
    }

    private final class Orb extends View {
        private int index;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] color = new float[3];
        private int rgb;
        private float grabX;
        private float grabY;

        Orb(int index) {
            super(OrbColorPad.this.getContext());
            this.index = index;
            ui.bindClick(this, () -> listener.select(this.index));
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void update(int rgb, boolean active, float[] current) {
            this.rgb = rgb;
            if (current == null) Color.colorToHSV(rgb, color);
            else System.arraycopy(current, 0, color, 0, color.length);
            if (isSelected() != active) setSelected(active);
            if (!dragging || getContentDescription() == null) describe();
            position();
            invalidate();
        }

        void describe() {
            setContentDescription(String.format(Locale.ROOT, "Color orb %d, #%06X", index + 1, rgb & 0xffffff));
        }

        void position() {
            double angle = Math.toRadians(color[0]);
            float distance = color[1] * radius();
            setTranslationX(OrbColorPad.this.getWidth() / 2f - getWidth() / 2f + (float) Math.cos(angle) * distance);
            setTranslationY(OrbColorPad.this.getHeight() / 2f - getHeight() / 2f + (float) Math.sin(angle) * distance);
        }

        @Override protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f;
            float size = ui.dp(isSelected() ? (dragging ? 21 : 18) : 14);
            fill.setShader(new RadialGradient(center, center, size + ui.dp(8),
                    new int[]{(rgb & 0xffffff) | 0x85000000, (rgb & 0xffffff) | 0x48000000, rgb & 0xffffff},
                    new float[]{0f, .62f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(center, center, size + ui.dp(8), fill);
            fill.setShader(null);
            fill.setColor(isSelected() ? Color.WHITE : 0xdfffffff);
            canvas.drawCircle(center, center, size, fill);
            float inner = size - ui.dp(isSelected() ? 3 : 2);
            fill.setShader(new RadialGradient(center - inner / 3, center - inner / 3, inner * 1.5f,
                    SereneChrome.tint(rgb, Color.WHITE, .4f), rgb, Shader.TileMode.CLAMP));
            canvas.drawCircle(center, center, inner, fill);
            fill.setShader(null);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                grabX = event.getX() - getWidth() / 2f;
                grabY = event.getY() - getHeight() / 2f;
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP && !dragging) {
                performClick();
            }
            return drag(event, index, event.getX() + getTranslationX() - grabX,
                    event.getY() + getTranslationY() - grabY, true);
        }

        @Override public boolean onKeyDown(int key, KeyEvent event) {
            return switch (key) {
                case KeyEvent.KEYCODE_DPAD_LEFT -> adjust(-10, 0);
                case KeyEvent.KEYCODE_DPAD_RIGHT -> adjust(10, 0);
                case KeyEvent.KEYCODE_DPAD_DOWN -> adjust(0, -.08f);
                case KeyEvent.KEYCODE_DPAD_UP -> adjust(0, .08f);
                default -> super.onKeyDown(key, event);
            };
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setScrollable(true);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, "Shift hue clockwise"));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "Shift hue counterclockwise"));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    android.R.id.accessibilityActionScrollUp, "Increase saturation"));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    android.R.id.accessibilityActionScrollDown, "Decrease saturation"));
        }

        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return adjust(10, 0);
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return adjust(-10, 0);
            if (action == android.R.id.accessibilityActionScrollUp) return adjust(0, .08f);
            if (action == android.R.id.accessibilityActionScrollDown) return adjust(0, -.08f);
            return super.performAccessibilityAction(action, arguments);
        }

        private boolean adjust(float hue, float saturation) {
            listener.select(index);
            listener.move(index, (color[0] + hue + 360) % 360, Math.max(0, Math.min(1, color[1] + saturation)));
            return true;
        }
    }
}
