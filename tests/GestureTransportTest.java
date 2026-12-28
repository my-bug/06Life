/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class GestureTransportTest {
    public static void main(String[] args)throws Exception {run();}

    static void run()throws Exception {
        independentTouchWriter();
        boundedTouchBacklog();
        batchedMotionCadence();
    }

    private static void independentTouchWriter()throws Exception {
        try(Fixture f=new Fixture(0)) {
            // Block an unrelated control write while a complete rapid drag is generated.
            f.session.launch(1);
            CoreTest.await(f.gate.entered,"control write is delayed");
            int[] positions={650,600,470,560,410,350};
            f.touch(TouchGesture.DOWN,positions[0]);
            for(int i=1;i<positions.length-1;i++) {
                Thread.sleep(12);
                f.touch(TouchGesture.MOVE,positions[i]);
            }
            Thread.sleep(12);
            f.touch(TouchGesture.UP,positions[positions.length-1]);
            f.phone.sockets[5].setSoTimeout(350);
            List<Proto.Message> messages;
            try {
                messages=f.gesture();
            } catch(SocketTimeoutException blocked) {
                throw new AssertionError("Touches are blocked behind the unrelated control socket",blocked);
            }
            CoreTest.check(messages.size()==positions.length,"Every healthy MOVE is delivered, including a change of direction");
            for(int i=0;i<positions.length;i++) {
                int type=i==0?0:i==positions.length-1?1:2;
                CoreTest.check(messages.get(i).number(1,-1)==type && messages.get(i).number(3,-1)==positions[i],
                              "Touch sample "+i+" preserves trajectory and action");
            }
            f.gate.open.countDown();
            f.phone.until(0,0x1801e);
            CoreTest.check(f.session.active(),"Independent writers keep a live session");
        }
    }

    private static void boundedTouchBacklog()throws Exception {
        try(Fixture f=new Fixture(5)) {
            f.touch(TouchGesture.DOWN,680);
            CoreTest.await(f.gate.entered,"touch write is delayed");
            for(int i=1;i<=12;i++) {
                Thread.sleep(8);
                f.touch(TouchGesture.MOVE,680-i*20);
            }
            f.touch(TouchGesture.UP,420);
            Thread.sleep(65);
            f.gate.open.countDown();
            List<Proto.Message> messages=f.gesture();
            CoreTest.check(messages.size()>=5&&messages.size()<14,"Congestion preserves several recent MOVE samples without replaying the entire backlog");
            int previous=680;
            for(int i=1;i<messages.size()-1;i++) {
                int y=(int)messages.get(i).number(3,-1);
                CoreTest.check(messages.get(i).number(1,-1)==2&&y<previous,
                    "Only actual ordered positions from this gesture are replayed");
                previous=y;
            }
            CoreTest.check(previous==440&&messages.get(messages.size()-1).number(3,-1)==420,
                "Final MOVE and matching UP survive congestion");
            f.touch(TouchGesture.DOWN,100);
            f.touch(TouchGesture.UP,100);
            List<Proto.Message> next=f.gesture();
            CoreTest.check(next.size()==2&&next.get(0).number(3,-1)==100,
                "No old MOVE can cross the next gesture's DOWN");
        }
    }

    private static void batchedMotionCadence()throws Exception {
        try(Fixture f=new Fixture(1)) {
            TouchGesture gesture=new TouchGesture();
            long base=System.nanoTime()-40_000_000L;
            long[] sample={base};
            TouchGesture.Sink send=event->f.session.touch(event,1920,720,sample[0]);
            int[] ids={4};
            float[] xs={800},ys={650};
            gesture.event(0,0,ids,xs,ys,1,send);
            for(int i=1;i<=4;i++) {
                sample[0]=base+i*8_000_000L;
                ys[0]=650-i*30;
                gesture.event(2,0,ids,xs,ys,1,send);
            }
            sample[0]=base+40_000_000L;
            gesture.event(1,0,ids,xs,ys,1,send);
            CoreTest.check(f.gesture().size()==6,"A recent batch preserves four real MOVE samples and both edges");
            CoreTest.check(f.moveWrites.size()==4,"Every historical position was written locally");
            for(int i=1;i<4;i++)
                CoreTest.check(f.moveWrites.get(i)-f.moveWrites.get(i-1)>=6_000_000L,
                    "Batched points keep a bounded sample interval instead of one instantaneous velocity spike");
        }
    }

    private static final class Fixture implements AutoCloseable {
        final CoreTest.Phone phone;
        final Gate gate=new Gate();
        final CarLifeSession session;
        final List<Long> moveWrites=new CopyOnWriteArrayList<>();

        Fixture(int blockedChannel)throws Exception {
            phone=new CoreTest.Phone();
            CoreTest.Events events=new CoreTest.Events(1920,720) {
                @Override public void touchWritten(long queued,long writing,long written){moveWrites.add(written);}
            };
            AtomicInteger channel=new AtomicInteger();
            session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","touch-test",60,phone.ports),
                ()->channel.getAndIncrement()==blockedChannel?new GateSocket(gate):new Socket(),events);
            try {
                session.start();
                phone.accept();
                phone.until(0,0x18001);
                phone.command(0x10002,new Proto.Builder().number(1,1).build());
                phone.until(0,0x18007);
                phone.command(0x10008,new Proto.Builder().number(1,1920).number(2,720).number(3,60).build());
                CoreTest.await(events.sized,"touch projection initialized");
                phone.until(0,0x18009);
                phone.until(0,0x1801d);
                gate.enabled=true;
            }catch(Exception|AssertionError error){close();throw error;}
        }

        void touch(int action,int y){session.touch(action,800,y,1920,720);}

        List<Proto.Message> gesture()throws Exception {
            List<Proto.Message> messages=new ArrayList<>();
            for(int i=0;i<30;i++) {
                Wire.Frame frame=Wire.command(phone.sockets[5].getInputStream());
                CoreTest.check(frame.type==0x68001,"Touch packets stay on the touch channel");
                Proto.Message data=Proto.parse(frame.payload);
                messages.add(data);
                if(data.number(1,-1)==1)return messages;
            }
            throw new AssertionError("No terminal UP");
        }

        public void close(){gate.open.countDown();session.close();phone.close();}
    }

    private static final class Gate {
        volatile boolean enabled;
        final CountDownLatch entered=new CountDownLatch(1),open=new CountDownLatch(1);
        void await()throws IOException {
            if(!enabled)return;
            entered.countDown();
            try {
                if(!open.await(3,TimeUnit.SECONDS))throw new InterruptedIOException("Synthetic send blocked");
            }catch(InterruptedException error){Thread.currentThread().interrupt();throw new InterruptedIOException();}
        }
    }

    private static final class GateSocket extends Socket {
        private final Gate gate;
        private OutputStream output;
        GateSocket(Gate gate){this.gate=gate;}
        @Override public OutputStream getOutputStream()throws IOException {
            if(output!=null)return output;
            OutputStream real=super.getOutputStream();
            output=new OutputStream() {
                @Override public void write(int value)throws IOException {gate.await();real.write(value);}
                @Override public void write(byte[] bytes,int offset,int count)throws IOException {
                    gate.await();real.write(bytes,offset,count);
                }
                @Override public void flush()throws IOException {real.flush();}
            };
            return output;
        }
    }
}
