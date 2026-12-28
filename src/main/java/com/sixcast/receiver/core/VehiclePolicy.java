/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
public final class VehiclePolicy {
    private VehiclePolicy() {}
    public static boolean e01(int api,String model,String device) { return api==22 && "E01".equals(model) && "BX11QJ".equals(device); }
    public static boolean liveCall(int state){return state>=0&&state<7;}
    public static boolean boot(String action,boolean enabled,boolean active) {
        return enabled && !active && ("android.intent.action.BOOT_COMPLETED".equals(action)
            || "android.intent.action.QUICKBOOT_POWERON".equals(action) || "android.intent.action.ACTION_BOOT_IPO".equals(action)
            || "android.intent.action.MY_PACKAGE_REPLACED".equals(action));
    }
}
