/* SPDX-License-Identifier: Apache-2.0 */
package android.view;
public class Display {
    public static final int FLAG_PRESENTATION=8;
    public static final int STATE_OFF=1,STATE_ON=2;
    public int state=STATE_ON;
    public int getState(){return state;}
    public boolean valid=true;
    public int id=1,flags=8,width=1920,height=720;
    public int getDisplayId(){return id;}
    public boolean isValid(){return valid;}
    public int getFlags(){return flags;}
    public void getRealSize(android.graphics.Point point){point.x=width;point.y=height;}
}
