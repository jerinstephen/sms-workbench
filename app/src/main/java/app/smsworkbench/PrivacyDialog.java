package app.smsworkbench;
import android.app.*;
/** The same amount preference applies to transient dialogs as to activity content. */
final class PrivacyDialog {
    static AlertDialog.Builder builder(GateActivity host) {
        return new AlertDialog.Builder(host.dialogContext()) {
            @Override public AlertDialog create() {
                var dialog=super.create();var root=dialog.getWindow().getDecorView();var privacy=new ScreenAmountPrivacy();
                root.getViewTreeObserver().addOnGlobalLayoutListener(()->privacy.apply(root,WidgetPrivacy.hideAmountsSetting(host)));
                return dialog;
            }
        };
    }
}
