/* SPDX-License-Identifier: Apache-2.0 */
package android.view;
public class View {
    public static final int SYSTEM_UI_FLAG_FULLSCREEN=4,SYSTEM_UI_FLAG_HIDE_NAVIGATION=2,
        SYSTEM_UI_FLAG_IMMERSIVE_STICKY=4096,SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN=1024,SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION=512;
    public static final int VISIBLE=0;
    public boolean visible=true,attached=true;
    public Surface mSurface=new Surface();
    public boolean isShown(){return visible;}
    public boolean isAttachedToWindow(){return attached;}
    public int getWindowVisibility(){return visible?0:4;}
    public Object getViewRootImpl(){return this;}
    public void setSystemUiVisibility(int s){}
    public interface OnAttachStateChangeListener {void onViewAttachedToWindow(View v);void onViewDetachedFromWindow(View v);}
    public OnAttachStateChangeListener listener;
    public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listener=l;}
}
