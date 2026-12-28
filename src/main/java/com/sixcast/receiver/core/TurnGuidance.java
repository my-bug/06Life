/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** CarLife 0x10030. A turn and a lane row have independent semantics. */
public final class TurnGuidance {
    public final int icon;
    public final long nextMeters;
    public final String road;

    private TurnGuidance(int icon,long nextMeters,String road) {
        this.icon=icon;
        this.nextMeters=nextMeters;
        this.road=road;
    }
    // Join RouteGuideParams and the E01 Baidu adapter by turn_* name.
    private static final int[] ICONS={0,109,105,103,107,108,106,102,104,111,112};
    public static TurnGuidance parse(Proto.Message m) {
        long action=m.number(1,-1),turn=m.number(2,-1),distance=m.number(5,-1);
        if(action!=1&&action!=2)return null;
        if(distance<0||distance>1000000||m.bytes(3).length>1024)return null;
        int icon=turn>0&&turn<ICONS.length?ICONS[(int)turn]:turn==24?115:turn>=25&&turn<=28?110:0;
        if(icon==0)return null;
        String road=m.text(3).replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]"," ").trim();
        if(road.indexOf('\ufffd')>=0)return null;
        if(road.length()>40)road=road.substring(0,Character.isHighSurrogate(road.charAt(39))?39:40);
        // Field 4 measures a segment, never use it as distance to destination.
        return new TurnGuidance(icon,distance,road);
    }
    public boolean sameTurn(TurnGuidance that) {
        return that!=null&&that.icon==icon&&that.road.equals(road);
    }
}
