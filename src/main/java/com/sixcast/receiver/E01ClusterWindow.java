/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Presentation;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager.LayoutParams;

/** E01 firmware places a normal app presentation behind the factory map surface. */
final class E01ClusterWindow {
    private E01ClusterWindow(){}
    static boolean matches(Display d){
        if(!E01Hardware.supported()||d==null||!d.isValid()||d.getDisplayId()!=1
                ||(d.getFlags()&Display.FLAG_PRESENTATION)==0)return false;
        Point size=new Point();
        d.getRealSize(size);
        return size.x==1920&&size.y==720;
    }
    static Presentation create(Context app,Display display){
        if(!matches(display))return null;
        Presentation p=new Presentation(app,display);
        Window w=p.getWindow();
        // Select the E01 layer before attaching decor. Never request the OEM information layer.
        w.setType(LayoutParams.TYPE_PHONE);
        w.addFlags(LayoutParams.FLAG_NOT_FOCUSABLE|LayoutParams.FLAG_NOT_TOUCHABLE);
        w.setFormat(PixelFormat.RGBA_8888);
        w.setLayout(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT);
        return p;
    }
}
