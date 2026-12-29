package org.serene.android;

import android.content.Context;
import android.view.View;
import android.widget.GridLayout;

final class EssentialGrid extends GridLayout {
    EssentialGrid(Context context, int columns) {
        super(context);
        setColumnCount(columns);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.EXACTLY) {
            int width = View.MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int columns = getColumnCount();
            int gap = getChildCount() > 1
                    ? ((GridLayout.LayoutParams) getChildAt(1).getLayoutParams()).getMarginStart() : 0;
            if (getChildCount() == 1) gap = ((GridLayout.LayoutParams) getChildAt(0).getLayoutParams()).bottomMargin;
            int available = Math.max(0, width - gap * (columns - 1));
            for (int i = 0; i < getChildCount(); i++) {
                int column = i % columns;
                getChildAt(i).getLayoutParams().width = available * (column + 1) / columns
                        - available * column / columns;
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    static GridLayout.LayoutParams tileSize(int index, int columns, int height, int spacing) {
        GridLayout.LayoutParams size = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED));
        size.width = 0;
        size.height = height;
        size.setMarginStart(index % columns == 0 ? 0 : spacing);
        size.bottomMargin = spacing;
        return size;
    }

    static int insertionIndex(int count, int columns, int width, int rowHeight, float x, float y) {
        int column = Math.max(0, Math.min(columns - 1,
                (int) (x * columns / Math.max(1, width))));
        int row = Math.max(0, (int) (y / Math.max(1, rowHeight)));
        return Math.min(count, row * columns + column);
    }
}
