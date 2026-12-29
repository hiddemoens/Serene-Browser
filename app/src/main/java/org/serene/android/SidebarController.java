package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.PointF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class SidebarController {
    private final BrowserActivity activity;

    SidebarController(BrowserActivity activity) {
        this.activity = activity;
    }

    WorkspaceSidebar.Presentation sidebarPresentation = WorkspaceSidebar.Presentation.DOCKED;
    static final int FLOATING_SIDEBAR_INSET = 12;
    private static final int FLOATING_SIDEBAR_TOP = 24;
    private static final int SIDEBAR_SWIPE_START = 12;
    static final int SIDEBAR_SWIPE_COMMIT = 48;
    private static final int SIDEBAR_MORPH_TRAVEL = 68;
    private record SidebarSwipeStart(WorkspaceSidebar.Presentation presentation, int firstId, int secondId,
                                     float firstX, float firstY, float secondX, float secondY) {}
    SidebarSwipeStart sidebarSwipeStart;
    private WorkspaceSidebar.Swipe sidebarSwipeDirection;
    boolean sidebarSwipeOwned;
    boolean sidebarSwipePreview;
    boolean multiTouchStream;
    float sidebarSwipeProgress;
    private final android.graphics.Path liquid = new android.graphics.Path();
    private float fingerY;
    private float sidebarReveal = 1f;
    private final int[] viewportLocation = new int[2];
    ValueAnimator sidebarSwipeSettle;
    private android.graphics.PointF sidebarOutsideTap;
    ScrollView sidebarScroll;
    private String sidebarSpaceId;

    void updateWorkspaceSidebar() {
        if (sidebarSwipePreview) return;
        updateWorkspaceSidebar(null);
        if ((activity.toolbar.getParent() == activity.sidebarAddress) != (workspaceSidebarWidth() > 0)) {
            boolean editing = activity.address.hasFocus();
            activity.pageControls.positionBar(activity.screen);
            if (editing) activity.address.requestFocus();
        }
    }

    private String widthPreference() {
        // Hidden sidebars reveal into floating mode. The Space screen always docks.
        return activity.screen == Screen.PAGE && sidebarPresentation != WorkspaceSidebar.Presentation.DOCKED
                ? "floatingSidebarWidthDp" : "sidebarWidthDp";
    }

    int workspaceSidebarWidth() {
        if (activity.screen != Screen.SPACE && activity.screen != Screen.PAGE || activity.pageControls.compactPage() || activity.fullscreenSession != null
                || activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace())
                || activity.screen == Screen.PAGE && (activity.sessionController.current() == null || activity.sessionController.current().standalone())) return 0;
        Configuration config = activity.getResources().getConfiguration();
        int width = WorkspaceSidebar.widthDp(config.screenWidthDp, config.smallestScreenWidthDp, activity.prefs.mobileView());
        int saved = activity.prefs.choice(widthPreference());
        return width == 0 || saved == 0 ? width : WorkspaceSidebar.clampWidth(config.screenWidthDp, saved);
    }

    private float resizeStartX = Float.NaN, resizeStartY;
    private int startWidth, resizeWidth;
    private boolean resizing;

    boolean handleResize(MotionEvent event) {
        int action = event.getActionMasked();
        View sidebar = activity.workspaceSidebar;
        boolean rtl = sidebar.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        if (action == MotionEvent.ACTION_DOWN) {
            resizeStartX = Float.NaN;
            resizing = false;
            if (!sidebar.isShown() || activity.workspaceDrag.tabDrag != null
                    || sidebarSwipePreview || activity.fullscreenSession != null) return false;
            int[] location = new int[2];
            sidebar.getLocationInWindow(location);
            int edge = location[0] + (rtl ? 0 : sidebar.getWidth());
            if (Math.abs(event.getX() - edge) <= activity.ui.dp(10)
                    && event.getY() >= location[1] && event.getY() < location[1] + sidebar.getHeight()) {
                resizeStartX = event.getX();
                resizeStartY = event.getY();
                startWidth = resizeWidth = workspaceSidebarWidth();
            }
            return false;
        }
        if (Float.isNaN(resizeStartX)) return false;
        if (!resizing && (event.getPointerCount() > 1 || action != MotionEvent.ACTION_MOVE)) {
            resizeStartX = Float.NaN;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - resizeStartX;
            if (!resizing) {
                int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
                float dy = Math.abs(event.getY() - resizeStartY);
                if (dy > slop && dy > Math.abs(dx)) {
                    resizeStartX = Float.NaN;
                    return false;
                }
                if (Math.abs(dx) <= slop) return false;
                activity.cancelChildTouch(event);
                sidebarOutsideTap = null;
                resizing = true;
            }
            float density = activity.getResources().getDisplayMetrics().density;
            resizeWidth = WorkspaceSidebar.clampWidth(activity.getResources().getConfiguration().screenWidthDp,
                    startWidth + Math.round((rtl ? -dx : dx) / density));
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_CANCEL) resizeWidth = startWidth;
            else activity.prefs.choose(widthPreference(), resizeWidth);
            resizeStartX = Float.NaN;
            resizing = false;
        }
        var params = sidebar.getLayoutParams();
        if (params.width != activity.ui.dp(resizeWidth)) {
            params.width = activity.ui.dp(resizeWidth);
            sidebar.setLayoutParams(params);
            sidebar.invalidateOutline();
        }
        return true;
    }

    boolean handleSidebarOutsideTap(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            sidebarOutsideTap = null;
            if (!sidebarSwipePreview && sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING
                    && canChangeSidebar() && !insideView(activity.workspaceSidebar, event.getX(), event.getY(), activity.workspaceSidebar.getWidth())) {
                sidebarOutsideTap = new android.graphics.PointF(event.getX(), event.getY());
            }
        } else if (sidebarOutsideTap != null) {
            int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1
                    || Math.abs(event.getX() - sidebarOutsideTap.x) > slop
                    || Math.abs(event.getY() - sidebarOutsideTap.y) > slop) {
                sidebarOutsideTap = null;
            } else if (action == MotionEvent.ACTION_UP) {
                sidebarOutsideTap = null;
                activity.cancelChildTouch(event);
                setSidebarPresentation(WorkspaceSidebar.Presentation.HIDDEN);
                return true;
            }
        }
        return false;
    }

    private boolean insideView(View target, float x, float y, int width) {
        int[] location = new int[2];
        target.getLocationInWindow(location);
        return x >= location[0] && x < location[0] + width
                && y >= location[1] && y < location[1] + target.getHeight();
    }

    SidebarSwipeStart startSidebarSwipe(MotionEvent event) {
        if (!canChangeSidebar() || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER
                || event.getToolType(1) != MotionEvent.TOOL_TYPE_FINGER) return null;
        boolean hidden = sidebarPresentation == WorkspaceSidebar.Presentation.HIDDEN;
        View target = hidden ? activity.workspaceViewport : activity.workspaceSidebar;
        int width = hidden ? sidebarSlideDistance() : target.getWidth();
        for (int i = 0; i < 2; i++) {
            if (!insideView(target, event.getX(i), event.getY(i), width)) return null;
        }
        return new SidebarSwipeStart(sidebarPresentation, event.getPointerId(0), event.getPointerId(1),
                event.getX(0), event.getY(0), event.getX(1), event.getY(1));
    }

    boolean moveSidebarSwipe(MotionEvent event) {
        var start = sidebarSwipeStart;
        int first = event.findPointerIndex(start.firstId());
        int second = event.findPointerIndex(start.secondId());
        if (first < 0 || second < 0 || !canChangeSidebar() || start.presentation() != sidebarPresentation) {
            if (sidebarSwipePreview) settleSidebarSwipe(false);
            else sidebarSwipeStart = null;
            return false;
        }
        float firstX = event.getX(first) - start.firstX();
        float firstY = event.getY(first) - start.firstY();
        float secondX = event.getX(second) - start.secondX();
        float secondY = event.getY(second) - start.secondY();
        if (!sidebarSwipePreview) {
            sidebarSwipeDirection = start.presentation().swipe(firstX, firstY, secondX, secondY,
                    activity.ui.dp(SIDEBAR_SWIPE_START));
            if (sidebarSwipeDirection == null) return false;
            sidebarSwipePreview = true;
            if (sidebarSwipeDirection == WorkspaceSidebar.Swipe.RIGHT) {
                updateWorkspaceSidebar(null);
                activity.workspaceSidebar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            } else if (sidebarSwipeDirection == WorkspaceSidebar.Swipe.DOWN) {
                activity.workspaceSidebar.setBackground(activity.backdrop());
                activity.workspaceSidebar.setClipToOutline(true);
                activity.workspaceSidebar.setElevation(activity.ui.dp(12));
            }
        }
        activity.workspaceViewport.getLocationInWindow(viewportLocation);
        fingerY = (event.getY(first) + event.getY(second)) * .5f - viewportLocation[1]
                - activity.ui.dp(FLOATING_SIDEBAR_TOP);
        drawSidebarSwipe(swipeProgress(sidebarSwipeDirection.travel(firstX, firstY, secondX, secondY)));
        return true;
    }

    float swipeProgress(float travel) {
        int slop = activity.ui.dp(SIDEBAR_SWIPE_START);
        int distance = switch (sidebarSwipeDirection) {
            case RIGHT, LEFT -> sidebarSlideDistance();
            case DOWN, UP -> activity.ui.dp(SIDEBAR_MORPH_TRAVEL);
        };
        return Math.max(0, Math.min(1, (travel - slop) / Math.max(1, distance)));
    }

    private int sidebarSlideDistance() {
        return activity.ui.dp(workspaceSidebarWidth() + FLOATING_SIDEBAR_INSET);
    }

    private final android.graphics.RectF panel = new android.graphics.RectF();

    private float sidebarRadius(int w, int h) {
        float d = activity.ui.dp(46);
        float expand = Jelly.smooth((sidebarReveal - .16f) / .77f);
        float tall = Jelly.smooth((sidebarReveal - .3f) / .7f);
        float center = Math.max(d, Math.min(h - d, fingerY));
        float pull = 4f * expand * (1f - expand);
        float left = d * .24f * pull * (1f - expand);
        panel.set(left, (center - d/2) * (1f - tall),
                left + d + (w - d) * expand, h - (h - center - d/2) * (1f - tall));
        // Stay almost circular while the bead grows, relaxing only as the panel docks.
        float round = 1f - Jelly.smooth((sidebarReveal - .52f) / .46f);
        float cap = .5f * Math.min(panel.width(), panel.height());
        float resting = Math.min(cap, activity.ui.dp(18));
        return resting + (cap - resting) * round;
    }

    void sidebarOutline(View view, android.graphics.Outline outline) {
        float radius = sidebarRadius(view.getWidth(), view.getHeight());
        boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int left = Math.round(rtl ? view.getWidth() - panel.right : panel.left);
        outline.setRoundRect(left, Math.round(panel.top), left + Math.round(panel.width()),
                Math.round(panel.bottom), radius);
        outline.setAlpha(Jelly.smooth((sidebarReveal - .3f) / .7f));
    }

    boolean drawLiquidSidebar(android.graphics.Canvas canvas, View sidebar) {
        if (sidebarReveal >= 1f || sidebar.getBackground() == null) return false;
        int w = sidebar.getWidth(), h = sidebar.getHeight();
        if (w == 0 || h == 0) return false;
        float d = activity.ui.dp(46);
        float inset = activity.ui.dp(FLOATING_SIDEBAR_INSET);
        float t = sidebarReveal;
        float center = Math.max(d, Math.min(h - d, fingerY));
        float r = sidebarRadius(w, h);
        float left = panel.left, top = panel.top, bottom = panel.bottom;
        liquid.rewind();
        liquid.addRoundRect(panel, r, r, android.graphics.Path.Direction.CW);

        // Add the tether with the same winding. Its shoulders overlap the surface
        // inside the straight edge, leaving all four corner arcs independent.
        float edge = -inset - sidebar.getTranslationX()
                * (sidebar.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1) - 1f;
        float neck = 1f - Jelly.smooth((t - .72f) / .27f);
        if (neck > 0f && edge < left) {
            float shoulder = Math.min(d * 1.15f, (bottom - top) * .32f) * neck;
            float anchor = Math.max(top + shoulder, Math.min(bottom - shoulder, center));
            float waist = shoulder * .5f;
            float join = (edge + left) * .5f;
            float inside = left + r;
            liquid.moveTo(inside, anchor + shoulder);
            liquid.cubicTo(left, anchor + shoulder, left, anchor + waist, join, anchor + waist);
            liquid.cubicTo(edge, anchor + waist, edge, anchor + shoulder, edge, anchor + shoulder);
            liquid.lineTo(edge, anchor - shoulder);
            liquid.cubicTo(edge, anchor - shoulder, edge, anchor - waist, join, anchor - waist);
            liquid.cubicTo(left, anchor - waist, left, anchor - shoulder, inside, anchor - shoulder);
            liquid.close();
        }

        boolean rtl = sidebar.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        if (rtl) canvas.scale(-1, 1, w / 2f, 0);
        canvas.clipPath(liquid);
        if (rtl) canvas.scale(-1, 1, w / 2f, 0);
        canvas.save();
        float extra = Math.max(0, -edge);
        canvas.scale(1f + extra / w, 1f, rtl ? 0 : w, 0);
        sidebar.getBackground().setBounds(0, 0, w, h);
        sidebar.getBackground().draw(canvas);
        canvas.restore();
        return true;
    }

    private void drawSidebarSwipe(float progress) {
        sidebarSwipeProgress = progress;
        float inset = activity.ui.dp(FLOATING_SIDEBAR_INSET);
        float top = activity.ui.dp(FLOATING_SIDEBAR_TOP);
        float towardEnd = activity.workspaceViewport.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
        switch (sidebarSwipeDirection) {
            case RIGHT, LEFT -> {
                float visible = sidebarSwipeDirection == WorkspaceSidebar.Swipe.RIGHT ? progress : 1f - progress;
                ViewGroup sidebar = activity.workspaceSidebar;
                sidebarReveal = Math.max(0f, Math.min(1f, visible));
                float emerge = Jelly.smooth(sidebarReveal / .28f);
                float dock = 1f - Jelly.smooth((sidebarReveal - .89f) / .11f);
                sidebar.setTranslationX(-towardEnd * (inset * dock + activity.ui.dp(46) * (1f - emerge)));
                sidebar.setPivotX(towardEnd > 0 ? 0 : sidebar.getWidth());
                sidebar.setScaleX(1f + .35f * (visible - sidebarReveal));
                float content = Jelly.smooth((sidebarReveal - .69f) / .29f);
                for (int i = 0; i < sidebar.getChildCount(); i++) sidebar.getChildAt(i).setAlpha(content);
                sidebar.setClipToOutline(sidebarReveal >= 1f);
                sidebar.invalidateOutline();
                sidebar.invalidate();
            }
            case DOWN, UP -> {
                boolean down = sidebarSwipeDirection == WorkspaceSidebar.Swipe.DOWN;
                float height = activity.workspaceViewport.getHeight();
                float floatingHeight = Math.max(1, height - top - inset);
                float fromHeight = down ? Math.max(1, height) : floatingHeight;
                float stretch = (float) Math.sin(Math.PI * progress);
                activity.workspaceSidebar.setPivotX(towardEnd > 0 ? 0 : activity.workspaceSidebar.getWidth());
                activity.workspaceSidebar.setScaleX(1f - .035f * stretch);
                activity.workspaceSidebar.setPivotY(0);
                activity.workspaceSidebar.setTranslationX((down ? 1 : -1) * towardEnd * inset * progress);
                activity.workspaceSidebar.setTranslationY((down ? 1 : -1) * top * progress);
                activity.workspaceSidebar.setScaleY(1 + ((down ? floatingHeight : height) / fromHeight - 1) * progress + .017f * stretch);
            }
        }
    }

    void settleSidebarSwipe(boolean commit) {
        var destination = sidebarSwipeDirection.destination;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishSidebarSwipe(commit, destination);
            return;
        }
        ValueAnimator settle = ValueAnimator.ofFloat(sidebarSwipeProgress, commit ? 1 : 0);
        sidebarSwipeSettle = settle;
        settle.setDuration(340);
        settle.setInterpolator(Jelly::settle);
        settle.addUpdateListener(animation -> drawSidebarSwipe((float) animation.getAnimatedValue()));
        settle.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (sidebarSwipeSettle == settle) finishSidebarSwipe(commit, destination);
            }
        });
        settle.start();
    }

    private void finishSidebarSwipe(boolean commit, WorkspaceSidebar.Presentation destination) {
        sidebarSwipeSettle = null;
        clearSidebarSwipe();
        if (commit && canChangeSidebar()) setSidebarPresentation(destination);
        else updateWorkspaceSidebar();
    }

    void clearSidebarSwipe() {
        sidebarSwipeStart = null;
        sidebarSwipeDirection = null;
        sidebarOutsideTap = null;
        ValueAnimator settle = sidebarSwipeSettle;
        sidebarSwipeSettle = null;
        if (settle != null) settle.cancel();
        if (!sidebarSwipePreview) return;
        sidebarSwipePreview = false;
        if (sidebarReveal != 1f) {
            sidebarReveal = 1f;
            activity.workspaceSidebar.setClipToOutline(true);
            activity.workspaceSidebar.invalidateOutline();
            activity.workspaceSidebar.invalidate();
            for (int i = 0; i < activity.workspaceSidebar.getChildCount(); i++)
                activity.workspaceSidebar.getChildAt(i).setAlpha(1f);
        }
        activity.workspaceSidebar.setTranslationX(0);
        activity.workspaceSidebar.setTranslationY(0);
        activity.workspaceSidebar.setScaleY(1);
        activity.workspaceSidebar.setScaleX(1);
        activity.workspaceSidebar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private boolean canChangeSidebar() {
        return activity.screen == Screen.PAGE && workspaceSidebarWidth() > 0 && activity.workspaceDrag.tabDrag == null && activity.workspaceDrag.splitEssentialDrag == null;
    }

    void setSidebarPresentation(WorkspaceSidebar.Presentation presentation) {
        if (!canChangeSidebar() || presentation == sidebarPresentation) return;
        clearSidebarSwipe();
        activity.ui.haptics.play(activity.root);
        activity.hideKeyboard();
        sidebarPresentation = presentation;
        updateWorkspaceSidebar();
    }

    void dismissFloatingSidebar() {
        if (sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            sidebarPresentation = WorkspaceSidebar.Presentation.HIDDEN;
        }
    }

    void updateWorkspaceSidebar(BrowserActivity.PageReturn pageReturn) {
        if (activity.workspaceSidebar == null || activity.workspaceDrag.tabDrag != null || activity.workspaceDrag.splitEssentialDrag != null) return;
        int width = workspaceSidebarWidth();
        if (width == 0) dismissFloatingSidebar();
        var presentation = activity.screen == Screen.SPACE ? WorkspaceSidebar.Presentation.DOCKED : sidebarPresentation;
        if (sidebarSwipePreview && presentation == WorkspaceSidebar.Presentation.HIDDEN) {
            presentation = WorkspaceSidebar.Presentation.FLOATING;
        }
        boolean showRefreshCircle = activity.screen == Screen.PAGE && width > 0
                && presentation == WorkspaceSidebar.Presentation.HIDDEN;
        int refreshVisibility = showRefreshCircle ? View.VISIBLE : View.GONE;
        if (activity.hiddenSidebarRefresh.getVisibility() != refreshVisibility) {
            activity.searchLoadOutline.setPullProgress(0);
            activity.hiddenSidebarRefreshOutline.setPullProgress(0);
            activity.hiddenSidebarRefresh.setVisibility(refreshVisibility);
        }
        boolean docked = presentation == WorkspaceSidebar.Presentation.DOCKED;
        boolean floating = presentation == WorkspaceSidebar.Presentation.FLOATING;
        activity.spaceButton.setVisibility(activity.screen == Screen.PAGE && !activity.pageControls.compactPage() && width == 0 ? View.VISIBLE : View.GONE);
        activity.workspaceFolders.liveFolderViews.clear();
        if (activity.screen == Screen.SPACE) activity.chromePage.removeAllViews();
        if (width == 0 || presentation == WorkspaceSidebar.Presentation.HIDDEN) {
            activity.workspaceSidebar.setVisibility(View.GONE);
            if (width == 0) {
                clearWorkspaceSidebar();
                sidebarScroll = null;
                sidebarSpaceId = null;
            }
            activity.pageControls.updateWorkspaceFrame(false);
            if (activity.screen == Screen.SPACE) activity.workspaceView.renderWorkspace(activity.chromePage, pageReturn);
            activity.downloadControls.placeDownloadIndicator();
            return;
        }
        Space space = activity.currentSpace();
        int offset = sidebarScroll != null && space.id.equals(sidebarSpaceId) ? sidebarScroll.getScrollY() : 0;
        layoutWorkspaceSidebar(activity.ui.dp(width), floating);
        activity.workspaceSidebar.setVisibility(View.VISIBLE);
        activity.pageControls.updateWorkspaceFrame(activity.screen == Screen.PAGE && docked);
        clearWorkspaceSidebar();
        sidebarScroll = activity.workspaceView.renderWorkspace(activity.workspaceSidebar, null);
        activity.downloadControls.placeDownloadIndicator();
        sidebarSpaceId = space.id;
        ScrollView scroll = sidebarScroll;
        if (offset > 0) scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void clearWorkspaceSidebar() {
        for (int i = activity.workspaceSidebar.getChildCount() - 1; i >= 0; i--) {
            if (activity.workspaceSidebar.getChildAt(i) != activity.sidebarAddress) activity.workspaceSidebar.removeViewAt(i);
        }
    }

    private void layoutWorkspaceSidebar(int width, boolean floating) {
        ViewGroup host = floating ? activity.workspaceViewport : activity.workspaceRow;
        if (activity.workspaceSidebar.getParent() != host) {
            ((ViewGroup) activity.workspaceSidebar.getParent()).removeView(activity.workspaceSidebar);
            if (floating) host.addView(activity.workspaceSidebar, 1);
            else host.addView(activity.workspaceSidebar, 0);
        }
        if (floating) {
            var params = new FrameLayout.LayoutParams(width, -1, Gravity.TOP | Gravity.START);
            params.setMarginStart(activity.ui.dp(FLOATING_SIDEBAR_INSET));
            params.topMargin = activity.ui.dp(FLOATING_SIDEBAR_TOP);
            params.bottomMargin = activity.ui.dp(FLOATING_SIDEBAR_INSET);
            activity.workspaceSidebar.setLayoutParams(params);
            activity.workspaceSidebar.setBackground(activity.backdrop());
        } else {
            activity.workspaceSidebar.setLayoutParams(new LinearLayout.LayoutParams(width, -1));
            activity.workspaceSidebar.setBackground(null);
        }
        activity.workspaceSidebar.setElevation(floating ? activity.ui.dp(12) : 0);
        activity.workspaceSidebar.setClipToOutline(floating);
    }
}
