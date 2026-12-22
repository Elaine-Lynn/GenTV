package com.gentv.tv;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class MoreAppsTest {
    @Test public void catalogExcludesDesktopPackagesAndDeduplicatesRemainingPackages() {
        List<String> all=Arrays.asList("home.a","extra.b","home.c","extra.b","extra.d");
        Set<String> home=new HashSet<>(Arrays.asList("home.a","home.c"));
        assertEquals(Arrays.asList("extra.b","extra.d"),MoreApps.missing(all,s->s,home::contains));
    }
    @Test public void emptyCatalogAndFullyDisplayedCatalogHaveNoDuplicates() {
        assertTrue(MoreApps.missing(Collections.<String>emptyList(),s->s,s->false).isEmpty());
        assertTrue(MoreApps.missing(Arrays.asList("a","b"),s->s,s->true).isEmpty());
    }
    @Test public void replacementPickerOffersEveryAppButTheReplacedOne() {
        // On Home or not makes no difference to the picker: only the app being replaced is left out.
        List<String> all=Arrays.asList("home.a","extra.b","home.c","extra.b","extra.d");
        assertEquals(Arrays.asList("extra.b","home.c","extra.d"),MoreApps.others(all,s->s,"home.a"));
        assertEquals(Arrays.asList("home.a","extra.b","home.c","extra.d"),MoreApps.others(all,s->s,null));
        assertTrue(MoreApps.others(Collections.singletonList("home.a"),s->s,"home.a").isEmpty());
    }
}
