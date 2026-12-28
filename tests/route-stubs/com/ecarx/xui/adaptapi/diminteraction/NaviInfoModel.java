/* SPDX-License-Identifier: Apache-2.0 */
package com.ecarx.xui.adaptapi.diminteraction;
import java.util.*;
public class NaviInfoModel {
    public long meters;
    public String text;
    public int icon,state,lanes=-1;
    public void setNavigationInfo(int i,long total,long next,long time,String road,int status,int direction){
        if(total!=0||time!=0)throw new AssertionError();
        meters=next;icon=i;state=status;text=road;
    }
    public void setAreaInfo(int id,String label,int a,int b){if(id!=-1)throw new AssertionError();}
    public void setLaneInfo(ArrayList<Integer> slots,HashMap<Integer,Integer> icons,int count){
        if(!slots.isEmpty()||!icons.isEmpty())throw new AssertionError();
        lanes=count;
    }
}
