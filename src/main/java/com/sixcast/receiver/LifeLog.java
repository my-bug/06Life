/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.Context;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

final class LifeLog {
    interface ClearResult { void finished(boolean cleared); }
    private static LifeLog instance;
    static synchronized LifeLog get(Context context){if(instance==null)instance=new LifeLog(context);return instance;}
    private static final class Entry {
        final long sequence;final String line;
        Entry(long sequence,String line){this.sequence=sequence;this.line=line;}
    }
    private final ArrayDeque<Entry> lines=new ArrayDeque<>();
    private final File file,previous;
    private long sequence;
    private boolean clearing;
    private final ThreadPoolExecutor writer=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(128),r->{Thread t=new Thread(r,"06Life-log");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardPolicy());
    LifeLog(Context context){
        writer.allowCoreThreadTimeOut(true);file=new File(context.getFilesDir(),"06life.log");previous=new File(context.getFilesDir(),"06life.previous.log");
        try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(file),"UTF-8"))){String line;while((line=in.readLine())!=null)addMemory(line);}catch(IOException ignored){}
    }
    private void addMemory(String line){while(lines.size()>=240)lines.removeFirst();lines.add(new Entry(++sequence,line));}
    synchronized void add(String message){
        String line=new SimpleDateFormat("MM-dd HH:mm:ss",Locale.CHINA).format(new Date())+"  "+message;
        addMemory(line);android.util.Log.i("06Life",message);
        writer.execute(()->{try{
            if(file.length()>384*1024){if(previous.exists()&&!previous.delete())return;if(!file.renameTo(previous))return;}
            try(OutputStream out=new FileOutputStream(file,true)){out.write((line+"\n").getBytes("UTF-8"));}
        }catch(IOException ignored){}});
    }
    synchronized void clear(ClearResult callback){
        if(clearing){callback.finished(false);return;}
        clearing=true;final long cutoff=sequence;
        // Drop pending old writes, then serialize deletion before any newly added records.
        // A second clear cannot discard this completion callback.
        writer.getQueue().clear();
        writer.execute(()->{
            boolean cleared=false;
            try{boolean current=deleteHistory(file);boolean rotated=deleteHistory(previous);cleared=current&&rotated;}
            catch(SecurityException ignored){}
            synchronized(LifeLog.this){
                if(cleared)while(!lines.isEmpty()&&lines.peekFirst().sequence<=cutoff)lines.removeFirst();
                clearing=false;
            }
            callback.finished(cleared);
        });
    }
    private static boolean deleteHistory(File target){return !target.exists()||(target.isFile()&&target.delete());}
    synchronized String report(){StringBuilder out=new StringBuilder("06Life "+BuildConfig.VERSION_NAME+"\n");for(Entry entry:lines)out.append(entry.line).append('\n');return out.toString();}
}
