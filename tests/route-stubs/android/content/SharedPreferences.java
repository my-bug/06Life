/* SPDX-License-Identifier: Apache-2.0 */
package android.content;
import java.util.*;
public class SharedPreferences {
    private final Map<String,Object> map=new HashMap<>();
    public boolean contains(String key){return map.containsKey(key);}
    public int getInt(String key,int fallback){return (Integer)map.getOrDefault(key,fallback);}
    public String getString(String key,String fallback){return (String)map.getOrDefault(key,fallback);}
    public boolean writable=true;
    public Editor edit(){return new Editor();}
    public class Editor {
        public Editor remove(String key){map.remove(key);return this;}
        public Editor putInt(String key,int value){map.put(key,value);return this;}
        public Editor putString(String key,String value){map.put(key,value);return this;}
        public boolean commit(){return writable;}
    }
}
