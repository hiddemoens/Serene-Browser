package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Keyframe;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class EssentialTiles {
    private final BrowserActivity activity;

    EssentialTiles(BrowserActivity activity) {
        this.activity = activity;
    }

    record PreviewTile(FrameLayout view, View icon, ArrayList<Shortcut> items, Tab attached, boolean selected) {
        boolean matches(ArrayList<Shortcut> items, Tab attached, boolean selected) {
            // The edit and drag listeners capture the original list and tab.
            return this.items == items && this.attached == attached && this.selected == selected;
        }
    }

    record TileHandoff(Space space, Map<Shortcut, PreviewTile> tiles) {}
    TileHandoff tileHandoff;
    private TileHandoff workspaceTiles;
    private TileHandoff returningTiles;

    void clearWorkspaceTiles() {
        workspaceTiles = returningTiles = null;
    }

    void leaveWorkspace(Screen next) {
        if (next != Screen.PAGE) {
            clearWorkspaceTiles();
            return;
        }
        // Keep at most one small grid for a direct page return. Detach the tiles so
        // their parent links cannot retain the rest of the workspace and its tabs.
        returningTiles = workspaceTiles;
        workspaceTiles = null;
        if (returningTiles == null) return;
        for (PreviewTile entry : returningTiles.tiles().values()) {
            FrameLayout tile = entry.view();
            if (tile.getParent() instanceof ViewGroup parent) parent.removeView(tile);
        }
    }

    void beginWorkspace(Space space, boolean sidebar) {
        boolean reusable = !sidebar && activity.privateSpace == null && !space.locked;
        workspaceTiles = reusable ? new TileHandoff(space, new HashMap<>()) : null;
        if (!reusable || returningTiles != null && returningTiles.space() != space) returningTiles = null;
    }

    void addEssentials(LinearLayout list, Space space, ArrayList<Shortcut> tiles, SpaceTabs owner,
                               BrowserActivity.PageReturn pageReturn, Map<Shortcut, PreviewTile> previewTiles) {
        TileHandoff handoff = tileHandoff != null ? tileHandoff : returningTiles;
        returningTiles = null;
        int columns = activity.prefs.columns();
        boolean remember = previewTiles == null && workspaceTiles != null && workspaceTiles.space() == space
                && tiles.size() <= 3 * columns;
        Map<Shortcut, PreviewTile> outgoing = remember ? workspaceTiles.tiles() : previewTiles;
        Map<Shortcut, PreviewTile> incoming = handoff != null && handoff.space() == space ? handoff.tiles() : null;
        EssentialGrid grid = new EssentialGrid(activity, columns);
        for (int i = 0; i < tiles.size(); i++) {
            Shortcut item = tiles.get(i);
            Tab attached = owner == null ? null : owner.essentialTab(item);
            boolean selected = attached != null && attached == owner.selected;
            PreviewTile cached = incoming == null ? null : incoming.remove(item);
            boolean animate = pageReturn != null && (item.equals(pageReturn.shortcut())
                    || (attached != null && attached == pageReturn.tab()));
            if (cached != null && !animate && cached.matches(tiles, attached, selected)) {
                FrameLayout tile = cached.view();
                if (tile.getParent() instanceof ViewGroup parent) parent.removeView(tile);
                tile.setTranslationX(0f);
                tile.setAlpha(1f);
                grid.addView(tile, essentialTileSize(i, columns));
                if (outgoing != null) outgoing.put(item, cached);
                continue;
            }
            ImageView preview = activity.pinPreviews.pinPreviewButton(space, item.url(), item.containerId(), () -> activity.tabMenu.openShortcut(item, true));
            FrameLayout tile = new FrameLayout(activity) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    if (preview != null) {
                        int size = Math.min(activity.ui.dp(36), Math.round(View.MeasureSpec.getSize(widthSpec) * .6f));
                        var params = preview.getLayoutParams();
                        params.width = params.height = size;
                        int inset = size / 6;
                        preview.setPadding(inset, inset, inset, inset);
                    }
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            View icon;
            if (cached == null) {
                icon = activity.siteIcon(item.url(), item.title(), 29, item.id(), item.customIcon(), true);
            } else {
                // A changed tab needs new actions, but its decoded icon is still valid.
                icon = cached.icon();
                cached.view().removeView(icon);
            }
            if (outgoing != null) outgoing.put(item, new PreviewTile(tile, icon, tiles, attached, selected));
            tile.addView(icon, new FrameLayout.LayoutParams(activity.ui.dp(29), activity.ui.dp(29), Gravity.CENTER));
            tile.setContentDescription(item.title() + (selected ? ", current tab" : ""));
            tile.setTooltipText(item.title());
            activity.ui.action(tile, selected ? SELECTED : TILE, 15,
                    () -> openFromSpace(tile, 15, () -> activity.tabMenu.openShortcut(item, true)));
            DropMorph.bind(tile, icon, item);
            activity.workspaceDrag.draggable(tile, new WorkspaceDrag.TabDrag(space, item, attached, true,
                    () -> editShortcut(tiles, item, attached)));
            if (preview != null) {
                preview.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                tile.addView(preview, new FrameLayout.LayoutParams(activity.ui.dp(36), activity.ui.dp(36), Gravity.TOP | Gravity.END));
            }
            grid.addView(tile, essentialTileSize(i, columns));
            if (animate) {
                OneShotPreDrawListener.add(tile, () -> morphPageIntoSpaceItem(tile, 15, pageReturn));
            }
        }
        for (int index = 0; index < space.splitEssentials.size(); index++) {
            var saved = space.splitEssentials.get(index);
            String label = saved.first().title() + " + " + saved.second().title();
            TabSplit active = owner == null || space != activity.currentSpace() ? null : activity.sessionController.splitFor(owner.selected);
            boolean selected = active != null && active.id().equals(saved.split().id());
            int icon = SplitController.splitIcon(saved.split().stacked());
            View tile = activity.ui.icon(icon, TEXT, label, null);
            tile.setTooltipText(label);
            activity.ui.action(tile, selected ? SELECTED : TILE, 15, () -> activity.splitController.openSplitEssential(saved));
            Runnable remove = () -> activity.popup(icon, label)
                    .cancelButton("Cancel").confirm("Remove Essential", true, () -> {
                        space.splitEssentials.remove(saved);
                        activity.saveAndRefresh();
                    }).show();
            activity.ui.bindLongClick(tile, () -> {
                var drag = new WorkspaceDrag.SplitEssentialDrag(space, saved, tile);
                activity.workspaceDrag.startSplitEssentialDrag(drag);
            });
            ViewCompat.addAccessibilityAction(tile, "Remove Essential", (view, arguments) -> {
                activity.ui.haptics.play(view);
                remove.run();
                return true;
            });
            grid.addView(tile, essentialTileSize(tiles.size() + index, columns));
        }
        activity.workspaceDrag.essentialInsertionTarget(grid, tiles.size(), columns);
        list.addView(grid);
    }

    View essentialGap;

    GridLayout.LayoutParams essentialTileSize(int index, int columns) {
        return EssentialGrid.tileSize(index, columns, activity.ui.dp(62), activity.ui.dp(7));
    }

    BrowserActivity.PageReturn capturePageReturn(Shortcut shortcut, Tab tab) {
        if (activity.workspaceSidebar.getVisibility() == View.VISIBLE) return null;
        int width = activity.browser.getWidth();
        int height = activity.browser.getHeight();
        if (width == 0 || height == 0 || activity.sessionController.splitFor(activity.sessionController.current()) != null || !ValueAnimator.areAnimatorsEnabled()) return null;
        Rect start = new Rect(0, 0, width, height);
        activity.root.offsetDescendantRectToMyCoords(activity.browser, start);
        float scale = Math.min(1f, 1600f / Math.max(width, height));
        Bitmap page = activity.browser.captureViewport(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)));
        return page == null ? null : new BrowserActivity.PageReturn(shortcut, tab, page, start);
    }

    void morphPageIntoSpaceItem(View tile, int radius, BrowserActivity.PageReturn transition) {
        Rect end = new Rect(0, 0, tile.getWidth(), tile.getHeight());
        tile.requestRectangleOnScreen(new Rect(end), true);
        activity.root.offsetDescendantRectToMyCoords(tile, end);

        ImageView page = new ImageView(activity);
        page.setImageBitmap(transition.page());
        page.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable outline = new GradientDrawable();
        page.setBackground(outline);
        page.setClipToOutline(true);

        Rect start = transition.start();
        page.layout(start.left, start.top, start.right, start.bottom);
        activity.root.getOverlay().add(page);
        tile.setAlpha(0f);

        var motion = new PathInterpolator(.20f, .75f, .25f, 1f);
        Keyframe lift = Keyframe.ofFloat(.45f, -activity.ui.dp(34));
        lift.setInterpolator(new DecelerateInterpolator());
        Keyframe impact = Keyframe.ofFloat(.76f, activity.ui.dp(6));
        impact.setInterpolator(new AccelerateInterpolator());
        Keyframe rebound = Keyframe.ofFloat(.88f, -activity.ui.dp(3));
        rebound.setInterpolator(new DecelerateInterpolator());
        Keyframe settled = Keyframe.ofFloat(1f, 0f);
        settled.setInterpolator(new AccelerateInterpolator());
        ValueAnimator morph = ValueAnimator.ofPropertyValuesHolder(PropertyValuesHolder.ofKeyframe(
                "drop", Keyframe.ofFloat(0f, 0f), lift, impact, rebound, settled));
        activity.pageMorph = morph;
        morph.setDuration(340);
        morph.setInterpolator(new LinearInterpolator());
        morph.addUpdateListener(animation -> {
            if (!tile.isAttachedToWindow()) {
                animation.cancel();
                return;
            }
            float time = animation.getAnimatedFraction();
            float progress = motion.getInterpolation(time);
            float drop = (float) animation.getAnimatedValue();
            page.layout(
                    Math.round(start.left + (end.left - start.left) * progress),
                    Math.round(start.top + (end.top - start.top) * progress + drop),
                    Math.round(start.right + (end.right - start.right) * progress),
                    Math.round(start.bottom + (end.bottom - start.bottom) * progress + drop));
            outline.setCornerRadius(activity.ui.dp(radius) * progress);
            float reveal = Math.max(0f, Math.min(1f, (time - .69f) / .19f));
            page.setAlpha(1f - reveal);
            tile.setAlpha(reveal);
            tile.setTranslationY(drop);
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                activity.root.getOverlay().remove(page);
                tile.setAlpha(1f);
                tile.setTranslationY(0f);
                activity.pageMorph = null;
            }
        });
        morph.start();
    }

    void editShortcut(ArrayList<Shortcut> list, Shortcut item) {
        editShortcut(list, item, null);
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item, Tab attached) {
        editShortcut(list, item, attached, null);
    }

    void editShortcut(ArrayList<Shortcut> list, Shortcut item, Tab attached, Space space) {
        boolean canMove = space != null && !space.folders.folders.isEmpty();
        boolean essential = list == activity.store.essentials.get(item.containerId());
        String extra = attached != null ? "Close tab" : "Move to folder";
        ArrayList<String> actions = new ArrayList<>(List.of("Rename", "Move to front", "Remove"));
        ArrayList<Integer> icons = new ArrayList<>(essential
                ? List.of(R.drawable.ic_layout_filled, R.drawable.ic_layout_filled, R.drawable.ic_layout_filled)
                : List.of(R.drawable.ic_type, R.drawable.ic_pin, R.drawable.ic_trash));
        if (essential) {
            actions.add("Edit Essential URL");
            icons.add(R.drawable.ic_layout_filled);
            if (attached != null && isWebUrl(attached.url)) {
                actions.add("Save current URL to Essential");
                icons.add(R.drawable.ic_layout_filled);
            }
        }
        if (attached != null || canMove) {
            actions.add(extra);
            icons.add(attached != null ? R.drawable.ic_close : R.drawable.zen_picker_folder);
        }
        if (space != null) {
            actions.add("Tab actions");
            icons.add(R.drawable.ic_menu);
        }
        activity.popup(essential ? R.drawable.ic_layout_filled : R.drawable.ic_bookmark, item.title())
                .icons(icons.stream().mapToInt(Integer::intValue).toArray())
                .setItems(actions.toArray(new String[0]), (dialog, index) -> {
                    String action = actions.get(index);
                    if (action.equals("Edit Essential URL")) {
                        editEssentialUrl(list, item, item.url());
                    } else if (action.equals("Save current URL to Essential")) {
                        updateEssentialUrl(list, item, attached.url);
                    } else if (action.equals("Tab actions")) {
                        if (!activity.store.spaces.contains(space) || !list.contains(item)) {
                            activity.toast("The saved tab is no longer available");
                            return;
                        }
                        if (activity.currentSpace() != space) activity.switchSpace(space);
                        activity.tabMenu.openShortcut(item);
                        activity.tabMenu.showTabSheet(activity.sessionController.current(), true);
                    } else if (index == 0) activity.spaceEditor.askName("Rename", item.title(), name -> {
                        if (!list.contains(item)) return;
                        list.set(list.indexOf(item), new Shortcut(item.id(), name, item.url(), item.containerId(),
                                item.customIcon()));
                        if (list == activity.store.bookmarks) activity.sync.editMobile(item, name, false, activity.libraryScreen::libraryChanged);
                        activity.saveAndRefresh();
                    });
                    else if (index == 1) {
                        if (!list.remove(item)) return;
                        list.add(0, item);
                        if (space != null) space.folders.moveToFront(item.id());
                        if (list == activity.store.bookmarks) activity.sync.editMobile(item, null, true, activity.libraryScreen::libraryChanged);
                        activity.saveAndRefresh();
                    } else if (index == 2) {
                        String uid = activity.sync.getDesktopUid();
                        boolean shared = uid != null && DesktopSpaces.linked(activity.store, item.id(), uid);
                        activity.tabMenu.removeShortcut(list, item, list == activity.store.bookmarks && activity.sync.getBookmarksEnabled()
                                ? "Remove bookmark from synced devices?"
                                : shared ? "Remove shortcut from synced devices?" : "Remove shortcut");
                    } else if (attached != null) activity.tabNavigation.closeTab(attached);
                    else if (space != null && list.contains(item)) activity.workspaceFolders.chooseTabFolder(space, item.id());
                }).show();
    }

    void editEssentialUrl(ArrayList<Shortcut> essentials, Shortcut tile, String initial) {
        activity.popup(R.drawable.ic_layout_filled, "Edit Essential URL")
                .input(initial, true, "Save", url -> {
                    if (!isWebUrl(url)) {
                        activity.toast("Enter a valid HTTP or HTTPS URL");
                        editEssentialUrl(essentials, tile, url);
                    } else updateEssentialUrl(essentials, tile, url);
                }).show();
    }

    void updateEssentialUrl(ArrayList<Shortcut> essentials, Shortcut tile, String url) {
        int index = essentials.indexOf(tile);
        if (index < 0 || !isWebUrl(url)) return;
        if (tile.url().equals(url)) {
            activity.toast("This URL is already saved to the Essential");
            return;
        }
        if (essentials.stream().anyMatch(other -> other.matches(url, tile.containerId()))) {
            activity.toast("An Essential already uses this URL");
            return;
        }
        essentials.set(index, new Shortcut(tile.id(), tile.title(), url, tile.containerId(), tile.customIcon()));
        activity.saveAndRefresh();
        activity.toast("Essential URL updated");
    }

    void openFromSpace(View origin, int radius, Runnable open) {
        if (activity.sidebarController.sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            activity.sidebarController.dismissFloatingSidebar();
            activity.sidebarController.updateWorkspaceSidebar();
            open.run();
            return;
        }
        if (activity.pageMorph != null) activity.pageMorph.cancel();
        if (activity.searchBarMorph != null) activity.searchBarMorph.cancel();
        if (activity.screen != Screen.SPACE || activity.workspaceSidebar.getVisibility() == View.VISIBLE
                || !ValueAnimator.areAnimatorsEnabled() || activity.root.getWidth() == 0
                || activity.root.getHeight() == 0) {
            open.run();
            return;
        }
        Rect start = new Rect();
        if (!origin.getLocalVisibleRect(start)) {
            open.run();
            return;
        }
        activity.root.offsetDescendantRectToMyCoords(origin, start);
        Rect bounds = new Rect(0, 0, activity.root.getWidth(), activity.root.getHeight());
        float scale = Math.min(1f, 1600f / Math.max(bounds.width(), bounds.height()));
        Bitmap space = Bitmap.createBitmap(Math.max(1, Math.round(bounds.width() * scale)),
                Math.max(1, Math.round(bounds.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas capture = new Canvas(space);
        capture.scale((float) space.getWidth() / bounds.width(), (float) space.getHeight() / bounds.height());
        int visibility = activity.toolbar.getVisibility();
        activity.toolbar.setVisibility(View.INVISIBLE);
        try {
            activity.root.draw(capture);
        } finally {
            activity.toolbar.setVisibility(visibility);
        }
        OneShotPreDrawListener.add(activity.root, () -> {
            if (activity.screen == Screen.PAGE) expandPageFromSpace(space, bounds, start, activity.ui.dp(radius));
        });
        open.run();
    }

    private void expandPageFromSpace(Bitmap space, Rect bounds, Rect start, float radius) {
        if (activity.sessionController.splitFor(activity.sessionController.current()) != null) {
            space.recycle();
            return;
        }
        Rect viewport = new Rect(0, 0, activity.browser.getWidth(), activity.browser.getHeight());
        if (viewport.isEmpty()) return;
        activity.root.offsetDescendantRectToMyCoords(activity.browser, viewport);

        RectF frame = new RectF(start);
        Path opening = new Path();
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        var cover = new View(activity) {
            private int sourceAlpha = 255;

            void update(float progress) {
                sourceAlpha = Math.round(255 * Math.max(0f, 1f - progress / .30f));
                setAlpha(1f - Math.max(0f, (progress - .85f) / .15f));
                invalidate();
            }

            @Override protected void onDraw(Canvas canvas) {
                int save = canvas.save();
                canvas.clipOutPath(opening);
                paint.setAlpha(255);
                canvas.drawBitmap(space, null, bounds, paint);
                canvas.restoreToCount(save);
                if (sourceAlpha > 0) {
                    canvas.clipPath(opening);
                    paint.setAlpha(sourceAlpha);
                    canvas.drawBitmap(space, null, bounds, paint);
                }
            }
        };
        cover.layout(bounds.left, bounds.top, bounds.right, bounds.bottom);
        activity.root.getOverlay().add(cover);

        ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);
        activity.pageMorph = morph;
        morph.setDuration(355);
        morph.setInterpolator(new PathInterpolator(.28f, .55f, .25f, 1f));
        morph.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            frame.set(
                    start.left + (viewport.left - start.left) * progress,
                    start.top + (viewport.top - start.top) * progress,
                    start.right + (viewport.right - start.right) * progress,
                    start.bottom + (viewport.bottom - start.bottom) * progress);
            float scale = Math.max(frame.width() / viewport.width(), frame.height() / viewport.height());
            activity.browser.setScaleX(scale);
            activity.browser.setScaleY(scale);
            activity.browser.setTranslationX(frame.centerX() - viewport.exactCenterX());
            activity.browser.setTranslationY(frame.centerY() - viewport.exactCenterY());
            // The advancing edge rounds under tension, relaxing into the page.
            float tension = 4f * progress * (1f - progress);
            float corner = radius * (1f - progress) + activity.ui.dp(52) * tension;
            opening.rewind();
            float bend = Math.min(frame.height() * .1f, activity.ui.dp(35) * tension);
            float l = frame.left, r = frame.right, t = frame.top, b = frame.bottom;
            float mid = frame.centerY();
            opening.moveTo(l + corner, t);
            opening.lineTo(r - corner, t);
            opening.quadTo(r, t, r, t + corner);
            opening.cubicTo(r, mid, r - bend, mid, r, b - corner);
            opening.quadTo(r, b, r - corner, b);
            opening.lineTo(l + corner, b);
            opening.quadTo(l, b, l, b - corner);
            opening.cubicTo(l + bend, mid, l, mid, l, t + corner);
            opening.quadTo(l, t, l + corner, t);
            opening.close();
            cover.update(progress);
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                activity.root.getOverlay().remove(cover);
                activity.browser.setScaleX(1f);
                activity.browser.setScaleY(1f);
                activity.browser.setTranslationX(0f);
                activity.browser.setTranslationY(0f);
                activity.pageMorph = null;
            }
        });
        morph.start();
    }
}
