package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.ValueAnimator;
import android.content.ClipData;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.DragEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class WorkspaceDrag {
    private final BrowserActivity activity;

    WorkspaceDrag(BrowserActivity activity) {
        this.activity = activity;
    }

    record SplitEssentialDrag(Space space, WorkspaceStore.SplitEssential saved, View tile) {}

    void startSplitEssentialDrag(SplitEssentialDrag drag) {
        if (tabDrag != null || splitEssentialDrag != null || drag.space() != activity.currentSpace()) return;
        splitEssentialDrag = drag;
        installOpenTabsDropTarget(drag, drag.space(), true, () -> {
            finishSplitEssentialDrag();
            activity.content.post(() -> {
                Space space = drag.space();
                if (activity.currentSpace() != space || !space.splitEssentials.contains(drag.saved())) return;
                Tab first = activity.splitController.restoreSplitEssential(drag.saved());
                TabSplit split = activity.sessionController.splitFor(first);
                space.splitEssentials.removeIf(saved -> saved == drag.saved()
                        || split != null && saved.split().id().equals(split.id()));
                activity.tabNavigation.select(first);
                activity.sessionController.snapshotTabs();
                activity.saveAndRefresh();
            });
        }, this::finishSplitEssentialDrag);
        if (drag.tile().startDragAndDrop(ClipData.newPlainText("Split Essential", ""),
                new View.DragShadowBuilder(drag.tile()), drag, 0)) drag.tile().setAlpha(.25f);
        else finishSplitEssentialDrag();
    }

    void finishSplitEssentialDrag() {
        if (splitEssentialDrag == null) return;
        splitEssentialDrag.tile().setAlpha(1f);
        splitEssentialDrag = null;
        clearEssentialGap();
        highlightOpenTabs(false);
        activity.browserFrame.setOnDragListener(null);
    }

    SplitEssentialDrag splitEssentialDrag;

    private boolean handleSplitEssentialDrop(EssentialGrid grid, DragEvent event, SplitEssentialDrag drag,
                                             int first, int columns) {
        if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
            finishSplitEssentialDrag();
            return true;
        }
        if (drag.space() != activity.currentSpace()) return false;
        var splits = drag.space().splitEssentials;
        int from = splits.indexOf(drag.saved());
        if (from < 0) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_LOCATION -> {
                int index = Math.max(first, essentialInsertionIndex(grid, first + splits.size(), columns,
                        event.getX(), event.getY()));
                showEssentialGap(grid, index, columns);
            }
            case DragEvent.ACTION_DRAG_EXITED -> {
                if (activity.essentialTiles.essentialGap != null && activity.essentialTiles.essentialGap.getParent() == grid) clearEssentialGap();
            }
            case DragEvent.ACTION_DROP -> {
                int index = Math.max(0, essentialInsertionIndex(grid, first + splits.size(), columns,
                        event.getX(), event.getY()) - first);
                clearEssentialGap();
                splits.remove(from);
                splits.add(index > from ? index - 1 : index, drag.saved());
                activity.store.save();
                activity.content.post(() -> activity.show(activity.screen));
            }
        }
        return true;
    }

    void essentialInsertionTarget(EssentialGrid grid, int count, int columns) {
        grid.setOnDragListener((view, event) -> {
            if (event.getLocalState() instanceof SplitEssentialDrag drag)
                return handleSplitEssentialDrop(grid, event, drag, count, columns);
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != activity.currentSpace() || drag.essential()
                    || !dragShortcut(drag).containerId().equals(drag.space().containerId)) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DRAG_LOCATION -> showEssentialGap(grid,
                        essentialInsertionIndex(grid, count, columns, event.getX(), event.getY()), columns);
                case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    if (activity.essentialTiles.essentialGap != null && activity.essentialTiles.essentialGap.getParent() == grid) clearEssentialGap();
                }
                case DragEvent.ACTION_DROP -> {
                    int index = essentialInsertionIndex(grid, count, columns, event.getX(), event.getY());
                    finishTabDrag(() -> placeDragged(drag, true, null, index));
                }
            }
            return true;
        });
    }

    private int essentialInsertionIndex(EssentialGrid grid, int count, int columns, float x, float y) {
        float offset = grid.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? grid.getWidth() - x : x;
        return EssentialGrid.insertionIndex(count, columns, grid.getWidth(), activity.ui.dp(62) + activity.ui.dp(7), offset, y);
    }

    private void showEssentialGap(EssentialGrid grid, int index, int columns) {
        if (activity.essentialTiles.essentialGap != null && activity.essentialTiles.essentialGap.getParent() == grid && grid.indexOfChild(activity.essentialTiles.essentialGap) == index) return;
        android.transition.TransitionManager.beginDelayedTransition(grid,
                new android.transition.ChangeBounds().setDuration(150));
        if (activity.essentialTiles.essentialGap == null) {
            activity.essentialTiles.essentialGap = new View(activity);
            GradientDrawable outline = new GradientDrawable();
            outline.setColor(activity.ui.resolve(SELECTED));
            outline.setCornerRadius(activity.ui.dp(15));
            outline.setStroke(activity.ui.dp(1), activity.accent());
            activity.essentialTiles.essentialGap.setBackground(outline);
            activity.essentialTiles.essentialGap.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        } else if (activity.essentialTiles.essentialGap.getParent() instanceof ViewGroup parent) parent.removeView(activity.essentialTiles.essentialGap);
        grid.addView(activity.essentialTiles.essentialGap, index, activity.essentialTiles.essentialTileSize(index, columns));
        for (int i = 0; i < grid.getChildCount(); i++)
            grid.getChildAt(i).setLayoutParams(activity.essentialTiles.essentialTileSize(i, columns));
    }

    private void clearEssentialGap() {
        if (activity.essentialTiles.essentialGap == null) return;
        if (activity.essentialTiles.essentialGap.getParent() instanceof EssentialGrid grid) {
            android.transition.TransitionManager.beginDelayedTransition(grid,
                    new android.transition.ChangeBounds().setDuration(150));
            grid.removeView(activity.essentialTiles.essentialGap);
            for (int i = 0; i < grid.getChildCount(); i++)
                grid.getChildAt(i).setLayoutParams(activity.essentialTiles.essentialTileSize(i, grid.getColumnCount()));
        }
        activity.essentialTiles.essentialGap = null;
    }

    record TabDrag(Space space, Shortcut item, Tab tab, boolean essential, Runnable more) {}
    TabDrag tabDrag;
    private LinearLayout dragActions;
    private FrameLayout dragActionSlot;
    private View dragSource;
    private Bitmap dragImage;
    private float dragX;
    private float dragY;
    private boolean dragPositionKnown;
    View openTabsStart;
    private boolean overOpenTabs;

    void draggable(View view, TabDrag drag) {
        draggable(view, view, drag);
    }

    void draggable(View view, View card, TabDrag drag) {
        activity.ui.bindLongClick(view, () -> startTabDrag(card, drag));
        ViewCompat.addAccessibilityAction(view, "Tab actions", (pressed, arguments) -> {
            activity.ui.haptics.play(pressed);
            drag.more().run();
            return true;
        });
    }

    private void startTabDrag(View source, TabDrag drag) {
        if (tabDrag != null || drag.space() != activity.currentSpace()) return;
        tabDrag = drag;
        dragSource = source;
        if (source.getWidth() > 0 && source.getHeight() > 0) {
            dragImage = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            source.draw(new Canvas(dragImage));
        }
        dragPositionKnown = false;
        dragActions = activity.ui.row();
        dragActions.setPadding(activity.ui.dp(15), activity.ui.dp(4), activity.ui.dp(15), activity.ui.dp(6));
        if (drag.item() == null || drag.essential())
            dragAction(R.drawable.ic_pin, "Pin", item -> placeDragged(item, false, TabFolders.ROOT));
        dragAction(R.drawable.ic_bookmark, "Bookmark", item -> {
            Shortcut page = dragShortcut(item);
            if (activity.store.bookmarks.stream().noneMatch(saved -> saved.matches(page.url(), page.containerId()))) {
                activity.store.bookmarks.add(0, new Shortcut(page.title(), page.url(), page.containerId()));
                activity.saveAndRefresh();
            }
            activity.toast("Bookmark saved");
        });
        dragAction(R.drawable.ic_menu, "More", item -> {
            if (item.item() == null) activity.tabMenu.showTabSheet(item.tab(), false, true);
            else item.more().run();
        });

        // Match the search bar edge and safe-area padding on phones.
        dragActionSlot = new FrameLayout(activity);
        boolean fromSidebar = activity.workspaceSidebar.isShown();
        boolean atTop = !fromSidebar && activity.prefs.choice("toolbar") == 1;
        int extraHeight = atTop ? 0 : activity.ui.dp(10);
        int slotWidth = fromSidebar ? activity.workspaceSidebar.getWidth() : -1;
        int edge = atTop ? Gravity.TOP : Gravity.BOTTOM;
        var slot = new FrameLayout.LayoutParams(slotWidth, activity.toolbar.getHeight() + extraHeight, edge | Gravity.START);
        slot.topMargin = atTop ? activity.root.getPaddingTop() : 0;
        slot.bottomMargin = atTop ? 0 : activity.root.getPaddingBottom();
        slot.leftMargin = activity.root.getPaddingLeft();
        slot.rightMargin = activity.root.getPaddingRight();
        if (fromSidebar && activity.sidebarController.sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            slot.bottomMargin += activity.ui.dp(SidebarController.FLOATING_SIDEBAR_INSET);
            if (activity.root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) slot.rightMargin += activity.ui.dp(SidebarController.FLOATING_SIDEBAR_INSET);
            else slot.leftMargin += activity.ui.dp(SidebarController.FLOATING_SIDEBAR_INSET);
        }
        dragActionSlot.addView(dragActions, new FrameLayout.LayoutParams(-1, -1));
        activity.browserFrame.addView(dragActionSlot, slot);
        dragActions.setTranslationY(atTop ? -slot.height : slot.height);
        dragActions.animate().translationY(0).setDuration(180).start();
        if (fromSidebar) {
            activity.workspaceView.spaceSwitcher.setVisibility(View.INVISIBLE);
        } else if (extraHeight > 0) {
            activity.workspaceView.spaceSwitcher.animate().translationY(-extraHeight).setDuration(180).start();
        }
        activity.toolbar.animate().alpha(0).setDuration(150).start();
        installOpenTabsDropTarget(drag, drag.space(), drag.item() != null, () -> finishTabDrag(() -> {
            if (makeOpenTab(drag) != null) {
                activity.sessionController.snapshotTabs();
                activity.saveAndRefresh();
            }
        }), () -> finishTabDrag(null));
        if (source.startDragAndDrop(ClipData.newPlainText("Tab", ""), new View.DragShadowBuilder(source), drag, 0)) {
            source.setAlpha(0f);
        } else finishTabDrag(drag.more());
    }

    private void installOpenTabsDropTarget(Object drag, Space space, boolean canMove,
                                           Runnable drop, Runnable end) {
        activity.browserFrame.setOnDragListener((view, event) -> {
            if (event.getLocalState() != drag) return false;
            if (drag instanceof TabDrag) trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_LOCATION -> highlightOpenTabs(canMove && space == activity.currentSpace()
                        && isOverOpenTabs(event.getX(), event.getY()));
                case DragEvent.ACTION_DRAG_EXITED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DROP -> {
                    if (canMove && space == activity.currentSpace() && isOverOpenTabs(event.getX(), event.getY())) drop.run();
                }
                case DragEvent.ACTION_DRAG_ENDED -> end.run();
            }
            return true;
        });
    }

    private boolean isOverOpenTabs(float x, float y) {
        if (openTabsStart == null) return false;
        int[] location = new int[2];
        openTabsStart.getLocationInWindow(location);
        int start = location[1] - activity.ui.dp(8);
        int left = location[0], right = left + openTabsStart.getWidth();
        activity.browserFrame.getLocationInWindow(location);
        if (activity.screen == Screen.PAGE && (x + location[0] < left || x + location[0] > right)) return false;
        return y + location[1] >= start;
    }

    private void highlightOpenTabs(boolean active) {
        if (overOpenTabs == active) return;
        overOpenTabs = active;
        openTabsStart.setForeground(active ? activity.ui.surface(0x447f6fbb, 15) : null);
    }

    private void dragAction(int icon, String label, Consumer<TabDrag> action) {
        LinearLayout tile = SereneSheet.actionTile(dragActions, activity.ui, activity.accent(), icon, label, label);
        tile.setMinimumHeight(0);
        tile.setPadding(activity.ui.dp(2), 0, activity.ui.dp(2), 0);
        dropTarget(tile, action);
    }

    void dropTarget(View target, Consumer<TabDrag> action) {
        dropTarget(target, action, null);
    }

    void dropTarget(View target, Consumer<TabDrag> action, Runnable expand) {
        Runnable hover = expand == null ? null : () -> {
            if (tabDrag != null) expand.run();
        };
        target.setOnDragListener((view, event) -> {
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != activity.currentSpace()) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> {
                    highlightOpenTabs(false);
                    view.setForeground(activity.ui.surface(0x447f6fbb, 12));
                    if (hover != null) view.postDelayed(hover, 650);
                }
                case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    view.setForeground(null);
                    if (hover != null) view.removeCallbacks(hover);
                }
                case DragEvent.ACTION_DROP -> {
                    view.setForeground(null);
                    if (hover != null) view.removeCallbacks(hover);
                    finishTabDrag(() -> action.accept(drag));
                }
            }
            return true;
        });
    }

    void finishTabDrag(Runnable action) {
        if (tabDrag == null) return;
        tabDrag = null;
        clearEssentialGap();
        highlightOpenTabs(false);
        View source = dragSource;
        dragSource = null;
        if (dragImage != null && dragPositionKnown && ValueAnimator.areAnimatorsEnabled()) {
            ImageView image = new ImageView(activity);
            image.setImageBitmap(dragImage);
            int width = dragImage.getWidth();
            int height = dragImage.getHeight();
            image.layout(Math.round(dragX - width / 2f), Math.round(dragY - height / 2f),
                    Math.round(dragX - width / 2f) + width, Math.round(dragY - height / 2f) + height);
            activity.browserFrame.getOverlay().add(image);
            if (action == null && source.isAttachedToWindow()) {
                int[] location = new int[2];
                source.getLocationInWindow(location);
                float x = location[0] + source.getWidth() / 2f;
                float y = location[1] + source.getHeight() / 2f;
                activity.browserFrame.getLocationInWindow(location);
                image.animate().translationX(x - location[0] - dragX)
                        .translationY(y - location[1] - dragY).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            source.setAlpha(1f);
                            activity.browserFrame.getOverlay().remove(image);
                        }).start();
            } else {
                source.animate().alpha(1f).setDuration(180).start();
                image.animate().scaleX(.9f).scaleY(.9f).alpha(0f).setDuration(200)
                        .withEndAction(() -> activity.browserFrame.getOverlay().remove(image)).start();
            }
        } else source.setAlpha(1f);
        dragImage = null;
        LinearLayout actions = dragActions;
        FrameLayout slot = dragActionSlot;
        dragActions = null;
        dragActionSlot = null;
        activity.browserFrame.setOnDragListener(null);
        var slotLayout = (FrameLayout.LayoutParams) slot.getLayoutParams();
        int edge = slotLayout.gravity & Gravity.VERTICAL_GRAVITY_MASK;
        actions.animate().translationY(edge == Gravity.TOP ? -slot.getHeight() : slot.getHeight()).setDuration(140)
                .withEndAction(() -> activity.browserFrame.removeView(slot)).start();
        if (activity.workspaceView.spaceSwitcher.getVisibility() == View.INVISIBLE) {
            activity.workspaceView.spaceSwitcher.setVisibility(View.VISIBLE);
        } else {
            activity.workspaceView.spaceSwitcher.animate().translationY(0).setDuration(140).start();
        }
        activity.toolbar.animate().alpha(1).setDuration(150).start();
        if (action != null) activity.content.post(action);
    }

    private void trackTabDrag(View view, DragEvent event) {
        if (event.getAction() != DragEvent.ACTION_DRAG_LOCATION && event.getAction() != DragEvent.ACTION_DROP) return;
        int[] location = new int[2];
        view.getLocationInWindow(location);
        dragX = location[0] + event.getX();
        dragY = location[1] + event.getY();
        activity.browserFrame.getLocationInWindow(location);
        dragX -= location[0];
        dragY -= location[1];
        dragPositionKnown = true;
    }

    private Shortcut dragShortcut(TabDrag drag) {
        if (drag.item() != null) return drag.item();
        Tab tab = drag.tab();
        return new Shortcut(tab.id, activity.tabTitle(tab), tab.url, tab.containerId);
    }

    private Tab existingDragTab(TabDrag drag) {
        if (drag.tab() != null) return drag.tab();
        if (drag.essential()) return activity.sessionController.tabs().essentialTab(drag.item());
        return activity.sessionController.tabs().matchingPage(drag.item(), activity.store.essentialsFor(drag.item().containerId()));
    }

    void placeDragged(TabDrag drag, boolean essential, String folder) {
        placeDragged(drag, essential, folder, Integer.MAX_VALUE);
    }

    private void placeDragged(TabDrag drag, boolean essential, String folder, int index) {
        if (drag.space() != activity.currentSpace()) return;
        Shortcut item = dragShortcut(drag);
        Space space = drag.space();
        if (essential && !space.containerId.equals(item.containerId())) return;
        if (!essential && !folder.isEmpty() && !space.folders.folders.containsKey(folder)) return;
        if (!essential && !folder.isEmpty() && space.folders.folders.get(folder).live() != null) {
            activity.toast("Live Folder contents are managed by their source");
            return;
        }
        if (drag.essential() && essential) return;
        Tab tab = existingDragTab(drag);
        ArrayList<Shortcut> target = essential ? activity.store.essentialsFor(item.containerId()) : space.pins;
        Shortcut existing = target.stream().filter(saved -> saved.matches(item.url(), item.containerId()))
                .findFirst().orElse(null);
        removeDraggedShortcut(drag);
        // An Essential and a Space pin have different roles in desktop sync.
        boolean newShortcut = drag.item() == null || drag.essential() != essential;
        Shortcut placed = existing != null ? existing : newShortcut
                ? new Shortcut(UUID.randomUUID().toString(), item.title(), item.url(), item.containerId(), item.customIcon())
                : item;
        if (!target.contains(placed)) target.add(Math.min(index, target.size()), placed);
        if (!essential) space.folders.move(placed.id(), folder);
        if (tab != null && activity.sessionController.tabs().essentialTab(placed) == null) activity.sessionController.assignTabId(tab, placed.id());
        activity.sessionController.snapshotTabs();
        activity.saveAndRefresh();
    }

    private Tab makeOpenTab(TabDrag drag) {
        if (drag.space() != activity.currentSpace() || drag.item() == null) return null;
        Tab tab = existingDragTab(drag);
        if (tab == null) {
            Shortcut item = drag.item();
            tab = activity.sessionController.createTab(drag.space(), item.url(), item.containerId());
            activity.sessionController.tabs().tabs.add(tab);
        }
        removeDraggedShortcut(drag);
        String oldId = tab.id;
        activity.sessionController.assignTabId(tab, UUID.randomUUID().toString());
        String state = drag.space().tabStates.remove(oldId);
        if (state != null) drag.space().tabStates.put(tab.id, state);
        if (drag.space().unloadedTabs.remove(oldId)) drag.space().unloadedTabs.add(tab.id);
        return tab;
    }

    private void removeDraggedShortcut(TabDrag drag) {
        Shortcut item = drag.item();
        if (item == null) return;
        if (drag.essential()) activity.store.essentialsFor(item.containerId()).remove(item);
        else {
            drag.space().pins.remove(item);
            drag.space().folders.remove(item.id());
        }
    }

    void tabInsertionTarget(View target, Tab tab, Space space, SpaceTabs owner) {
        relativeDropTarget(target, tab, null, (drag, after) -> {
            Tab moved = drag.item() == null ? drag.tab() : makeOpenTab(drag);
            if (moved == null || (moved == tab && drag.item() == null)) return;
            if (moved != tab) owner.moveRelative(moved, tab, after);
            activity.sessionController.snapshotTabs();
            if (moved != tab)
                space.folders.moveRelative(moved.id, tab.id, activity.store.sidebarTabs(space), after);
            activity.saveAndRefresh();
        });
    }

    private boolean canDropSplit(TabDrag drag, Tab target, Shortcut shortcut) {
        String sourceId = drag.item() == null ? drag.tab().id : drag.item().id();
        String targetId = shortcut == null ? target.id : shortcut.id();
        if (sourceId.equals(targetId)) return false;
        Tab source = drag.item() == null ? drag.tab() : activity.sessionController.findTab(sourceId);
        if (target == null) target = activity.sessionController.findTab(targetId);
        return (source == null ? isWebUrl(drag.item().url()) && !LiveFolders.generated(sourceId) : activity.splitController.splitEligible(source))
                && (target == null ? isWebUrl(shortcut.url()) && !LiveFolders.generated(targetId) : activity.splitController.splitEligible(target));
    }

    private void dropSplit(TabDrag drag, Tab target, Shortcut shortcut, TabDrop side, boolean rtl) {
        if (drag.space() != activity.currentSpace() || !canDropSplit(drag, target, shortcut)) return;
        Tab source = drag.tab();
        if (source == null) {
            source = activity.sessionController.findTab(drag.item().id());
            if (source == null) source = activity.sessionController.restoreTab(drag.space(), drag.item());
        }
        if (target == null) {
            target = activity.sessionController.findTab(shortcut.id());
            if (target == null) target = activity.sessionController.restoreTab(drag.space(), shortcut);
        }
        boolean draggedFirst = (side == TabDrop.LEFT) != rtl;
        activity.ui.haptics.play(activity.root);
        activity.splitController.createSplit(draggedFirst ? source : target, draggedFirst ? target : source, "vsep", source);
    }

    void relativeDropTarget(View target, Tab tab, Shortcut shortcut, BiConsumer<TabDrag, Boolean> action) {
        int color = activity.accent();
        var indicator = new android.graphics.drawable.ColorDrawable(color);
        var splitIndicator = new GradientDrawable();
        splitIndicator.setColor(ColorUtils.setAlphaComponent(color, 65));
        splitIndicator.setStroke(activity.ui.dp(2), color);
        splitIndicator.setCornerRadius(activity.ui.dp(10));
        target.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED || event.getAction() == DragEvent.ACTION_DRAG_EXITED) {
                view.getOverlay().remove(indicator);
                view.getOverlay().remove(splitIndicator);
            }
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != activity.currentSpace()) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                    int width = view.getWidth(), height = view.getHeight();
                    TabDrop drop = TabDrop.at(event.getX(), event.getY(), width, height, canDropSplit(drag, tab, shortcut));
                    boolean side = drop == TabDrop.LEFT || drop == TabDrop.RIGHT;
                    view.getOverlay().remove(indicator);
                    view.getOverlay().remove(splitIndicator);
                    if (event.getAction() == DragEvent.ACTION_DROP) {
                        if (side) {
                            boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                            finishTabDrag(() -> dropSplit(drag, tab, shortcut, drop, rtl));
                        } else finishTabDrag(() -> action.accept(drag, drop == TabDrop.AFTER));
                    } else if (side) {
                        int inset = activity.ui.dp(3);
                        int left = drop == TabDrop.LEFT ? inset : Math.round(width * .67f);
                        int right = drop == TabDrop.LEFT ? Math.round(width * .33f) : width - inset;
                        splitIndicator.setBounds(left, inset, right, height - inset);
                        view.getOverlay().add(splitIndicator);
                    } else {
                        int top = drop == TabDrop.AFTER ? height - activity.ui.dp(2) : 0;
                        indicator.setBounds(activity.ui.dp(8), top, width - activity.ui.dp(8), top + activity.ui.dp(2));
                        view.getOverlay().add(indicator);
                    }
                }
            }
            return true;
        });
    }
}
