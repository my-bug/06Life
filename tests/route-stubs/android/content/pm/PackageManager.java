/* SPDX-License-Identifier: Apache-2.0 */
package android.content.pm;
public class PackageManager {
    public final java.util.List<ResolveInfo> receivers=new java.util.ArrayList<>();
    public java.util.List<ResolveInfo> queryBroadcastReceivers(android.content.Intent i,int flags){
        if(!"com.autonavi.amapauto".equals(i.pkg)||!"AUTONAVI_STANDARD_BROADCAST_RECV".equals(i.getAction())||flags!=0)
            throw new AssertionError();
        return receivers;
    }
}
