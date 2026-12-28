/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Merge the ACC-on edge and OEM broadcast. Other CAN modes do not assert power-off. */
public final class ClusterWake {
    private boolean armed,consumed;
    public void off(){armed=true;consumed=false;}
    public boolean on(){
        if(consumed)return false;
        consumed=true;armed=false;return true;
    }
    public static int mode(int op,byte[] data){
        return op==0x71c&&data!=null&&data.length>=8&&data[0]==8&&data[7]==1?data[6]&255:-1;
    }
    public boolean sample(int mode){
        if(mode<0)return false;
        if(mode==2||mode==4)return armed&&on();
        armed=true;consumed=false;return false;
    }
}
