/* SPDX-License-Identifier: Apache-2.0 */
package android.app;
import android.view.*;
public class Presentation {
    public final Display display;
    private boolean showing;
    public interface Dismiss {void onDismiss(Presentation p);}
    private Dismiss listener;
    public android.content.Context getContext(){return new android.content.Context();}
    public Display getDisplay(){return display;}
    public boolean isShowing(){return showing;}
    public static Throwable failure;
    public void show(){
        if(failure instanceof RuntimeException)throw (RuntimeException)failure;
        if(failure instanceof Error)throw (Error)failure;
        showing=true;
    }
    public void dismiss(){showing=false;if(listener!=null)listener.onDismiss(this);}
    public void setOnDismissListener(Dismiss l){listener=l;}
    public void setContentView(View v){}
    final Window window=new Window();
    public Presentation(android.content.Context context,Display d){display=d;}
    public Window getWindow(){return window;}
}
