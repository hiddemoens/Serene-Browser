package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WorkspaceStore.*;

import android.app.KeyguardManager;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

final class SpaceEditor {
    private final BrowserActivity activity;

    SpaceEditor(BrowserActivity activity) {
        this.activity = activity;
    }

    void createSpace() {
        createSpace("", "");
    }

    private void createSpace(String draftName, String icon) {
        SereneDialog form = activity.popup(R.drawable.ic_space, "New Space");
        form.input(draftName, false, "Next", name -> chooseContainerId("Default Container for " + name, id -> {
            Space created = new Space(name, id, activity.store.spaces.size() % COLORS.length);
            created.icon = icon;
            activity.store.spaces.add(created);
            activity.switchSpace(created);
            activity.scheduleChanges();
        }), icon.isEmpty() ? activity.ui.icon(R.drawable.ic_space, activity.accent(), null, null)
                : activity.spaceImage(icon, false, activity.accent()), icon.isEmpty() ? "Choose icon (optional)" : "Change icon", name ->
                        chooseSpaceIcon(icon, selected -> createSpace(name, selected), () -> createSpace(name, icon)));
        form.show();
    }

    void changeSpaceLock(Space space) {
        if (space.locked) {
            activity.spaceAccess.authenticateSpace("Turn off Space lock", () -> {
                if (!activity.store.spaces.contains(space)) return;
                space.locked = false;
                activity.spaceAccess.spaceLocks.forget(space);
                activity.store.save();
                activity.browserSettings.openSpaceSettings(space);
            });
        } else {
            KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
            if (keyguard == null || !keyguard.isDeviceSecure()) {
                activity.toast("Set an Android screen lock to lock Spaces");
                return;
            }
            activity.popup(R.drawable.ic_lock, "Protect " + space.name + "?")
                    .setMessage("Hide this Space’s tabs until you confirm your Android screen lock. "
                            + "Spaces relock when you leave Zen or after five minutes of inactivity.")
                    .cancelButton("Cancel").confirm("Protect Space", false, () -> {
                        if (!activity.store.spaces.contains(space)) return;
                        space.locked = true;
                        activity.spaceAccess.spaceLocks.markUnlocked(space);
                        activity.spaceAccess.armSpaceLock();
                        activity.store.save();
                        activity.browserSettings.openSpaceSettings(space);
                    }).show();
        }
    }

