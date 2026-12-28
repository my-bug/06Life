/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import com.sixcast.receiver.core.Wire;
/** Decode optional cover images away from I/O and UI threads; bound both input and output. */
final class MediaArtwork {
    static Bitmap decode(byte[] bytes){
        if(bytes==null||bytes.length==0||bytes.length>Wire.MAX_COMMAND)return null;
        try{
            BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
            if(opt.outWidth<=0||opt.outHeight<=0||opt.outWidth>8192||opt.outHeight>8192||
                    (long)opt.outWidth*opt.outHeight>32_000_000L)return null;
            opt.inJustDecodeBounds=false;opt.inSampleSize=1;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
            while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>512)opt.inSampleSize*=2;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        }catch(RuntimeException|OutOfMemoryError invalid){return null;}
    }
}
