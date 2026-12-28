/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.Context;
import android.view.*;
import android.app.Presentation;
public class ClusterWindowTest {
    static void reject(Display d){
        if(E01ClusterWindow.create(new Context(),d)!=null)throw new AssertionError("unexpected window");
    }
    public static void main(String[] args){
        Display d=new Display();
        reject(d);
        E01Hardware.e01=true;
        reject(null);
        d.id=0;reject(d);d.id=2;reject(d);d.id=1;
        d.flags=0;reject(d);d.flags=8;
        d.height=640;reject(d);d.height=720;
        d.width=1280;reject(d);d.width=1920;
        d.valid=false;reject(d);d.valid=true;
        Presentation p=E01ClusterWindow.create(new Context(),d);
        Window w=p.getWindow();
        if(p.display!=d||w.type!=2002||w.flags!=0x18||w.format!=1||w.width!=-1||w.height!=-1)
            throw new AssertionError("E01 presentation layer");
        System.out.println("PASS E01 display gate, window 2002, input isolation, dimensions and pixel format");
    }
}
