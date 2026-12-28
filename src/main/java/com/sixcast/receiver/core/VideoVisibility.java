/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
/** Delay hiding so transient windows, rotation and quick app switches don't pause video. */
public final class VideoVisibility {
    public enum Action {NONE,PAUSE,RESUME}
    private long hiddenSince=-1;
    private boolean paused;
    public Action update(boolean ready,boolean enabled,boolean shown,long now) {
        if(!ready){reset();return Action.NONE;}
        if(!enabled||shown){hiddenSince=-1;if(paused){paused=false;return Action.RESUME;}return Action.NONE;}
        if(paused)return Action.NONE;
        if(hiddenSince<0||now<hiddenSince)hiddenSince=now;
        if(now-hiddenSince>=1500){paused=true;return Action.PAUSE;}
        return Action.NONE;
    }
    public void reset(){paused=false;hiddenSince=-1;}
}
