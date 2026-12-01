package com.gentv.tv;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

/** Drop a closing page's drawable references without recycling bitmaps shared with other pages. */
final class PageImages {
    private PageImages() { }

    static void release(View view) {
        view.animate().cancel();
        Object x = view.getTag(R.id.panel), y = view.getTag(R.id.rows);
        if (x instanceof androidx.dynamicanimation.animation.DynamicAnimation)
            ((androidx.dynamicanimation.animation.DynamicAnimation<?>) x).cancel();
        if (y instanceof androidx.dynamicanimation.animation.DynamicAnimation)
            ((androidx.dynamicanimation.animation.DynamicAnimation<?>) y).cancel();
        if (view instanceof ImageView) ((ImageView) view).setImageDrawable(null);
        if (view instanceof androidx.recyclerview.widget.RecyclerView) {
            androidx.recyclerview.widget.RecyclerView list = (androidx.recyclerview.widget.RecyclerView) view;
            list.setAdapter(null);
            list.getRecycledViewPool().clear();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) release(group.getChildAt(i));
        }
    }
}
