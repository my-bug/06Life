/* SPDX-License-Identifier: Apache-2.0 */
package android.content;
public class Context {
    public static final int BIND_AUTO_CREATE=1;
    public final android.content.pm.PackageManager pm=new android.content.pm.PackageManager();
    public android.content.pm.PackageManager getPackageManager(){return pm;}
    public ServiceConnection current;
    public static final String DISPLAY_SERVICE="display";
    public static final int MODE_PRIVATE=0;
    public final android.hardware.display.DisplayManager displays=new android.hardware.display.DisplayManager();
    public final SharedPreferences prefs=new SharedPreferences();
    public BroadcastReceiver receiver;
    public ComponentCallbacks2 callbacks;
    public void registerComponentCallbacks(ComponentCallbacks2 c){callbacks=c;}
    public void unregisterComponentCallbacks(ComponentCallbacks2 c){if(c!=callbacks)throw new AssertionError();callbacks=null;}
    public void registerReceiver(BroadcastReceiver b,IntentFilter filter){receiver=b;}
    public void unregisterReceiver(BroadcastReceiver b){receiver=null;}
    public void sendBroadcast(Intent i){}
    public Object getSystemService(String s){return displays;}
    public SharedPreferences getSharedPreferences(String key,int mode){return prefs;}
    public boolean bindService(Intent i,ServiceConnection s,int flags){current=s;return true;}
    public void unbindService(ServiceConnection s){if(s!=current)throw new AssertionError();current=null;}
    public ClassLoader getClassLoader(){return getClass().getClassLoader();}
}
