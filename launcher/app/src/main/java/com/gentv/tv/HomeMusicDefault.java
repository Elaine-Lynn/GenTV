package com.gentv.tv;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

/** The packaged presentation for a music player before its live state is available. */
final class HomeMusicDefault {
    private HomeMusicDefault() {}

    static HomeContentModel read(Context context, HomeContentRegistry.Extension extension) throws Exception {
        if (extension.musicDefault == 0) return null;
        String owner = extension.activity.getPackageName();
        Resources resources = context.getPackageManager().getResourcesForApplication(owner);
        if (!owner.equals(resources.getResourcePackageName(extension.musicDefault))) return null;
        try (XmlResourceParser xml = resources.getXml(extension.musicDefault)) {
            int event;
            do { event = xml.next(); }
            while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT);
            if (event != XmlPullParser.START_TAG || !HomeContentModel.MUSIC_PLAYER.equals(xml.getName())) return null;
            JSONObject labels = new JSONObject();
            for (String key : new String[]{"idleTitle", "start", "loading", "unavailable", "play",
                    "pause", "previous", "next", "noLyrics"}) {
                int id = xml.getAttributeResourceValue(null, key, 0);
                if (id != 0 && owner.equals(resources.getResourcePackageName(id))) {
                    labels.put(key, resources.getString(id));
                }
            }
            int drawable = xml.getAttributeResourceValue(null, "background", 0);
            String background = drawable != 0 && owner.equals(resources.getResourcePackageName(drawable))
                    && "drawable".equals(resources.getResourceTypeName(drawable))
                    ? "android.resource://" + owner + "/" + drawable : "";
            JSONObject item = new JSONObject().put("id", "music-player").put("title", extension.label);
            return HomeContentModel.parse(new JSONObject()
                    .put("protocolMajor", 1).put("snapshotId", "music-default").put("template", HomeContentModel.MUSIC_PLAYER)
                    .put("title", extension.label).put("privacy", "public").put("ttlSeconds", 30)
                    .put("background", background).put("musicLabels", labels)
                    .put("items", new JSONArray().put(item)).toString());
        }
    }
}
