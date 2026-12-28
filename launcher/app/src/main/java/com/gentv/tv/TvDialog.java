package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.View;

/** Shares transitions, focus boundaries and opt-in rounded glass. */
class TvDialog extends Dialog {
    final Activity host;
    private View glass;
    private DialogBackdrop backdrop;

    TvDialog(Context context) {
        this(context, R.style.Theme_GenTV_GlassDialog);
    }

    TvDialog(Context context, int theme) {
        super(context, theme);
        host = DialogBackdrop.activity(context);
    }

    void setGlassContent(View panel) {
        glass = panel;
        setContentView(panel);
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.apply(this);
        FocusBoundaryMotion.install(getWindow(), getContext());
        if (glass != null) {
            backdrop = QuickSettingsGlass.frost(glass, QuickSettingsGlass.DIALOG_RADIUS,
                    DialogBackdrop.hostWindow(host), getWindow());
        }
        DialogBackdrop.opened(this);
    }

    @Override protected void onStop() {
        DialogBackdrop.closed(this);
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
        super.onStop();
    }
}
