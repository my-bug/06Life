/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.*;
import android.os.*;
import com.ecarx.xui.adaptapi.diminteraction.*;
import com.sixcast.receiver.core.*;
public class RouteCardTest implements INaviTransListener, IBinder {
    int calls;
    NaviInfoModel last;
    public String getInterfaceDescriptor(){return INaviTransListener.class.getName();}
    public boolean isBinderAlive(){return true;}
    public void updateNavigationInfo(NaviInfoModel m){calls++;last=m;}
    static void check(boolean x){if(!x)throw new AssertionError();}
    static TurnGuidance turn(int distance)throws Exception{
        Proto.Message m=Proto.parse(new Proto.Builder().number(1,2).number(2,3).text(3,"测试路")
            .number(4,600).number(5,distance).bytes(6,new byte[0]).build());
        check(m.fieldIds().equals("[1, 2, 3, 4, 5, 6]"));
        return TurnGuidance.parse(m);
    }
    public static void main(String[] args)throws Exception{
        Context app=new Context();
        E01RouteCard card=new E01RouteCard(app,text->{if(text.contains("测试路"))throw new AssertionError();});
        RouteCardTest receiver=new RouteCardTest();
        card.show(turn(400));
        ServiceConnection stale=app.current;
        card.show(null);
        stale.onServiceConnected(null,receiver);
        check(receiver.calls==0&&app.current==null);
        card.show(turn(300));app.current.onServiceConnected(null,receiver);
        check(receiver.calls==1&&receiver.last.state==1&&receiver.last.icon==103&&receiver.last.meters==300
            &&receiver.last.lanes==0&&receiver.last.text.equals("测试路"));
        card.show(turn(300));card.show(turn(260));card.show(turn(240));
        check(receiver.calls==1); Handler.advance(510);
        check(receiver.calls==2&&receiver.last.meters==240);
        card.show(null);
        check(receiver.calls==3&&receiver.last.state==0&&app.current==null);
        card.show(turn(230));app.current.onServiceConnected(null,receiver);
        app.current.onServiceDisconnected(null);card.show(null);Handler.advance(2100);
        check(receiver.calls==4&&app.current==null);
        card.show(turn(200));app.current.onServiceConnected(null,receiver);
        Handler.advance(30001);
        check(receiver.calls==5&&receiver.last.state==1&&receiver.last.meters==200);
        Handler.advance(149999);
        check(receiver.calls==5&&receiver.last.meters==200&&app.current!=null);
        Handler.advance(24L*60*60*1000);
        check(receiver.calls==5&&receiver.last.state==1&&receiver.last.meters==200&&app.current!=null);
        card.show(null);
        check(receiver.calls==6&&receiver.last.state==0&&app.current==null);
        card.hold(true,false);card.show(turn(150));check(app.current==null);
        card.hold(false,true);app.current.onServiceConnected(null,receiver);
        check(receiver.calls==7&&receiver.last.meters==150);
        card.hold(true,false);card.show(turn(100));check(receiver.calls==7);
        card.hold(false,true);check(receiver.calls==8&&receiver.last.meters==100);
        card.show(null);check(receiver.calls==9&&receiver.last.state==1&&receiver.last.icon==0);
        card.show(null);check(receiver.calls==9&&app.current!=null);
        card.show(turn(50));check(receiver.calls==10&&receiver.last.meters==50);
        card.discardTurn();
        card.hold(true,false);check(card.clearOwned()&&receiver.last.state==0);
        card.show(null);card.hold(false,false);
        card.hold(true,false);
        card.show(turn(70));card.hold(false,true);app.current.onServiceConnected(null,receiver);
        int parked=receiver.calls;
        Handler.advance(30001);
        check(receiver.calls==parked&&receiver.last.meters==70);
        card.show(turn(70));card.show(turn(70));
        check(receiver.calls==parked+1);
        Handler.advance(180001);
        check(receiver.calls==parked+1&&receiver.last.state==1&&receiver.last.meters==70);
        Handler.advance(24L*60*60*1000);
        check(receiver.calls==parked+1&&receiver.last.icon==103&&receiver.last.meters==70);
        card.hold(true,false);
        Handler.advance(24L*60*60*1000);
        card.hold(false,true);
        check(receiver.calls==parked+2&&receiver.last.meters==70);
        card.show(turn(45));Handler.advance(510);
        check(receiver.calls==parked+3&&receiver.last.meters==45);
        card.show(null);
        check(receiver.calls==parked+4&&receiver.last.state==1&&receiver.last.icon==0);
        card.hold(true,false);check(card.clearOwned()&&receiver.last.state==0);
        card.hold(false,false);
        java.util.List<byte[]> fields=new java.util.ArrayList<>();
        card.select(fields::add);
        card.show(turn(375));check(fields.isEmpty()&&app.current==null);
        card.hold(false,true);
        check(fields.size()==6&&fields.get(0)[1]==3&&fields.get(1)[1]==1);
        check(java.util.Arrays.equals(fields.get(2),new byte[]{11,14,(byte)166}));
        check(fields.get(3)[0]==15&&fields.get(4)[1]==3&&fields.get(5)[2]==17);
        check(new String(fields.get(5),3,6,"UTF-16LE").equals("测试路"));
        fields.clear();card.show(turn(1500));Handler.advance(500);
        check(fields.size()==3&&fields.get(0)[1]==0&&fields.get(1)[2]==15&&app.current==null);
        fields.clear();Handler.advance(86400000);check(fields.isEmpty());
        card.show(null);check(fields.size()==5&&fields.get(0)[1]==0);
        for(byte[] part:fields)check(part[0]!=6&&part[0]!=15);
        fields.clear();card.show(null);check(fields.isEmpty());
        card.hold(true,false);card.show(turn(15));check(fields.isEmpty());
        card.hold(false,true);check(fields.size()==6);
        card.hold(true,false);card.clearOwned();card.hold(false,false);
        card.select(null);card.show(turn(400));check(app.current!=null&&fields.size()==6);
        card.shutdown();
        System.out.println("PASS E01 route publication, field IDs, stale bind, coalescing, empty lanes, disconnect, 24h silence, projection restore and explicit cleanup");
    }
}
