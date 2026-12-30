/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.Context;
import com.sixcast.receiver.core.ClusterTheme;
import android.graphics.Bitmap;
import com.sixcast.receiver.core.ClusterPlayback;
import java.util.concurrent.Executor;
/** First draw is driven independently by the lifecycle test. Canvas is tested separately. */
class ShanhaiView extends android.view.View {
    static class Art {
        final ClusterTheme theme;
        Object loop=new Object();
        Art(Context context,ClusterTheme selected){theme=selected;}
    }
    volatile ClusterTheme selected;
    boolean shown;
    void presented(boolean show){shown=show;}
    void theme(Art next){selected=next.theme;}
    static volatile ShanhaiView last;
    Runnable callback;
    ShanhaiView(Context c,Art a,ClusterPlayback p,Executor e,Runnable r){selected=a.theme;last=this;}
    void media(String title,String sub,Bitmap b){}
    void color(int mode){}
    int level,layouts,invalidations;
    long draws;
    boolean moving,lag,fault;
    boolean decodeFailed(){return fault;}
    boolean animating(){return moving;}
    boolean takeLag(){return lag;}
    void quality(int value){level=value;}
    void refresh(){invalidate();}
    void invalidate(){invalidations++;}
    void requestLayout(){layouts++;}
    void awaitFrame(Runnable task){callback=task;}
    int getWidth(){return 1920;}
    int getHeight(){return 720;}
}
