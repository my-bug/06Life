/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** One source for the dashboard labels and their actions, including transition states. */
public final class HomeActions {
    public enum Action { NONE, SEARCH, RESUME, CHOOSE, MANUAL, DISCONNECT }
    public final Action primary, secondary;
    public final String primaryLabel, secondaryLabel;
    private HomeActions(Action a, String x, Action b, String y) {
        primary=a; primaryLabel=x; secondary=b; secondaryLabel=y;
    }
    public static HomeActions resolve(boolean active, boolean firstFrame, boolean cleaning,
                                      boolean automatic, boolean paused, int candidates) {
        if (cleaning) return new HomeActions(Action.NONE,"正在结束连接",Action.NONE,"请稍候");
        if (active && firstFrame) return new HomeActions(Action.RESUME,"返回投屏",Action.DISCONNECT,"断开连接");
        if (active) return new HomeActions(Action.NONE,"正在连接手机",Action.DISCONNECT,"取消连接");
        if (candidates > 0) return new HomeActions(Action.CHOOSE,"选择手机 · "+candidates,Action.MANUAL,"手动连接");
        return new HomeActions(Action.SEARCH,paused&&automatic?"恢复自动连接":"重新搜索手机",Action.MANUAL,"手动连接");
    }
}
