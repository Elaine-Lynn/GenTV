package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

final class HomeMusicState {
    final String title, artist, status, image, notice;
    final String[] lines;
    final int activeLine, position, duration;
    final boolean previous, next, imagePending, seekable;

    private HomeMusicState(JSONObject data) throws JSONException {
        title = HomeContentModel.text(data, "title", 80, false);
        artist = HomeContentModel.text(data, "artist", 100, false);
        status = HomeContentModel.text(data, "status", 12, true);
        if (!"playing".equals(status) && !"paused".equals(status)
                && !"loading".equals(status) && !"idle".equals(status)) throw new JSONException("status");
        image = HomeContentModel.image(data, "image");
        imagePending = data.has("imagePending") && flag(data, "imagePending");
        seekable = data.has("seekable") && flag(data, "seekable");
        notice = HomeContentModel.text(data, "notice", 100, false);
        position = HomeContentModel.integer(data, "position", 0, 172800);
        duration = HomeContentModel.integer(data, "duration", 0, 172800);
        previous = flag(data, "previous");
        next = flag(data, "next");
        JSONArray incoming = data.getJSONArray("lines");
        if (incoming.length() != 5) throw new JSONException("lines");
        lines = new String[5];
        for (int index = 0; index < lines.length; index++) {
            Object line = incoming.get(index);
            lines[index] = HomeContentModel.text(new JSONObject().put("line", line), "line", 100, false);
        }
        activeLine = HomeContentModel.integer(data, "activeLine", -1, lines.length - 1);
    }

    static HomeMusicState parse(String json) throws JSONException {
        if (json == null || json.length() > 4096) throw new JSONException("state size");
        HomeContentModel.checkStructure(json);
        JSONTokener tokenizer = new JSONTokener(json);
        Object value = tokenizer.nextValue();
        if (!(value instanceof JSONObject) || tokenizer.nextClean() != 0) throw new JSONException("state object");
        return new HomeMusicState((JSONObject) value);
    }

    private static boolean flag(JSONObject data, String key) throws JSONException {
        Object value = data.get(key);
        if (!(value instanceof Boolean)) throw new JSONException(key);
        return (Boolean) value;
    }
}
