/* SPDX-License-Identifier: Apache-2.0 */
package android.hardware.display;
import android.view.Display;
public class DisplayManager {
    public Display display=new Display();
    public interface DisplayListener {void onDisplayAdded(int id);void onDisplayRemoved(int id);void onDisplayChanged(int id);}
    public Display getDisplay(int id){return id==1?display:null;}
    public void registerDisplayListener(DisplayListener l,android.os.Handler h){}
    public void unregisterDisplayListener(DisplayListener l){}
}
