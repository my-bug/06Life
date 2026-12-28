/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;

/** Fixed E01 navigation operations. Serialized across the readback and compatibility workers. */
final class E01NavigationService {
    static final String MAP="com.autonavi.amapauto";
    static final String ACTION="AUTONAVI_STANDARD_BROADCAST_RECV";
    private E01NavigationService(){}
    // The E01 field is 255 bytes. Filter inside the service and require a final completeness mark.
    private static final String SNAPSHOT="logcat -s -t 2400 -v threadtime RPCUART:E XCNaviService:W|busybox awk -Fwrite=a5,5a,02, '{k=substr($2,13,11);if(/NaviDashboardMgr.*isInNavi:false/)k=\"L\";if(k~/^(L|6c,07,01,0[01]|6b,07,0[6f],0[01]|5d,07,4a,0[12])$/)print substr($1,1,18),k}END{print\"!\"}'";
    static String snapshot()throws Exception{return exchange(SNAPSHOT);}
    private static final ExecutorService calls=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"06Life-E01-navigation");t.setDaemon(true);return t;
    });
    private static Future<String> running;
    private static synchronized String exchange(String command)throws Exception{
        if(running!=null&&!running.isDone())return null;
        running=calls.submit(()->invoke(command));
        // Never queue a second command behind a potentially stuck vendor call.
        return running.get(4500,TimeUnit.MILLISECONDS);
    }
    private static String invoke(String command)throws Exception{
        if(!E01Hardware.supported())return null;
        byte[] fixed=command.getBytes(StandardCharsets.US_ASCII);
        if(fixed.length>255)return null;
        Class<?> api=Class.forName("com.neusoft.alfus.ExtraUtils");
        Object service=api.getMethod("getInstance").invoke(null);
        if(service==null)return null;
        byte[] reply=(byte[])api.getMethod("getMessage",int.class,int.class,byte[].class).invoke(service,
            api.getField("EVENT_SHELL").getInt(null),api.getField("ACTION_SHELL_EXEC_CMD").getInt(null),fixed);
        if(reply==null||reply.length>80000)return null;
        return new String(reply,StandardCharsets.US_ASCII);
    }

    static boolean validReceiver(String name){
        return name!=null&&name.matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*")
            &&request(name,false).length()<=255;
    }
    private static String request(String name,boolean enable){
        String component=name.startsWith(MAP+".")?name.substring(MAP.length()):name;
        return "busybox timeout -t 3 am broadcast -n '"+MAP+"/"+component+"' -a "+ACTION
            +" --ei KEY_TYPE 13032 --ei EXTRA_GUIDEINFO_OUTPUT "+(enable?"1":"0")+" && echo DONE";
    }
    static boolean ready()throws Exception{
        String reply=exchange("busybox id -u");
        return reply!=null&&"0".equals(reply.trim());
    }
    static boolean output(String name,boolean enable)throws Exception{
        if(!validReceiver(name))return false;
        String result=exchange(request(name,enable));
        return result!=null&&result.trim().replace("\r","").matches("(?s)(?:.*\\n)?Broadcast completed: result=0\\nDONE");
    }
    // pidof can also match a shortened process name. Confirm argv[0] and include start ticks.
    private static final String PUBLISHER="n="+MAP+";p=$(busybox pidof $n);[ $? -le 1 ]||exit;"
        +"for i in $p;do s=$(busybox tr '\\000' '\\n' </proc/$i/cmdline|busybox head -1);"
        +"[ \"$s\" = \"$n\" ]&&busybox awk '{print $1\":\"$22}' /proc/$i/stat;done;echo END";
    static String publisher()throws Exception{
        String raw=exchange(PUBLISHER);
        if(raw==null||raw.length()>1024)return null;
        String[] parts=raw.trim().split("\\s+");
        int count=parts.length-1;
        if(count>16||!"END".equals(parts[count]))return null;
        for(int i=0;i<count;i++)if(!parts[i].matches("[0-9]+:[0-9]+"))return null;
        Arrays.sort(parts,0,count);
        return count==0?"":Arrays.toString(parts);
    }
}
