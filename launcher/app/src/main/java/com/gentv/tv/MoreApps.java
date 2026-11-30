package com.gentv.tv;

import java.util.*;
import java.util.function.*;

/** Every ordered tile stays on Home; the App library lists the launchable apps that are not on it, once each. */
final class MoreApps {
    static <T> List<T> missing(List<T> catalog,Function<T,String> packageName,Predicate<String> onHome) {
        List<T> result=new ArrayList<>();Set<String> seen=new HashSet<>();
        for(T app:catalog){String key=packageName.apply(app);if(!onHome.test(key) && seen.add(key))result.add(app);}
        return result;
    }
}
