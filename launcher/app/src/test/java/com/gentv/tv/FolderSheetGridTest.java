package com.gentv.tv;

import androidx.leanback.widget.BaseGridView;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FolderSheetGridTest {
    @Test public void alignsFourColumnsToTheCenterWithBothEndsClamped() {
        assertEquals(4, FolderSheet.GRID_COLUMNS);
        assertEquals(BaseGridView.WINDOW_ALIGN_BOTH_EDGE, FolderSheet.GRID_WINDOW_ALIGNMENT);
        assertEquals(50f, FolderSheet.GRID_ALIGNMENT_PERCENT, 0f);
    }

    @Test public void emptyAndShortFoldersOnlyUseTheirContentsHeight() {
        assertEquals(0, height(0, 330));
        assertEquals(130, height(1, 330));
        assertEquals(130, height(4, 330));
        assertEquals(260, height(5, 330));
        assertEquals(260, height(8, 330));
    }

    @Test public void longFoldersFitTheViewportEvenWithAPartialLastRow() {
        assertEquals(330, height(9, 330));
        assertEquals(330, height(19, 330));
        assertEquals(650, height(19, 800));
        assertEquals(200, height(19, 200));
    }

    @Test public void downKeepsTheColumnOrUsesTheLastTileInAShortRow() {
        assertEquals(7, FolderSheet.nextGridRow(3, 19));
        assertEquals(17, FolderSheet.nextGridRow(13, 19));
        assertEquals(18, FolderSheet.nextGridRow(15, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(16, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(18, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(0, 1));
    }

    private static int height(int apps, int maxHeight) {
        return FolderSheet.gridHeight(apps, 118, 12, 6, maxHeight);
    }
}
