package org.serene.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;

final class PageToolbar extends LinearLayout {
    private final VerticalSwipe swipe;
    private final Runnable dismiss;
    private boolean swipeEnabled;
    private boolean dismissed;
    private final Rect pillBounds = new Rect();
    private final Rect revealBounds = new Rect();
    private float revealWidth = 1f;
    private float revealHeight = 1f;
    private final int[] windowPosition = new int[2];
    private float neck;
    private float contentAlpha = 1f;
    private final RectF pillFrame = new RectF();
    private final Path pillClip = new Path();
    private final Path liquidPath = new Path();
    private final RectF meltBounds = new RectF();
    private final Path pillEdge = new Path();
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private View pillAnchor;
    private SearchLoadOutline searchOutline;

    PageToolbar(Context context, boolean atTop, Runnable dismiss) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        edge.setStyle(Paint.Style.STROKE);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(revealBounds, PillShape.radius(revealBounds.width(), revealBounds.height()));
            }
        });
        swipe = new VerticalSwipe(context, atTop);
        this.dismiss = dismiss;
    }

    void setPill(View anchor, SearchLoadOutline outline, int edgeColor, float edgeWidth) {
        pillAnchor = anchor;
        edge.setColor(edgeColor);
        edge.setStrokeWidth(edgeWidth);
        if (searchOutline != outline) {
            if (searchOutline != null) searchOutline.setCallback(null);
            searchOutline = outline;
            searchOutline.setCallback(this);
        }
        updatePillBounds();
        invalidate();
    }

    Rect pillBounds() {
        return new Rect(pillBounds);
    }

    int edgeColor() {
        return edge.getColor();
    }

    float edgeWidth() {
        return edge.getStrokeWidth();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updatePillBounds();
    }

    private void updatePillBounds() {
        if (pillAnchor == null) {
            pillBounds.set(0, 0, getWidth(), getHeight());
        } else {
            pillBounds.set(pillAnchor.getLeft(), pillAnchor.getTop(), pillAnchor.getRight(), pillAnchor.getBottom());
        }
        updateContour();
    }

    void setReveal(float width, float height, float alpha, float attachment) {
        neck = attachment;
        revealWidth = width;
        revealHeight = height;
        contentAlpha = alpha;
        updateContour();
        invalidate();
    }

    private void updateContour() {
        revealBounds.set(pillBounds);
        int diameter = Math.round(pillBounds.height() * revealHeight);
        int inset = Math.round((pillBounds.width() - diameter) * (1f - revealWidth) / 2f);
        revealBounds.inset(inset, (pillBounds.height() - diameter) / 2);
        pillFrame.set(revealBounds);
        PillShape.setPath(pillClip, pillFrame, 0);
        PillShape.setPath(pillEdge, pillFrame, edge.getStrokeWidth() / 2f);
        if (searchOutline != null) searchOutline.setBounds(revealBounds);
        invalidateOutline();
    }

    @Override protected boolean verifyDrawable(Drawable drawable) {
        return drawable == searchOutline || super.verifyDrawable(drawable);
    }

    void drawUnclippedContent(Canvas canvas) {
        super.draw(canvas);
    }

    private float dockProgress = 1f;
    private View dockBubble;

    void setDock(View bubble, float progress) {
        dockBubble = bubble;
        dockProgress = progress;
        invalidate();
    }

    private void traceDock() {
        liquidPath.rewind();
        if (dockBubble == null || dockProgress >= .985f || dockProgress <= .01f) return;
        float cap = getHeight() * .5f;
        float center = dockBubble.getX() + dockBubble.getWidth() * .5f - getX();
        float direction = center > getWidth() * .5f ? 1f : -1f;
        float origin = direction > 0 ? getWidth() - cap : cap;
        float distance = Math.abs(center - origin);
        float radius = cap + (dockBubble.getWidth() * .5f - cap) * Jelly.smooth(dockProgress / .8f);
        float neck = 1f - Jelly.smooth((dockProgress - .18f) / .8f);
        float blend = cap * .57f * Math.min(1f, neck * 6f) * Math.min(1f, dockProgress * 7f);
        float waist = cap * .72f * neck;
        float extent = Math.max(cap, distance + radius) + blend;
        // The horizontal section is symmetric. Sample only the changing end of the bar.
        float far = direction > 0 ? cap : getWidth() - cap;
        liquidPath.moveTo(far, cap - direction * cap);
        int samples = Math.max(1, (int) Math.ceil(extent / 1.5f));
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i <= samples; i++) {
                float x = extent * (side < 0 ? i : samples - i) / samples;
                float low = 0f, high = cap * 1.5f;
                for (int step = 0; step < 10; step++) {
                    float y = (low + high) * .5f;
                    float bar = (float) Math.sqrt(x * x + y * y) - cap;
                    float offset = distance - x;
                    float drop = (float) Math.sqrt(offset * offset + y * y) - radius;
                    float field = Jelly.union(bar, drop, blend);
                    float end = Math.max(0f, x - distance);
                    float bridge = (float) Math.sqrt(end * end + y * y) - waist;
                    if (Jelly.union(field, bridge, blend) < 0f) low = y;
                    else high = y;
                }
                float px = origin + direction * x;
                float py = cap + direction * side * low;
                liquidPath.lineTo(px, py);
            }
        }
        liquidPath.arcTo(far - cap, 0f, far + cap, 2f * cap,
                direction > 0 ? 90f : 270f, 180f, false);
        liquidPath.close();
    }

    // Shared with the gesture sketch so the demonstration follows the live pill.
    static final class RevealFrame {
        float lift, width, height, alpha, neck;

        void update(float t, float direction) {
            lift = Jelly.smooth(t / .49f);
            neck = direction * (1f - Jelly.smooth((t - .27f) / .23f));
            float open = Jelly.smooth((t - .16f) / .57f);
            float rebound = (float) Math.sin(Math.max(0f, t - .73f) * Math.PI / .27f);
            width = open * (1f - .025f * rebound);
            height = .78f + .22f * lift - .12f * (float) Math.sin(open * Math.PI) + .05f * rebound;
            alpha = Jelly.smooth((t - .56f) / .18f);
        }
    }

    private void traceEdgePull() {
        getLocationInWindow(windowPosition);
        float direction = Math.signum(neck);
        float edgeY = (direction > 0 ? getRootView().getHeight() : 0) - windowPosition[1];
        traceEdgePull(liquidPath, pillFrame, edgeY, neck);
    }

    static void traceEdgePull(Path liquidPath, RectF pillFrame, float edgeY, float neck) {
        traceEdgePull(liquidPath, pillFrame, edgeY, neck, 0, 0);
    }

    static void traceEdgePull(Path liquidPath, RectF pillFrame, float edgeY, float neck,
                              float cornerAlong, float cornerDepth) {
        float direction = Math.signum(neck);
        float x = pillFrame.centerX(), y = pillFrame.centerY();
        float radius = pillFrame.height() / 2f;
        float gap = direction * (edgeY - y) - radius;
        if (gap < 0f) return;

        // Follow the expanding caps to their tangents, narrow to a waist and flare at the screen edge.
        float strength = Math.abs(neck);
        float flat = Math.max(0f, pillFrame.width() / 2f - radius);
        float angle = 62f * (float) Math.sqrt(strength) * Math.max(0f, 1f - flat / (radius * (float) Math.sqrt(strength)));
        float sin = (float) Math.sin(Math.toRadians(angle));
        float cos = (float) Math.cos(Math.toRadians(angle));
        float shoulder = Math.min(flat, radius * (float) Math.sqrt(strength)) + radius * sin;
        float base = y + direction * radius * cos;
        float waist = radius * .42f * strength;
        float middle = (base + edgeY) * .5f;
        float foot = radius * 1.45f * strength;
        float handle = (shoulder - waist) * .7f;
        float first = x - direction * flat;
        float last = x + direction * flat;
        liquidPath.arcTo(first - radius, pillFrame.top, first + radius, pillFrame.bottom,
                direction * 90f + angle, 180f - angle, true);
        liquidPath.arcTo(last - radius, pillFrame.top, last + radius, pillFrame.bottom,
                -direction * 90f, 180f - angle, false);
        for (int side = 1; side >= -1; side -= 2) {
            float sign = direction * side;
            float tip = x + sign * shoulder;
            float inner = x + sign * waist;
            float tangentX = tip - sign * handle * cos;
            float tangentY = base + direction * handle * sin;
            float flare = x + sign * foot;
            // In the rotated Glance frame the top-right corner starts at x=0.
            // Walk the flare along the ellipse and align its final handle with the tangent.
            if (cornerAlong > 0 && flare < cornerAlong) {
                float a = Math.min(1.15f, (cornerAlong - flare) / cornerAlong);
                float c = (float) Math.cos(a), s = (float) Math.sin(a);
                float px = cornerAlong * (1 - s);
                float py = edgeY + cornerDepth * (1 - c) + 1;
                float reach = (foot - waist) * .45f;
                if (side > 0) {
                    liquidPath.lineTo(tip, base);
                    liquidPath.cubicTo(tangentX, tangentY, inner, (base + middle) / 2f, inner, middle);
                    liquidPath.cubicTo(inner, edgeY, px - reach*c, py + reach*s, px, py);
                } else {
                    float start = Math.max(0, (cornerAlong - x - foot) / cornerAlong);
                    liquidPath.arcTo(0, edgeY + 1, 2 * cornerAlong, edgeY + 1 + 2 * cornerDepth,
                            -90 - (float) Math.toDegrees(start), (float) Math.toDegrees(start - a), false);
                    liquidPath.cubicTo(px + reach*c, py - reach*s, inner, edgeY, inner, middle);
                    liquidPath.cubicTo(inner, (base + middle) / 2f, tangentX, tangentY, tip, base);
                }
            } else if (side > 0) {
                liquidPath.lineTo(tip, base);
                liquidPath.cubicTo(tangentX, tangentY, inner, (base + middle) / 2f, inner, middle);
                liquidPath.cubicTo(inner, edgeY, flare, edgeY, flare, edgeY + direction);
            } else {
                liquidPath.lineTo(flare, edgeY + direction);
                liquidPath.cubicTo(flare, edgeY, inner, edgeY, inner, middle);
                liquidPath.cubicTo(inner, (base + middle) / 2f, tangentX, tangentY, tip, base);
            }
        }
        liquidPath.close();
    }

    @Override public void draw(Canvas canvas) {
        if (revealWidth < 1f || revealHeight != 1f) {
            liquidPath.rewind();
            if (neck != 0f) traceEdgePull();
        } else {
            traceDock();
        }
        if (!liquidPath.isEmpty() && getBackground() != null) {
            drawLiquidSurface(canvas);
            return;
        }
        int save = canvas.save();
        canvas.clipPath(pillClip);
        if (contentAlpha >= 1f) {
            drawUnclippedContent(canvas);
        } else {
            if (getBackground() != null) {
                getBackground().setBounds(0, 0, getWidth(), getHeight());
                getBackground().draw(canvas);
            }
            if (contentAlpha > 0f) {
                canvas.saveLayerAlpha(pillFrame, Math.round(255 * contentAlpha));
                dispatchDraw(canvas);
            }
        }
        canvas.restoreToCount(save);

        canvas.drawPath(pillEdge, edge);
        // Draw the entire halo on the same canvas, including light beyond the pill.
        if (searchOutline != null) searchOutline.draw(canvas);
    }

    private void drawLiquidSurface(Canvas canvas) {
        liquidPath.computeBounds(meltBounds, true);
        int save = canvas.save();
        canvas.clipPath(liquidPath);
        int backdropSave = canvas.save();
        canvas.translate(meltBounds.left, meltBounds.top);
        canvas.scale(meltBounds.width() / getWidth(), meltBounds.height() / getHeight());
        getBackground().setBounds(0, 0, getWidth(), getHeight());
        getBackground().draw(canvas);
        canvas.restoreToCount(backdropSave);
        if (contentAlpha > 0f) dispatchDraw(canvas);
        canvas.restoreToCount(save);

        // Only stroke the outside silhouette, never the seam between the contours.
        float width = edge.getStrokeWidth();
        if (width > 0) {
            int edgeSave = canvas.save();
            canvas.clipOutPath(liquidPath);
            edge.setStrokeWidth(width * 2f);
            canvas.drawPath(liquidPath, edge);
            edge.setStrokeWidth(width);
            canvas.restoreToCount(edgeSave);
        }
    }

    void setSwipeEnabled(boolean enabled) {
        swipeEnabled = enabled;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) dismissed = false;
        if (dismissed) return true;
        if (!swipeEnabled || !swipe.onTouch(event)) return super.dispatchTouchEvent(event);

        // Cancel the address field or button press before moving the toolbar.
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        dismissed = true;
        dismiss.run();
        return true;
    }

    static final class VerticalSwipe {
        private final int slop;
        private final float distance;
        private final int direction;
        private float startX, startY;
        private boolean tracking;

        VerticalSwipe(Context context, boolean upward) {
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            distance = Math.max(2 * slop, 24 * context.getResources().getDisplayMetrics().density);
            direction = upward ? -1 : 1;
        }

        boolean onTouch(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    startX = event.getRawX();
                    startY = event.getRawY();
                    tracking = true;
                }
                case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!tracking) return false;
                    float dx = Math.abs(event.getRawX() - startX);
                    float dy = (event.getRawY() - startY) * direction;
                    if (dy >= distance && dy > 1.5f * dx) {
                        tracking = false;
                        return true;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_UP || dy < -slop || (dx > slop && dx > dy)) {
                        tracking = false;
                    }
                }
                default -> tracking = false;
            }
            return false;
        }
    }
    static final class RevealSwipe {
        private static final long MAX_DURATION_MS = 1_000;

        private final int slop;
        private boolean tracking;
        private float minX, maxX;
        private float turnY, tipY, completedDistance;
        private int direction;

        RevealSwipe(Context context) {
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        boolean onTouch(MotionEvent event, int pageHeight, boolean hidden) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    tracking = hidden && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER;
                    minX = maxX = event.getX();
                    turnY = tipY = event.getY();
                    completedDistance = 0;
                    direction = 0;
                }
                case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!tracking || event.getEventTime() - event.getDownTime() > MAX_DURATION_MS) {
                        tracking = false;
                        return false;
                    }
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        addSample(event.getHistoricalX(i), event.getHistoricalY(i));
                    }
                    addSample(event.getX(), event.getY());
                    float distance = completedDistance + Math.abs(tipY - turnY);
                    boolean reveal = pageHeight > 0 && distance > pageHeight * (2f / 3f)
                            && distance > 1.5f * (maxX - minX);
                    if (reveal || event.getActionMasked() == MotionEvent.ACTION_UP) tracking = false;
                    return reveal;
                }
                default -> tracking = false;
            }
            return false;
        }

        private void addSample(float x, float y) {
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            float delta = y - tipY;
            if (direction == 0) {
                if (Math.abs(delta) < slop) return;
                direction = delta > 0 ? 1 : -1;
            } else if (delta * direction < 0) {
                // Commit a reversal only after it moves past touch slop.
                if (Math.abs(delta) < slop) return;
                completedDistance += Math.abs(tipY - turnY);
                turnY = tipY;
                direction = -direction;
            }
            tipY = y;
        }
    }

}
