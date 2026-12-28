/* SPDX-License-Identifier: Apache-2.0 */
package android.view;
public class Window {
    public Window getAttributes(){return this;}
    public View getDecorView(){return new View();}
    public int type,flags,width,height,format;
    public void setType(int t){type=t;}
    public void addFlags(int f){flags|=f;}
    public void setFormat(int f){format=f;}
    public void setLayout(int w,int h){width=w;height=h;}
}
