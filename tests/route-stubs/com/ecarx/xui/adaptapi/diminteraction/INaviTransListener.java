/* SPDX-License-Identifier: Apache-2.0 */
package com.ecarx.xui.adaptapi.diminteraction;
public interface INaviTransListener {
    void updateNavigationInfo(NaviInfoModel model);
    class Stub {
        public static INaviTransListener asInterface(android.os.IBinder binder){return (INaviTransListener)binder;}
    }
}
