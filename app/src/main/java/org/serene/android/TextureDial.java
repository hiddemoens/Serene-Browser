package org.serene.android;

import static org.serene.android.SereneChrome.LINE;
import static org.serene.android.SereneChrome.TEXT;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/** Turn the outer ring to set strength, or tap the textured face to cycle the tile. */
final class TextureDial extends View {
    private static final float START = 112;
    private static final float SWEEP = 316;
    private static final int STEPS = 16;
    private final SereneChrome ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Consumer<View> haptic;
    private final DoubleConsumer strengthChanged;
    private final IntConsumer cycle;
    private SpaceTexture texture = SpaceTexture.NONE;
    private Paint tile;
    private boolean turning;
    private float downX;

    TextureDial(Context context, SereneChrome ui, Consumer<View> haptic, DoubleConsumer strengthChanged, IntConsumer cycle) {
        super(context);
        this.ui = ui;
        this.haptic = haptic;
        this.strengthChanged = strengthChanged;
        this.cycle = cycle;
        setContentDescription("Texture dial");
        setFocusable(true);
        setClickable(true);
    }

    void showTexture(SpaceTexture texture, String name) {
        if (!this.texture.type().equals(texture.type())) {
            tile = new SpaceTexture(texture.type(), .87f).paint(getResources());
        }
        this.texture = texture;
        if (Build.VERSION.SDK_INT >= 30) setStateDescription(name + ", " + Math.round(texture.strength() * 100) + "%");
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float radius = Math.min(cx, cy) - ui.dp(8);
        float face = radius * .67f;
        paint.setShader(new RadialGradient(cx - face / 3, cy - face / 3, face * 1.65f,
                ui.light ? 0xfff0e2e8 : 0xff68566b, ui.light ? 0xffbdb0bc : 0xff26232e, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, face, paint);
        paint.setShader(null);
        if (tile != null) canvas.drawCircle(cx, cy, face, tile);
        paint.setColor(ui.light ? 0x46000000 : 0x57ffffff);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ui.dp(1));
        canvas.drawCircle(cx, cy, face, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int step = 0; step <= STEPS; step++) {
            double angle = Math.toRadians(START + SWEEP * step / STEPS);
            paint.setColor(step / (float) STEPS <= texture.strength() ? ui.resolve(TEXT) : ui.resolve(LINE));
            canvas.drawCircle(cx + radius * (float) Math.cos(angle), cy + radius * (float) Math.sin(angle), ui.dp(2), paint);
        }

        canvas.save();
        canvas.rotate(START + SWEEP * texture.strength(), cx, cy);
        paint.setColor(ui.resolve(TEXT));
        canvas.drawRoundRect(cx + radius - ui.dp(5), cy - ui.dp(2), cx + radius + ui.dp(5),
                cy + ui.dp(2), ui.dp(2), ui.dp(2), paint);
        canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX() - getWidth() / 2f;
        float y = event.getY() - getHeight() / 2f;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                getParent().requestDisallowInterceptTouchEvent(true);
                downX = event.getX();
                turning = Math.hypot(x, y) > Math.min(getWidth(), getHeight()) * .32f;
                if (turning) turn(x, y);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (turning) turn(x, y);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (!turning && event.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (event.getX() < downX - ui.dp(20)) cycle.accept(-1);
                    else performClick();
                }
                turning = false;
                return true;
            }
            default -> { return true; }
        }
    }

    private void turn(float x, float y) {
        if (Math.hypot(x, y) < ui.dp(14)) return;
        float angle = (float) ((Math.toDegrees(Math.atan2(y, x)) - START + 720) % 360);
        // The break at the bottom gives 0% and 100% separate touch positions.
        if (angle > SWEEP) angle = angle < (SWEEP + 360) / 2 ? SWEEP : 0;
        setStrength(Math.round(angle / SWEEP * STEPS) / (float) STEPS);
    }

    private void setStrength(float value) {
        if (value == texture.strength()) return;
        strengthChanged.accept(value);
        haptic.accept(this);
    }

    @Override public boolean performClick() {
        super.performClick();
        cycle.accept(1);
        haptic.accept(this);
        return true;
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT -> step(-1);
            case KeyEvent.KEYCODE_DPAD_RIGHT -> step(1);
            default -> super.onKeyDown(keyCode, event);
        };
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(SeekBar.class.getName());
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, STEPS, Math.round(texture.strength() * STEPS)));
        info.setScrollable(true);
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, "Next texture"));
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
        if (action == android.R.id.accessibilityActionSetProgress && arguments != null) {
            setStrength(Math.max(0, Math.min(STEPS, arguments.getFloat(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE))) / STEPS);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    private boolean step(int direction) {
        int next = Math.max(0, Math.min(STEPS, Math.round(texture.strength() * STEPS) + direction));
        setStrength(next / (float) STEPS);
        return true;
    }
}
