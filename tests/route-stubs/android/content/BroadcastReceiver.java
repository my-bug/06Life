/* SPDX-License-Identifier: Apache-2.0 */
package android.content;
public abstract class BroadcastReceiver {
    public boolean isInitialStickyBroadcast(){return false;}
    public abstract void onReceive(Context c,Intent i);
}
