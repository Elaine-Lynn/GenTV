package com.gentv.tv;

import android.app.Activity;
import android.os.Bundle;

/**
 * An invisible activity that closes right away. HomeKeyService opens it at boot when a Home redirect is active:
 * whatever was on screen comes back to the front when it closes and sends a window event, so the service can
 * tell the stock home from an HDMI input without reading the screen (#1116).
 */
public class ProbeActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        CompatApi.releaseOrientation(this);
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().post(this::close);
    }

    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }
}
