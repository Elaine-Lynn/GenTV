package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class HomeMusicStateTest {
    @Test public void acceptsAPlayingStateWithASelectedLyric() throws Exception {
        HomeMusicState state = HomeMusicState.parse(message().toString());
        assertEquals("Fourth line", state.lines[state.activeLine]);
        assertEquals(12, state.position);
    }

    @Test public void rejectsUnboundedOrMalformedState() throws Exception {
        assertThrows(JSONException.class, () -> HomeMusicState.parse(message().put("lines", new JSONArray()).toString()));
        assertThrows(JSONException.class, () -> HomeMusicState.parse(message().put("status", "unknown").toString()));
        assertThrows(JSONException.class, () -> HomeMusicState.parse(message().put("image", "https://example.com/art").toString()));
        assertThrows(JSONException.class, () -> HomeMusicState.parse(message().toString() + "{}"));
    }

    private static JSONObject message() throws JSONException {
        return new JSONObject().put("title", "Evening song").put("artist", "Example artist")
                .put("status", "playing").put("position", 12).put("duration", 75)
                .put("previous", false).put("next", true).put("activeLine", 3)
                .put("lines", new JSONArray().put("").put("Second line").put("Third line").put("Fourth line").put(""));
    }
}
