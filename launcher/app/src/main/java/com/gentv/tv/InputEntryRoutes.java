package com.gentv.tv;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Orders vendor pickers, the framework shelf and final fallbacks. */
final class InputEntryRoutes {
    enum Result { OPENED, SHELF, HUAWEI_TOAST, NO_INPUTS_TOAST }

    private InputEntryRoutes() {}

    static Result open(BooleanSupplier preferredPanel, BooleanSupplier philips, BooleanSupplier coocaa,
            BooleanSupplier configuredPanel, BooleanSupplier nativePicker, Supplier<Result> framework) {
        if (preferredPanel.getAsBoolean() || philips.getAsBoolean() || coocaa.getAsBoolean()
                || configuredPanel.getAsBoolean() || nativePicker.getAsBoolean()) return Result.OPENED;
        return framework.get();
    }

    static Result openFramework(boolean hasInputs, Runnable shelf, BooleanSupplier liveTv, BooleanSupplier huawei) {
        if (hasInputs) {
            shelf.run();
            return Result.SHELF;
        }
        if (liveTv.getAsBoolean()) return Result.OPENED;
        return huawei.getAsBoolean() ? Result.HUAWEI_TOAST : Result.NO_INPUTS_TOAST;
    }
}
