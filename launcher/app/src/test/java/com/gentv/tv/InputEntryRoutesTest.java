package com.gentv.tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class InputEntryRoutesTest {
    private static final List<String> PICKER_ORDER = Arrays.asList(
            "preferred panel", "Philips", "Coocaa", "configured panel", "native picker");

    @Test public void eachSuccessfulPickerStopsBeforeFrameworkInputs() {
        for (int index = 0; index < PICKER_ORDER.size(); index++) {
            List<String> calls = new ArrayList<>();
            assertEquals(InputEntryRoutes.Result.OPENED, open(calls, PICKER_ORDER.get(index), () -> {
                throw new AssertionError("A successful picker must skip TIF and the shelf");
            }));
            assertEquals(PICKER_ORDER.subList(0, index + 1), calls);
        }
    }

    @Test public void failedPickersWithFrameworkInputsShowShelf() {
        List<String> calls = new ArrayList<>();
        assertEquals(InputEntryRoutes.Result.SHELF, open(calls, null, () -> InputEntryRoutes.openFramework(true,
                () -> calls.add("shelf"), unexpected("Live TV opened directly"), unexpected("Toast selected"))));
        assertFallbackOrder(calls, "shelf");
    }

    @Test public void emptyFrameworkUsesLiveTvBeforeToast() {
        List<String> calls = new ArrayList<>();
        assertEquals(InputEntryRoutes.Result.OPENED, open(calls, null, () -> InputEntryRoutes.openFramework(false,
                () -> fail("Empty TIF opened the shelf"), picker(calls, "Live TV", "Live TV"), unexpected("Toast selected"))));
        assertFallbackOrder(calls, "Live TV");
    }

    @Test public void emptyFrameworkAndFailedLiveTvUseHuaweiToast() {
        assertNoInputsToast("OSCA-550", InputEntryRoutes.Result.HUAWEI_TOAST);
    }

    @Test public void emptyFrameworkAndFailedLiveTvUseGenericToast() {
        assertNoInputsToast("Google TV", InputEntryRoutes.Result.NO_INPUTS_TOAST);
    }

    private static void assertNoInputsToast(String model, InputEntryRoutes.Result expected) {
        List<String> calls = new ArrayList<>();
        assertEquals(expected, open(calls, null, () -> InputEntryRoutes.openFramework(false,
                () -> fail("Empty TIF opened the shelf"), picker(calls, "Live TV", null),
                () -> InputShelfSnapshot.isHuaweiTv(model))));
        assertFallbackOrder(calls, "Live TV");
    }

    private static InputEntryRoutes.Result open(List<String> calls, String successfulPicker,
            Supplier<InputEntryRoutes.Result> framework) {
        return InputEntryRoutes.open(picker(calls, "preferred panel", successfulPicker),
                picker(calls, "Philips", successfulPicker), picker(calls, "Coocaa", successfulPicker),
                picker(calls, "configured panel", successfulPicker), picker(calls, "native picker", successfulPicker),
                () -> {
                    calls.add("TIF");
                    return framework.get();
                });
    }

    private static BooleanSupplier picker(List<String> calls, String name, String successfulPicker) {
        return () -> {
            calls.add(name);
            return name.equals(successfulPicker);
        };
    }

    private static BooleanSupplier unexpected(String message) {
        return () -> { throw new AssertionError(message); };
    }

    private static void assertFallbackOrder(List<String> calls, String last) {
        List<String> expected = new ArrayList<>(PICKER_ORDER);
        expected.add("TIF");
        expected.add(last);
        assertEquals(expected, calls);
    }
}
