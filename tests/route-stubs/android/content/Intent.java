/* SPDX-License-Identifier: Apache-2.0 */
package android.content;
public class Intent {
    final String action;
    public String direction;
    public Intent(String action){this.action=action;}
    public String getAction(){return action;}
    public String call;
    public int radar=-1;
    public String getStringExtra(String key){
        if("CallType".equals(key))return "ECall";
        if("CallStatus".equals(key))return call;
        return direction;
    }
    public int getIntExtra(String key,int value){return "state".equals(key)?radar:value;}
    public boolean getBooleanExtra(String key,boolean fallback){return fallback;}
    public String pkg;
    public Intent setPackage(String p){pkg=p;return this;}
    public Intent putExtra(String key,boolean value){return this;}
    public Intent setClassName(String pkg,String name){
        if(!pkg.equals("com.neusoft.shockwave.instrumentserver")||!name.equals("com.ecarx.xui.adaptapi.diminteraction.NaviService"))throw new AssertionError();
        return this;
    }
}
