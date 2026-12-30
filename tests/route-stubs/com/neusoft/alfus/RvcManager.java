package com.neusoft.alfus;
public final class RvcManager {
    static final RvcManager instance=new RvcManager();
    public static RvcManager getInstance(){return instance;}
    public interface OnRvcListener {void onCallback(int a,int b,byte[] data);}
    public static volatile OnRvcListener current;
    public void registerListener(int a,int b,OnRvcListener callback){
        if(a!=0||b!=3||current!=null)throw new AssertionError();
        current=callback;
    }
    public void unregisterListener(int a,int b,OnRvcListener callback){
        if(current!=callback)throw new AssertionError();
        current=null;
    }
    public byte[] getMessage(int a,int b,byte[] data){
        if(a!=0||b!=1||data.length!=255)throw new AssertionError();
        return new byte[]{4};
    }
}
