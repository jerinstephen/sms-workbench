package app.smsworkbench;
import app.smsworkbench.core.format.MoneyMasking;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Masks currency-bearing text and accessibility descriptions on all authenticated screens. */
final class ScreenAmountPrivacy {
    private record Original(CharSequence raw,String masked) {}
    private final Map<EditText,android.text.method.TransformationMethod> inputs=new WeakHashMap<>();
    private final Map<TextView,Original> text=new WeakHashMap<>();
    private final Map<View,Original> descriptions=new WeakHashMap<>();
    private final Map<View,Integer> graphics=new WeakHashMap<>();
    void clear(){inputs.clear();text.clear();descriptions.clear();graphics.clear();}
    void apply(View view,boolean hidden) {
        if(view instanceof EditText input && (input.getInputType() & android.text.InputType.TYPE_MASK_CLASS)==android.text.InputType.TYPE_CLASS_NUMBER && (input.getInputType() & android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL)!=0){
            if(hidden && !(input.getTransformationMethod() instanceof android.text.method.PasswordTransformationMethod)){inputs.put(input,input.getTransformationMethod());input.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());}
            else if(!hidden && inputs.containsKey(input)){input.setTransformationMethod(inputs.remove(input));}
        }
        if(view instanceof TextView label && !(view instanceof EditText)) {
            CharSequence raw=label.getText();String current=raw.toString();var old=text.get(label);
            if(hidden){String masked=MoneyMasking.hide(current);if(!masked.equals(current)){text.put(label,new Original(raw,masked));label.setText(masked);}}
            else if(old!=null){if(current.equals(old.masked()))label.setText(old.raw());text.remove(label);}
        }
        var description=view.getContentDescription();var old=descriptions.get(view);
        if(description!=null){String current=description.toString();if(hidden){String masked=MoneyMasking.hide(current);if(!masked.equals(current)){descriptions.put(view,new Original(description,masked));view.setContentDescription(masked);}}else if(old!=null){if(current.equals(old.masked()))view.setContentDescription(old.raw());descriptions.remove(view);}}
        String type=view.getClass().getName();
        boolean chart=type.startsWith("app.smsworkbench.") && !(view instanceof ViewGroup) && !(view instanceof TextView)
            && (type.contains("Chart")||type.contains("Graph")||type.contains("Ring")||type.contains("Donut")
                ||view.getClass().isAnonymousClass()&&view.getClass().getSuperclass()==View.class);
        if(chart&&hidden&&view.getVisibility()==View.VISIBLE){graphics.put(view,View.VISIBLE);view.setVisibility(View.INVISIBLE);}
        else if(!hidden&&graphics.containsKey(view)){if(view.getVisibility()==View.INVISIBLE)view.setVisibility(graphics.get(view));graphics.remove(view);}
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)apply(group.getChildAt(i),hidden);
    }
}
