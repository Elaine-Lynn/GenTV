package com.gentv.tv;

/** Physical-direction navigation across toolbox rows, retaining a lane through wide tiles. */
final class ToolboxFocusNavigation {
    enum Direction { LEFT, RIGHT, UP, DOWN }

    static final class Result {
        final int row, column;
        final float anchor;

        Result(int row, int column, float anchor) {
            this.row = row;
            this.column = column;
            this.anchor = anchor;
        }
    }

    private ToolboxFocusNavigation() { }

    static Result move(float[][] centers, int row, int column, float anchor, Direction direction) {
        if (row < 0 || row >= centers.length || column < 0 || column >= centers[row].length) return null;
        float current = centers[row][column];
        if (Float.isNaN(anchor) || Float.isInfinite(anchor)) anchor = current;
        if (direction == Direction.LEFT || direction == Direction.RIGHT) {
            int target = column;
            float distance = Float.POSITIVE_INFINITY;
            for (int i = 0; i < centers[row].length; i++) {
                float delta = direction == Direction.RIGHT ? centers[row][i] - current : current - centers[row][i];
                if (delta > 0 && delta < distance) { target = i; distance = delta; }
            }
            return new Result(row, target, target == column ? anchor : centers[row][target]);
        }
        int step = direction == Direction.DOWN ? 1 : -1;
        for (int target = row + step; target >= 0 && target < centers.length; target += step) {
            if (centers[target].length == 0) continue;
            int nearest = 0;
            for (int i = 1; i < centers[target].length; i++) {
                if (Math.abs(centers[target][i] - anchor) < Math.abs(centers[target][nearest] - anchor)) nearest = i;
            }
            return new Result(target, nearest, anchor);
        }
        return new Result(row, column, anchor);
    }
}
