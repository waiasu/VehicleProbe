package jp.waiasu.vehicleprobe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;

/** Shared rounded action-button style for the monitor and log-viewer settings. */
final class UiButtons {
    private static final int NORMAL=0xff324652,DISABLED=0xff26343d,FG=0xffe8f1f4;
    private static final ColorStateList RIPPLE=ColorStateList.valueOf(0x30ffffff);
    private static final int[][] STATES={{-android.R.attr.state_enabled},{}};
    private UiButtons(){}
    private static int dp(Context c,float x){return Math.round(x*c.getResources().getDisplayMetrics().density);}
    static Button make(Context c,String title,Runnable action){
        Button b=new Button(c);
        b.setText(title);b.setAllCaps(false);b.setTextSize(14);b.setMinHeight(dp(c,44));
        textColor(b,FG);b.setBackgroundTintList(null);
        GradientDrawable face=new GradientDrawable();
        face.setCornerRadius(dp(c,8));face.setColor(NORMAL);
        b.setBackground(new InsetDrawable(new RippleDrawable(RIPPLE,face,null),dp(c,4),dp(c,3),dp(c,4),dp(c,3)));
        b.setPadding(dp(c,12),dp(c,6),dp(c,12),dp(c,6));
        color(b,NORMAL);b.setOnClickListener(v->action.run());return b;
    }
    static void textColor(Button b,int color){
        if(b.getTextColors().isStateful()&&b.getTextColors().getDefaultColor()==color)return;
        b.setTextColor(new ColorStateList(STATES,new int[]{0xff83939e,color}));
    }
    static void color(Button b,int color){
        RippleDrawable ripple=(RippleDrawable)((InsetDrawable)b.getBackground()).getDrawable();
        GradientDrawable face=(GradientDrawable)ripple.getDrawable(0);
        ColorStateList old=face.getColor();
        if(old!=null&&old.isStateful()&&old.getDefaultColor()==color)return;
        face.setColor(new ColorStateList(STATES,new int[]{DISABLED,color}));
    }
}
