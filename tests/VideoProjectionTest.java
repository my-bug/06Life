/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.net.Socket;

final class VideoProjectionTest {
    static void run() throws Exception {
        fullscreen();
        frameRates();
    }

    private static void fullscreen() {
        int[] wide=ProjectionLayout.fit(1920,720,1920,720);
        CoreTest.check(wide[0]==1920&&wide[1]==720,"E01 uses every display pixel with the fixed size");
        int[] tablet=ProjectionLayout.fit(2200,1440,1920,720);
        CoreTest.check(tablet[0]==2200&&tablet[1]==825,"landscape tablet fits the entire wide picture");
        int[] portrait=ProjectionLayout.fit(1080,1920,1920,720);
        CoreTest.check(portrait[0]==1080&&portrait[1]==405,"rotation fits the entire wide picture");
        int[] standard=ProjectionLayout.fit(1280,720,1920,1080);
        CoreTest.check(standard[0]==1280&&standard[1]==720,"matching source and screen ratios fill the window");
        int[] fallback=ProjectionLayout.fit(1920,720,1920,1080);
        CoreTest.check(fallback[0]==1280&&fallback[1]==720,"phone-enforced 16:9 fits inside a wide screen");
        CoreTest.check(TouchMap.coordinate(0,2200,1920)==0&&TouchMap.coordinate(2199,2200,1920)==1919
            &&TouchMap.coordinate(824,825,720)==719,"tablet touches map to the last pixel of the wide viewport");
    }

    private static void frameRates() throws Exception {
        CoreTest.check(VideoFrameRate.saved(null)==VideoFrameRate.STANDARD,"upgrades and new installs preserve 30 fps default");
        CoreTest.check(VideoFrameRate.saved("60")==VideoFrameRate.HIGH,"saved 60 fps is restored");
        CoreTest.check(VideoFrameRate.saved("30")==VideoFrameRate.STANDARD,"saved standard rate is restored");
        CoreTest.check(VideoFrameRate.saved("120")==VideoFrameRate.STANDARD&&VideoFrameRate.saved("")==VideoFrameRate.STANDARD,
            "invalid stored rate falls back to standard");
        CoreTest.check(VideoFrameRate.intervalUs(30)==33333&&VideoFrameRate.intervalUs(60)==16666,
            "nominal intervals follow the negotiated frame rate");
        CoreTest.check(VideoFrameRate.intervalUs(0)==33333&&VideoFrameRate.intervalUs(24)==41666,
            "interval fallback cannot divide by zero and supports phone rate reductions");
        negotiate(VideoFrameRate.STANDARD,1920,720,30);
        negotiate(VideoFrameRate.HIGH,1920,720,60);
        negotiate(VideoFrameRate.HIGH,1280,720,30);
        for(long reported:new long[]{0,-1,61,24,0x10000003cL})
            negotiate(VideoFrameRate.HIGH,1280,720,reported);
        CoreTest.rejects(()->new CarLifeSession.Config("127.0.0.1","invalid-rate",0),"zero fps cannot reach the wire");
        CoreTest.rejects(()->new CarLifeSession.Config("127.0.0.1","invalid-rate",61),"unsupported rate cannot reach the wire");
    }

    private static void negotiate(VideoFrameRate rate,int actualWidth,int actualHeight,long reportedFps) throws Exception {
        try (CoreTest.Phone phone = new CoreTest.Phone()) {
            CoreTest.Events events = new CoreTest.Events(actualWidth,actualHeight);
            CarLifeSession session = new CarLifeSession(new CarLifeSession.Config("127.0.0.1","video-test",rate.fps,phone.ports),Socket::new,events);
            try {
                session.start();phone.accept();phone.until(0,0x18001);
                phone.command(0x10002,new Proto.Builder().number(1,1).build());
                Proto.Message init = Proto.parse(phone.until(0,0x18007).payload);
                CoreTest.check(init.number(1,0)==1920 && init.number(2,0)==720
                        && init.number(3,0)==rate.fps, "fixed resolution and selected rate reach video encoder negotiation");
                phone.command(0x10008,new Proto.Builder().number(1,actualWidth).number(2,actualHeight).number(3,reportedFps).build());
                CoreTest.await(events.sized,"negotiated dimensions are delivered including phone downgrade");
                phone.until(0,0x18009);
                int expectedFps=reportedFps>=1&&reportedFps<=60?(int)reportedFps:rate.fps;
                CoreTest.check(events.videoFps==expectedFps,"phone rate or safe fallback reaches decoder configuration");
                CoreTest.check(events.logs.toString().contains("请求画面参数：1920 × 720 · "+rate.fps+" fps"),"diagnostics distinguish the requested rate");
                if(reportedFps>=1&&reportedFps<=60)
                    CoreTest.check(events.logs.toString().contains(reportedFps+" fps（协商值，非实测帧率）"),"phone-declared frame rate is not reported as measured output");
                else CoreTest.check(events.logs.toString().contains("手机未提供有效帧率"),"missing or invalid rate is not presented as phone confirmation");
                session.touch(0,200,100,400,200);
                Proto.Message touch = Proto.parse(phone.until(5,0x68001).payload);
                CoreTest.check(touch.number(2,0)==actualWidth/2 && touch.number(3,0)==actualHeight/2,
                        "touch uses phone-accepted resolution rather than the fixed request");
                CoreTest.check(session.active(),"phone-reported geometry keeps a working session");
            } finally { session.close(); }
        }
    }
}
