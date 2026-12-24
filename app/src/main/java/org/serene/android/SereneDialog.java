package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.app.Activity;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Centered Space-themed prompts. All decisions stay with the caller. */
final class SereneDialog extends SerenePanel {
    private static final Pattern NOTICE_LINK = Pattern.compile("\\[([^\\]]+)]\\((https://[^\\s)]+)\\)");
    private final LinearLayout header;
    private final LinearLayout actions;
    private final int danger;
    private int[] icons;
    private int[] colors;
    private boolean[] selections;
    private TextView primary;

    SereneDialog(Activity activity, SereneChrome ui, int accent, SpaceBackdrop background,
              boolean secure, int icon, String title) {
        super(activity, ui, accent, background, Gravity.CENTER, secure);
        danger = ui.light ? 0xff9f2939 : 0xffffb1ae;
        body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        header = ui.row();
        if (title != null && !title.trim().isEmpty()) {
            header.setPadding(ui.dp(3), 0, 0, ui.dp(12));
            ImageView mark = ui.icon(icon, accent, null, null);
            mark.setBackground(ui.surface(TILE, 14));
            header.addView(mark, ui.dp(40), ui.dp(40));
            TextView heading = ui.title(title, 19);
            heading.setPadding(ui.dp(12), ui.dp(4), 0, ui.dp(4));
            heading.setMaxLines(3);
            heading.setEllipsize(TextUtils.TruncateAt.END);
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            body.addView(header);
        }
        actions = ui.row();
        actions.setPadding(0, ui.dp(16), 0, 0);
    }

    SereneDialog setMessage(String message) {
        addMessage(message);
        return this;
    }

