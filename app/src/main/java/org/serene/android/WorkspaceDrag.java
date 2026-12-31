package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.ValueAnimator;
import android.content.ClipData;
import android.view.Gravity;
import android.view.DragEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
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
    private Jelly.Row dragActions;
    private FrameLayout dragActionSlot;
    private View shiftedSwitcher;
    private View dragSource;
    private Object dropDestination;
    private final TabGap tabGap = new TabGap();
    private float dragX;
    private float dragY;
    private final android.graphics.Rect originalSlot = new android.graphics.Rect();
    private boolean leftSlot;
    private float firstX, firstY;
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

    // Use physical coordinates so the same slot follows floating offsets and RTL.
    static FrameLayout.LayoutParams addressActionSlot(FrameLayout host, View addressRow) {
        var bounds = new android.graphics.Rect();
        addressRow.getDrawingRect(bounds);
        host.offsetDescendantRectToMyCoords(addressRow, bounds);
        var slot = new FrameLayout.LayoutParams(bounds.width(), bounds.height(), Gravity.TOP | Gravity.LEFT);
        slot.leftMargin = bounds.left;
        slot.topMargin = bounds.top;
        // Keep drop targets at the search row's resting position during list scrolling.
        for (var parent = addressRow.getParent(); parent != host && parent instanceof View view; parent = view.getParent()) {
            if (view instanceof android.widget.ScrollView) slot.topMargin += view.getScrollY();
        }
        return slot;
    }

    private void startTabDrag(View source, TabDrag drag) {
        if (tabDrag != null || drag.space() != activity.currentSpace()) return;
        tabDrag = drag;
        dragSource = source;
        leftSlot = false;
        firstX = Float.NaN;
        originalSlot.set(0, 0, source.getWidth(), source.getHeight());
        activity.browserFrame.offsetDescendantRectToMyCoords(source, originalSlot);
        dragActions = new Jelly.Row(activity, 1, activity.ui.dp(8));
        dragActions.setBackground(activity.backdrop());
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

        dragActionSlot = new FrameLayout(activity);
        boolean inSidebar = activity.toolbar.getParent() == activity.sidebarAddress;
        boolean bottom = !inSidebar && activity.prefs.choice("toolbar") != 1;
        int extraHeight = bottom ? activity.ui.dp(10) : 0;
        FrameLayout.LayoutParams slot;
        if (inSidebar) {
            slot = addressActionSlot(activity.browserFrame, activity.sidebarAddress);
        } else if (!bottom) {
            slot = addressActionSlot(activity.browserFrame, activity.toolbar);
            dragActions.setPadding(activity.toolbar.getPaddingLeft(), activity.toolbar.getPaddingTop(),
                    activity.toolbar.getPaddingRight(), activity.toolbar.getPaddingBottom());
        } else {
            slot = new FrameLayout.LayoutParams(-1, activity.toolbar.getHeight() + extraHeight,
                    Gravity.BOTTOM | Gravity.START);
            slot.bottomMargin = activity.root.getPaddingBottom();
            slot.leftMargin = activity.root.getPaddingLeft();
            slot.rightMargin = activity.root.getPaddingRight();
        }
        dragActionSlot.addView(dragActions, new FrameLayout.LayoutParams(-1, -1));
        activity.browserFrame.addView(dragActionSlot, slot);
        dragActions.morphFrom(inSidebar ? activity.toolbar : activity.field);
        dragActions.split(true, null);
        if (bottom) {
            shiftedSwitcher = activity.workspaceView.spaceSwitcher;
            shiftedSwitcher.animate().translationY(-extraHeight).setDuration(180).start();
        }
        activity.toolbar.animate().alpha(0).setDuration(150).start();
        installOpenTabsDropTarget(drag, drag.space(), drag.item() != null, () -> finishTabDrag(() -> {
            if (makeOpenTab(drag) != null) {
                activity.sessionController.snapshotTabs();
                activity.saveAndRefresh();
            }
        }), () -> finishTabDrag(null));
        // The system can remove its shadow before it delivers DROP. Keep the real
        // card painted for a stationary long press so a quick release has no gap.
        var shadow = new View.DragShadowBuilder(source) {
            @Override public void onDrawShadow(android.graphics.Canvas canvas) {}
        };
        if (source.startDragAndDrop(ClipData.newPlainText("Tab", ""), shadow, drag, 0)) {
            source.setScaleX(.97f);
            source.setScaleY(.97f);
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
        tile.setBackground(null);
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
        if (leftSlot) tabGap.settle(activity.browserFrame, dragSource);
        dragSource.setScaleX(1f);
        dragSource.setScaleY(1f);
        dragSource.setVisibility(View.VISIBLE);
        tabDrag = null;
        clearEssentialGap();
        highlightOpenTabs(false);
        View source = dragSource;
        dragSource = null;
        DropMorph morph = leftSlot && source.getWidth() > 0 && source.getHeight() > 0
                && ValueAnimator.areAnimatorsEnabled()
                ? new DropMorph(activity.browserFrame, source, dragX, dragY) : null;
        if (morph == null) source.setAlpha(1f);
        Jelly.Row actions = dragActions;
        FrameLayout slot = dragActionSlot;
        dragActions = null;
        dragActionSlot = null;
        activity.browserFrame.setOnDragListener(null);
        slot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        actions.split(false, () -> activity.browserFrame.removeView(slot));
        if (shiftedSwitcher != null) {
            shiftedSwitcher.animate().translationY(0).setDuration(140).start();
            shiftedSwitcher = null;
        }
        activity.toolbar.animate().alpha(1).setDuration(150).start();
        if (!leftSlot && action == null) return;
        activity.content.post(() -> {
            dropDestination = source.getTag();
            if (action != null) action.run();
            source.setAlpha(1f);
            if (morph != null) morph.land(dropDestination);
            dropDestination = null;
        });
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
        if (dragSource == null) return;
        if (Float.isNaN(firstX)) {
            firstX = dragX;
            firstY = dragY;
        }
        // Keep the original hit target until the pointer actually leaves the card.
        boolean outside = !originalSlot.contains((int) dragX, (int) dragY);
        if (event.getAction() == DragEvent.ACTION_DRAG_LOCATION && dragSource.getAlpha() != 0f
                && (outside || Math.hypot(dragX - firstX, dragY - firstY)
                > android.view.ViewConfiguration.get(activity).getScaledTouchSlop())) {
            dragSource.updateDragShadow(new View.DragShadowBuilder(dragSource));
            dragSource.setAlpha(0f);
        }
        if (!leftSlot && outside) {
            leftSlot = true;
            tabGap.lift(dragSource);
        }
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
                ? new Shortcut(UUID.randomUUID().toString(), item.title(), item.url(), item.containerId(), item.customIcon(),
                        tab == null ? item.desktop() : tab.desktopOverride)
                : item;
        dropDestination = placed;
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
        dropDestination = tab;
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
        var splitIndicator = new GradientDrawable();
        splitIndicator.setColor(ColorUtils.setAlphaComponent(color, 65));
        splitIndicator.setStroke(activity.ui.dp(2), color);
        splitIndicator.setCornerRadius(activity.ui.dp(10));
        target.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED || event.getAction() == DragEvent.ACTION_DRAG_EXITED) {
                tabGap.clear(view);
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
                    if (side) tabGap.clear(view);
                    view.getOverlay().remove(splitIndicator);
                    if (event.getAction() == DragEvent.ACTION_DROP) {
                        if (view == dragSource) finishTabDrag(null);
                        else if (side) {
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
                        if (view == dragSource) tabGap.clear(view);
                        else tabGap.show(view, drop == TabDrop.AFTER);
                    }
                }
            }
            return true;
        });
    }
}
