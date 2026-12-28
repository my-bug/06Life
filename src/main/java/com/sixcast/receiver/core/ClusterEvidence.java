/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Correlate only recent, filtered E01 events. A UART write is not physical display feedback. */
public final class ClusterEvidence {
    public enum Result { UNAVAILABLE, NONE, SENT, MODE_OFF, CLOSED, MODE, BOTH }
    private ClusterEvidence(){}
    public static Result inspect(String rows,long open,long signal,long now,boolean navigation,boolean cover){
        if(rows==null||rows.length()>80000||open<=0||signal<open||now<signal||now-signal>4500)
            return Result.UNAVAILABLE;
        String[] lines=rows.trim().split("\\r?\\n");
        if(!"!".equals(lines[lines.length-1]))return Result.UNAVAILABLE;
        Calendar cal=Calendar.getInstance();
        cal.setTimeInMillis(now);
        String year=cal.get(Calendar.YEAR)+"-";
        SimpleDateFormat stamp=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",Locale.US);
        stamp.setLenient(false);
        boolean sent=false,modeOff=false,stop=false,inactive=false,lbsExit=false;
        for(int i=0;i<lines.length-1;i++){
            String line=lines[i];
            if(line.length()<20||line.charAt(18)!=' ')return Result.UNAVAILABLE;
            long at;
            try{at=stamp.parse(year+line.substring(0,18)).getTime();}
            catch(java.text.ParseException bad){return Result.UNAVAILABLE;}
            if(at<open||at<signal-1500||at>now)continue;
            String key=line.substring(19);
            switch(key){
                case "5d,07,4a,02": return Result.CLOSED;
                case "5d,07,4a,01":
                    sent=true;
                    modeOff=stop=inactive=lbsExit=false;break;
                case "6c,07,01,01": modeOff=stop=inactive=lbsExit=false;break;
                case "6c,07,01,00": modeOff=true;break;
                case "6b,07,06,00": stop=true;break;
                case "6b,07,06,01": stop=false;break;
                case "L": inactive=true;break;
                case "6b,07,0f,01": if(inactive&&stop)lbsExit=true;break;
                case "6b,07,0f,00": break;
                default: return Result.UNAVAILABLE;
            }
        }
        if((navigation&&modeOff)||(cover&&lbsExit))return stop?Result.BOTH:Result.MODE;
        if(modeOff)return Result.MODE_OFF;
        return sent?Result.SENT:Result.NONE;
    }
}
