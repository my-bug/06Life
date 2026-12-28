/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
/** Shared media focus; software ducking is independent of the system focus lease. */
public final class AudioFocusState {
    private volatile boolean muted,call,allowed,externalDuck,prompt;
    public void muted(boolean value){muted=value;}
    public void call(boolean value){call=value;}
    public void prompt(boolean value){prompt=value;}
    public void granted(boolean value){allowed=value;externalDuck=false;}
    public void changed(int change){
        if(change>0){allowed=true;externalDuck=false;}
        else if(change==-3){externalDuck=true;}
        else if(change<0){allowed=false;externalDuck=false;}
    }
    public float volume(int channel){
        if(muted||call||!allowed)return 0f;
        return externalDuck||(channel==0&&prompt)?.25f:1f;
    }
}
