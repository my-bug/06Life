/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.graphics.*;
import com.sixcast.receiver.core.ClusterPlayback;
import com.sixcast.receiver.core.PrairieMotion;
import com.sixcast.receiver.core.PrairieMotion.Action;

/** 2048 x 768 artwork. The OEM compositor owns all readings and the turn panel. */
final class PrairieScene {
    private final Bitmap field,sheet;
    private final Rect src=new Rect();
    private final RectF box=new RectF();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Shader shadow=new RadialGradient(0,0,1,0xff0f161d,0x000f161d,Shader.TileMode.CLAMP);
    private final Shader edges=new LinearGradient(0,0,0,768,
        new int[]{0xb8020e1a,0x66020e1a,0,0,0x57072223,0xbb051722},
        new float[]{0,.16f,.31f,.68f,.82f,1},Shader.TileMode.CLAMP);
    private static final int CALM=0,SLEEP=1,BLINK=2,SMILE=3,LAUGH=4,WINK=5,
        GLANCE=6,PUZZLED=7,TALK=8,YAWN=9;
    private float nod,lean,arm;
    private int left,right;
    PrairieScene(Bitmap field,Bitmap sheet){
        this.field=field;this.sheet=sheet;
        paint.setStrokeCap(Paint.Cap.ROUND);
    }
    private static float sin(double x){return (float)Math.sin(x);}
    private static float fade(float x){
        x=Math.min(1,Math.max(0,x));
        return x*x*(3-2*x);
    }
    private void band(Canvas c,Paint landscape,int top,int bottom,float offset){
        // Mirror consecutive tiles so the edges meet even at a non-periodic horizon.
        float x=-(offset%4096);
        src.set(0,top,2048,bottom);
        box.set(0,top,2048,bottom);
        for(int i=0;x<2048;i++,x+=2048){
            if(x<=-2048)continue;
            c.save();
            if((i&1)==0)c.translate(x,0);
            else{c.translate(x+2048,0);c.scale(-1,1);}
            c.drawBitmap(field,src,box,landscape);
            c.restore();
        }
    }
    private void shade(Canvas c,float x,float y,float w,float h,int alpha){
        c.save();c.translate(x,y);c.scale(w,h);
        paint.setShader(shadow);paint.setColor(alpha<<24|0xffffff);
        c.drawRect(-1,-1,1,1,paint);
        paint.setShader(null);c.restore();
    }
    private void cel(Canvas c,int x,int y,int w,int h,float dx,float dy){
        src.set(x,y,x+w,y+h);box.set(dx,dy,dx+w,dy+h);
        c.drawBitmap(sheet,src,box,paint);
    }
    private void wheel(Canvas c,float x,float y,float size,float d){
        c.save();c.translate(x,y);c.scale(.5f*size,size);c.rotate(d*408%360);
        paint.setColor(0xff34291f);c.drawCircle(0,0,18,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3);paint.setColor(0xffd9bd8b);
        for(int i=0;i<6;i++){c.drawLine(0,3,0,17,paint);c.rotate(60);}
        paint.setStyle(Paint.Style.FILL);paint.setColor(0xfff9e2ac);c.drawCircle(0,0,4,paint);c.restore();
    }
    private void expressions(PrairieMotion state,float t,float level){
        float a=state.seconds();
        arm=-54;lean=0;nod=0;
        left=t%4.83f<.13f?BLINK:CALM;
        right=(t+1.13f)%5.41f<.15f?BLINK:CALM;
        switch(state.action()){
            case WAKE:
                left=a<.8f?SLEEP:a<1.24f?TALK:a<1.7f?GLANCE:a<2.34f?WINK:SMILE;
                right=a<1.23f?SLEEP:a<1.58f?TALK:a<2.37f?GLANCE:a<3.04f?LAUGH:SMILE;
                lean=-9*(1-fade(a));
                arm+=fade((a-1.25f)*2)*fade((3.7f-a)*2)*(56+26*sin(a*11));
                break;
            case RIDE:
                float q=a%13;
                if(q>5&&q<6.2f)left=GLANCE;
                if(q>5.5f&&q<6.5f)right=GLANCE;
                if(q>6.2f&&q<7)left=WINK;
                if(q>6.5f&&q<7.4f)right=SMILE;
                break;
            case MUSIC:
                nod=sin(t*10.8f)*(.65f+.75f*state.intensity());
                if(left==CALM)left=a%6<1.15f?LAUGH:SMILE;
                if(right==CALM&&a%6>2)right=a%6>5.35f?LAUGH:SMILE;
                break;
            case PAUSE:
                left=a<.46f?TALK:a<1.97f?GLANCE:SMILE;
                right=a<.55f?CALM:a<1.52f?GLANCE:WINK;
                lean=4*fade(a*2);
                break;
            case WAIT:
                if(!state.longWait()){
                    if(a>1.4f&&a<2.6f)left=GLANCE;
                    if(a>2&&a<3.3f)right=GLANCE;
                }else{
                    float idle=(a>=5?a-5:a)%15;
                    if(idle<1.33f){left=YAWN;lean=-7*sin(idle*2.35);right=PUZZLED;}
                    else if(idle<2)left=BLINK;
                    else if(idle<4.1f){left=GLANCE;right=GLANCE;}
                    else if(idle<5.2f){left=SMILE;right=LAUGH;}
                    else if(idle>9&&idle<10.4f){right=YAWN;left=GLANCE;}
                }
                break;
            case VOICE:
                left=sin(a*13)>0?TALK:SMILE;right=a%3<.17f?BLINK:GLANCE;
                lean=3;arm+=state.microphone()*(54+4*sin(t*6+level));
                break;
        }
    }
    private void head(Canvas c,int face,float x,float y,float angle){
        c.save();c.translate(x,y);c.rotate(angle);
        cel(c,face%5*204,face/5*200,200,200,-100,-180);
        c.restore();
    }
    private void passengers(Canvas c,PrairieMotion state,float t,float level){
        expressions(state,t,level);
        float hat=state.headphones(),mic=state.microphone();
        float y=415+sin(t*3)+3*nod,angle=-2+lean+6*nod+1.5f*sin(t*2);
        float other=state.action()==Action.MUSIC?sin(t*10.8f-.73f)*(.65f+.75f*state.intensity()):0;
        float lift=sin(hat*Math.PI);
        if(mic==0)arm+=lift*60;
        paint.setColor(Color.WHITE);
        head(c,right+10,1070,410+sin(t*3-.7)+other*3,2+6*other-lean-7*mic+2*sin(t*2.6));
        // The far ear cup passes behind the bonnet while the near cup stays in her hand.
        if(hat>0&&hat<.94f){
            c.save();c.translate(897-(1-hat)*69,y-24*lift);c.rotate(angle-8*(1-hat));
            paint.setColor((int)(hat*255)<<24|0xffffff);
            cel(c,660,802,100,136,0,-150);
            c.restore();paint.setColor(Color.WHITE);
        }
        head(c,left,897,y,angle);
        if(hat>0){
            c.save();c.translate(897-(1-hat)*69,y-24*lift);c.rotate(angle-8*(1-hat));
            paint.setColor((int)(hat*255)<<24|0xffffff);
            cel(c,560,802,hat<.94f?100:200,136,-100,-150);
            c.restore();
            if(hat>.95f)for(int i=0;i<4;i++){
                float p=(t*.65f+i*.27f)%1;
                paint.setColor((int)(230*sin(p*Math.PI))<<24|0xffffff);
                cel(c,880,802,41,49,(i%2==0?736:1170)+21*sin(p*5+i),360-131*p);
            }
        }
        paint.setColor(Color.WHITE);
        c.save();c.translate(858,431);c.rotate(arm);
        cel(c,464,802,84,90,-60,-51);
        c.translate(-33,-21);c.rotate(-arm);
        if(lift>.05f&&mic==0){
            float x=lift*(-8-65*(1-hat)),dy=-lift*48;
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(21);
            paint.setColor(0xffffbf40);c.drawLine(0,0,x,dy,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xffffd465);c.drawCircle(x,dy,13,paint);
            paint.setColor(Color.WHITE);
        }
        if(mic>0){
            c.scale(mic,mic);c.rotate(4*sin(t*10)+level*4);
            cel(c,764,802,107,118,-62,-83);
        }
        c.restore();
    }
    void draw(Canvas c,ClusterPlayback clock,long now,Paint landscape){
        PrairieMotion s=clock.prairie;
        s.frame(now,clock.active(now));
        float t=(now%3600000)/1000f,d=s.distance(),speed=s.speed();
        band(c,landscape,0,410,d*22);
        band(c,landscape,410,518,d*171);
        band(c,landscape,518,624,d*279);
        band(c,landscape,624,768,d*403);
        paint.setShader(edges);paint.setColor(Color.WHITE);c.drawRect(0,0,2048,768,paint);
        paint.setShader(null);
        shade(c,1812,417,352,303,202);
        shade(c,256,380,352,281,135);
        c.save();c.translate(28*sin(d*.6)+12*sin(d*1.2),0);
        shade(c,1011,567,262,24,224);
        shade(c,1188,576,63,11,216);
        shade(c,978,582,83,10,227);
        c.translate(0,speed*(1.8f*sin(d*10)+.8f*sin(d*15)));
        paint.setColor(Color.WHITE);cel(c,0,802,456,196,784,396);
        wheel(c,838,531,1,d);wheel(c,974,545,1.13f,d);
        passengers(c,s,t,clock.level());
        c.restore();
    }
}
