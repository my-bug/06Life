/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.os.Build;
import android.view.*;
import android.widget.*;
import com.sixcast.receiver.core.HomeActions;

/** Fixed landscape actions; only the explanatory panels scroll on a short display. */
final class DashboardView extends LinearLayout {
    interface Actions {
        void primary();void secondary();void settings();void logs();void desktop();
        void bluetooth();void network();
    }
    private final CarUi ui;
    private final TextView title,detail,automatic,phone,bluetooth,network;
    private final Button primary,secondary,btButton,networkButton;
    private final boolean car;
    DashboardView(Context context,boolean car,Actions actions){
        super(context);this.car=car;ui=new CarUi(context);android.content.res.Configuration config=getResources().getConfiguration();boolean compact=Math.max(config.screenWidthDp,config.screenHeightDp)<900||Math.min(config.screenWidthDp,config.screenHeightDp)<400;setOrientation(VERTICAL);setBackgroundColor(CarUi.BG);setPadding(ui.dp(24),ui.dp(12),ui.dp(24),ui.dp(10));
        LinearLayout top=ui.row();TextView brand=ui.text(BuildConfig.APP_NAME,25,CarUi.TEXT,true);top.addView(brand);ui.hgap(top,12);
        TextView badge=ui.label("测试版 "+BuildConfig.VERSION_NAME,12,CarUi.ACCENT,true);badge.setBackground(ui.shape(CarUi.TINT,6,false));badge.setPadding(ui.dp(10),ui.dp(6),ui.dp(10),ui.dp(6));top.addView(badge);
        top.addView(new View(context),new LayoutParams(0,1,1));top.addView(ui.iconButton("logs","连接记录",actions::logs),ui.lp(-2,52));ui.hgap(top,10);top.addView(ui.iconButton("settings","设置",actions::settings),ui.lp(-2,52));addView(top,ui.lp(-1,56));ui.gap(this,14);
        LinearLayout body=ui.row();body.setGravity(Gravity.TOP);addView(body,new LayoutParams(-1,0,1));
        LinearLayout main=ui.card();if(compact)main.setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12));body.addView(main,new LayoutParams(0,-1,.58f));ui.hgap(body,16);
        LinearLayout mainTop=ui.row();mainTop.addView(ui.symbol("wifi",CarUi.ACCENT),ui.lp(22,22));ui.hgap(mainTop,10);mainTop.addView(ui.label("CarLife 无线互联",15,CarUi.TEXT,true),new LayoutParams(0,-2,1));ui.hgap(mainTop,8);
        automatic=ui.label("",12,CarUi.SUCCESS,false);mainTop.addView(automatic);if(compact)automatic.setVisibility(GONE);main.addView(mainTop,ui.lp(-1,28));ui.gap(main,compact?8:14);
        LinearLayout state=ui.column();state.setGravity(Gravity.CENTER_VERTICAL);title=ui.text("等待手机开始连接",compact?24:28,CarUi.TEXT,true);state.addView(title);ui.gap(state,compact?6:10);detail=ui.text("",compact?14:15,CarUi.MUTED,false);state.addView(detail);ui.gap(state,compact?0:16);
        LinearLayout phoneRow=ui.row();phoneRow.setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(10));phoneRow.setBackground(ui.shape(CarUi.SIDE,10,false));phoneRow.addView(ui.symbol("phone",CarUi.ACCENT),ui.lp(22,22));ui.hgap(phoneRow,10);phone=ui.text("",14,CarUi.MUTED,false);phoneRow.addView(phone,new LayoutParams(0,-2,1));state.addView(phoneRow,ui.lp(-1,-2));if(compact)phoneRow.setVisibility(GONE);main.addView(ui.scroll(state),new LayoutParams(-1,0,1));ui.gap(main,compact?10:16);
        LinearLayout actionsRow=ui.row();primary=ui.button("",true,actions::primary);secondary=ui.button("",false,actions::secondary);actionsRow.addView(primary,new LayoutParams(0,ui.dp(56),1.25f));ui.hgap(actionsRow,12);actionsRow.addView(secondary,new LayoutParams(0,ui.dp(56),1));main.addView(actionsRow,ui.lp(-1,56));
        LinearLayout prep=ui.card();prep.setPadding(ui.dp(compact?16:22),ui.dp(compact?12:16),ui.dp(compact?16:22),ui.dp(compact?12:16));body.addView(prep,new LayoutParams(0,-1,.42f));prep.addView(ui.text("连接准备",18,CarUi.TEXT,true),ui.lp(-1,28));ui.gap(prep,10);
        LinearLayout btRow=ui.row();LinearLayout btWords=ui.column();btWords.addView(ui.text("01  蓝牙",14,CarUi.ACCENT,true));ui.gap(btWords,8);bluetooth=ui.text("",14,CarUi.MUTED,false);bluetooth.setMaxLines(2);bluetooth.setEllipsize(android.text.TextUtils.TruncateAt.END);btWords.addView(bluetooth);btRow.addView(btWords,new LayoutParams(0,-2,1));if(compact)btWords.setVisibility(GONE);else ui.hgap(btRow,14);btButton=ui.button("",false,actions::bluetooth);btRow.addView(btButton,ui.lp(compact?-1:124,56));prep.addView(btRow,new LayoutParams(-1,0,1));View divider=new View(context);divider.setBackgroundColor(CarUi.LINE);LayoutParams separator=ui.lp(-1,1);separator.topMargin=ui.dp(compact?4:8);separator.bottomMargin=ui.dp(compact?4:8);if(compact)divider.setVisibility(INVISIBLE);prep.addView(divider,separator);
        LinearLayout netRow=ui.row();LinearLayout netWords=ui.column();netWords.addView(ui.text("02  同一网络",14,CarUi.ACCENT,true));ui.gap(netWords,8);network=ui.text("",14,CarUi.MUTED,false);network.setMaxLines(2);network.setEllipsize(android.text.TextUtils.TruncateAt.END);netWords.addView(network);netRow.addView(netWords,new LayoutParams(0,-2,1));if(compact)netWords.setVisibility(GONE);else ui.hgap(netRow,14);
        networkButton=ui.button(car?"开启 5 GHz 热点":"网络设置",false,actions::network);netRow.addView(networkButton,ui.lp(compact?-1:124,56));prep.addView(netRow,new LayoutParams(-1,0,1));
        ui.gap(this,12);LinearLayout footer=ui.row();footer.addView(ui.iconButton("back","返回车机桌面",actions::desktop),ui.lp(-2,52));ui.hgap(footer,16);TextView note=ui.label("在手机点开始连接，发现后自动接入",13,CarUi.MUTED,false);footer.addView(note,new LayoutParams(0,-2,1));if(compact)note.setVisibility(INVISIBLE);ui.hgap(footer,12);footer.addView(ui.label(car?"E01 · 车机模式":"通用 · 横屏模式",12,CarUi.MUTED,false));addView(footer,ui.lp(-1,52));
    }
    void bind(LifeRuntime life){
        boolean ready=life.session!=null&&life.firstFrame;
        HomeActions state=HomeActions.resolve(life.active(),ready,life.cleaning,life.automatic.enabled(),life.automatic.paused(),life.candidates().size());
        title.setText(ready?"手机保持连接":life.title);detail.setText(ready?"音乐与连接继续保持，点返回投屏继续操作。":life.detail);
        automatic.setText(!life.automatic.enabled()?"自动连接已关闭":life.automatic.paused()?"自动连接已暂停":"自动连接已开启");
        automatic.setTextColor(life.automatic.enabled()&&!life.automatic.paused()?CarUi.SUCCESS:CarUi.MUTED);
        int count=life.candidates().size();phone.setText(life.session!=null?"来源手机  "+life.prefs.getString("host",""):life.bootstrap!=null?"正在通过蓝牙获取手机连接信息":count>0?"已发现 "+count+" 台手机，请选择本次连接对象":"手机连接本机热点，或与本机加入同一 Wi-Fi");
        primary.setText(state.primaryLabel);secondary.setText(state.secondaryLabel);ui.enabled(primary,state.primary!=HomeActions.Action.NONE);ui.enabled(secondary,state.secondary!=HomeActions.Action.NONE);
        bluetooth.setText(car?(life.bluetoothStatus.isEmpty()?"使用原车蓝牙连接手机，通话由原车处理。":life.bluetoothStatus):Build.VERSION.SDK_INT<28?"此系统使用原有蓝牙，不支持辅助保持。":life.profileStatus);
        btButton.setText(car?"原车蓝牙":Build.VERSION.SDK_INT<28?"蓝牙设置":life.profile==null?"保持蓝牙连接":"关闭辅助蓝牙");
        bluetooth.setContentDescription(bluetooth.getText());network.setText("本机地址  "+life.addresses());network.setContentDescription(network.getText());ui.enabled(networkButton,!life.cleaning&&(!car||!life.active()));
    }
}
