package com.gentv.tv;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

/** Cards declared by the source APK, available before its service starts. */
final class HomeContentDefaultGrid {
    private HomeContentDefaultGrid() {}

    static HomeContentModel read(Context context, HomeContentRegistry.Extension extension) throws Exception {
        if (extension.defaultGrid == 0) return null;
        Resources resources = context.getPackageManager()
                .getResourcesForApplication(extension.activity.getPackageName());
        if (!extension.activity.getPackageName().equals(resources.getResourcePackageName(extension.defaultGrid))) {
            return null;
        }
        try (XmlResourceParser xml = resources.getXml(extension.defaultGrid)) {
            int event;
            do {
                event = xml.next();
            } while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT);
            if (event != XmlPullParser.START_TAG || !"grid".equals(xml.getName())) return null;

            String title = text(resources, xml, "title");
            JSONArray items = new JSONArray();
            while ((event = xml.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    if (xml.getDepth() != 2 || !"item".equals(xml.getName())
                            || items.length() >= HomeContentModel.MAX_GRID_ITEMS) return null;
                    JSONObject item = new JSONObject()
                            .put("id", text(resources, xml, "id"))
                            .put("title", text(resources, xml, "title"))
                            .put("group", text(resources, xml, "group"))
                            .put("subtitle", text(resources, xml, "subtitle"))
                            .put("activity", extension.activity.flattenToShortString())
                            .put("actionId", text(resources, xml, "actionId"))
                            .put("showCaption", xml.getAttributeBooleanValue(null, "showCaption", false))
                            .put("imageAsBackground", xml.getAttributeBooleanValue(null, "imageAsBackground", false));
                    int image = xml.getAttributeResourceValue(null, "image", 0);
                    if (image != 0) {
                        try {
                            String owner = extension.activity.getPackageName();
                            if (owner.equals(resources.getResourcePackageName(image))
                                    && "drawable".equals(resources.getResourceTypeName(image))) {
                                item.put("image", "android.resource://" + owner + "/" + image);
                            }
                        } catch (Resources.NotFoundException ignored) {
                            // The text and action remain available when an optional image is absent.
                        }
                    }
                    items.put(item);
                }
            }
            if (items.length() == 0) return null;
            return HomeContentModel.parse(new JSONObject()
                    .put("protocolMajor", 1)
                    .put("snapshotId", "default-grid")
                    .put("template", HomeContentModel.MEDIA_GRID)
                    .put("title", title)
                    .put("privacy", "public")
                    .put("ttlSeconds", 1)
                    .put("items", items).toString());
        }
    }

    private static String text(Resources resources, XmlResourceParser xml, String attribute) {
        int resourceId = xml.getAttributeResourceValue(null, attribute, 0);
        if (resourceId != 0) return resources.getString(resourceId);
        String value = xml.getAttributeValue(null, attribute);
        return value == null ? "" : value;
    }
}
