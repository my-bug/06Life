/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/** Native API 22 controls shared by the landscape dashboard and settings. */
final class CarUi {
    static final int BG=0xff101820, SIDE=0xff16212c, CARD=0xff1d2a37,
        TEXT=0xffecf2fa, MUTED=0xffa7b6c8, LINE=0xff344355,
        ACCENT=0xff80b4ff, TINT=0xff243f5f, CONTROL=0xff293747,
        SUCCESS=0xff77d5b0, DANGER=0xffffaca4;
    final Context context;
    CarUi(Context context){this.context=context;}
    int dp(float value){return Math.round(value*context.getResources().getDisplayMetrics().density);}
    LinearLayout column(){LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout row(){LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.HORIZONTAL);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    LinearLayout.LayoutParams lp(int width,int height){return new LinearLayout.LayoutParams(width<0?width:dp(width),height<0?height:dp(height));}
    TextView text(String value,int size,int color,boolean bold){TextView v=new TextView(context);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",0));v.setIncludeFontPadding(false);v.setLineSpacing(dp(3),1);return v;}
    TextView label(String value,int size,int color,boolean bold){TextView v=text(value,size,color,bold);v.setSingleLine(true);v.setEllipsize(TextUtils.TruncateAt.END);return v;}
    GradientDrawable shape(int fill,int radius,boolean border){GradientDrawable v=new GradientDrawable();v.setColor(fill);v.setCornerRadius(dp(radius));if(border)v.setStroke(dp(1),LINE);return v;}
    void touch(View view,int fill){view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff),shape(fill,10,false),shape(Color.WHITE,10,false)));view.setFocusable(true);view.setClickable(true);}
    Button button(String title,boolean primary,Runnable action){Button b=new Button(context);b.setText(title);b.setAllCaps(false);b.setTextSize(16);b.setTypeface(Typeface.create("sans-serif-medium",0));b.setTextColor(primary?BG:TEXT);b.setMinHeight(dp(52));b.setMinimumHeight(dp(52));b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(14),dp(4),dp(14),dp(4));b.setMaxLines(2);b.setEllipsize(TextUtils.TruncateAt.END);touch(b,primary?ACCENT:CONTROL);b.setOnClickListener(v->action.run());return b;}
    void enabled(View view,boolean enabled){view.setEnabled(enabled);view.setAlpha(enabled?1f:.42f);}
    void gap(LinearLayout parent,int height){parent.addView(new View(context),lp(1,height));}
    void hgap(LinearLayout parent,int width){parent.addView(new View(context),lp(width,1));}
    void divider(LinearLayout parent){View line=new View(context);line.setBackgroundColor(LINE);LinearLayout.LayoutParams p=lp(-1,1);p.topMargin=dp(16);p.bottomMargin=dp(16);parent.addView(line,p);}
    ScrollView scroll(View content){ScrollView v=new ScrollView(context);v.setFillViewport(true);v.setClipToPadding(false);v.setVerticalScrollBarEnabled(true);v.addView(content,new ScrollView.LayoutParams(-1,-2));return v;}
    LinearLayout card(){LinearLayout v=column();v.setBackground(shape(CARD,18,true));v.setPadding(dp(22),dp(20),dp(22),dp(20));return v;}
    View symbol(String kind,int color){return new Symbol(context,kind,color);}
    LinearLayout iconButton(String kind,String title,Runnable action){LinearLayout v=row();v.setGravity(Gravity.CENTER);v.setPadding(dp(14),0,dp(14),0);v.addView(symbol(kind,TEXT),lp(20,20));hgap(v,8);v.addView(label(title,15,TEXT,true));v.setMinimumHeight(dp(52));touch(v,CONTROL);v.setContentDescription(title);v.setOnClickListener(w->action.run());return v;}
    private static final class Symbol extends View {
        private final String kind;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Symbol(Context c,String kind,int color){super(c);this.kind=kind;p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.7f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        protected void onDraw(Canvas c){super.onDraw(c);c.save();c.scale(getWidth()/24f,getHeight()/24f);
            if("wifi".equals(kind)){c.drawArc(2,5,22,23,220,100,false,p);c.drawArc(6,10,18,22,220,100,false,p);c.drawCircle(12,19,1,p);}
            else if("bluetooth".equals(kind)){Path path=new Path();path.moveTo(12,2);path.lineTo(12,22);path.lineTo(19,16);path.lineTo(6,6);path.moveTo(6,18);path.lineTo(19,8);path.lineTo(12,2);c.drawPath(path,p);}
            else if("logs".equals(kind)){c.drawRoundRect(new RectF(5,3,19,21),2,2,p);for(int y=8;y<18;y+=4)c.drawLine(9,y,15,y,p);}
            else if("settings".equals(kind)){for(int y=6;y<=18;y+=6){c.drawLine(3,y,21,y,p);float x=y==12?15:9;c.drawCircle(x,y,2,p);}}
            else if("back".equals(kind)){c.drawLine(5,12,21,12,p);c.drawLine(5,12,11,6,p);c.drawLine(5,12,11,18,p);}
            else {c.drawRoundRect(new RectF(6,2,18,22),3,3,p);c.drawLine(10,18,14,18,p);}
            c.restore();
        }
    }
}