    SereneDialog setLinkedMessage(String message, Consumer<String> openLink) {
        SpannableStringBuilder content = new SpannableStringBuilder();
        Matcher matcher = NOTICE_LINK.matcher(message);
        int end = 0;
        while (matcher.find()) {
            content.append(message, end, matcher.start());
            int start = content.length();
            content.append(matcher.group(1));
            String url = matcher.group(2);
            content.setSpan(new ClickableSpan() {
                @Override public void onClick(View widget) {
                    dismiss();
                    openLink.accept(url);
                }
            }, start, content.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            end = matcher.end();
        }
        content.append(message, end, message.length());
        TextView detail = addMessage(content);
        detail.setLinkTextColor(ui.light ? 0xff1557a5 : 0xff8fc2ff);
        detail.setMovementMethod(LinkMovementMethod.getInstance());
        return this;
    }

    private TextView addMessage(CharSequence message) {
        TextView detail = ui.text("", 15, MUTED);
        detail.setText(message);
        detail.setLineSpacing(ui.dp(3), 1f);
        detail.setPadding(ui.dp(6), ui.dp(3), ui.dp(6), ui.dp(4));
        body.addView(detail);
        return detail;
    }

    SereneDialog icons(int... icons) {
        this.icons = icons;
        return this;
    }

    SereneDialog colors(int[] colors) {
        this.colors = colors;
        return this;
    }

    SereneDialog commandSearch(String initial, java.util.List<CommandPalette.Action> commands) {
        return searchActions(initial, commands, "Search commands, tabs, or Spaces", "No matching commands");
    }

    SereneDialog searchActions(String initial, java.util.List<CommandPalette.Action> commands, String hint, String emptyText) {
        LinearLayout search = ui.row();
        search.setBackground(ui.surface(TILE, 14));
        search.addView(ui.icon(R.drawable.ic_search, MUTED, null, null), ui.dp(40), ui.dp(48));
        EditText query = new EditText(getContext());
        query.setHint(hint);
        query.setSingleLine();
        query.setSaveEnabled(false);
        query.setTextColor(ui.resolve(TEXT));
        query.setHintTextColor(ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPaddingRelative(0, 0, ui.dp(12), 0);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.addView(query, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        body.addView(search);

        LinearLayout results = ui.column();
        results.setPadding(0, ui.dp(6), 0, 0);
        body.addView(results);
        Runnable runFirst = () -> {
            var matches = CommandPalette.matches(commands, query.getText().toString());
            if (!matches.isEmpty()) {
                dismiss();
                matches.get(0).run().run();
            }
        };
        Runnable render = () -> {
            results.removeAllViews();
            var matches = CommandPalette.matches(commands, query.getText().toString());
            if (matches.isEmpty()) {
                TextView empty = ui.text(emptyText, 14, MUTED);
                empty.setPadding(ui.dp(10), ui.dp(12), ui.dp(10), ui.dp(12));
                results.addView(empty);
                return;
            }
            for (var command : matches) {
                LinearLayout row = ui.row();
                row.setMinimumHeight(ui.dp(48));
                row.addView(ui.icon(command.icon(), accent, null, null), ui.dp(40), ui.dp(43));
                LinearLayout label = ui.column();
                TextView name = ui.title(command.title(), 15);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                label.addView(name);
                if (!command.detail().isEmpty()) label.addView(ui.text(command.detail(), 12, MUTED));
                row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
                ui.action(row, Color.TRANSPARENT, 12, () -> {
                    dismiss();
                    command.run().run();
                });
                results.addView(row);
            }
        };
        query.setText(initial);
        query.setSelection(query.length());
        render.run();
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { render.run(); }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        query.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_ENTER && keyCode != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)
                return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) runFirst.run();
            return true;
        });
        query.setOnEditorActionListener((view, action, key) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            runFirst.run();
            return true;
        });
        query.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return this;
    }

    SereneDialog setItems(String[] labels, DialogInterface.OnClickListener listener) {
        return setSingleChoiceItems(labels, -1, listener);
    }

    SereneDialog setSingleChoiceItems(String[] labels, int selected, DialogInterface.OnClickListener listener) {
        return addSingleChoiceItems(labels, selected, index -> true, null, listener);
    }

    SereneDialog setWebsiteChoiceItems(String[] labels, int selected, IntPredicate enabled,
                                    Consumer<View> selectionFeedback, DialogInterface.OnClickListener listener) {
        return addSingleChoiceItems(labels, selected, enabled, selectionFeedback, listener);
    }

    private SereneDialog addSingleChoiceItems(String[] labels, int selected, IntPredicate enabled,
                                           Consumer<View> selectionFeedback,
                                           DialogInterface.OnClickListener listener) {
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            LinearLayout row = option(labels[i], i);
            if (selectionFeedback != null) {
                row.setMinimumHeight(ui.dp(48));
                row.setPadding(ui.dp(12), ui.dp(5), ui.dp(10), ui.dp(5));
            }
            if (i == selected) {
                row.setSelected(true);
                row.addView(ui.icon(R.drawable.ic_check, accent, null, null), ui.dp(28), ui.dp(28));
            }
            ui.action(row, i == selected ? SELECTED : Color.TRANSPARENT, 15, () -> {
                if (selectionFeedback != null) selectionFeedback.accept(row);
                dismiss();
                listener.onClick(this, index);
            });
            if (!enabled.test(i)) {
                row.setEnabled(false);
                row.setAlpha(.42f);
            }
        }
        return this;
    }

    private LinearLayout option(String label, int index) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(51));
        row.setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));
        if (icons != null && index < icons.length) {
            row.addView(ui.icon(icons[index], accent, null, null), ui.dp(25), ui.dp(28));
        } else if (colors != null && index < colors.length) {
            View dot = new View(getContext());
            dot.setBackground(ui.surface(colors[index], 12));
            row.addView(dot, ui.dp(22), ui.dp(22));
        }
        TextView text = ui.text(label, 16, TEXT);
        text.setPadding(row.getChildCount() == 0 ? 0 : ui.dp(12), 0, ui.dp(8), 0);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(label);
        body.addView(row);
        return row;
    }

    void iconGrid(String[] names, String current, Consumer<String> choose) {
        LinearLayout row = null;
        final int columns = 5;
        for (int i = 0; i < names.length; i++) {
            if (i % columns == 0) {
                row = ui.row();
                body.addView(row);
            }
            String name = names[i];
            String icon = SiteIcons.pickerIcon(name);
            boolean selected = icon.equals(current);
            ImageView cell = ui.icon(SiteIcons.pickerDrawable(getContext(), icon), accent,
                    name.replace('-', ' '), null);
            cell.setSelected(selected);
            ui.action(cell, selected ? SELECTED : Color.TRANSPARENT, 12, () -> {
                dismiss();
                choose.accept(icon);
            });
            row.addView(cell, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        }
        for (int i = names.length % columns; i > 0 && i < columns; i++) {
            row.addView(new View(getContext()), new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        }
    }

    SereneDialog setMultiChoiceItems(String[] labels, boolean[] selected) {
        selections = selected;
        return setMultiChoiceItems(labels, selected, index -> true);
    }

    SereneDialog setMultiChoiceItems(String[] labels, boolean[] selected, IntPredicate enabled) {
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            LinearLayout row = option(labels[i], i);
            ImageView tick = ui.icon(R.drawable.ic_check, ui.resolve(PANEL), null, null);
            row.addView(tick, ui.dp(22), ui.dp(22));
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(view, info);
                    info.setClassName("android.widget.CheckBox");
                    info.setCheckable(true);
                    info.setChecked(selected[index]);
                }
            });
            ui.action(row, Color.TRANSPARENT, 15, () -> {
                selected[index] = !selected[index];
                check(tick, selected[index]);
                updatePrimary();
            });
            check(tick, selected[i]);
            if (!enabled.test(i)) {
                row.setEnabled(false);
                row.setAlpha(.42f);
            }
        }
        return this;
    }

    private void check(ImageView tick, boolean checked) {
        GradientDrawable box = (GradientDrawable) ui.surface(checked ? accent : TILE, 7);
        if (!checked) box.setStroke(ui.dp(1), ui.resolve(MUTED));
        tick.setBackground(box);
        tick.setImageResource(checked ? R.drawable.ic_check : 0);
    }

    private void updatePrimary() {
        if (primary == null || selections == null) return;
        boolean any = false;
        for (boolean selected : selections) any |= selected;
        primary.setEnabled(any);
        primary.setAlpha(any ? 1f : .45f);
    }

    private TextView button(String title, int fill, Runnable click) {
        TextView button = ui.title(title, 15);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName("android.widget.Button");
            }
        });
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(ui.dp(48));
        button.setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9));
        if (fill != TILE) button.setTextColor(ui.resolve(PANEL));
        ui.action(button, fill, 16, click);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        if (actions.getChildCount() > 0) size.setMarginStart(ui.dp(10));
        actions.addView(button, size);
        return button;
    }

    SereneDialog cancelButton(String label) {
        button(label, TILE, this::cancel);
        return this;
    }

    SereneDialog secondaryButton(String label, Runnable action) {
        button(label, TILE, () -> {
            action.run();
            dismiss();
        });
        return this;
    }

    SereneDialog confirm(String label, boolean destructive, Runnable action) {
        primary = button(label, destructive ? danger : accent, () -> {
            dismiss();
            action.run();
        });
        updatePrimary();
        return this;
    }

    void submitButton(String label, Runnable action) {
        primary = button(label, accent, action);
    }

    void setSubmitEnabled(boolean enabled) {
        primary.setEnabled(enabled);
        primary.setAlpha(enabled ? 1f : .45f);
    }

    SereneDialog input(String initial, boolean address, Consumer<String> save) {
        return input(initial, address, "Save", save);
    }

    SereneDialog input(String initial, boolean address, String actionLabel, Consumer<String> save) {
        return input(initial, address, actionLabel, save, null, null, null);
    }

    SereneDialog input(String initial, boolean address, String actionLabel, Consumer<String> save,
                    View optionIcon, String optionLabel, Consumer<String> option) {
        String hint = address ? "Website address" : "Name";
        String error = address ? "Enter a website address" : "Enter a name";
        return input(initial, address, actionLabel, hint, error, value -> !value.isEmpty(), save,
                optionIcon, optionLabel, option);
    }

    void emojiInput(String initial, Consumer<String> save) {
        input(initial, false, "Save", "Emoji", "Enter one emoji", SpaceIcons::isEmoji, save,
                null, null, null);
    }

    private SereneDialog input(String initial, boolean address, String actionLabel, String hint, String errorText,
                            java.util.function.Predicate<String> valid, Consumer<String> save,
                            View optionIcon, String optionLabel, Consumer<String> option) {
        EditText field = new EditText(getContext());
        field.setSingleLine();
        field.setSaveEnabled(false);
        field.setTextSize(16);
        field.setTextColor(ui.resolve(TEXT));
        field.setHighlightColor((accent & 0x00ffffff) | 0x55000000);
        if (android.os.Build.VERSION.SDK_INT >= 29 && field.getTextCursorDrawable() != null) {
            var cursor = field.getTextCursorDrawable().mutate();
            cursor.setTint(accent);
            field.setTextCursorDrawable(cursor);
        }
        field.setHintTextColor(ui.resolve(MUTED));
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (address ? InputType.TYPE_TEXT_VARIATION_URI
                : InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setPadding(ui.dp(15), ui.dp(14), ui.dp(15), ui.dp(14));
        field.setMinimumHeight(ui.dp(54));
        GradientDrawable box = (GradientDrawable) ui.surface(TILE, 16);
        box.setStroke(ui.dp(1), accent);
        field.setBackground(box);
        field.setText(initial);
        field.setSelectAllOnFocus(true);
        body.addView(field);
        TextView error = ui.text(errorText, 14, danger);
        error.setPadding(ui.dp(8), ui.dp(7), 0, 0);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(error);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (value.toString().trim().length() > 0) error.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        if (option != null) {
            LinearLayout row = option(optionLabel, 0);
            row.addView(optionIcon, 0, new LinearLayout.LayoutParams(ui.dp(25), ui.dp(28)));
            row.getChildAt(1).setPadding(ui.dp(12), 0, ui.dp(8), 0);
            ui.action(row, Color.TRANSPARENT, 15, () -> {
                String draft = field.getText().toString();
                dismiss();
                option.accept(draft);
            });
        }
        cancelButton("Cancel");
        primary = button(actionLabel, accent, () -> {
            String value = field.getText().toString().trim();
            if (!valid.test(value)) {
                error.setVisibility(View.VISIBLE);
                field.requestFocus();
                return;
            }
            dismiss();
            save.accept(value);
        });
        field.setOnEditorActionListener((view, action, key) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            primary.performClick();
            return true;
        });
        field.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return this;
    }

    @Override public void show() {
        if (actions.getChildCount() != 0) {
            if (actions.getParent() == null) body.addView(actions);
        } else if (header.getChildCount() == 2) {
            header.addView(ui.icon(R.drawable.ic_close, MUTED, "Close dialog", this::cancel), ui.dp(48), ui.dp(48));
        }
        super.show();
    }
}
