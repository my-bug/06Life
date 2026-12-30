/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import com.sixcast.receiver.core.ClusterPlayback;
import com.sixcast.receiver.core.ClusterTheme;
import java.io.*;
import java.util.concurrent.*;

/** Design coordinates 2048 x 768. The E01 compositor adds the fixed vehicle layer. */
final class ShanhaiView extends View {
    static final class Art {
        final Bitmap lake,amber,ice,atlas;
        final ClusterTheme theme;
        final LakesideScene.Frames loop;
        Art(Context app)throws IOException{this(app,ClusterTheme.SHANHAI);}
        Art(Context app,ClusterTheme theme)throws IOException{
            this.theme=theme;
            if(theme==ClusterTheme.LAKESIDE){
                lake=read(app,"lakeside");
                if(lake.getWidth()!=1920||lake.getHeight()!=720)throw new IOException();
                atlas=amber=ice=null;
                LakesideScene.Frames frames;
                try{frames=new LakesideScene.Frames(app);}
                catch(IOException|RuntimeException|OutOfMemoryError badAsset){frames=null;}
                loop=frames;
                return;
            }
            loop=null;
            boolean prairie=theme==ClusterTheme.PRAIRIE;
            lake=read(app,prairie?"prairie":"shanhai");
            atlas=prairie?read(app,"lutu"):null;
            if(prairie&&(atlas.getWidth()!=1024||atlas.getHeight()!=1000))throw new IOException();
            amber=prairie?null:read(app,"pearl0");
            ice=prairie?null:read(app,"pearl1");
            if(lake.getWidth()!=2048||lake.getHeight()!=768)throw new IOException();
        }
        private static Bitmap read(Context app,String name)throws IOException{
            BitmapFactory.Options opt=new BitmapFactory.Options();
            opt.inScaled=false;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
            try(InputStream in=app.getAssets().open(name+".png")){
                Bitmap b=BitmapFactory.decodeStream(in,null,opt);
                if(b==null)throw new IOException();
                return b;
            }
        }
    }
    private Art art;
    private PrairieScene scene;
    private LakesideScene dance;
    private boolean presented=true,visible=true;
    long draws;
    private long previousDraw=-1,stillAt;
    private int quality,expected,samples,late;
    private boolean decoderFault;
    boolean animating(){return expected>0;}
    boolean decodeFailed(){return decoderFault||(dance!=null&&dance.failed());}
    boolean takeLag(){
        boolean lag=samples>=4&&late*2>=samples;
        late=samples=0;
        return lag;
    }
    private void resetPacing(){
        previousDraw=-1;
        late=samples=expected=0;
    }
    void quality(int mode){
        if(mode==quality)return;
        quality=mode;
        resetPacing();
        if(mode==2){
            stillAt=SystemClock.elapsedRealtime();
            decoderFault=false;
            stopDance();
        }else if(mode==1&&dance!=null)dance.reduced(true);
        else if(dance!=null)dance.reduced(false);
        removeCallbacks(animate);
        if(presented&&visible)invalidate();
    }
    void refresh(){
        if(!presented||!visible)return;
        if(quality==0||previousDraw<0||SystemClock.elapsedRealtime()-previousDraw>=(quality==1?65:500))
            invalidate();
    }
    private final ClusterPlayback clock;
    private final Executor images;
    private Runnable first;
    private final Runnable animate=()->{if(scene==null)invalidate(506,211,1395,593);else invalidate();};
    private final TextPaint text=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Paint landscape=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private final RectF full=new RectF(0,0,2048,768),card=new RectF(1616,197,2011,602),box=new RectF();
    private final Shader warm=light(0xffffc675),cool=light(0xff82e9ff),shade=light(0xff031324);
    private final Shader horizon=new LinearGradient(0,0,0,768,
        new int[]{0x38020a15,0x62020a15,0,0,0x48010a14,0x25010a14},
        new float[]{0,.25f,.39f,.74f,.845f,1},Shader.TileMode.CLAMP);
    private final Path diamond=new Path();
    private Bitmap incoming,prepared;
    private String title="",detail="",elapsed="",total="";
    private long lastSecond=-1,lastDuration=-1;
    private static Shader light(int color){return new RadialGradient(0,0,1,color,0x00ffffff&color,Shader.TileMode.CLAMP);}
    ShanhaiView(Context context,Art art,ClusterPlayback clock,Executor images,Runnable first){
        super(context);this.art=art;this.clock=clock;this.images=images;this.first=first;
        scene=art.theme==ClusterTheme.PRAIRIE?new PrairieScene(art.lake,art.atlas):null;
        text.setShadowLayer(5,0,2,0xd0000c16);
        ink.setStrokeCap(Paint.Cap.ROUND);
        diamond.moveTo(0,-6);diamond.lineTo(6,0);diamond.lineTo(0,6);diamond.lineTo(-6,0);diamond.close();
    }
    private void stopDance(){
        if(dance!=null){dance.stop();dance=null;}
    }
    void presented(boolean value){
        presented=value;
        if(!value){stopDance();resetPacing();removeCallbacks(animate);}
        else if(visible)invalidate();
    }
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        visible=visibility==VISIBLE;
        if(!visible){stopDance();resetPacing();if(animate!=null)removeCallbacks(animate);}
        else if(presented&&art!=null)invalidate();
    }
    void theme(Art next){
        stopDance();
        removeCallbacks(animate);
        resetPacing();decoderFault=false;
        art=next;
        scene=next.theme==ClusterTheme.PRAIRIE?new PrairieScene(next.lake,next.atlas):null;
        Bitmap cover=incoming;
        incoming=null;prepared=null;
        prepare(cover);
        invalidate();
    }
    void awaitFrame(Runnable callback){first=callback;invalidate();}
    void color(int mode){
        ColorMatrix matrix=new ColorMatrix();
        if(mode==1)matrix.setScale(1.045f,1,.92f,1);
        if(mode==2)matrix.set(new float[]{1.07f,0,0,0,-6,0,1.07f,0,0,-6,0,0,1.07f,0,-6,0,0,0,1,0});
        landscape.setColorFilter(mode==0?null:new ColorMatrixColorFilter(matrix));
        invalidate();
    }
    private String fit(String s,int size){
        text.setTextSize(size);
        return TextUtils.ellipsize(s.replace('\n',' ').replace('\r',' '),text,350,TextUtils.TruncateAt.END).toString();
    }
    void media(String song,String artist,Bitmap album){
        text.setFakeBoldText(true);title=fit(song,31);
        text.setFakeBoldText(false);detail=fit(artist,26);
        invalidate();
        prepare(album);
    }
    private void prepare(Bitmap album){
        final Art source=art;
        if(incoming==album)return;
        incoming=album;prepared=null;
        if(album==null)return;
        try{
            images.execute(()->{
                try{
                    Bitmap image=blend(source,album);
                    post(()->{if(art==source&&incoming==album){prepared=image;invalidate();}});
                }catch(RuntimeException|OutOfMemoryError ignored){ /* Text remains usable. */ }
            });
        }catch(RejectedExecutionException ignored){incoming=null;}
    }
    private static float smooth(float x){x=Math.max(0,Math.min(1,x));return x*x*(3-2*x);}
    private static int channel(int bg,int fg,int shift,float opacity,float scale,float noise){
        float value=(bg>>shift)&255;
        return Math.max(0,Math.min(255,Math.round(value+opacity*(((fg>>shift)&255)*scale-value+noise))))<<shift;
    }
    // Only the fixed 2048-wide Shanhai art needs an opaque composite. Animated
    // themes use an alpha cover over the current frame, in design coordinates.
    private static Bitmap blend(Art source,Bitmap cover){
        Bitmap lake=source.lake;
        int w=395,h=405;
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int x=cover.getWidth(),y=cover.getHeight();
        float s=Math.max((float)w/x,(float)h/y);
        new Canvas(b).drawBitmap(cover,null,new RectF((w-x*s)/2,(h-y*s)/2,(w+x*s)/2,(h+y*s)/2),new Paint(Paint.FILTER_BITMAP_FLAG));
        int[] a=new int[w],base=source.theme==ClusterTheme.SHANHAI?new int[w]:null;
        for(int j=0;j<h;j++){
            if(base!=null)lake.getPixels(base,0,w,1616,197+j,w,1);
            b.getPixels(a,0,w,0,j,w,1);
            float fade=smooth(j/56f)*smooth((h-1-j)/111f);
            float shade=1-.68f*smooth((j-128)/163f);
            for(int i=0;i<w;i++){
                float alpha=fade*smooth(i/106f)*smooth((w-1-i)/62f)*(a[i]>>>24)/255f;
                if(base==null){
                    a[i]=Math.round(alpha*255)<<24|channel(0,a[i],16,1,shade,0)
                        |channel(0,a[i],8,1,shade,0)|channel(0,a[i],0,1,shade,0);
                    continue;
                }
                int hash=i*18717+j*35933+i*j*83;
                float n=(((hash^(hash>>6))&255)-127.5f)/72f;
                a[i]=0xff000000|channel(base[i],a[i],16,alpha,shade,n)
                    |channel(base[i],a[i],8,alpha,shade,n)|channel(base[i],a[i],0,alpha,shade,n);
            }
            b.setPixels(a,0,w,0,j,w,1);
        }
        return b;
    }
    private void label(Canvas c,String value,float x,float y,int size,int color,boolean bold){
        text.setTextSize(size);text.setColor(color);text.setFakeBoldText(bold);
        c.drawText(value,x,y,text);
    }
    @Override protected void onDraw(Canvas c){
        long now=SystemClock.elapsedRealtime();
        if(expected>0&&previousDraw>=0&&now>previousDraw){
            samples++;
            if(now-previousDraw>expected*2L)late++;
        }
        previousDraw=now;
        c.save();c.scale(getWidth()/2048f,getHeight()/768f);
        boolean lakeside=art.theme==ClusterTheme.LAKESIDE;
        if(lakeside){
            c.drawBitmap(art.lake,null,full,landscape);
            if(presented&&visible&&quality<2&&art.loop!=null&&!decoderFault&&dance==null){
                try{dance=new LakesideScene(this,images,art.loop);}
                catch(OutOfMemoryError exhausted){decoderFault=true;}
            }
            if(dance!=null){
                dance.reduced(quality==1);
                c.save();c.scale(2048f/1920,768f/720);
                dance.draw(c,landscape,now);
                c.restore();
            }
        }else if(scene==null)c.drawBitmap(art.lake,null,full,landscape);
        else scene.draw(c,clock,quality==2?stillAt:now,landscape);
        if(prepared!=null)c.drawBitmap(prepared,null,card,landscape);
        // Lakeside has the OEM contrast masks baked into both its poster and local tiles.
        if(!lakeside){
            ink.setStyle(Paint.Style.FILL);ink.setColor(Color.WHITE);ink.setShader(horizon);
            c.drawRect(full,ink);ink.setShader(null);
            glow(c,176,374,365,274,shade,.43f);
        }
        text.setTextAlign(Paint.Align.LEFT);
        label(c,"06LIFE",65,61,26,0xeeffffff,true);
        if(!title.isEmpty()||!detail.isEmpty()){
            c.save();c.clipRect(1616,197,2011,602);
            label(c,title,1648,478,31,Color.WHITE,true);
            label(c,detail,1648,544,26,0xffd3e3ea,false);
            c.restore();
        }
        float v=clock.frame(now);
        long pos=clock.position(now),duration=clock.duration();
        if(scene!=null||lakeside){
            if(pos>=0&&duration>0){
                c.save();c.translate(1024,611);
                track(c,pos,duration,1);
                c.restore();
            }
        }else if(quality==2){
            c.save();c.translate(1024,559);track(c,pos,duration,1);c.restore();
        }else if(v>0||pos>=0){
            c.save();c.clipRect(540,226,1487,632);
            c.translate(1024,559);
            drawWater(c,(now%3600000)/1000f,v,pos,duration);
            c.restore();
        }
        c.restore();
        draws++;
        // A temporary layout during attachment is not a usable cluster frame.
        if(first!=null&&getWidth()==1920&&getHeight()==720){post(first);first=null;}
        removeCallbacks(animate);
        expected=0;
        if(!presented||!visible)return;
        if(quality==2){
            if(pos>=0)postDelayed(animate,1000);
        }else if(lakeside){
            if(dance!=null&&!dance.failed())expected=quality==0?42:84;
            else if(pos>=0)postDelayed(animate,500);
        }else{
            if(scene!=null)expected=clock.prairie.speed()>0||clock.active(now)?33:55;
            else if(v>0||clock.active(now)||pos>=0)expected=v>0?30:60;
            if(quality==1)expected*=2;
            if(expected>0)postDelayed(animate,expected);
        }
    }
    @Override protected void onDetachedFromWindow(){
        stopDance();resetPacing();
        removeCallbacks(animate);incoming=null;first=null;
        super.onDetachedFromWindow();
    }
    private static float sine(double angle){return (float)Math.sin(angle);}
    private static int alpha(int color,float a){return (color&0xffffff)|(Math.round(255*Math.min(1,Math.max(0,a)))<<24);}
    private void glow(Canvas c,float x,float y,float rx,float ry,Shader shader,float opacity){
        c.save();c.translate(x,y);c.scale(rx,ry);
        ink.setStyle(Paint.Style.FILL);ink.setShader(shader);ink.setColor(alpha(Color.WHITE,opacity));
        c.drawRect(-1,-1,1,1,ink);ink.setShader(null);c.restore();
    }
    private void stroke(int color,float width){
        ink.setStyle(Paint.Style.STROKE);ink.setColor(color);ink.setStrokeWidth(width);
    }
    private void arc(Canvas c,float rx,float ry,float start,float amount,float width,int color){
        box.set(-rx,-ry,rx,ry);stroke(color,width);c.drawArc(box,start,amount,false,ink);
    }
    private static String time(long seconds){
        return (seconds/60)+":"+(seconds%60<10?"0":"")+(seconds%60);
    }
    private void track(Canvas c,long ms,long duration,float fade){
        if(ms<0||duration<=0||fade<=0)return;
        if(lastSecond!=ms/1000){lastSecond=ms/1000;elapsed=time(lastSecond);}
        if(lastDuration!=duration/1000){lastDuration=duration/1000;total=time(lastDuration);}
        text.setTextAlign(Paint.Align.RIGHT);
        label(c,elapsed,-361,-26,26,alpha(0xfffff6e1,fade),true);
        text.setTextAlign(Paint.Align.LEFT);
        label(c,total,361,-26,26,alpha(0xfffff6e1,fade),true);
        c.save();c.scale(.26f+.74f*fade,.48f+.52f*fade);
        if(art.theme==ClusterTheme.SHANHAI)arc(c,342,32,180,180,1.3f,alpha(0xffffeed4,.54f*fade));
        arc(c,342,49,0,180,6,alpha(0xff001020,.38f*fade));
        arc(c,342,49,0,180,2,alpha(0xfffff5db,.86f*fade));
        float angle=180*(1-(float)ms/duration);
        arc(c,342,49,angle,180-angle,10,alpha(0xffff9a38,.22f*fade));
        arc(c,342,49,angle,180-angle,3.5f,alpha(0xffffbf62,fade));
        arc(c,342,49,angle,180-angle,1.3f,alpha(0xfffff6da,fade));
        for(int i=1;i<10;i++){
            double a=i*Math.PI/10;
            float x=(float)Math.cos(a)*342,y=sine(a)*49;
            stroke(alpha(0xfffff4d8,fade*.85f),1.7f);c.drawLine(x,y+5,x,y+(i==5?12:8),ink);
        }
        float x=342*(float)Math.cos(Math.toRadians(angle)),y=49*sine(Math.toRadians(angle));
        glow(c,x,y,46,10,warm,fade);glow(c,x,y,5,19,warm,fade);
        c.translate(x,y);ink.setStyle(Paint.Style.FILL);ink.setColor(alpha(Color.WHITE,fade));c.drawPath(diamond,ink);
        c.restore();
    }
    private void drawWater(Canvas c,float t,float v,long pos,long duration){
        float coolness=smooth((v-.22f)/.52f),scale=smooth((v-.29f)/.71f),vol=clock.level();
        int light=Color.rgb(255-(int)(93*coolness),226+(int)(20*coolness),172+(int)(83*coolness));
        Shader tint=coolness>.48f?cool:warm;
        glow(c,0,3,468,73,shade,.66f);
        glow(c,0,0,215+110*v,38,tint,.22f);
        for(int i=0;i<3;i++){
            float wave=(t*.45f+i/3f)%1;
            float r=(94+91*i+3*sine(t*2.3+i))*(1-v)+(40+wave*299)*v;
            float opacity=(i==2?0:.67f)*(1-v)+.92f*v*sine(wave*Math.PI);
            arc(c,r,r*.131f,0,180,3.5f,alpha(0xff001020,.44f*opacity));
            arc(c,r,r*.131f,0,180,1.6f,alpha(light,opacity));
            arc(c,r,r*.095f,180,180,1.1f,alpha(light,opacity*.7f));
            arc(c,r+7,r*.131f+2,0,180,.8f,alpha(light,opacity*.78f));
            glow(c,r*.7f,r*.09f,33,4,tint,.58f*opacity);
        }
        track(c,pos,duration,1-smooth(v/.48f));
        float cy=-38+35*smooth(v/.29f)-162*scale+3*sine(t*2.1);
        float r=10+scale*(72+vol*5+2*sine(t*2.5));
        glow(c,0,-5,93+85*v,13,tint,.85f);
        for(int j=0;j<21;j++){
            float k=j/21f,x=(5+k*22)*sine(j*3.91+t*2.1),w=(7+v*34)*(.67f+.32f*sine(t*2+j));
            stroke(alpha(light,(1-k)*.63f),1.4f);c.drawLine(x-w,j*2,x+w,j*2,ink);
        }
        box.set(-r*1.905f,cy-r*1.905f,r*1.905f,cy+r*1.905f);
        ink.setStyle(Paint.Style.FILL);
        if(coolness<1){ink.setColor(alpha(Color.WHITE,1-coolness));c.drawBitmap(art.amber,null,box,ink);}
        if(coolness>0){ink.setColor(alpha(Color.WHITE,coolness));c.drawBitmap(art.ice,null,box,ink);}
        float bars=smooth((v-.76f)/.24f);
        if(bars>0)for(int i=-3;i<=3;i++){
            float h=bars*(6+(1-Math.abs(i)*.19f)*(13+vol*22)*(1+.35f*sine(5*t+i*1.3)));
            stroke(alpha(Color.WHITE,bars),6.5f);c.drawLine(i*13,cy-h,i*13,cy+h,ink);
        }
    }
}
