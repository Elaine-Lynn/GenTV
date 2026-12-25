package com.gentv.tv;

import android.app.AlertDialog;
import android.content.Context;

/** Native prompts retain their controls and share the same transition as the custom sheets. */
final class TvAlertDialogBuilder extends AlertDialog.Builder {
    TvAlertDialogBuilder(Context context) { super(context); }
    TvAlertDialogBuilder(Context context, int theme) { super(context, theme); }

    @Override public AlertDialog create() {
        AlertDialog dialog = super.create();
        DialogMotion.apply(dialog);
        FocusBoundaryMotion.install(dialog.getWindow(), dialog.getContext());
        return dialog;
    }

    @Override public AlertDialog show() {
        AlertDialog dialog = create();
        dialog.show();
        return dialog;
    }
}
