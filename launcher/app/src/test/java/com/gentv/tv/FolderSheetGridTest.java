package com.gentv.tv;

import androidx.leanback.widget.BaseGridView;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FolderSheetGridTest {
    @Test public void folderSheetsUseTheirCompactWidthsHeightsAndTextSizes() {
        assertEquals(320, FolderSheet.LIGHT_WIDTH_DP);
        assertEquals(40, FolderSheet.LIGHT_ROW_DP);
        assertEquals(8, FolderSheet.LIGHT_LIST_TOP_DP);
        assertEquals(15f, FolderSheet.LIGHT_TITLE_SP, 0f);
        assertEquals(15f, FolderSheet.LIGHT_ROW_SP, 0f);
        assertEquals(17f, FolderSheet.TITLE_SP, 0f);
        assertEquals(14.5f, FolderSheet.ROW_SP, 0f);
        assertEquals(40, FolderSheet.ACTION_HEIGHT_DP);
        assertEquals(48, FolderSheet.NAME_FIELD_HEIGHT_DP);
        assertEquals(38, FolderSheet.SUGGESTION_HEIGHT_DP);
        assertEquals(38, FolderSheet.MANAGE_HEIGHT_DP);
    }

    @Test public void alignsFourColumnsToTheCenterWithBothEndsClamped() {
        assertEquals(4, FolderSheet.GRID_COLUMNS);
        assertEquals(BaseGridView.WINDOW_ALIGN_BOTH_EDGE, FolderSheet.GRID_WINDOW_ALIGNMENT);
        assertEquals(50f, FolderSheet.GRID_ALIGNMENT_PERCENT, 0f);
    }

    @Test public void chooserUsesTheSameCenteredGridInOneColumn() {
        int columns = FolderSheet.CHOOSE_COLUMNS;
        assertEquals(1, columns);
        assertEquals(BaseGridView.WINDOW_ALIGN_BOTH_EDGE, FolderSheet.GRID_WINDOW_ALIGNMENT);
        assertEquals(50f, FolderSheet.GRID_ALIGNMENT_PERCENT, 0f);
        int rowHeight = FolderSheet.ROW_DP;
        int rowGap = FolderSheet.ROW_GAP_DP;
        assertEquals(46, rowHeight);
        assertEquals(2, rowGap);
        assertEquals(0, FolderSheet.gridHeight(columns, 0, rowHeight, rowGap, 6, 240));
        assertEquals(106, FolderSheet.gridHeight(columns, 2, rowHeight, rowGap, 6, 240));
        assertEquals(240, FolderSheet.gridHeight(columns, 40, rowHeight, rowGap, 6, 240));
        assertEquals(1, FolderSheet.nextGridRow(columns, 0, 40));
        assertEquals(39, FolderSheet.nextGridRow(columns, 38, 40));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(columns, 39, 40));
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
        int columns = FolderSheet.GRID_COLUMNS;
        assertEquals(7, FolderSheet.nextGridRow(columns, 3, 19));
        assertEquals(17, FolderSheet.nextGridRow(columns, 13, 19));
        assertEquals(18, FolderSheet.nextGridRow(columns, 15, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(columns, 16, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(columns, 18, 19));
        assertEquals(RecyclerView.NO_POSITION, FolderSheet.nextGridRow(columns, 0, 1));
    }

    private static int height(int apps, int maxHeight) {
        return FolderSheet.gridHeight(FolderSheet.GRID_COLUMNS, apps, 118, 12, 6, maxHeight);
    }
}
