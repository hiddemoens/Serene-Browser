package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class WorkspaceView {
    private final BrowserActivity activity;

    WorkspaceView(BrowserActivity activity) {
        this.activity = activity;
    }

    FrameLayout homeSearch;
    private LinearLayout workspaceHeader;
    private boolean headerLight;

    private LinearLayout header(Space space, boolean inSidebar) {
        boolean unlocked = !activity.spaceAccess.spaceLocks.requiresUnlock(space);
        // Only the standard phone header has invariant actions and no movable download indicator.
        boolean reusable = !inSidebar && unlocked && activity.privateSpace == null;
        if (reusable && workspaceHeader != null && headerLight == activity.ui.light
                && workspaceHeader.getParent() == null) return workspaceHeader;
        LinearLayout header = activity.ui.row();
        header.setPadding(activity.ui.dp(20), activity.ui.dp(8), activity.ui.dp(12), activity.ui.dp(6));
        LinearLayout brand = activity.ui.row();
        ImageView logo = new ImageView(activity);
        logo.setImageResource(R.drawable.serene_mark);
        logo.setContentDescription(activity.getString(R.string.browser_name));
        logo.setColorFilter(activity.ui.light ? activity.ui.resolve(TEXT) : Color.WHITE);
        brand.addView(logo, activity.square(36));
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        if (unlocked)
            header.addView(activity.ui.icon(R.drawable.ic_search, TEXT, "Search tabs", activity::openTabSearch), activity.square(48));
        if (activity.privateSpace == null)
            header.addView(activity.ui.icon(R.drawable.ic_history, TEXT, "History", () -> activity.libraryScreen.openLibrary(Screen.HISTORY)), activity.square(48));
        if (inSidebar) {
            if (activity.downloadControls.sidebarDownloads.getParent() instanceof ViewGroup parent) parent.removeView(activity.downloadControls.sidebarDownloads);
            header.addView(activity.downloadControls.sidebarDownloads, activity.square(48));
        } else {
            header.addView(activity.ui.icon(R.drawable.ic_downloads, TEXT, "Downloads", activity.downloadControls::openDownloads), activity.square(48));
        }
        header.addView(activity.ui.icon(R.drawable.ic_settings, TEXT, "Settings", activity.browserSettings::openSettings), activity.square(48));
        if (reusable) {
            workspaceHeader = header;
            headerLight = activity.ui.light;
        }
        return header;
    }

    void invalidateHeader() {
        workspaceHeader = null;
    }

    ScrollView renderWorkspace(LinearLayout host, BrowserActivity.PageReturn pageReturn) {
        Space space = activity.currentSpace();
        boolean inSidebar = host == activity.workspaceSidebar;
        activity.essentialTiles.beginWorkspace(space, inSidebar);
        host.addView(header(space, inSidebar), 0);

        SpaceGestureFrame swipe = new SpaceGestureFrame(inSidebar);
        swipe.content = activity.browserSettings.scrollBody(swipe, 17);
        ScrollView scroll = (ScrollView) swipe.content.getParent();
        if (!inSidebar) {
            FrameLayout previous = homeSearch;
            homeSearch = null;
            if (activity.prefs.toolbarAtTop(false)) {
                homeSearch = new FrameLayout(activity);
                swipe.content.setClipToPadding(false);
                var params = new LinearLayout.LayoutParams(-1, -2);
                params.leftMargin = params.rightMargin = -activity.ui.dp(17);
                swipe.content.addView(homeSearch, params);
                // Workspace refreshes can rebuild the list without repositioning the bar.
                if (previous != null && activity.toolbar.getParent() == previous) {
                    previous.removeView(activity.toolbar);
                    homeSearch.addView(activity.toolbar);
                }
            }
        }
        scroll.setTag(space.id);
        scroll.setFillViewport(true);
        swipe.outgoing = scroll;
        host.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1));
        activity.workspaceDrag.openTabsStart = populateSpace(swipe.content, space, activity.sessionController.tabs(), activity.privateSpace != null, pageReturn, inSidebar, null);
        addSpaceSwitcher(host, space, swipe);
        if (inSidebar && !activity.prefs.toolbarAtTop(true)) host.bringChildToFront(activity.sidebarAddress);
        return (ScrollView) swipe.content.getParent();
    }

    private View populateSpace(LinearLayout list, Space space, SpaceTabs owner, boolean privateMode,
                               BrowserActivity.PageReturn pageReturn, boolean inSidebar, Map<Shortcut, EssentialTiles.PreviewTile> previewTiles) {
        ArrayList<Shortcut> tiles = privateMode ? new ArrayList<>()
                : activity.store.essentials.getOrDefault(space.containerId, new ArrayList<>());
        LinearLayout heading = activity.ui.row();
        TextView title = activity.ui.title(space.name, 19);
        BrowserActivity.singleLine(title);
        title.setPadding(activity.ui.dp(5), 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        list.addView(heading);
        if (activity.spaceAccess.spaceLocks.requiresUnlock(space) || space.locked && space != activity.currentSpace()) {
            View unlock = activity.browserSettings.settingRow(R.drawable.ic_lock, "Unlock Space", "Confirm your Android screen lock",
                    () -> activity.spaceAccess.unlockSpace(space, () -> {
                        if (activity.currentSpace() != space) return;
                        activity.sessionController.restoreSpace();
                        activity.show(Screen.SPACE);
                    }));
            list.addView(unlock);
            return unlock;
        }
        if (!privateMode) {
            if (activity.prefs.enabled("folderLongPress", true)) {
                Runnable createFolder = () -> activity.workspaceFolders.createTabFolder(space, TabFolders.ROOT);
                activity.ui.bindLongClick(heading, createFolder);
                activity.ui.bindLongClick(list, createFolder);
            }
            activity.workspaceDrag.dropTarget(heading, drag -> activity.workspaceDrag.placeDragged(drag, true, null));
        }
        if (!tiles.isEmpty() || !privateMode && !space.splitEssentials.isEmpty()) {
            activity.essentialTiles.addEssentials(list, space, tiles, owner, pageReturn, previewTiles);
        }
        activity.browserSettings.addDivider(list, 12);
        boolean hasPinnedTabs = !space.pins.isEmpty() || !space.folders.folders.isEmpty();
        if (!privateMode) {
            if (hasPinnedTabs) {
                ImageView pin = activity.ui.icon(R.drawable.ic_pin, MUTED, null, null);
                pin.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams marker = new LinearLayout.LayoutParams(activity.ui.dp(12), activity.ui.dp(12));
                marker.gravity = Gravity.END;
                marker.setMarginEnd(activity.ui.dp(8));
                list.addView(pin, marker);
            }
            activity.workspaceFolders.addPinnedTabs(list, space);
            if (pageReturn != null && pageReturn.tab() != null && owner != null) {
                for (Shortcut pin : space.pins) {
                    if (owner.essentialTab(pin) != pageReturn.tab()) continue;
                    View row = list.findViewWithTag(pin);
                    if (row != null) OneShotPreDrawListener.add(row,
                            () -> activity.essentialTiles.morphPageIntoSpaceItem(row, 12, pageReturn));
                    break;
                }
            }
        }
        if (hasPinnedTabs) activity.browserSettings.addDivider(list, 8);

        int openTabsIndex = list.getChildCount();
        if (inSidebar) {
            LinearLayout newTab = activity.ui.row();
            newTab.addView(activity.ui.icon(R.drawable.ic_plus, TEXT, null, null), activity.square(42));
            newTab.addView(activity.ui.title("New tab", 16), new LinearLayout.LayoutParams(0, -2, 1));
            activity.ui.action(newTab, TILE, 15, () -> activity.tabNavigation.startNewTab(space.containerId));
            if (!privateMode) activity.ui.bindLongClick(newTab, () -> activity.spaceEditor.chooseContainerId("New tab in Container", activity.tabNavigation::startNewTab));
            list.addView(newTab, new LinearLayout.LayoutParams(-1, activity.ui.dp(51)));
        }
        if (owner != null && !owner.tabs.isEmpty()) {
            Map<String, Tab> visible = new LinkedHashMap<>();
            for (Tab tab : owner.tabs) {
                if (isWebUrl(tab.url) && !tab.hasTile(tiles) && !tab.hasTile(space.pins)
                        && !LiveFolders.generated(tab.id))
                    visible.put(tab.id, tab);
            }
            var rendered = new java.util.HashSet<String>();
            for (Tab tab : visible.values()) {
                if (rendered.contains(tab.id)) continue;
                TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
                Tab first = split == null ? null : visible.get(split.first());
                Tab second = split == null ? null : visible.get(split.second());
                if (first == null || second == null) {
                    addTab(list, tab, space, owner, privateMode, pageReturn, false);
                } else {
                    LinearLayout pair = activity.ui.row();
                    pair.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    addTab(pair, first, space, owner, privateMode, null, true);
                    addTab(pair, second, space, owner, privateMode, null, true);
                    var size = new LinearLayout.LayoutParams(-1, activity.ui.dp(48));
                    size.topMargin = size.bottomMargin = activity.ui.dp(2);
                    list.addView(pair, size);
                    rendered.add(first.id);
                    rendered.add(second.id);
                }
            }
        } else {
            for (Shortcut page : space.pages) {
                if (isWebUrl(page.url()) && !LiveFolders.generated(page.id())
                        && tiles.stream().noneMatch(tile -> tile.id().equals(page.id()))) {
                    list.addView(activity.browserSettings.settingRow(activity.siteIcon(page.url(), page.title(), 22, null), page.title(), null,
                            () -> {}, activity.ui.icon(R.drawable.ic_close, MUTED, null, null)));
                }
            }
        }
        if (list.getChildCount() == openTabsIndex) {
            // Keep a drop target for moving pinned tabs into an empty open-tab list.
            list.addView(new View(activity), new LinearLayout.LayoutParams(-1, activity.ui.dp(2)));
        }
        if (privateMode) {
            TextView privateHelp = activity.ui.text("Swipe right to end this session and clear private site data.", 14, MUTED);
            privateHelp.setPadding(activity.ui.dp(7), activity.ui.dp(10), activity.ui.dp(7), activity.ui.dp(10));
            list.addView(privateHelp);
        }
        return list.getChildAt(openTabsIndex);
    }

    private static final int SPACE_SWITCHER_HEIGHT = 24;
    private static final int SPACE_BUTTON_WIDTH = 20;
    private static final int ACTIVE_SPACE_BUTTON_WIDTH = 30;
    private static final int TABLET_SPACE_BUTTON_SIZE = 48;
    private static final String PRIVATE_SPACE_BUTTON = "private";

    private String previousSpaceButton;
    View spaceSwitcher;

    private void addSpaceSwitcher(LinearLayout host, Space active, SpaceGestureFrame swipe) {
        boolean sidebar = host == activity.workspaceSidebar;
        int buttonWidth = sidebar ? TABLET_SPACE_BUTTON_SIZE : SPACE_BUTTON_WIDTH;
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout row = activity.ui.row();
        row.setGravity(Gravity.CENTER);
        scroll.addView(row, new android.widget.FrameLayout.LayoutParams(-2, -1));
        String activeId = active == activity.privateSpace ? PRIVATE_SPACE_BUTTON : active.id;
        String oldId = previousSpaceButton;
        previousSpaceButton = activeId;
        for (Space space : activity.store.spaces) {
            boolean current = space == active;
            View icon = activity.spaceImage(space, MUTED);
            SpaceButton button = new SpaceButton(icon, space.icon, space.name, current, activity.accent(space), buttonWidth, () -> {
                if (space != active) activity.switchSpace(space);
            });
            swipe.switcherButtons.put(space.id, button);
            row.addView(button, new LinearLayout.LayoutParams(activity.ui.dp(buttonWidth), -1));
            button.setSelection(current ? 1f : 0f);
        }
        boolean privateActive = active == activity.privateSpace;
        View privateIcon = activity.ui.icon(R.drawable.ic_private, MUTED, null, null);
        SpaceButton privateButton = new SpaceButton(privateIcon, "", "Private", privateActive,
                activity.accent(privateActive ? active : activity.prefs.privateSpace("")), buttonWidth, () -> {
            if (activity.privateSpace == null) activity.enterPrivate();
        });
        swipe.switcherButtons.put(PRIVATE_SPACE_BUTTON, privateButton);
        row.addView(privateButton, new LinearLayout.LayoutParams(activity.ui.dp(buttonWidth), -1));
        privateButton.setSelection(privateActive ? 1f : 0f);
        if (sidebar) {
            LinearLayout footer = activity.ui.column();
            footer.setPadding(activity.ui.dp(13), 0, activity.ui.dp(13), activity.ui.dp(6));
            activity.browserSettings.addDivider(footer, 0);
            footer.addView(scroll, new LinearLayout.LayoutParams(-1, activity.ui.dp(TABLET_SPACE_BUTTON_SIZE)));
            host.addView(footer);
        } else {
            host.addView(scroll, new LinearLayout.LayoutParams(-1, activity.ui.dp(SPACE_SWITCHER_HEIGHT)));
        }
        spaceSwitcher = scroll;
        SpaceButton selected = swipe.switcherButtons.get(activeId);
        SpaceButton previous = swipe.switcherButtons.get(oldId);
        swipe.activeButton = selected;
        if (previous == null || previous == selected) {
            scroll.post(() -> scroll.scrollTo(spaceButtonCenter(scroll, selected), 0));
        } else {
            previous.setSelection(1f);
            selected.setSelection(0f);
            android.animation.ValueAnimator motion = android.animation.ValueAnimator.ofFloat(0f, 1f);
            motion.setDuration(160);
            motion.setInterpolator(new android.view.animation.DecelerateInterpolator());
            motion.addUpdateListener(animator -> {
                float progress = (float) animator.getAnimatedValue();
                previous.setSelection(1f - progress);
                selected.setSelection(progress);
                if (progress == 1f) {
                    scroll.post(() -> scroll.smoothScrollTo(spaceButtonCenter(scroll, selected), 0));
                }
            });
            swipe.switcherMotion = motion;
            swipe.previousButton = previous;
            scroll.post(() -> {
                if (scroll.isAttachedToWindow() && swipe.switcherMotion == motion) {
                    scroll.scrollTo(spaceButtonCenter(scroll, previous), 0);
                    motion.start();
                }
            });
        }
    }

    private int spaceButtonCenter(android.widget.HorizontalScrollView scroll, View button) {
        return button.getLeft() - (scroll.getWidth() - button.getWidth()) / 2;
    }

    private final class SpaceButton extends FrameLayout {
        private final View icon;
        private final int activeColor;
        private final int buttonWidth;
        private final int inactiveColor = activity.ui.resolve(MUTED);
        private final android.graphics.ColorMatrix saturation;
        private float selection = -1f;

        SpaceButton(View icon, String iconValue, String name, boolean selected, int activeColor,
                    int buttonWidth, Runnable action) {
            super(activity);
            this.icon = icon;
            this.activeColor = activeColor;
            this.buttonWidth = buttonWidth;
            saturation = iconValue.startsWith("data:image/") || SpaceIcons.isEmoji(iconValue)
                    ? new android.graphics.ColorMatrix() : null;
            if (icon instanceof ImageView image) image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new FrameLayout.LayoutParams(activity.ui.dp(20), activity.ui.dp(20), Gravity.CENTER));
            setContentDescription(name);
            setSelected(selected);
            activity.ui.action(this, Color.TRANSPARENT, 12, action);
        }

        void setSelection(float amount) {
            if (selection == amount) return;
            selection = amount;
            int width = activity.ui.dp(buttonWidth)
                    + Math.round(activity.ui.dp(ACTIVE_SPACE_BUTTON_WIDTH - SPACE_BUTTON_WIDTH) * amount);
            ViewGroup.LayoutParams params = getLayoutParams();
            if (params.width != width) {
                params.width = width;
                setLayoutParams(params);
            }
            float scale = .60f + .40f * amount;
            icon.setScaleX(scale);
            icon.setScaleY(scale);
            if (icon instanceof ImageView image) {
                if (saturation != null) {
                    saturation.setSaturation(amount);
                    image.setColorFilter(new android.graphics.ColorMatrixColorFilter(saturation));
                } else {
                    image.setColorFilter(ColorUtils.blendARGB(inactiveColor, activeColor, amount));
                }
            } else if (icon instanceof FrameLayout marker) {
                GradientDrawable dot = (GradientDrawable) marker.getChildAt(0).getBackground();
                dot.mutate();
                dot.setColor(ColorUtils.blendARGB(inactiveColor, activeColor, amount));
            }
        }
    }

    void addPin(LinearLayout list, Space space, Shortcut item, int depth) {
        String subtitle = item.containerId().equals(space.containerId) ? null : activity.store.containerName(item.containerId());
        FrameLayout icon = new FrameLayout(activity);
        icon.addView(activity.siteIcon(item.url(), item.title(), 22, item.id(), item.customIcon()),
                new FrameLayout.LayoutParams(activity.ui.dp(22), activity.ui.dp(22), Gravity.CENTER));
        LinearLayout row = activity.browserSettings.settingRow(icon, item.title(), subtitle, () -> activity.tabMenu.openShortcut(item), null);
        activity.pinPreviews.addPinPreviewButton(row, space, item.url(), item.containerId(), () -> activity.tabMenu.openShortcut(item));
        addTabStripe(row, space, item.id(), item.containerId());
        activity.ui.bindClick(row, () -> activity.essentialTiles.openFromSpace(row, 13, () -> activity.tabMenu.openShortcut(item)));
        DropMorph.bind(row, icon, item);
        activity.workspaceDrag.draggable(row, new WorkspaceDrag.TabDrag(space, item, null, false,
                () -> activity.essentialTiles.editShortcut(space.pins, item, null, space)));
        activity.workspaceDrag.relativeDropTarget(row, null, item, (drag, after) -> {
            if (drag.item() != null && !drag.essential() && space.pins.contains(drag.item())) {
                if (drag.item().equals(item)) return;
                space.folders.moveRelative(drag.item().id(), item.id(), activity.store.sidebarTabs(space), after);
                activity.saveAndRefresh();
            } else activity.workspaceDrag.placeDragged(drag, false, space.folders.parent(item.id()));
        });
        addPinnedRow(list, row, depth);
    }

    void addPinnedRow(LinearLayout list, View row, int depth) {
        var size = new LinearLayout.LayoutParams(-1, activity.ui.dp(53));
        size.setMarginStart(activity.ui.dp(14 * Math.min(depth, 5)));
        list.addView(row, size);
    }

    private void addTab(LinearLayout list, Tab tab, Space space, SpaceTabs owner, boolean privateMode,
                        BrowserActivity.PageReturn pageReturn, boolean compact) {
        LinearLayout row = activity.ui.row();
        LinearLayout open = activity.ui.row();
        LinearLayout.LayoutParams mark = activity.square(22);
        mark.setMargins(activity.ui.dp(10), 0, activity.ui.dp(11), 0);
        View icon = !privateMode ? activity.siteIcon(tab.url, tab.title, 22, null)
                : activity.ui.icon(R.drawable.ic_private, activity.accent(), null, null);
        open.addView(icon, mark);
        String context = tab.containerId.equals(space.containerId) ? null : activity.store.containerName(tab.containerId);
        TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
        boolean paired = split != null;
        LinearLayout text = activity.browserSettings.rowText(activity.tabTitle(tab), context);
        if (!tab.session.isOpen()) {
            ((TextView) text.getChildAt(0)).setTextColor(activity.ui.resolve(MUTED));
            android.graphics.ColorMatrix grayscale = new android.graphics.ColorMatrix();
            grayscale.setSaturation(0);
            Paint paint = new Paint();
            paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(grayscale));
            icon.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
            icon.setAlpha(.45f);
        }
        open.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (paired && !compact) {
            var badge = activity.ui.icon(SplitController.splitIcon(split.stacked()), activity.accent(space), null, null);
            var size = new LinearLayout.LayoutParams(activity.ui.dp(24), activity.ui.dp(24));
            size.setMarginEnd(activity.ui.dp(8));
            open.addView(badge, size);
        }
        open.setContentDescription(activity.tabTitle(tab) + ", " + activity.store.containerName(tab.containerId)
                + " container" + (tab == owner.selected ? ", current tab" : "")
                + (paired ? ", split pane" : "") + (tab.session.isOpen() ? "" : ", unloaded"));
        activity.ui.action(open, Color.TRANSPARENT, 12, () -> activity.essentialTiles.openFromSpace(row, 12, () -> {
            activity.tabNavigation.select(tab);
            activity.show(Screen.PAGE);
        }));
        if (!privateMode) {
            DropMorph.bind(row, icon, tab);
            activity.workspaceDrag.draggable(open, row, new WorkspaceDrag.TabDrag(space, null, tab, false, () -> activity.tabMenu.showTabSheet(tab, false)));
            activity.workspaceDrag.tabInsertionTarget(row, tab, space, owner);
        }
        row.addView(open, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(activity.ui.icon(R.drawable.ic_close, MUTED, "Close " + activity.tabTitle(tab), () -> activity.tabNavigation.closeTab(tab)),
                new LinearLayout.LayoutParams(activity.ui.dp(compact ? 36 : 48), -1));
        if (!privateMode) addTabStripe(row, space, tab.id, tab.containerId);
        if (tab == owner.selected || compact)
            row.setBackground(activity.ui.surface(tab == owner.selected ? SELECTED : TILE, 12));
        LinearLayout.LayoutParams size = compact ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, activity.ui.dp(48));
        if (!compact) size.topMargin = size.bottomMargin = activity.ui.dp(2);
        list.addView(row, size);
        if (pageReturn != null && pageReturn.tab() == tab) {
            OneShotPreDrawListener.add(row, () -> activity.essentialTiles.morphPageIntoSpaceItem(row, 12, pageReturn));
        }
    }

    private void addTabStripe(LinearLayout row, Space space, String tabId, String containerId) {
        String account = activity.sync.getDesktopUid();
        boolean imported = account != null && tabId.startsWith(DesktopSpaces.prefix(account));
        if (!imported && containerId.equals(space.containerId)) return;

        int color = switch (activity.store.container(containerId).color()) {
            case "blue" -> 0xff37adff;
            case "cyan" -> 0xff00c79a;
            case "green" -> 0xff51cd00;
            case "yellow" -> 0xffffcb00;
            case "orange" -> 0xffff9f00;
            case "red" -> 0xffff613d;
            case "pink" -> 0xffff4bda;
            case "purple" -> 0xffaf51f5;
            case "violet" -> 0xff764edd;
            case "gray" -> activity.ui.resolve(TEXT);
            default -> imported ? activity.ui.resolve(TEXT) : Color.TRANSPARENT;
        };
        if (color == Color.TRANSPARENT) return;
        View stripe = new View(activity);
        stripe.setBackground(activity.ui.surface(color, 2));
        stripe.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var size = new LinearLayout.LayoutParams(activity.ui.dp(3), activity.ui.dp(24));
        size.gravity = Gravity.CENTER_VERTICAL;
        size.setMarginEnd(activity.ui.dp(6));
        row.addView(stripe, size);
    }

    private final class SpaceGestureFrame extends FrameLayout {
        private final boolean inSidebar;
        private final ViewConfiguration touch = ViewConfiguration.get(activity);
        private final int slop = touch.getScaledTouchSlop();
        private LinearLayout content;
        private View outgoing;
        private LinearLayout preview;
        private Map<Shortcut, EssentialTiles.PreviewTile> previewTiles;
        private Space target;
        private SpaceBackdrop.Morph backdropMorph;
        private android.view.VelocityTracker velocity;
        private android.animation.ValueAnimator settling;
        private final HashMap<String, SpaceButton> switcherButtons = new HashMap<>();
        private android.animation.ValueAnimator switcherMotion;
        private SpaceButton previousButton;
        private SpaceButton activeButton;
        private SpaceButton targetButton;
        private float startX;
        private float startY;
        private float originY;
        private float progress;
        private float release;
        private int direction;
        private boolean verticalDrag;
        private boolean canPullSync;
        private boolean pullingSync;
        private final float syncPullDistance = activity.ui.dp(128);

        SpaceGestureFrame(boolean inSidebar) {
            super(activity);
            this.inSidebar = inSidebar;
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setScrollable(true);
                    info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                    if (activity.privateSpace != null || activity.store.spaces.indexOf(activity.store.active) > 0) info.addAction(ACTION_SCROLL_BACKWARD);
                    if (activity.privateSpace == null) info.addAction(ACTION_SCROLL_FORWARD);
                }

                @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == ACTION_SCROLL_BACKWARD || action == ACTION_SCROLL_FORWARD) {
                        originY = getHeight() / 2f;
                        if (settling != null || !prepare(action == ACTION_SCROLL_FORWARD ? 1 : -1)) return false;
                        settle(true);
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }

        private boolean prepare(int step) {
            int current = activity.privateSpace == null ? activity.store.spaces.indexOf(activity.store.active) : activity.store.spaces.size();
            int next = current + step;
            if (next < 0 || next > activity.store.spaces.size()) return false;
            removePreview();
            direction = step;
            target = next == activity.store.spaces.size() ? null : activity.store.spaces.get(next);
            finishSwitcherMotion();
            targetButton = switcherButtons.get(target == null ? PRIVATE_SPACE_BUTTON : target.id);
            preview = activity.browserSettings.scrollBody(this, 17);
            ScrollView overlay = (ScrollView) preview.getParent();
            overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            overlay.setAlpha(0f);
            Space destination = target == null ? activity.prefs.privateSpace("") : target;
            if (!inSidebar && homeSearch != null && !activity.spaceAccess.spaceLocks.requiresUnlock(destination)) {
                preview.addView(new View(activity), new LinearLayout.LayoutParams(-1, homeSearch.getHeight()));
            }
            previewTiles = new HashMap<>();
            populateSpace(preview, destination, target == null ? null : activity.sessionController.sessions.get(target.id),
                    target == null, null, inSidebar, previewTiles);
            if (activity.root.getBackground() instanceof SpaceBackdrop source) {
                backdropMorph = new SpaceBackdrop.Morph(source, activity.backdrop(destination));
                activity.root.setBackground(backdropMorph);
            }
            return true;
        }

        private void removePreview() {
            if (preview != null) {
                removeView((View) preview.getParent());
                preview = null;
                previewTiles = null;
            }
            outgoing.setTranslationX(0f);
            outgoing.setAlpha(1f);
        }

        private void clearBackdropMorph() {
            if (backdropMorph == null) return;
            if (activity.root.getBackground() == backdropMorph) activity.root.setBackground(backdropMorph.source);
            backdropMorph = null;
        }

        private void finishSwitcherMotion() {
            if (switcherMotion == null) return;
            switcherMotion.cancel();
            switcherMotion = null;
            previousButton.setSelection(0f);
            activeButton.setSelection(1f);
        }

        private float travel() {
            return Math.max(1f, getWidth() * .8f);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            drawProgress();
        }

        private void updateSwitcher(float amount) {
            if (targetButton == null) return;
            activeButton.setSelection(1f - amount);
            targetButton.setSelection(amount);
        }

        private void drawProgress() {
            if (backdropMorph != null) backdropMorph.setProgress(progress);
            if (preview == null || preview.getWidth() == 0) return;
            ScrollView overlay = (ScrollView) preview.getParent();
            overlay.setAlpha(1f);
            outgoing.setTranslationX(-direction * travel() * .5f * progress);
            outgoing.setAlpha(1f - progress);

            float viewportRange = Math.max(1f, getHeight() * .42f);
            drawRows(preview, -overlay.getScrollY(), viewportRange);
        }

        private void drawRows(LinearLayout column, float columnTop, float viewportRange) {
            if (column.getClipChildren()) column.setClipChildren(false);
            for (int i = 0; i < column.getChildCount(); i++) {
                View row = column.getChildAt(i);
                float top = columnTop + row.getTop();
                if (row instanceof LinearLayout group && group.getOrientation() == LinearLayout.VERTICAL) {
                    drawRows(group, top, viewportRange);
                } else if (row instanceof EssentialGrid tiles) {
                    drawEssentialRows(tiles, top, viewportRange);
                } else {
                    drawRow(row, rowProgress(top, row.getHeight(), viewportRange), 0f);
                }
            }
        }

        private void drawEssentialRows(EssentialGrid tiles, float top, float viewportRange) {
            if (tiles.getClipChildren()) tiles.setClipChildren(false);
            float halfWidth = tiles.getWidth() / 2f;
            for (int i = 0; i < tiles.getChildCount(); i++) {
                View tile = tiles.getChildAt(i);
                float rowProgress = rowProgress(top + tile.getTop(), tile.getHeight(), viewportRange);
                // Fan the columns out slightly as they enter, then close the gaps as they settle.
                float spread = activity.ui.dp(8) * (1f - rowProgress);
                float fromCenter = (tile.getLeft() + tile.getWidth() / 2f - halfWidth) / Math.max(1f, halfWidth);
                drawRow(tile, rowProgress, fromCenter * spread);
            }
        }

        private float rowProgress(float top, int height, float viewportRange) {
            float distance = Math.max(0f, Math.max(top - originY, originY - top - height));
            float resistance = clamp(distance / viewportRange);
            float resisted = Math.max(0f, progress - resistance * .48f) * (1f - resistance * .36f);
            return resisted + (progress - resisted) * release;
        }

        private void drawRow(View row, float rowProgress, float spread) {
            row.setTranslationX(direction * getWidth() * .75f * (1f - rowProgress) + spread);
            row.setAlpha(clamp(rowProgress * 5f));
        }

        private float clamp(float value) {
            return Math.max(0f, Math.min(1f, value));
        }

        private void settle(boolean commit) {
            float from = progress;
            float to = commit ? 1f : 0f;
            settling = android.animation.ValueAnimator.ofFloat(0f, 1f);
            settling.setDuration(commit ? 270 : 190);
            settling.setInterpolator(new android.view.animation.DecelerateInterpolator(1.35f));
            settling.addUpdateListener(animator -> {
                float fraction = (float) animator.getAnimatedValue();
                progress = from + (to - from) * fraction;
                release = commit ? fraction : 0f;
                drawProgress();
                updateSwitcher(progress);
            });
            settling.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animator) {
                    settling = null;
                    if (!isAttachedToWindow()) return;
                    var tiles = previewTiles;
                    removePreview();
                    progress = release = 0f;
                    if (commit) {
                        if (target == null) {
                            activity.ui.haptics.play(SpaceGestureFrame.this);
                            previousSpaceButton = PRIVATE_SPACE_BUTTON;
                            activity.enterPrivate();
                        } else if (activity.store.spaces.contains(target)) {
                            activity.ui.haptics.play(SpaceGestureFrame.this);
                            previousSpaceButton = target.id;
                            activity.essentialTiles.tileHandoff = new EssentialTiles.TileHandoff(target, tiles);
                            try {
                                activity.switchSpace(target);
                            } finally {
                                activity.essentialTiles.tileHandoff = null;
                            }
                        }
                    }
                    clearBackdropMorph();
                }
            });
            settling.start();
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (settling != null) return true;
            if (activity.sidebarController.multiTouchStream) {
                cancelSpaceSwipe();
                cancelSyncPull();
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    startX = event.getX();
                    startY = originY = event.getY();
                    verticalDrag = false;
                    canPullSync = activity.privateSpace == null && activity.sync.getConnected() && !activity.sync.getBusy()
                            && activity.workspaceDrag.tabDrag == null && !outgoing.canScrollVertically(-1);
                    recycleVelocity();
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = Math.abs(event.getX() - startX);
                    float dy = Math.abs(event.getY() - startY);
                    if (dy > slop && dy >= dx) {
                        verticalDrag = true;
                        canPullSync &= event.getY() > startY;
                        if (canPullSync && !outgoing.canScrollVertically(-1) && activity.workspaceDrag.tabDrag == null) {
                            pullingSync = true;
                            activity.syncScreen.setHomeSyncPull(syncPullProgress(event));
                            return true;
                        }
                    }
                    if (!verticalDrag && dx > slop && dx > 1.6f * dy) {
                        drag(event);
                        return true;
                    }
                }
            }
            return super.onInterceptTouchEvent(event);
        }

        private float syncPullProgress(MotionEvent event) {
            return clamp((event.getY() - startY - slop) / syncPullDistance);
        }

        private void cancelSyncPull() {
            if (pullingSync && !activity.syncScreen.homeSyncRefreshing) activity.syncScreen.setHomeSyncPull(0);
            pullingSync = canPullSync = false;
        }

        private void drag(MotionEvent event) {
            float delta = event.getX() - startX;
            if (preview == null && !prepare(delta < 0f ? 1 : -1)) return;
            if (velocity == null) velocity = android.view.VelocityTracker.obtain();
            velocity.addMovement(event);
            originY = event.getY();
            progress = clamp((-delta * direction - slop) / travel());
            drawProgress();
            updateSwitcher(progress);
        }

        private void recycleVelocity() {
            if (velocity == null) return;
            velocity.recycle();
            velocity = null;
        }

        private void cancelSpaceSwipe() {
            if (preview != null) settle(false);
            recycleVelocity();
        }

        private boolean shouldCommit(MotionEvent event) {
            velocity.addMovement(event);
            velocity.computeCurrentVelocity(1000, touch.getScaledMaximumFlingVelocity());
            float speed = -direction * velocity.getXVelocity();
            int position = Math.round(progress * travel());
            if (Math.abs(speed) < touch.getScaledMinimumFlingVelocity()) return position >= travel() * .55f;
            android.widget.OverScroller fling = new android.widget.OverScroller(activity);
            fling.fling(position, 0, Math.round(speed), 0, 0, Math.round(travel()), 0, 0);
            return fling.getFinalX() >= travel() * .55f;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (settling != null) return true;
            if (activity.sidebarController.multiTouchStream) {
                cancelSpaceSwipe();
                cancelSyncPull();
                return true;
            }
            if (pullingSync) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_MOVE -> activity.syncScreen.setHomeSyncPull(syncPullProgress(event));
                    case MotionEvent.ACTION_UP -> {
                        boolean refresh = syncPullProgress(event) >= 1 && activity.workspaceDrag.tabDrag == null
                                && activity.sync.getConnected() && !activity.sync.getBusy();
                        cancelSyncPull();
                        if (refresh) {
                            activity.syncScreen.homeSyncRefreshing = true;
                            activity.syncScreen.setHomeSyncPull(1);
                            activity.ui.haptics.play(this);
                            activity.syncScreen.syncNow();
                        }
                    }
                    case MotionEvent.ACTION_CANCEL -> cancelSyncPull();
                }
                return true;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE -> {
                    float dx = Math.abs(event.getX() - startX);
                    float dy = Math.abs(event.getY() - startY);
                    if (preview != null || (!verticalDrag && dx > slop && dx > 1.6f * dy)) drag(event);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (preview != null) settle(event.getActionMasked() == MotionEvent.ACTION_UP && shouldCommit(event));
                    recycleVelocity();
                }
            }
            return true;
        }

        @Override protected void onDetachedFromWindow() {
            if (switcherMotion != null) {
                switcherMotion.cancel();
                switcherMotion = null;
            }
            if (settling != null) {
                settling.removeAllListeners();
                settling.cancel();
                settling = null;
            }
            cancelSyncPull();
            clearBackdropMorph();
            recycleVelocity();
            super.onDetachedFromWindow();
        }
    }
}
