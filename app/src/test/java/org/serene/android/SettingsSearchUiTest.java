package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.util.ReflectionHelpers.setField;

import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SettingsSearchUiTest {
    @Test public void searchFiltersLiveShowsSectionsAndClearRestoresSettings() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        var ui = new SereneChrome(activity);
        var page = ui.column();
        var store = new WorkspaceStore(activity.getSharedPreferences("spaces", 0));
        setField(activity, "ui", ui);
        setField(activity, "chromePage", page);
        setField(activity, "prefs", new BrowserPreferences(activity));
        setField(activity, "store", store);
        setField(activity, "sync", MozillaSync.get(activity));
        setField(activity, "updates", new AppUpdates(activity, ui, new FrameLayout(activity)));

        activity.browserSettings.renderSettings();
        var query = TestViews.byType(page, EditText.class);
        assertEquals("Search settings", query.getHint().toString());
        assertTrue(hasVisibleText(page, "Look and feel"));
        query.setText("s");
        layout(page);
        var results = TestViews.byType(page, RecyclerView.class);
        assertTrue(results.getChildCount() > 0);
        assertTrue(results.getChildCount() < results.getAdapter().getItemCount());

        query.setText("default browser");
        layout(page);
        assertTrue(hasVisibleText(page, "Browsing and search"));

        query.setText("integrations");
        layout(page);
        assertTrue(hasVisibleText(page, "Workspace"));

        query.setText("layout and settings backup");
        layout(page);
        assertTrue(hasVisibleText(page, "Maintenance"));

        query.setText("pinch");
        layout(page);
        assertTrue(hasVisibleText(page, "Always allow zoom"));
        assertTrue(hasVisibleText(page, "Browsing and search"));
        assertFalse(hasVisibleText(page, "Saved passwords"));

        query.setText("reset shortcuts");
        layout(page);
        assertTrue(hasVisibleText(page, "Reset shortcuts"));
        assertTrue(hasVisibleText(page, "Hardware shortcuts"));

        query.setText("restore backup");
        layout(page);
        assertTrue(hasVisibleText(page, "Import backup"));
        assertTrue(hasVisibleText(page, "Layout and settings backup"));

        query.setText("rename container");
        layout(page);
        assertTrue(hasVisibleText(page, "Rename Container"));

        query.setText("long press for new folder");
        layout(page);
        assertTrue(hasVisibleText(page, "Gestures"));
        assertTrue(hasVisibleText(page, "Long press for new folder"));

        query.setText("theme");
        layout(page);
        assertTrue(hasVisibleText(page, "Edit Space theme"));
        assertFalse(hasVisibleText(page, "Spaces › " + store.active.name));

        query.setText("zzyzz");
        layout(page);
        assertTrue(hasVisibleText(page, "No matching settings"));
        TestViews.action(page, "Clear settings search").performClick();
        assertEquals("", query.getText().toString());
        assertTrue(hasVisibleText(page, "Saved passwords"));
        assertFalse(hasVisibleText(page, "No matching settings"));
    }

    private static void layout(View page) {
        page.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2100, View.MeasureSpec.EXACTLY));
        page.layout(0, 0, 1080, 2100);
    }

    private static boolean hasVisibleText(View view, String text) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof TextView label && text.contentEquals(label.getText())) return true;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasVisibleText(group.getChildAt(i), text)) return true;
            }
        }
        return false;
    }
}
