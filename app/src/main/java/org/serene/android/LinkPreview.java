package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

final class LinkPreview extends Dialog {
    final GeckoSession session;
    private final Tab source;
    private final String spaceId;
    private final BrowserActivity activity;
    private final SereneChrome ui;
    private final GeckoView page;
    private final FrameLayout stage;
    private final LinearLayout bubbles;
    private final ColorDrawable shade = new ColorDrawable(0x69000000);
    private final PointF origin;
    private ValueAnimator motion;
    private long nextResize;
    private float progress, offsetX, railGrowth, pull, collect;
    private float radius;
    private View chosen;
    private boolean leaving, absorbing, promoted;

    LinkPreview(BrowserActivity activity, SereneChrome ui, Tab source, GeckoSession session, String url,
                Runnable openTab, Runnable openSplit) {
        super(activity);
        this.activity = activity;
        this.ui = ui;
        this.session = session;
        this.source = source;
        spaceId = activity.currentSpace().id;
        origin = activity.browser.previewOrigin();
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setWindowAnimations(0);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        stage = new FrameLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) page.getLayoutParams();
                if (nextResize == 0) {
                    params.width = Math.max(1, Math.min(Math.min(MeasureSpec.getSize(widthSpec), activity.panes.getWidth()) - ui.dp(90), ui.dp(800)));
                    params.height = Math.max(1, MeasureSpec.getSize(heightSpec) - ui.dp(32));
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        stage.setBackground(shade);
        stage.setClipChildren(false);
        stage.setClipToPadding(false);
        ui.bindClick(stage, this::cancel);
        stage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        page = new GeckoView(activity);
        page.setActivityContextDelegate(() -> activity);
        GeckoTexture.configure(page);
        page.setSession(session);
        setAddress(url);
        page.setBackgroundColor(ui.resolve(PANEL));
        page.setElevation(ui.dp(10));
        page.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        page.setClipToOutline(true);
        page.setForeground(new LayerDrawable(new Drawable[]{activity.backdrop()}) {
            private final Path inside = new Path();

            @Override public void draw(Canvas canvas) {
                float inset = 4f / Math.max(1, page.getScaleX());
                float innerRadius = Math.max(0, radius - inset);
                inside.rewind();
                inside.addRoundRect(inset, inset,
                        page.getWidth() - inset, page.getHeight() - inset,
                        innerRadius, innerRadius, Path.Direction.CW);
                int save = canvas.save();
                canvas.clipOutPath(inside);
                super.draw(canvas);
                canvas.restoreToCount(save);
            }

        });
        bubbles = new LinearLayout(activity) {
            private final SpaceBackdrop liquid = activity.backdrop();
            private final Path neck = new Path();

            private final RectF drop = new RectF();
            private final Matrix turn = new Matrix();

            @Override protected void dispatchDraw(Canvas canvas) {
                if (absorbing && pull < 1) {
                    neck.rewind();
                    float cx = getWidth() / 2f;
                    float cy = chosen.getY() + chosen.getHeight() / 2f;
                    float r = cx * chosen.getScaleX();
                    if (pull > 0 && r > 0) {
                        // Rotate the hiding toolbar's bottom edge onto Glance's right rim.
                        float edge = -ui.dp(10) + railGrowth;
                        float x = Math.max(edge + r + 1, chosen.getX() + cx);
                        drop.set(cy - r, -x - r, cy + r, -x + r);
                        PageToolbar.traceEdgePull(neck, drop, -edge, Jelly.smooth(pull / .32f),
                                radius * page.getScaleY(), radius * page.getScaleX());
                        turn.setRotate(90);
                        neck.transform(turn);
                    } else {
                        for (int i = 0; i < getChildCount(); i++) {
                            View button = getChildAt(i);
                            float x = button.getX() + cx, y = button.getY() + button.getHeight() / 2f;
                            float size = cx * button.getScaleX();
                            neck.addCircle(x, y, size, Path.Direction.CW);
                            if (button != chosen && size > 0 && collect > 0) {
                                float distance = Math.abs(y - cy);
                                if (distance > ui.dp(60)) continue;
                                Jelly.bridge(neck, cx, cy, x, y, r, size, collect);
                            }
                        }
                    }
                    int save = canvas.save();
                    canvas.clipPath(neck);
                    liquid.setBounds(-ui.dp(48), -ui.dp(10), getWidth() + ui.dp(10), getHeight());
                    liquid.draw(canvas);
                    canvas.restoreToCount(save);
                }
                super.dispatchDraw(canvas);
            }
        };
        bubbles.setTranslationZ(ui.dp(12));
        bubbles.setOrientation(LinearLayout.VERTICAL);
        bubbles.setClipChildren(false);
        bubble(R.drawable.ic_close, "Close preview", this::cancel);
        bubble(R.drawable.ic_glance_expand, "Open in tab", () -> leave(openTab, false));
        if (openSplit != null) bubble(landscape() ? R.drawable.ic_split_side_by_side : R.drawable.ic_split_stacked,
                "Open in split", () -> leave(openSplit, true));

        stage.addView(page, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        stage.addView(bubbles, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int[] pane = new int[2], dialog = new int[2];
            activity.panes.getLocationOnScreen(pane);
            stage.getLocationOnScreen(dialog);
            offsetX = pane[0] - dialog[0] + (activity.panes.getWidth() - stage.getWidth()) / 2f - ui.dp(29);
            if (!leaving) reveal(progress);
        });
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (!leaving) reveal(progress);
        });
        setContentView(stage);
        window.setLayout(-1, -1);
        reveal(0);
        stage.postOnAnimation(() -> {
            if (!isShowing() || leaving) return;
            animate(360, this::reveal, null);
        });
    }

    boolean belongsTo(Tab tab) {
        var space = activity.currentSpace();
        return source == tab && spaceId.equals(space.id) && source.session.isOpen()
                && !activity.spaceAccess.spaceLocks.requiresUnlock(space);
    }

    private boolean landscape() {
        return activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void bubble(int icon, String label, Runnable click) {
        View button = ui.icon(icon, TEXT, label, null);
        ui.action(button, Color.TRANSPARENT, 24, () -> {
            if (leaving) return;
            chosen = button;
            button.setTranslationZ(ui.dp(3));
            click.run();
        });
        var ripple = button.getBackground();
        button.setBackground(activity.backdrop());
        button.setForeground(ripple);
        button.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        button.setClipToOutline(true);
        button.setElevation(ui.dp(5));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        params.bottomMargin = ui.dp(10);
        bubbles.addView(button, params);
    }

    void setAddress(String url) {
        page.setContentDescription(Uri.parse(url).getAuthority());
    }

    private void reveal(float p) {
        progress = p;
        int[] location = new int[2];
        stage.getLocationOnScreen(location);
        float dx = origin == null ? 0 : origin.x - location[0] - stage.getWidth() / 2f;
        float dy = origin == null ? 0 : origin.y - location[1] - page.getTop() - page.getHeight() / 2f;
        page.setTranslationX(dx * (1 - p) + offsetX * p);
        page.setTranslationY(dy * (1 - p));
        page.setScaleX(.04f + .96f * p);
        page.setScaleY(.02f + .98f * p);
        page.setAlpha(Math.min(1, p * 4));
        round(ui.dp(26));
        controls(p, Math.max(0, (p - .55f) / .45f));
    }

    private void round(float value) {
        radius = value;
        page.invalidateOutline();
        page.invalidate();
    }

    private void controls(float dim, float visible) {
        shade.setAlpha(Math.round(105 * dim));
        float edge = (page.getWidth() / 2f) * page.getScaleX();
        bubbles.setTranslationX(page.getTranslationX() + edge + ui.dp(34) - ui.dp(84) * (1 - visible));
        bubbles.setTranslationY(page.getTop() + page.getTranslationY()
                + (page.getHeight() - bubbles.getHeight()) / 2f * (1 - visible));
        bubbles.setAlpha(visible);
        bubbles.setScaleX(visible);
        bubbles.setScaleY(visible);
    }

    @Override public void cancel() {
        leave(null, false);
    }

    private void leave(Runnable action, boolean split) {
        if (leaving) return;
        leaving = true;
        if (motion != null) motion.cancel();
        if (chosen == null) {
            float start = progress;
            animate(215, p -> reveal(start * (1 - p)), this::dismiss);
            return;
        }
        int[] target = new int[2], window = new int[2];
        activity.panes.getLocationOnScreen(target);
        stage.getLocationOnScreen(window);
        int width = activity.panes.getWidth(), height = activity.panes.getHeight();
        boolean side = split && landscape();
        boolean rtl = side && activity.panes.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int w = side ? (width - ui.dp(2) + 1) / 2 : width;
        int h = split && !side ? (height - ui.dp(2) + 1) / 2 : height;
        float dx = target[0] - window[0] + (rtl ? w / 2f : width - w / 2f) - page.getLeft() - page.getWidth() / 2f;
        float dy = target[1] - window[1] + height - h / 2f - page.getTop() - page.getHeight() / 2f;
        // Capture the resting bounds once. Promotion frames change the actual Gecko viewport.
        int startWidth = page.getWidth(), startHeight = page.getHeight();
        int startLeft = page.getLeft(), startTop = page.getTop();
        absorbing = true;
        // Child views keep their icons. Paint the merging surface once, without internal shadows.
        for (int i = 0; i < bubbles.getChildCount(); i++) {
            View button = bubbles.getChildAt(i);
            button.setElevation(0);
            button.setTranslationZ(0);
            button.setBackground(null);
        }
        chosen.setTranslationZ(1);
        int playbackMs = COLLECT_MS + DRAIN_MS + (action == null ? 140 : split ? 230 : 180);
        float contactEnd = (COLLECT_MS + DRAIN_MS) / (float) playbackMs;
        animate(playbackMs, time -> {
            float p = Jelly.smooth((time - contactEnd) / (1 - contactEnd));
            float gain = absorb(time * playbackMs) * (1 - p);
            railGrowth = ui.dp(22) * gain;
            // Hold the bead outside the rim until its contents have flowed through the neck.
            float remaining = chosen.getWidth() * chosen.getScaleX() / 2f;
            float gap = ui.dp(9) * (1 - pull);
            chosen.setTranslationX(pull == 0 ? 0 : -Math.max(0, ui.dp(34) - railGrowth - remaining - gap));
            if (action == null && time >= contactEnd) {
                reveal(1 - p);
                page.setTranslationX(page.getTranslationX() + ui.dp(12) * gain);
                page.setScaleX(page.getScaleX() + ui.dp(34) * gain / page.getWidth());
                page.setScaleY(page.getScaleY() + ui.dp(14) * gain / page.getHeight());
                return;
            }
            if (time >= contactEnd) {
                FrameLayout.LayoutParams bounds = (FrameLayout.LayoutParams) page.getLayoutParams();
                int widthPx = Math.round(startWidth + (w - startWidth) * p + ui.dp(34) * gain);
                int heightPx = Math.round(startHeight + (h - startHeight) * p + ui.dp(14) * gain);
                int left = Math.round(startLeft + offsetX + (dx - offsetX) * p
                        + ui.dp(12) * gain + (startWidth - widthPx) / 2f);
                int top = Math.round(startTop + dy * p + (startHeight - heightPx) / 2f);
                // Commit the final viewport early so Gecko can reflow during the easing tail.
                long now = System.nanoTime();
                boolean settle = p >= .96f;
                boolean resize = settle || now >= nextResize;
                if (resize) {
                    nextResize = now + RESIZE_INTERVAL_NS;
                    int layoutWidth = settle ? w : widthPx;
                    int layoutHeight = settle ? h : heightPx;
                    if (bounds.width != layoutWidth || bounds.height != layoutHeight) {
                        bounds.width = layoutWidth;
                        bounds.height = layoutHeight;
                        page.setLayoutParams(bounds);
                    }
                }
                // The centered viewport follows the animated rectangle even between layouts.
                page.setScaleX(widthPx / (float) bounds.width);
                page.setScaleY(heightPx / (float) bounds.height);
                page.setTranslationX(left + (widthPx - bounds.width) / 2f - (stage.getWidth() - bounds.width) / 2);
                page.setTranslationY(top + (heightPx - bounds.height) / 2f - (stage.getHeight() - bounds.height) / 2);
                if (split) activity.panes.previewSplit(side, p, resize, settle);
                round(ui.dp(26) * (1 - p));
                shade.setAlpha(Math.round(105 * (1 - p)));
                return;
            }
            page.setTranslationX(offsetX + ui.dp(12) * gain);
            page.setTranslationY(0);
            page.setScaleX(1 + ui.dp(34) * gain / startWidth);
            page.setScaleY(1 + ui.dp(14) * gain / startHeight);
            controls(1, 1);
            bubbles.setTranslationX(bubbles.getTranslationX() - railGrowth);
            bubbles.setTranslationY(page.getTop() + page.getTranslationY()
                    + page.getHeight() / 2f - (page.getHeight() / 2f) * page.getScaleY());
        }, () -> {
            Runnable finish = () -> {
                if (!isShowing()) return;
                promoted = action != null;
                dismiss();
                if (action != null) action.run();
            };
            // Let the final layout reach Gecko before transferring the session.
            if (action != null) stage.postOnAnimation(finish);
            else finish.run();
        });
    }

    private static final long RESIZE_INTERVAL_NS = 25_000_000L;
    private static final int COLLECT_MS = 133;
    private static final int DRAIN_MS = 300;

    private float absorb(float elapsedMs) {
        // As in DropMorph, tension peaks halfway through the shape change.
        collect = Jelly.smooth(elapsedMs / COLLECT_MS);
        float stretch = 4 * collect * (1 - collect);
        for (int i = 0; i < bubbles.getChildCount(); i++) {
            View button = bubbles.getChildAt(i);
            if (button == chosen) continue;
            float size = 1 - Jelly.smooth((collect - .48f) / .52f);
            button.setTranslationY((chosen.getTop() - button.getTop()) * collect);
            button.setAlpha(1 - Jelly.smooth(collect / .65f));
            button.setScaleX(size * (1 - .24f * stretch));
            button.setScaleY(size * (1 + .26f * stretch));
        }
        pull = Jelly.smooth((elapsedMs - COLLECT_MS) / DRAIN_MS);
        float swell = 1 + .18f * Jelly.smooth((collect - .3f) / .7f);
        float drained = Jelly.smooth((pull - .18f) / .82f);
        float size = swell * (1 - drained);
        chosen.setScaleX(size);
        chosen.setScaleY(size);
        chosen.setAlpha(1 - Jelly.smooth(pull / .45f));

        // Transfer the lost area into the card instead of moving a solid disc across it.
        float remaining = 1 - drained;
        float growth = 1 - remaining * remaining;
        bubbles.invalidate();
        return growth;
    }

    private void animate(long duration, java.util.function.Consumer<Float> frame, Runnable end) {
        motion = absorbing ? ValueAnimator.ofFloat(0, 1) : Jelly.spring(0, 1);
        motion.setDuration(duration);
        if (absorbing) motion.setInterpolator(null);
        motion.addUpdateListener(a -> frame.accept((float) a.getAnimatedValue()));
        if (end != null) motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                end.run();
            }
        });
        motion.start();
    }

    @Override protected void onStop() {
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
        }
        activity.panes.finishSplitPreview();
        page.releaseSession();
        if (!promoted && session.isOpen()) session.close();
        super.onStop();
    }
}
