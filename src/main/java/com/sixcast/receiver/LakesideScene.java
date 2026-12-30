/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Silent atlas animation for the existing cluster Canvas. No player, codec or audio session. */
final class LakesideScene implements Runnable {
    static final int COUNT=225, FPS=24;
    private static final int WIDTH=800,HEIGHT=384;

    /** LS01: 225 big-endian JPEG lengths, then contiguous independently decodable frames. */
    static final class Frames {
        final ByteBuffer data;
        final int[] offsets=new int[COUNT+1];
        final int capacity;

        Frames(Context app)throws IOException{
            try(AssetFileDescriptor asset=app.getAssets().openFd("lakeside.frames");
                FileInputStream stream=asset.createInputStream()){
                long length=asset.getLength();
                if(length<=4+COUNT*4||length>16*1024*1024)throw new IOException("atlas length");
                data=stream.getChannel().map(FileChannel.MapMode.READ_ONLY,asset.getStartOffset(),length);
            }
            if(data.getInt()!=0x4c533031)throw new IOException("atlas version");
            offsets[0]=4+4*COUNT;
            int max=0;
            for(int i=0;i<COUNT;i++){
                int size=data.getInt();
                if(size<4||size>131072)throw new IOException("frame length");
                max=Math.max(size,max);
                offsets[i+1]=offsets[i]+size;
            }
            if(offsets[COUNT]!=data.limit())throw new IOException("atlas index");
            capacity=max;
        }
    }

    private final View owner;
    private final Executor images;
    private final Frames frames;
    private final ByteBuffer reader;
    private final byte[] encoded;
    private final BitmapFactory.Options options=new BitmapFactory.Options();
    private final Bitmap[] slots=new Bitmap[3];
    private final Rect src=new Rect();
    private final RectF dst=new RectF();
    private final Runnable present=this::present;
    private final Runnable retry=this::retry;
    private volatile boolean stopped,failed;
    private boolean pending;
    private long origin=-1,due;
    private int frame,slot=-1,writing,stride=1;

    // Advance on the original 24 Hz timeline even while skipping alternate frames.
    void reduced(boolean reduce){stride=reduce?2:1;}

    LakesideScene(View owner,Executor images,Frames frames){
        this.owner=owner;this.images=images;this.frames=frames;
        reader=frames.data.duplicate();encoded=new byte[frames.capacity];
        options.inScaled=false;options.inMutable=true;
        options.inPreferredConfig=Bitmap.Config.ARGB_8888;
    }

    boolean failed(){return failed;}

    void stop(){
        stopped=true;
        owner.removeCallbacks(present);
        owner.removeCallbacks(retry);
        // A submitted display list may still reference these bitmaps. Do not recycle them.
    }

    void draw(Canvas c,Paint paint,long now){
        if(slot>=0){
            Bitmap image=slots[slot];
            tile(c,paint,image,0,0,672,384,624,192);
            tile(c,paint,image,672,0,128,128,1696,112);
            tile(c,paint,image,672,128,128,128,48,400);
            tile(c,paint,image,672,256,128,128,1744,400);
        }
        if(stopped||pending||failed)return;
        // Frame zero is already on the poster. Prepare just one future frame after each draw.
        if(origin<0)origin=now;
        long tick=((now-origin)*FPS/1000/stride+1)*stride;
        frame=(int)(tick%COUNT);
        due=origin+(tick*1000+FPS-1)/FPS;
        writing=(slot+1)%slots.length;
        pending=true;
        try{images.execute(this);}
        catch(RejectedExecutionException busy){owner.postDelayed(retry,50);}
    }

    private void tile(Canvas c,Paint p,Bitmap image,int u,int v,int w,int h,int x,int y){
        src.set(u,v,u+w,v+h);
        dst.set(x,y,x+w,y+h);
        c.drawBitmap(image,src,dst,p);
    }

    // One job at a time on the existing image worker. Reuse only the oldest buffer.
    @Override public void run(){
        if(stopped)return;
        try{
            int start=frames.offsets[frame],size=frames.offsets[frame+1]-start;
            reader.position(start);reader.get(encoded,0,size);
            options.inBitmap=slots[writing];
            Bitmap next=BitmapFactory.decodeByteArray(encoded,0,size,options);
            if(next==null||next.getWidth()!=WIDTH||next.getHeight()!=HEIGHT){
                fail();return;
            }
            slots[writing]=next;
            if(!stopped)owner.postDelayed(present,Math.max(0,due-SystemClock.elapsedRealtime()));
        }catch(RuntimeException|OutOfMemoryError failure){
            // Keep the last complete image (or poster) and the live media / navigation layers.
            fail();
        }
    }
    private void fail(){
        failed=true;
        if(!stopped)owner.postDelayed(retry,0);
    }
    private void present(){
        if(stopped)return;
        slot=writing;
        retry();
    }
    private void retry(){
        if(stopped)return;
        pending=false;
        owner.invalidate();
    }
}
