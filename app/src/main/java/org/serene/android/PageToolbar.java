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
    private final RectF pillFrame = new RectF();
    private final Path pillClip = new Path();
    private final Path downloadMelt = new Path();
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
                outline.setRoundRect(pillBounds, PillShape.radius(pillBounds.width(), pillBounds.height()));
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
        pillFrame.set(pillBounds);
        PillShape.setPath(pillClip, pillFrame, 0);
        PillShape.setPath(pillEdge, pillFrame, edge.getStrokeWidth() / 2f);
        if (searchOutline != null) searchOutline.setBounds(pillBounds);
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
        downloadMelt.rewind();
        if (dockBubble == null || dockProgress >= .985f || dockProgress <= .01f) return;
        float cap = getHeight() * .5f;
        float center = dockBubble.getX() + dockBubble.getWidth() * .5f - getX();
        float direction = center > getWidth() * .5f ? 1f : -1f;
        float origin = direction > 0 ? getWidth() - cap : cap;
        float distance = Math.abs(center - origin);
        float radius = cap + (dockBubble.getWidth() * .5f - cap) * smooth(dockProgress / .8f);
        float neck = 1f - smooth((dockProgress - .18f) / .8f);
        float blend = cap * .57f * Math.min(1f, neck * 6f) * Math.min(1f, dockProgress * 7f);
        float waist = cap * .72f * neck;
        float extent = Math.max(cap, distance + radius) + blend;
        // The horizontal section is symmetric. Sample only the changing end of the bar.
        float far = direction > 0 ? cap : getWidth() - cap;
        downloadMelt.moveTo(far, cap - direction * cap);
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
                    float field = union(bar, drop, blend);
                    float end = Math.max(0f, x - distance);
                    float bridge = (float) Math.sqrt(end * end + y * y) - waist;
                    if (union(field, bridge, blend) < 0f) low = y;
                    else high = y;
                }
                float px = origin + direction * x;
                float py = cap + direction * side * low;
                downloadMelt.lineTo(px, py);
            }
        }
        downloadMelt.arcTo(far - cap, 0f, far + cap, 2f * cap,
                direction > 0 ? 90f : 270f, 180f, false);
        downloadMelt.close();
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private static float union(float a, float b, float softness) {
        float overlap = Math.max(0f, softness - Math.abs(a - b));
        return Math.min(a, b) - overlap * overlap / (4f * softness);
    }

    @Override public void draw(Canvas canvas) {
        traceDock();
        if (!downloadMelt.isEmpty() && getBackground() != null) {
            drawDownloadMelt(canvas);
            return;
        }
        int save = canvas.save();
        canvas.clipPath(pillClip);
        drawUnclippedContent(canvas);
        canvas.restoreToCount(save);

        canvas.drawPath(pillEdge, edge);
        // Draw the entire halo on the same canvas, including light beyond the pill.
        if (searchOutline != null) searchOutline.draw(canvas);
    }

    private void drawDownloadMelt(Canvas canvas) {
        downloadMelt.computeBounds(meltBounds, true);
        int save = canvas.save();
        canvas.clipPath(downloadMelt);
        int backdropSave = canvas.save();
        canvas.translate(meltBounds.left, meltBounds.top);
        canvas.scale(meltBounds.width() / getWidth(), meltBounds.height() / getHeight());
        getBackground().setBounds(0, 0, getWidth(), getHeight());
        getBackground().draw(canvas);
        canvas.restoreToCount(backdropSave);
        dispatchDraw(canvas);
        canvas.restoreToCount(save);

        // Only stroke the outside silhouette, never the seam between the contours.
        float width = edge.getStrokeWidth();
        if (width > 0) {
            int edgeSave = canvas.save();
            canvas.clipOutPath(downloadMelt);
            edge.setStrokeWidth(width * 2f);
            canvas.drawPath(downloadMelt, edge);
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

        boolean onTouch(MotionEvent event, float requiredDistance) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    tracking = event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER;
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
                    boolean reveal = distance > requiredDistance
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
