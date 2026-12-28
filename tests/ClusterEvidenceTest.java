/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.ClusterEvidence;
import static com.sixcast.receiver.core.ClusterEvidence.Result.*;
import java.text.SimpleDateFormat;
import java.util.Locale;

final class ClusterEvidenceTest {
    static final long now=1782199210000L;
    static final String off="6c,07,01,00",on="6c,07,01,01",map="5d,07,4a,01",
        close="5d,07,4a,02",stop="6b,07,06,00",start="6b,07,06,01",end="6b,07,0f,01";
    static String row(long at,String code){
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS",Locale.US).format(at)+" "+code+"\n";
    }
    static void expect(ClusterEvidence.Result expected,boolean nav,boolean album,String... codes){
        String rows="";
        for(String code:codes)rows+=row(now-100,code);
        check(expected,rows+"!",nav,album);
    }
    static void check(ClusterEvidence.Result expected,String rows,boolean nav,boolean album){
        CoreTest.check(ClusterEvidence.inspect(rows,now-4000,now-700,now,nav,album)==expected,"E01 exit verification "+expected);
    }
    static void run(){
        check(UNAVAILABLE,null,true,false);check(UNAVAILABLE,row(now-100,off),true,false);
        check(UNAVAILABLE,"bad row\n!",true,false);
        check(NONE,row(now-5000,off)+"!",true,false);
        check(NONE,row(now-3000,off)+"!",true,false);
        expect(NONE,true,true);expect(SENT,false,false,map);
        expect(MODE_OFF,false,false,map,off);
        expect(MODE,true,false,off);expect(BOTH,true,false,off,stop);
        expect(NONE,true,false,off,on);expect(SENT,true,false,off,map);
        expect(CLOSED,true,true,off,close,stop);
        expect(NONE,false,true,stop,end);expect(NONE,false,true,"L",end);
        expect(BOTH,false,true,"L",stop,end);expect(MODE,false,true,"L",stop,end,start);
        expect(NONE,false,true,"L",stop,end,on);
    }
}
