/* SPDX-License-Identifier: Apache-2.0 */
package com.neusoft.alfus;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Locale;
public final class ExtraUtils {
    public static final int EVENT_SHELL=8,ACTION_SHELL_EXEC_CMD=0;
    public static volatile int calls;
    public static volatile boolean fail;
    public static String publisher="33:999\nEND",uid="0",ack="Broadcasting: Intent\nBroadcast completed: result=0\nDONE\n";
    public static final java.util.List<String> sent=new java.util.ArrayList<>();
    public static Runnable onSend;
    public static ExtraUtils getInstance(){return new ExtraUtils();}
    public byte[] getMessage(int event,int action,byte[] data){
        calls++;
        if(event!=8||action!=0||data.length>255)throw new AssertionError();
        if(fail)throw new SecurityException();
        String command=new String(data,StandardCharsets.US_ASCII);
        if(command.equals("busybox id -u"))return uid.getBytes(StandardCharsets.US_ASCII);
        if(command.startsWith("n=com.autonavi.amapauto;")&&command.endsWith("echo END"))return publisher.getBytes(StandardCharsets.US_ASCII);
        if(command.startsWith("busybox timeout -t 3 am broadcast -n 'com.autonavi.amapauto/")){
            if(!command.contains("' -a AUTONAVI_STANDARD_BROADCAST_RECV --ei KEY_TYPE 13032 --ei EXTRA_GUIDEINFO_OUTPUT "))throw new AssertionError();
            sent.add(command);
            if(onSend!=null)onSend.run();
            return ack.getBytes(StandardCharsets.US_ASCII);
        }
        if(!command.startsWith("logcat -s"))throw new AssertionError();
        String time=new SimpleDateFormat("MM-dd HH:mm:ss.SSS",Locale.US).format(System.currentTimeMillis());
        String code=calls==1?"5d,07,4a,01":"6c,07,01,00";
        return (time+" "+code+"\n!\n").getBytes(StandardCharsets.US_ASCII);
    }
}
