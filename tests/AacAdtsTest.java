/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.util.*;
final class AacAdtsTest {
    static byte[] frame(int rateIndex,int channels,byte[] data){
        int length=data.length+7;byte[] out=new byte[length];
        out[0]=(byte)255;out[1]=(byte)241;out[2]=(byte)(0x40|(rateIndex<<2)|(channels>>2));
        out[3]=(byte)(((channels&3)<<6)|(length>>11));out[4]=(byte)(length>>3);out[5]=(byte)(((length&7)<<5)|31);out[6]=(byte)252;
        System.arraycopy(data,0,out,7,data.length);return out;
    }
    static void run()throws Exception{
        AacAdts parser=new AacAdts();byte[] unit=frame(4,2,new byte[]{2,4,6});
        CoreTest.check(parser.accept(Arrays.copyOf(unit,3)).isEmpty(),"AAC header can span two packets");
        CoreTest.check(parser.accept(Arrays.copyOfRange(unit,3,8)).isEmpty(),"AAC body can span packets");
        java.util.List<AacAdts.Frame> frames=parser.accept(Arrays.copyOfRange(unit,8,unit.length));
        CoreTest.check(frames.size()==1&&frames.get(0).rate==44100&&frames.get(0).channels==2,"ADTS sample rate and channels parsed");
        CoreTest.check(Arrays.equals(frames.get(0).data,new byte[]{2,4,6})&&Arrays.equals(frames.get(0).config(),new byte[]{0x12,0x10}),"ADTS stripped, AAC LC ASC generated");
        byte[] both=new byte[2*unit.length];System.arraycopy(unit,0,both,0,unit.length);System.arraycopy(unit,0,both,unit.length,unit.length);
        CoreTest.check(parser.accept(both).size()==2,"multiple access units in one media packet");
        parser.reset();CoreTest.rejects(()->parser.accept(new byte[12]),"invalid ADTS fails safely");
        parser.reset();CoreTest.check(parser.accept(frame(3,1,new byte[]{5})).get(0).rate==48000,"next format accepted after reset");
    }
}
