package com.gentv.weather;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class WeatherCityStateTest {
    private static WeatherModels.City city(int index) {
        return new WeatherModels.City("c" + index, "City " + index, "", "", index, index, "UTC", false);
    }

    private static List<WeatherModels.City> fullList() {
        List<WeatherModels.City> saved = new ArrayList<>();
        for (int i = 0; i < 8; i++) saved.add(city(i));
        return saved;
    }

    @Test public void cacheHitInvalidatesAnOlderRequestEvenAfterSwitchingBack() {
        WeatherModels.City a = city(0), b = city(1);
        assertTrue(WeatherActivity.currentRequest(1, 1, a.id, a));
        assertFalse(WeatherActivity.currentRequest(1, 2, a.id, b));
        assertFalse(WeatherActivity.currentRequest(1, 3, a.id, a));
        assertFalse(WeatherActivity.currentRequest(2, 2, a.id, b));
    }

    @Test public void addingToFullListKeepsNewCityAndPreviousActiveCity() {
        WeatherModels.City added = city(8);
        List<WeatherModels.City> saved = WeatherStore.withCity(fullList(), "c7", added, false);
        assertEquals(8, saved.size());
        assertEquals(added, saved.get(7));
        assertEquals("c7", saved.get(6).id);
        assertEquals(added.id, WeatherStore.activeId(saved, added.id));
        assertTrue(saved.stream().noneMatch(entry -> entry.id.equals("c6")));
    }

    @Test public void automaticLocationUsesSameReplacementRuleAndPromotesExistingCity() {
        List<WeatherModels.City> saved = WeatherStore.withCity(fullList(), "c0", city(8), true);
        assertEquals("c8", saved.get(0).id);
        assertEquals("c0", saved.get(1).id);
        saved = WeatherStore.withCity(saved, "c8", city(2), true);
        assertEquals(8, saved.size());
        assertEquals("c2", saved.get(0).id);
        assertEquals("c2", WeatherStore.activeId(saved, "obsolete"));
    }
}
