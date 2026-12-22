package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class FirmwareInputRoutesTest {
    @Test public void api18MenuOffersNativePickerAndStringPorts() {
        AtomicInteger probes = new AtomicInteger();
        List<FirmwareInputRoutes.LetvSource> menu = FirmwareInputRoutes.legacyLetvMenu(18, () -> {
            probes.incrementAndGet();
            return true;
        });
        List<String> ports = new ArrayList<>();
        for (FirmwareInputRoutes.LetvSource source : menu) {
            Map<String, String> extras = new HashMap<>();
            FirmwareInputRoutes.addLetvPort(source.port, extras::put);
            assertEquals(source.port == null ? 0 : 1, extras.size());
            ports.add(extras.get("extraPort"));
        }
        assertEquals(Arrays.asList(null, "HDMI 1", "HDMI 2", "HDMI 3", "Composite", "Analog TV", "Digital TV"), ports);
        assertEquals(1, probes.get());
        assertTrue(FirmwareInputRoutes.legacyLetvMenu(18, () -> false).isEmpty());
        assertTrue(FirmwareInputRoutes.legacyLetvMenu(21, () -> {
            throw new AssertionError("Modern inputs must bypass the legacy picker probe");
        }).isEmpty());
    }

    @Test public void discoveredComponentsMustBeExternalExportedSystemAndCallable() {
        String own = "com.stv.customhome";
        String vendor = "com.mstar.tvsetting";
        assertTrue(FirmwareInputRoutes.hasSourceName(vendor, "tv.hotkey.InputSourceListViewActivity"));
        assertTrue(FirmwareInputRoutes.hasSourceName("com.letv.signalsource", "tv.MainActivity"));
        assertFalse(FirmwareInputRoutes.hasSourceName(vendor, "tv.settings.RootActivity"));
        assertFalse(FirmwareInputRoutes.hasSourceActivityName("com.letv.signalsource",
                "com.letv.signalsource.BootSplash"));
        assertTrue(FirmwareInputRoutes.hasSourceActivityName(vendor, vendor + ".hotkey.InputSourceListViewActivity"));
        assertTrue(FirmwareInputRoutes.eligibleComponent(own, vendor, false, true, true, () -> true));
        assertFalse(FirmwareInputRoutes.eligibleComponent(own, own, false, true, true, () -> true));
        assertFalse(FirmwareInputRoutes.eligibleComponent(own, vendor, true, true, true, () -> true));
        assertFalse(FirmwareInputRoutes.eligibleComponent(own, vendor, false, false, true, () -> true));
        assertFalse(FirmwareInputRoutes.eligibleComponent(own, vendor, false, true, false, () -> true));
        assertFalse(FirmwareInputRoutes.eligibleComponent(own, vendor, false, true, true, () -> false));
    }

    @Test public void checkedMstarPickerKeepsLegacyInputsVisibleWithoutFrameworkPorts() {
        String vendor = "com.mstar.tvsetting";
        boolean picker = FirmwareInputRoutes.eligibleComponent("com.gentv.tv", vendor, false, true, true, () -> true);
        assertTrue(InputSources.inputButtonVisible(false, false, false, picker));
        assertTrue(InputSources.inputButtonVisible(true, false, false, picker));
        boolean inaccessible = FirmwareInputRoutes.eligibleComponent("com.gentv.tv", vendor, false, false, true, () -> true);
        assertFalse(InputSources.inputButtonVisible(false, false, false, inaccessible));
        assertFalse(InputSources.inputButtonVisible(true, true, false, inaccessible));
        assertTrue(InputSources.inputButtonVisible(true, true, true, inaccessible));
    }

    @Test public void manifestReceiverCanLiveInEitherVendorNamespace() {
        assertTrue(FirmwareInputRoutes.eligibleManifestReceiver("com.stv.t2.globalsetting", () -> true));
        assertTrue(FirmwareInputRoutes.eligibleManifestReceiver("com.stv.signalsource", () -> true));
        assertTrue(FirmwareInputRoutes.eligibleManifestReceiver("com.letv.settings", () -> true));
        assertFalse(FirmwareInputRoutes.eligibleManifestReceiver("com.letv.settings", () -> false));
        assertFalse(FirmwareInputRoutes.eligibleManifestReceiver("com.mstar.tvsetting", () -> true));
    }

    @Test public void dynamicBroadcastRequiresFirmwareEvidenceAndUsesVendorSystemTargets() {
        List<String> candidates = Arrays.asList("com.mstar.tvsetting", "com.stv.t2.globalsetting",
                "com.android.letvmanager", "com.letv.launcher", "com.other.app");
        List<String> dispatched = new ArrayList<>();
        boolean notLetv = FirmwareInputRoutes.confirmedLetv("MStar", "Other", name -> false);
        assertFalse(FirmwareInputRoutes.tryLetvBroadcasts(() -> false, notLetv, candidates, dispatched::add));
        assertTrue(dispatched.isEmpty());

        assertTrue(FirmwareInputRoutes.confirmedLetv("LeTV", "MStar", name -> false));
        assertTrue(FirmwareInputRoutes.confirmedLetv("MStar", "LeEco TV", name -> false));
        boolean fromSystemMarker = FirmwareInputRoutes.confirmedLetv("MStar", "Other",
                "com.android.letvmanager"::equals);
        assertTrue(FirmwareInputRoutes.tryLetvBroadcasts(() -> false, fromSystemMarker, candidates, dispatched::add));
        assertEquals(Arrays.asList("com.stv.t2.globalsetting", "com.android.letvmanager", "com.letv.launcher"), dispatched);
        assertFalse(FirmwareInputRoutes.tryLetvBroadcasts(() -> false, true, Collections.emptyList(), dispatched::add));
        assertFalse(FirmwareInputRoutes.tryLetvBroadcasts(() -> false, true, candidates, name -> false));
    }

    @Test public void acceptedManifestRoutePrecedesDynamicDispatch() {
        assertTrue(FirmwareInputRoutes.tryLetvBroadcasts(() -> true, true,
                Collections.singletonList("com.stv.t2.globalsetting"), name -> {
                    throw new AssertionError("An accepted manifest route must stop discovery");
                }));
    }
}
