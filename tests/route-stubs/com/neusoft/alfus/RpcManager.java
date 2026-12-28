/* SPDX-License-Identifier: Apache-2.0 */
package com.neusoft.alfus;
import java.util.*;
public class RpcManager {
    public static final List<String> sent=new ArrayList<>();
    private static final RpcManager manager=new RpcManager();
    public static RpcManager getInstance(){return manager;}
    public interface OnRpcListener {void onCallback(int op,byte[] data);}
    public void registerListener(int code,byte sub,OnRpcListener l){}
    public void unregisterListener(int code,byte sub,OnRpcListener l){}
    public boolean sendMessage(int code,byte[] data){
        sent.add(Integer.toHexString(code)+"/"+data[0]+"/"+data[1]);return true;
    }
}