    void confirmDeleteSpace(Space space) {
        if (!activity.store.spaces.contains(space) || activity.store.spaces.size() <= 1) {
            activity.toast("Keep at least one Space");
            return;
        }
        activity.popup(R.drawable.ic_trash, "Delete Space?")
                .setMessage("Permanently remove this Space and its tabs, pins, folders, and theme. "
                        + "If synced, this deletion will sync to desktop.")
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    if (!activity.store.spaces.contains(space) || activity.store.spaces.size() <= 1) {
                        activity.toast("The Space is no longer available");
                        return;
                    }
                    activity.sessionController.snapshotTabs();
                    boolean deletingActive = activity.store.active == space;
                    SpaceTabs owner = activity.sessionController.sessions.remove(space.id);
                    if (owner != null) {
                        for (Tab tab : owner.tabs) activity.sessionController.releaseTab(tab);
                        owner.tabs.clear();
                    }
                    if (!activity.store.removeSpace(space)) {
                        activity.toast("Keep at least one Space");
                        return;
                    }
                    activity.spaceAccess.spaceLocks.forget(space);
                    activity.prefs.removeSpaceOverrides(space);
                    activity.workspaceFolders.liveFolders.reconcile();
                    if (activity.privateSpace == null && deletingActive) activity.sessionController.restoreSpace();
                    activity.sessionController.snapshotTabs();
                    activity.scheduleChanges();
                    activity.show(activity.screen);
                }).show();
    }

    void chooseSpaceIcon(String current, Consumer<String> choose, Runnable cancel) {
        SereneDialog picker = activity.popup(R.drawable.ic_space, "Space icon");
        picker.icons(R.drawable.ic_close, R.drawable.ic_ctx_chill)
                .setSingleChoiceItems(new String[]{"No custom icon", "Enter emoji"},
                        current.isEmpty() ? 0 : SpaceIcons.isEmoji(current) ? 1 : -1, (dialog, index) -> {
                    if (index == 0) choose.accept("");
                    else {
                        SereneDialog emoji = activity.popup(R.drawable.ic_ctx_chill, "Space emoji");
                        emoji.emojiInput(SpaceIcons.isEmoji(current) ? current : "", choose);
                        emoji.setOnCancelListener(ignored -> chooseSpaceIcon(current, choose, cancel));
                        emoji.show();
                    }
                });
        picker.iconGrid(SpaceIcons.NAMES, current, choose);
        picker.setOnCancelListener(ignored -> cancel.run());
        picker.show();
    }

    void chooseDefault(Space space) {
        chooseContainerId("Default Container for " + space.name, id -> {
            space.containerId = id;
            if (space == activity.store.active && BrowserActivity.BLANK.equals(activity.sessionController.current().url) && !activity.sessionController.current().containerId.equals(id)) {
                activity.tabNavigation.closeTab(activity.sessionController.current());
            }
            activity.saveAndRefresh();
        });
    }

    void editSpaceTheme(Space space) {
        int palette = activity.prefs.palette(space);
        int[] colors = activity.prefs.gradient(space);
        SpaceTexture texture = activity.prefs.texture(space);
        String paletteKey = "palette." + space.id, textureKey = "texture." + space.id;
        boolean hasOverrides = activity.prefs.choice(paletteKey) != 0 || activity.prefs.choice(textureKey) != 0;
        SereneSheet panel = activity.trackPanel(new SereneSheet(activity, activity.ui, activity.accent(),
                new SpaceBackdrop(palette, colors, space.theme, activity.ui.light, texture.paint(activity.getResources())),
                false, activity.privateSpace != null, activity.ui.icon(R.drawable.ic_palette, activity.accent(), null, null), space.name + " theme"));
        new SpaceThemeEditor(panel, palette, colors, texture, space, hasOverrides, edits -> {
            boolean editingPrivate = space == activity.privateSpace;
            if (!editingPrivate && !activity.store.spaces.contains(space)) return;
            if (edits.colors() != null || edits.texture() != null) {
                SpaceTheme.apply(space, edits.colors(), edits.texture());
            }
            if (edits.clearOverrides() || edits.colors() != null) activity.prefs.choose(paletteKey, 0);
            if (edits.clearOverrides() || edits.texture() != null) activity.prefs.choose(textureKey, 0);
            if (editingPrivate) {
                activity.prefs.savePrivateTheme(space);
                activity.show(activity.screen);
            } else activity.saveAndRefresh();
        });
        panel.show();
    }

    void chooseContainerId(String title, Consumer<String> choose) {
        ArrayList<String> names = new ArrayList<>();
        for (Container container : activity.store.containers) names.add(container.name());
        names.add("New Container");
        int[] icons = new int[names.size()];
        for (int i = 0; i < activity.store.containers.size(); i++) icons[i] = activity.store.containers.get(i).drawable();
        icons[icons.length - 1] = R.drawable.ic_plus;
        activity.popup(R.drawable.ic_container, title).icons(icons)
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    if (index == activity.store.containers.size()) createContainer(choose);
                    else choose.accept(activity.store.containers.get(index).id());
                }).show();
    }

    void confirmDeleteContainer(Container container) {
        String id = container.id();
        if (!activity.store.containers.stream().anyMatch(item -> item.id().equals(id))
                || WorkspaceStore.DEFAULT_CONTAINER_ID.equals(id) || activity.store.containers.size() <= 1) {
            activity.toast("This Container cannot be deleted");
            return;
        }
        activity.sessionController.snapshotTabs();
        if (activity.store.usesContainer(id) || hasOpenContainerTabs(id)) {
            activity.toast("Move its Spaces and tabs, or remove its saved items first");
            return;
        }
        activity.popup(R.drawable.ic_trash, "Delete Container?")
                .setMessage("Permanently remove " + container.name()
                        + " and its cookies and site data. If synced, this deletion will sync to desktop.")
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    activity.sessionController.snapshotTabs();
                    if (activity.store.usesContainer(id) || hasOpenContainerTabs(id) || !activity.store.removeContainer(id)) {
                        activity.toast("Move its Spaces and tabs, or remove its saved items first");
                        return;
                    }
                    BrowserActivity.runtime.getStorageController().clearDataForSessionContext(id);
                    activity.saveAndRefresh();
                }).show();
    }

    private boolean hasOpenContainerTabs(String id) {
        for (SpaceTabs owner : activity.sessionController.sessions.values())
            for (Tab tab : owner.tabs) if (tab.containerId.equals(id)) return true;
        return false;
    }

    void updateContainer(String id, String name, String icon) {
        for (int i = 0; i < activity.store.containers.size(); i++) {
            Container container = activity.store.containers.get(i);
            if (!container.id().equals(id)) continue;
            activity.store.containers.set(i, new Container(id, name == null ? container.name() : name,
                    icon == null ? container.icon() : icon, container.color()));
            activity.saveAndRefresh();
            return;
        }
    }

    void chooseContainerIcon(String current, Consumer<String> choose) {
        String[] names = {"Default", "Home", "Briefcase", "Cart", "Chill", "Circle", "Dollar", "Fence",
                "Food", "Fruit", "Gift", "Pet", "Robot", "Tree", "Vacation"};
        String[] keys = {"", "fingerprint", "briefcase", "cart", "chill", "circle", "dollar", "fence",
                "food", "fruit", "gift", "pet", "robot", "tree", "vacation"};
        int[] icons = java.util.Arrays.stream(keys).mapToInt(Container::drawableForIcon).toArray();
        chooseWorkspaceIcon("Container icon", R.drawable.ic_container, names, keys, icons, current, choose);
    }

    private void chooseWorkspaceIcon(String title, int mark, String[] names, String[] keys, int[] icons,
                                     String current, Consumer<String> choose) {
        int selected = java.util.Arrays.asList(keys).indexOf(current);
        activity.popup(mark, title).icons(icons)
                .setSingleChoiceItems(names, selected, (dialog, index) -> choose.accept(keys[index])).show();
    }

    void createContainer(Consumer<String> created) {
        activity.popup(R.drawable.ic_container, "New Container").input("", false, "Next", name ->
                chooseContainerIcon("circle", icon -> {
                    Container container = new Container(UUID.randomUUID().toString(), name, icon, "blue");
                    activity.store.containers.add(container);
                    activity.store.save();
                    activity.scheduleChanges();
                    created.accept(container.id());
                })).show();
    }

    void askName(String title, String initial, Consumer<String> save) {
        activity.popup(R.drawable.ic_type, title).input(initial, false, save).show();
    }
}
