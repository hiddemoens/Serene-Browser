package org.serene.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;

import androidx.core.view.OneShotPreDrawListener;

/** Bridge Android's drag shadow and the first layout of the rebuilt workspace. */
final class DropMorph extends View {
    private static final Object ICON = new Object();

    static void bind(View card, View icon, Object item) {
        card.setTag(item);
        icon.setTag(ICON);
    }

    private record Face(Bitmap body, int color, Bitmap icon, float iconX, float iconY) {
        static Face capture(View card) {
            View icon = card.findViewWithTag(ICON);
            if (icon == null || icon.getWidth() == 0 || icon.getHeight() == 0)
                return new Face(snapshot(card), 0, null, 0, 0);
            int[] origin = new int[2], position = new int[2];
            card.getLocationInWindow(origin);
            icon.getLocationInWindow(position);
            Bitmap mark = snapshot(icon);
            float alpha = icon.getAlpha();
            icon.setAlpha(0f);
            var background = card.getBackground();
            int color = 0;
            int opacity = 0;
            if (background != null) {
                // Pre-draw runs before Android assigns the new background its bounds.
                background.setBounds(0, 0, card.getWidth(), card.getHeight());
                Bitmap sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                Canvas pixel = new Canvas(sample);
                pixel.translate(-card.getWidth() / 2f, -card.getHeight() / 2f);
                background.draw(pixel);
                color = sample.getPixel(0, 0);
                opacity = background.getAlpha();
                background.setAlpha(0);
            }
            Bitmap body = snapshot(card);
            if (background != null) background.setAlpha(opacity);
            icon.setAlpha(alpha);
            return new Face(body, color, mark, position[0] - origin[0], position[1] - origin[1]);
        }

