package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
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

        if (end.isEmpty()) return;
        Bitmap item = captureItem(tile);
        PageMorph shape = new PageMorph();
        float density = tile.getResources().getDisplayMetrics().density;
        float corner = activity.ui.dp(radius);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Path clip = new Path();
        RectF image = new RectF();
        var page = new View(activity) {
            @Override protected void onDraw(Canvas canvas) {
                RectF frame = shape.frame;
                clip.rewind();
                clip.addRoundRect(frame, shape.corner, shape.corner, Path.Direction.CW);
                canvas.clipPath(clip);
                if (shape.pageAlpha < 1) canvas.drawBitmap(item, null, frame, null);
                if (shape.pageAlpha == 0) return;
                Bitmap bitmap = transition.page();
                float scale = Math.max(frame.width() / bitmap.getWidth(), frame.height() / bitmap.getHeight());
                float w = bitmap.getWidth() * scale / 2, h = bitmap.getHeight() * scale / 2;
                image.set(frame.centerX() - w, frame.centerY() - h, frame.centerX() + w, frame.centerY() + h);
                paint.setAlpha(Math.round(255 * shape.pageAlpha));
                canvas.drawBitmap(bitmap, null, image, paint);
            }
        };
        page.layout(0, 0, activity.root.getWidth(), activity.root.getHeight());
        activity.root.getOverlay().add(page);
        tile.setAlpha(0f);
        ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);
        activity.pageMorph = morph;
        morph.setDuration(PageMorph.DURATION_MS);
        morph.setInterpolator(new LinearInterpolator());
        morph.addUpdateListener(animation -> {
            if (!tile.isAttachedToWindow()) {
                animation.cancel();
                return;
            }
            shape.update(end, transition.start(), corner, density, animation.getAnimatedFraction(), true);
            page.invalidate();
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                activity.root.getOverlay().remove(page);
                tile.setAlpha(1f);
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
                                item.customIcon(), item.desktop()));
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
        essentials.set(index, new Shortcut(tile.id(), tile.title(), url, tile.containerId(), tile.customIcon(), tile.desktop()));
        activity.saveAndRefresh();
        activity.toast("Essential URL updated");
    }

    private static Bitmap captureItem(View view) {
        Bitmap item = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(item));
        return item;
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
        origin.getDrawingRect(start);
        activity.root.offsetDescendantRectToMyCoords(origin, start);
        Rect bounds = new Rect(0, 0, activity.root.getWidth(), activity.root.getHeight());
        float scale = Math.min(1f, 1600f / Math.max(bounds.width(), bounds.height()));
        Bitmap space = Bitmap.createBitmap(Math.max(1, Math.round(bounds.width() * scale)),
                Math.max(1, Math.round(bounds.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas capture = new Canvas(space);
        capture.scale((float) space.getWidth() / bounds.width(), (float) space.getHeight() / bounds.height());
        Bitmap item = captureItem(origin);
        float alpha = origin.getAlpha();
        origin.setAlpha(0f);
        int visibility = activity.toolbar.getVisibility();
        activity.toolbar.setVisibility(View.INVISIBLE);
        try {
            activity.root.draw(capture);
        } finally {
            origin.setAlpha(alpha);
            activity.toolbar.setVisibility(visibility);
        }
        OneShotPreDrawListener.add(activity.root, () -> {
            if (activity.screen == Screen.PAGE) expandPageFromSpace(space, item, bounds, start, activity.ui.dp(radius));
        });
        open.run();
    }

    private void expandPageFromSpace(Bitmap space, Bitmap item, Rect bounds, Rect start, float radius) {
        if (activity.sessionController.splitFor(activity.sessionController.current()) != null) {
            space.recycle();
            return;
        }
        Rect viewport = new Rect(0, 0, activity.browser.getWidth(), activity.browser.getHeight());
        if (viewport.isEmpty()) return;
        activity.root.offsetDescendantRectToMyCoords(activity.browser, viewport);

        PageMorph shape = new PageMorph();
        RectF frame = shape.frame;
        float density = activity.root.getResources().getDisplayMetrics().density;
        Path opening = new Path();
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        var cover = new View(activity) {
            @Override protected void onDraw(Canvas canvas) {
                int save = canvas.save();
                canvas.clipOutPath(opening);
                paint.setAlpha(255);
                canvas.drawBitmap(space, null, bounds, paint);
                canvas.restoreToCount(save);
                if (shape.pageAlpha < 1) {
                    canvas.clipPath(opening);
                    paint.setAlpha(Math.round(255 * (1 - shape.pageAlpha)));
                    canvas.drawBitmap(space, null, bounds, paint);
                    canvas.drawBitmap(item, null, frame, paint);
                }
            }
        };
        cover.layout(bounds.left, bounds.top, bounds.right, bounds.bottom);
        activity.root.getOverlay().add(cover);

        ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);
        activity.pageMorph = morph;
        morph.setDuration(PageMorph.DURATION_MS);
        morph.setInterpolator(new LinearInterpolator());
        morph.addUpdateListener(animation -> {
            float time = animation.getAnimatedFraction();
            shape.update(start, viewport, radius, density, time, false);
            float scale = Math.max(frame.width() / viewport.width(), frame.height() / viewport.height());
            activity.browser.setScaleX(scale);
            activity.browser.setScaleY(scale);
            activity.browser.setTranslationX(frame.centerX() - viewport.exactCenterX());
            activity.browser.setTranslationY(frame.centerY() - viewport.exactCenterY());
            opening.rewind();
            opening.addRoundRect(frame, shape.corner, shape.corner, Path.Direction.CW);
            cover.setAlpha(1 - Jelly.smooth((time - .89f) / .11f));
            cover.invalidate();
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
