package kr.local.alpharemote;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

final class HostPasswordEditor {
    private HostPasswordEditor() {}
    static byte[] take(EditText field) {
        var input=field.getText();
        try {
            if (Character.codePointCount(input,0,input.length())<8 || input.length()>1024) return null;
            ByteBuffer utf=StandardCharsets.UTF_8.encode(CharBuffer.wrap(input));
            try {
                if (utf.remaining()>1024) return null;
                byte[] result=new byte[utf.remaining()];utf.get(result);
                return result;
            } finally {if(utf.hasArray()) Arrays.fill(utf.array(),(byte)0);}
        } finally {input.clear();}
    }
    static void wipe(byte[] value) {if(value!=null) Arrays.fill(value,(byte)0);}
    private static EditText entry(Activity a,int hint) {
        EditText field=new EditText(a);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setSingleLine(true);
        field.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_NEXT);
        field.setHint(hint);
        return field;
    }
    static void show(Activity a,boolean exists,Consumer<byte[]> accepted) {
        var content=new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        int dp=Math.round(20*a.getResources().getDisplayMetrics().density);
        content.setPadding(dp,dp/2,dp,dp/2);
        var one=entry(a,R.string.fixed_new);
        var two=entry(a,R.string.fixed_repeat);
        two.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_DONE);
        content.addView(one);
        content.addView(two);
        var scroll=new ScrollView(a);
        scroll.addView(content);
        var dialog=new AlertDialog.Builder(a).setTitle(exists ? R.string.fixed_change:R.string.fixed_create)
            .setMessage(R.string.fixed_explanation).setView(scroll)
            .setPositiveButton(R.string.fixed_save,null)
            .setNegativeButton(R.string.cancel,null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->{one.getText().clear();two.getText().clear();});
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            byte[] first=take(one),second=take(two);
            boolean same=first!=null && Arrays.equals(first,second);
            wipe(second);
            if (!same) {
                wipe(first);
                one.requestFocus();
                one.setError(a.getText(R.string.fixed_mismatch));
                return;
            }
            dialog.dismiss();
            accepted.accept(first);
        }));
        dialog.show();
    }
}
