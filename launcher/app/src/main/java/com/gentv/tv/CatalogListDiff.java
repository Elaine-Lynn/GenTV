package com.gentv.tv;

import androidx.recyclerview.widget.DiffUtil;

import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Catalogue identity is stable across refreshes, even when its adapter position changes. */
final class CatalogListDiff {
    private CatalogListDiff() { }

    static <T> int position(List<T> entries, Function<T, String> key, String wanted, int fallback) {
        for (int i = 0; wanted != null && i < entries.size(); i++) {
            if (wanted.equals(key.apply(entries.get(i)))) return i;
        }
        return Math.max(0, Math.min(fallback, entries.size() - 1));
    }

    static <T> DiffUtil.DiffResult between(List<T> before, List<T> after,
                                          Function<T, String> key, BiPredicate<T, T> sameContent) {
        return DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return before.size(); }
            @Override public int getNewListSize() { return after.size(); }
            @Override public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return key.apply(before.get(oldPosition)).equals(key.apply(after.get(newPosition)));
            }
            @Override public boolean areContentsTheSame(int oldPosition, int newPosition) {
                return sameContent.test(before.get(oldPosition), after.get(newPosition));
            }
        });
    }
}