        private static Bitmap snapshot(View view) {
            Bitmap image = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(image));
            return image;
        }
    }

    private final ViewGroup host;
    private final Face start;
    private final float x, y;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clip = new Path();
    private final RectF iconBounds = new RectF();
    private final RectF bounds = new RectF();
    private final int[] location = new int[2];
    private Face end;
    private View target;
    private float progress;
    private boolean reshape;
    private float open;

    DropMorph(ViewGroup host, View source, float x, float y) {
        super(host.getContext());
        this.host = host;
        this.x = x;
        this.y = y;
        start = Face.capture(source);
        layout(0, 0, host.getWidth(), host.getHeight());
        host.getOverlay().add(this);
    }

    void land(Object item) {
        OneShotPreDrawListener.add(host, () -> {
            target = item == null ? null : host.findViewWithTag(item);
            if (target == null || !target.isShown() || !target.getGlobalVisibleRect(new android.graphics.Rect())) {
                animate().alpha(0f).setDuration(150).withEndAction(() -> host.getOverlay().remove(this)).start();
                return;
            }
            end = Face.capture(target);
            reshape = Math.abs(start.body.getWidth() - end.body.getWidth()) > start.body.getHeight();
            target.setAlpha(0f);
            ValueAnimator motion = ValueAnimator.ofFloat(0f, 1f);
            motion.setDuration(reshape ? 590 : 380);
            motion.setInterpolator(new LinearInterpolator());
            motion.addUpdateListener(frame -> {
                progress = (float) frame.getAnimatedValue();
                invalidate();
            });
            motion.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    target.setAlpha(1f);
                    host.getOverlay().remove(DropMorph.this);
                }
            });
            motion.start();
        });
        host.invalidate();
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (end == null) {
            bounds.set(x - start.body.getWidth() / 2f, y - start.body.getHeight() / 2f,
                    x + start.body.getWidth() / 2f, y + start.body.getHeight() / 2f);
            clip.rewind();
            float radius = bounds.height() * .25f;
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
            drawSurface(canvas, start.color);
            drawFace(canvas, start, x, y, 1f);
            drawIcon(canvas, start, x, y, 1f);
            return;
        }
        host.getLocationInWindow(location);
        int left = location[0], top = location[1];
        target.getLocationInWindow(location);
        float dx = location[0] - left + end.body.getWidth() / 2f - x;
        float dy = location[1] - top + end.body.getHeight() / 2f - y;
        float travel = Jelly.settle(progress);
        open = Jelly.smooth(progress / .56f);
        float pull = 4f * open * (1f - open);
        float phase = Jelly.smooth((progress - .48f) / .52f);
        float rebound = (float) Math.sin(phase * 2 * Math.PI) * (1f - phase);
        float width = mix(start.body.getWidth(), end.body.getWidth(), open);
        float height = mix(start.body.getHeight(), end.body.getHeight(), open);
        boolean folding = start.body.getWidth() > end.body.getWidth();
        float kick = (folding ? -.29f : reshape ? .085f : .22f) * rebound;
        float cx = x + dx * travel;
        float cy = y + dy * travel;
        // The icon end moves first. The far end catches up as the waist closes.
        if (reshape) {
            float side = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1f : 1f;
            cx += side * (folding ? 1f : -1f) * height * .32f * pull;
        }
        width += height * kick;
        height *= 1f - kick + (reshape ? .035f : .14f) * pull;
        bounds.set(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2);
        traceLiquid(pull, rebound, dy, folding);
        int save = canvas.save();
        canvas.clipPath(clip);
        float blend = Jelly.smooth((open - .2f) / .6f);
        drawSurface(canvas, androidx.core.graphics.ColorUtils.blendARGB(start.color, end.color, open));
        // Keep the label clear of the icon while it travels between center and margin.
        drawFace(canvas, start, cx, cy, reshape ? 1f - Jelly.smooth(open / .18f) : 1f - blend);
        drawFace(canvas, end, cx, cy, reshape ? Jelly.smooth((open - .82f) / .18f) : blend);
        drawIcon(canvas, start, cx, cy, 1f - blend);
        drawIcon(canvas, end, cx, cy, blend);
        canvas.restoreToCount(save);
    }

    private void traceLiquid(float pull, float rebound, float dy, boolean folding) {
        float half = bounds.height() / 2f;
        float radius = Math.min(half, bounds.width() / 2f) * (.5f + .5f * pull);
        float l = bounds.left, r = bounds.right, t = bounds.top, b = bounds.bottom;
        float a = l + radius, z = r - radius;
        // Compression pushes the center out. Tension draws it in only slightly.
        float curve = !reshape ? .32f : folding ? -.34f : .14f;
        float pinch = half * curve * pull;
        float lag = half * (reshape ? .3f : 1f) * (.23f * pull * Math.signum(dy) + .25f * rebound);
        float k = radius * .448f;
        clip.rewind();
        clip.moveTo(a, t);
        clip.cubicTo(mix(a,z,.34f), t + pinch + lag, mix(a,z,.66f), t + pinch + lag, z, t);
        clip.cubicTo(r-k,t, r,t+k, r,t+radius);
        clip.lineTo(r,b-radius);
        clip.cubicTo(r,b-k, r-k,b, z,b);
        clip.cubicTo(mix(a,z,.66f), b - pinch + lag, mix(a,z,.34f), b - pinch + lag, a,b);
        clip.cubicTo(l+k,b, l,b-k, l,b-radius);
        clip.lineTo(l,t+radius);
        clip.cubicTo(l,t+k, l+k,t, a,t);
        clip.close();
    }

    private void drawSurface(Canvas canvas, int color) {
        if (android.graphics.Color.alpha(color) == 0) return;
        paint.setColor(color);
        canvas.drawPath(clip, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(((BrowserActivity) getContext()).ui.tileEdgeColor());
        canvas.drawPath(clip, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawFace(Canvas canvas, Face face, float cx, float cy, float alpha) {
        if (alpha <= 0f) return;
        paint.setAlpha(Math.round(255 * alpha));
        if (end != null && !reshape) canvas.drawBitmap(face.body, null, bounds, paint);
        else canvas.drawBitmap(face.body, cx - face.body.getWidth() / 2f, cy - face.body.getHeight() / 2f, paint);
    }

    private void drawIcon(Canvas canvas, Face face, float cx, float cy, float alpha) {
        if (face.icon == null || alpha <= 0f) return;
        Face dest = end == null ? start : end;
        float t = open;
        float size = mix(start.icon == null ? 0 : start.icon.getWidth(), dest.icon == null ? 0 : dest.icon.getWidth(), t);
        float left = cx + mix(start.iconX - start.body.getWidth() / 2f, dest.iconX - dest.body.getWidth() / 2f, t);
        if (reshape) {
            float margin = (bounds.width() - mix(start.body.getWidth(), dest.body.getWidth(), t)) / 2f;
            left -= getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -margin : margin;
        }
        float top = cy + mix(start.iconY - start.body.getHeight() / 2f, dest.iconY - dest.body.getHeight() / 2f, t);
        paint.setAlpha(Math.round(alpha * 255));
        iconBounds.set(left, top, left + size, top + size);
        canvas.drawBitmap(face.icon, null, iconBounds, paint);
    }
}
