package org.serene.android;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.function.Predicate;

final class TestViews {
    private TestViews() {}

    static View action(View root, String label) {
        return require(root, view -> view.isClickable() && (label.equals(view.getContentDescription())
                || find(view, child -> child instanceof TextView text && TextUtils.equals(label, text.getText())) != null),
                label);
    }

    static <T extends View> T byType(View root, Class<T> type) {
        return type.cast(require(root, type::isInstance, type.getSimpleName()));
    }

    private static View require(View root, Predicate<View> matches, String label) {
        View view = find(root, matches);
        if (view == null) throw new AssertionError("Missing view: " + label);
        return view;
    }

    private static View find(View view, Predicate<View> matches) {
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), matches);
                if (result != null) return result;
            }
        }
        return matches.test(view) ? view : null;
    }
}
