package com.smartbusiness.platform.common.api;

/** Shared aggregate-batch boundaries enforced before any business mutation is attempted. */
public final class BatchMutationLimits {
    public static final int MAX_ROOTS = 100;
    public static final long MAX_EDITABLE_CELLS = 5_000L;

    private BatchMutationLimits() {
    }

    public static boolean exceedsRootLimit(int rootCount) {
        return rootCount > MAX_ROOTS;
    }

    public static boolean exceedsEditableCellLimit(long editableCellCount) {
        return editableCellCount > MAX_EDITABLE_CELLS;
    }
}
