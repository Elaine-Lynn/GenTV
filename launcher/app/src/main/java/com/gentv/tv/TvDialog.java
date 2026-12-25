package com.gentv.tv;

import android.app.Dialog;
import android.content.Context;

/** Apply the common transition before Dialog.show() adds the window, including repeat shows. */
class TvDialog extends Dialog {
    TvDialog(Context context) { super(context); }
    TvDialog(Context context, int theme) { super(context, theme); }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.apply(this);
        FocusBoundaryMotion.install(getWindow(), getContext());
    }
}
