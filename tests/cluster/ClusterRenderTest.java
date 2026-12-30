/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import com.sixcast.receiver.core.ClusterPlayback;
import com.sixcast.receiver.core.ClusterTheme;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;
import java.io.*;

/** Minimal Canvas adapter for exercising the production drawing coordinates on a host JDK. */
public class ClusterRenderTest {
    static class Context {
        Context getAssets(){return this;}
        AssetFileDescriptor openFd(String path){return new AssetFileDescriptor(new File("src/main/assets",path));}
        InputStream open(String path)throws IOException{return new FileInputStream("src/main/assets/"+path);}
    }
    static class AssetFileDescriptor implements Closeable {
        final File file;
        AssetFileDescriptor(File file){this.file=file;}
        FileInputStream createInputStream()throws IOException{return new FileInputStream(file);}
        long getLength(){return file.length();}
        long getStartOffset(){return 0;}
        public void close(){}
    }
    static class SystemClock {static long now;static long elapsedRealtime(){return now;}}
    static class View {
        View(Context context){}
        int height=720;
        int getWidth(){return 1920;} int getHeight(){return height;}
        void post(Runnable r){r.run();}
        void invalidate(){} void invalidate(int x,int y,int r,int b){}
        static final int VISIBLE=0;
        Runnable scheduled;
        long when;
        protected void onWindowVisibilityChanged(int visibility){}
        void removeCallbacks(Runnable r){if(r==scheduled)scheduled=null;}
        void postDelayed(Runnable r,long ms){scheduled=r;when=SystemClock.now+ms;}
        void advance(){
            if(scheduled==null)throw new AssertionError("missing scheduled update");
            Runnable next=scheduled;scheduled=null;SystemClock.now=when;next.run();
        }
        protected void onDetachedFromWindow(){}
        protected void onDraw(Canvas c){}
    }
    static class Bitmap {
        BufferedImage b;
        enum Config {ARGB_8888}
        Bitmap(BufferedImage b){this.b=b;}
        int getWidth(){return b.getWidth();}int getHeight(){return b.getHeight();}
        static Bitmap createBitmap(int w,int h,Config cfg){return new Bitmap(new BufferedImage(w,h,2));}
        void getPixels(int[] a,int offset,int stride,int x,int y,int w,int h){b.getRGB(x,y,w,h,a,offset,stride);}
        void setPixels(int[] a,int offset,int stride,int x,int y,int w,int h){b.setRGB(x,y,w,h,a,offset,stride);}
    }
    static class BitmapFactory {
        static class Options {boolean inScaled,inMutable;Bitmap inBitmap;Bitmap.Config inPreferredConfig;}
        static int allocated,decoded;
        static Bitmap decodeByteArray(byte[] data,int offset,int length,Options opt){
            try{
                BufferedImage image=ImageIO.read(new ByteArrayInputStream(data,offset,length));
                if(image==null||!opt.inMutable||opt.inScaled)throw new AssertionError("bad atlas");
                decoded++;
                if(opt.inBitmap!=null){opt.inBitmap.b=image;return opt.inBitmap;}
                allocated++;
                return new Bitmap(image);
            }catch(IOException e){throw new AssertionError(e);}
        }
        static Bitmap decodeStream(InputStream in,Object pad,Options opt)throws IOException{return new Bitmap(ImageIO.read(in));}
    }
    static class Rect {
        int x,y,w,h;
        void set(int x,int y,int r,int b){this.x=x;this.y=y;w=r-x;h=b-y;}
    }
    static class RectF extends Rectangle2D.Float {
        RectF(){} RectF(float x,float y,float r,float b){set(x,y,r,b);}
        void set(float x,float y,float r,float b){setRect(x,y,r-x,b-y);}
    }
    static class Path extends Path2D.Float {void close(){closePath();}}
    static class Color {static final int WHITE=-1;static int rgb(int r,int g,int b){return 0xff000000|(r<<16)|(g<<8)|b;}}
    static class ColorMatrix {void setScale(float... v){}void set(float[] v){}}
    static class ColorMatrixColorFilter {ColorMatrixColorFilter(ColorMatrix m){}}
    static class Shader {enum TileMode {CLAMP} java.awt.Paint gradient;}
    static java.awt.Color color(int c){return new java.awt.Color(c,true);}
    static class LinearGradient extends Shader {
        LinearGradient(float x,float y,float r,float b,int[] c,float[] stops,TileMode mode){
            java.awt.Color[] colors=new java.awt.Color[c.length];
            for(int i=0;i<c.length;i++)colors[i]=color(c[i]);
            gradient=new LinearGradientPaint(x,y,r,b,stops,colors);
        }
    }
    static class RadialGradient extends Shader {
        RadialGradient(float x,float y,float r,int a,int b,TileMode mode){
            gradient=new RadialGradientPaint(x,y,r,new float[]{0,1},new java.awt.Color[]{color(a),color(b)});
        }
    }
    static class Paint {
        enum Align{LEFT,RIGHT} enum Cap{ROUND} enum Style{STROKE,FILL}
        static final int ANTI_ALIAS_FLAG=1,FILTER_BITMAP_FLAG=2,DITHER_FLAG=4;
        int col=-1;float width;Style style;Shader shader;
        Paint(int flags){} void setColorFilter(ColorMatrixColorFilter m){}void setStrokeCap(Cap cap){}
        void setColor(int value){col=value;}void setStyle(Style s){style=s;}
        void setShader(Shader s){shader=s;}void setStrokeWidth(float w){width=w;}
    }
    static class TextPaint extends Paint {
        float size;boolean bold;Align align;
        TextPaint(int f){super(f);}void setTextSize(float s){size=s;}void setFakeBoldText(boolean b){bold=b;}
        void setShadowLayer(int r,int x,int y,int c){}void setTextAlign(Align a){align=a;}
    }
    static class TextUtils {
        enum TruncateAt{END} static String ellipsize(String s,TextPaint p,int w,TruncateAt t){return s;}
    }
    static class Canvas {
        Graphics2D g;ArrayDeque<Graphics2D> stack=new ArrayDeque<>();
        Canvas(Bitmap b){
            g=b.b.createGraphics();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        }
        void save(){stack.push(g);g=(Graphics2D)g.create();}
        void restore(){g.dispose();g=stack.pop();}
        void rotate(float degrees){g.rotate(Math.toRadians(degrees));}
        void drawCircle(float x,float y,float r,Paint p){draw(new Ellipse2D.Float(x-r,y-r,r*2,r*2),p);}
        void scale(float x,float y){g.scale(x,y);}void translate(float x,float y){g.translate(x,y);}
        void clipRect(int x,int y,int r,int b){g.clipRect(x,y,r-x,b-y);}
        void drawBitmap(Bitmap b,Object src,RectF rect,Paint p){
            if(src instanceof Rect){
                Rect s=(Rect)src;b=new Bitmap(b.b.getSubimage(s.x,s.y,s.w,s.h));
            }
            AffineTransform t=AffineTransform.getTranslateInstance(rect.x,rect.y);
            t.scale(rect.width/b.getWidth(),rect.height/b.getHeight());
            g.setComposite(AlphaComposite.getInstance(3,(p.col>>>24)/255f));g.drawImage(b.b,t,null);
            g.setComposite(AlphaComposite.SrcOver);
        }
        void drawText(String s,float x,float y,TextPaint p){
            g.setColor(color(p.col));g.setFont(new Font("Dialog",p.bold?1:0,(int)p.size));
            g.drawString(s,p.align==Paint.Align.RIGHT?x-g.getFontMetrics().stringWidth(s):x,y);
        }
        void draw(Shape shape,Paint p){
            if(p.shader!=null){
                g.setPaint(p.shader.gradient);g.setComposite(AlphaComposite.getInstance(3,(p.col>>>24)/255f));
            }else g.setColor(color(p.col));
            if(p.style==Paint.Style.STROKE){g.setStroke(new BasicStroke(p.width,1,1));g.draw(shape);}else g.fill(shape);
            g.setComposite(AlphaComposite.SrcOver);
        }
        void drawRect(RectF r,Paint p){draw(r,p);}
        void drawRect(float x,float y,float r,float b,Paint p){draw(new RectF(x,y,r,b),p);}
        void drawArc(RectF r,float start,float extent,boolean center,Paint p){draw(new Arc2D.Float(r,-start,-extent,0),p);}
        void drawLine(float x,float y,float r,float b,Paint p){draw(new Line2D.Float(x,y,r,b),p);}
        void drawPath(Path path,Paint p){draw(path,p);}
    }
    static File dir;
    static BufferedImage render(ShanhaiView v,String name)throws Exception{
        Bitmap screen=Bitmap.createBitmap(1920,720,null);Canvas c=new Canvas(screen);
        v.onDraw(c);c.g.dispose();
        ImageIO.write(screen.b,"png",new File(dir,name+".png"));return screen.b;
    }
    static void diff(BufferedImage a,BufferedImage b,int x0,int y0,int x1,int y1,int min){
        int count=0;
        for(int y=0;y<720;y++)for(int x=0;x<1920;x++){
            if(a.getRGB(x,y)==b.getRGB(x,y))continue;
            if(x<x0||x>x1||y<y0||y>y1)throw new AssertionError("outside region "+x+","+y);
            count++;
        }
        if(count<min)throw new AssertionError("missing output");
    }
    static void lakeLoop(Context app,ShanhaiView.Art lake)throws Exception{
        if(lake.loop==null||ClusterTheme.from(2)!=ClusterTheme.LAKESIDE||
           ClusterTheme.from(1)!=ClusterTheme.PRAIRIE||ClusterTheme.from(-1)!=ClusterTheme.SHANHAI)
            throw new AssertionError("theme/asset unavailable");
        View host=new View(app);
        LakesideScene loop=new LakesideScene(host,Runnable::run,lake.loop);
        Canvas c=new Canvas(Bitmap.createBitmap(1920,720,null));
        Paint p=new Paint(2);
        SystemClock.now=0;
        int before=BitmapFactory.allocated;
        for(int step=0;step<225;step++){
            loop.draw(c,p,SystemClock.now);
            loop.draw(c,p,SystemClock.now);
            if(host.when!=(step+1L)*1000/24+(((step+1L)*1000%24>0)?1:0))throw new AssertionError("frame pacing");
            host.advance();
        }
        if(SystemClock.now!=9375||BitmapFactory.decoded!=225||BitmapFactory.allocated-before!=3)
            throw new AssertionError("loop/buffer limit");
        SystemClock.now=27790;
        loop.draw(c,p,SystemClock.now);
        if(host.when!=27792)throw new AssertionError("catch-up at "+host.when);
        loop.stop();
        if(host.scheduled!=null)throw new AssertionError("pending animation on exit");
        loop=new LakesideScene(host,Runnable::run,lake.loop);
        loop.reduced(true);SystemClock.now=0;
        for(int step=1;step<=12;step++){
            loop.draw(c,p,SystemClock.now);
            if(host.when!=(step*2000L+23)/24)throw new AssertionError("reduced timeline");
            host.advance();
        }
        if(SystemClock.now!=1000)throw new AssertionError("slow motion");
        loop.stop();
        ArrayDeque<Runnable> queue=new ArrayDeque<>();
        loop=new LakesideScene(host,queue::add,lake.loop);
        loop.draw(c,p,0);loop.draw(c,p,20);
        loop.stop();
        if(queue.size()!=1)throw new AssertionError("unbounded work");
        queue.remove().run();
        if(host.scheduled!=null)throw new AssertionError("late frame");
        c.g.dispose();
        System.out.println("PASS silent lake loop: all 225 frames, 9375ms, 3 reusable bitmap slots, cancel and skip");
    }
    public static void main(String[] args)throws Exception{
        dir=new File(args[0]);Context app=new Context();ShanhaiView.Art art=new ShanhaiView.Art(app);
        ClusterPlayback playback=new ClusterPlayback();int[] first={0};
        ShanhaiView v=new ShanhaiView(app,art,playback,Runnable::run,()->first[0]++);
        v.height=640;
        v.onDraw(new Canvas(Bitmap.createBitmap(1920,640,null)));
        if(first[0]!=0)throw new AssertionError("temporary layout triggered route");
        v.height=720;
        BufferedImage idle=render(v,"idle");
        if(first[0]!=1)throw new AssertionError("full-size surface did not start route");
        Bitmap cover=Bitmap.createBitmap(370,380,null);
        Graphics2D a=cover.b.createGraphics();
        a.setPaint(new GradientPaint(0,0,color(0xff72514e),360,350,color(0xffefbb88)));
        a.fillRect(0,0,370,380);a.setColor(color(0xffffedd0));a.fillOval(114,47,144,144);
        a.setColor(color(0xff8b4944));a.fillOval(-70,150,500,400);a.dispose();
        v.media("山海之间","06Life",cover);
        BufferedImage card=render(v,"card");
        diff(idle,card,1515,184,1886,566,60000);
        playback.track(231000,true);playback.progress(91000,0);playback.playing(true,0);
        BufferedImage music=render(v,"music");
        diff(card,music,506,212,1395,592,5000);
        playback.module(1,0);
        for(int n=1;n<=35;n++){
            SystemClock.now=n*32;playback.frame(SystemClock.now);
            if(n==14)diff(music,render(v,"rise"),506,212,1395,592,1000);
        }
        playback.speech(.66f,SystemClock.now);
        diff(music,render(v,"voice"),506,212,1395,592,16000);
        playback.reset();v.media("","",null);
        diff(idle,render(v,"clear"),0,0,0,0,0);
        if(first[0]!=1)throw new AssertionError("repeat first frame");
        v.awaitFrame(()->first[0]++);
        v.onDraw(new Canvas(Bitmap.createBitmap(1920,720,null)));
        if(first[0]!=2)throw new AssertionError("manual restore requires another frame");
        v.theme(new ShanhaiView.Art(app,ClusterTheme.PRAIRIE));
        SystemClock.now=0;
        render(v,"prairie-sleep");
        SystemClock.now=1950;render(v,"prairie-wake");
        SystemClock.now=4300;render(v,"prairie-ride");
        v.media("山海之间","06Life",cover);
        playback.track(240000,true);playback.progress(77000,4300);playback.playing(true,4300);
        for(int n=0;n<=26;n++)playback.prairie.frame(4300+n*40,false);
        SystemClock.now=5400;render(v,"prairie-music");
        playback.playing(false,5400);
        for(int n=0;n<=45;n++){
            SystemClock.now=5400+n*40;playback.prairie.frame(SystemClock.now,false);
            if(n==26)render(v,"prairie-headset");
        }
        SystemClock.now=7250;render(v,"prairie-pause");
        playback.prairie.guidance(com.sixcast.receiver.core.TurnGuidance.parse(
            com.sixcast.receiver.core.Proto.parse(new com.sixcast.receiver.core.Proto.Builder()
            .number(1,1).number(2,2).number(5,320).build())),7250);
        for(int n=0;n<=264;n++)playback.prairie.frame(7250+n*40,false);
        SystemClock.now=17850;render(v,"prairie-wait");
        playback.module(1,17850);
        for(int n=0;n<=15;n++)playback.prairie.frame(17850+n*40,true);
        SystemClock.now=18500;render(v,"prairie-voice");
        if(first[0]!=2)throw new AssertionError("theme change triggered new route");
        playback.reset();v.media("","",null);
        ShanhaiView.Art lake=new ShanhaiView.Art(app,ClusterTheme.LAKESIDE);
        lakeLoop(app,lake);
        v.theme(lake);
        BufferedImage still=render(v,"lakeside-first");
        v.advance();
        BufferedImage moving=render(v,"lakeside-motion");
        diff(still,moving,46,110,1874,577,5000);
        v.media("","",cover);
        diff(moving,render(v,"lakeside-cover"),1515,184,1886,566,60000);
        v.media("湖畔晚风","06Life",cover);
        playback.track(252000,true);playback.progress(108000,SystemClock.now);
        render(v,"lakeside-music");
        v.onWindowVisibilityChanged(4);
        if(v.scheduled!=null)throw new AssertionError("hidden frame");
        v.onWindowVisibilityChanged(0);render(v,"lakeside-resume");
        if(v.scheduled==null)throw new AssertionError("no resume");
        v.presented(false);
        if(v.scheduled!=null)throw new AssertionError("withdrawn frame");
        v.presented(true);render(v,"lakeside-return");
        v.quality(2);
        int decoded=BitmapFactory.decoded;
        render(v,"pressure-still");
        if(BitmapFactory.decoded!=decoded||v.when!=SystemClock.now+1000)throw new AssertionError("static fallback");
        v.quality(1);render(v,"pressure-reduced");
        if(v.when!=SystemClock.now+84)throw new AssertionError("reduced cadence");
        v.quality(0);
        v.theme(new ShanhaiView.Art(app,ClusterTheme.PRAIRIE));
        render(v,"prairie-resume");v.presented(false);
        if(v.scheduled!=null)throw new AssertionError("withdrawn prairie");
        v.presented(true);
        playback.reset();v.media("","",null);v.theme(art);
        if(v.scheduled!=null||first[0]!=2)throw new AssertionError("theme changed route");
        diff(idle,render(v,"back-to-lake"),0,0,0,0,0);
        System.out.println("PASS 1920x720 cluster rendering, cover bounds, animation bounds, first frame and reset");
    }
}
