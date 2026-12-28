/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LifeLogTest {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static void waitFor(CountDownLatch latch,String message)throws Exception{check(latch.await(5,TimeUnit.SECONDS),message);}
    private static ThreadPoolExecutor writer(LifeLog log)throws Exception{
        java.lang.reflect.Field f=LifeLog.class.getDeclaredField("writer");f.setAccessible(true);return (ThreadPoolExecutor)f.get(log);
    }
    private static void drain(LifeLog log)throws Exception{CountDownLatch done=new CountDownLatch(1);writer(log).execute(done::countDown);waitFor(done,"queued disk writes complete");}
    private static boolean clear(LifeLog log)throws Exception{AtomicBoolean result=new AtomicBoolean();CountDownLatch done=new CountDownLatch(1);log.clear(ok->{result.set(ok);done.countDown();});waitFor(done,"clear completion is delivered");return result.get();}
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("06life-log-test-");
        try{
            Path file=dir.resolve("06life.log"),previous=dir.resolve("06life.previous.log");
            Files.write(file,"existing history\n".getBytes(StandardCharsets.UTF_8));Files.write(previous,"rotated history\n".getBytes(StandardCharsets.UTF_8));
            Context context=new Context(dir.toFile());LifeLog log=LifeLog.get(context);
            check(log==LifeLog.get(context),"boot receiver and active session share one log writer");
            check(log.report().contains("existing history"),"persisted history loads before clearing");
            CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
            writer(log).execute(()->{started.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            waitFor(started,"hold disk worker to reproduce queued stale writes");
            for(int i=0;i<256;i++)log.add("before-clear-"+i);
            check(writer(log).getQueue().remainingCapacity()==0,"log queue is full before clear request");
            AtomicBoolean result=new AtomicBoolean();CountDownLatch cleared=new CountDownLatch(1);
            log.clear(ok->{result.set(ok);cleared.countDown();});
            check(cleared.getCount()==1,"clear is asynchronous and preserves callback while worker is busy");
            AtomicBoolean duplicate=new AtomicBoolean(true);log.clear(duplicate::set);
            check(!duplicate.get(),"second in-flight clear cannot discard the first completion");
            log.add("after-clear-new-event");release.countDown();waitFor(cleared,"clear still completes after a full queue");drain(log);
            check(result.get(),"both history files were cleared");
            check(!log.report().contains("before-clear-")&&!log.report().contains("existing history"),"old memory entries do not reappear");
            check(log.report().contains("after-clear-new-event"),"events arriving during clear remain visible");
            String persisted=new String(Files.readAllBytes(file),StandardCharsets.UTF_8);
            check(persisted.contains("after-clear-new-event")&&!persisted.contains("before-clear-"),"new events persist without stale queued writes");
            check(!Files.exists(previous),"rotated history is removed too");
            LifeLog reopened=new LifeLog(context);check(reopened.report().contains("after-clear-new-event")&&!reopened.report().contains("before-clear-"),"reopening cannot restore cleared history");
            check(clear(log),"clearing remaining history succeeds");check(clear(log),"clearing an empty log is idempotent");
            check(log.report().equals("06Life "+BuildConfig.VERSION_NAME+"\n"),"empty history retains only the version header");
            log.add("retained-on-error");drain(log);
            Files.createDirectory(previous);Files.write(previous.resolve("unrelated"),new byte[]{1});
            check(!clear(log),"failed deletion is reported instead of claiming success");
            check(log.report().contains("retained-on-error"),"failed clear does not hide memory history");
            check(Files.exists(previous.resolve("unrelated")),"clear never recursively deletes another path");
            Files.delete(previous.resolve("unrelated"));Files.delete(previous);
            check(clear(log),"retry after a storage error succeeds");
            log.add("logging-resumed");drain(log);
            check(new String(Files.readAllBytes(file),StandardCharsets.UTF_8).contains("logging-resumed"),"normal logging continues after clearing");
            writer(log).shutdown();writer(reopened).shutdown();
            System.out.println("PASS "+checks+" log assertions; production logger, full queue, concurrent new records, persistence, rotation, failure and retry.");
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){for(Path path:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(path);}}
    }
}
