/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.IdleHidReport;

final class IdleHidTest {
    static void run() {
        byte[] descriptor = IdleHidReport.descriptor();
        int pos=0, size=0, count=0, inputBits=0, reportId=0, page=0, collections=0;
        while(pos < descriptor.length) {
            int tag=descriptor[pos++] & 255, len=tag & 3;
            if(len==3) len=4;
            CoreTest.check(pos+len<=descriptor.length,"HID descriptor item is complete");
            int value=0;for(int i=0;i<len;i++)value|=(descriptor[pos++] & 255)<<(8*i);
            switch(tag & 252) {
                case 4:page=value;CoreTest.check(page==12,"consumer-control usage only");break;
                case 116:size=value;break;
                case 148:count=value;break;
                case 132:reportId=value;break;
                case 128:inputBits+=size*count;break;
                case 160:collections++;break;
                case 192:collections--;break;
                case 144:case 176:throw new AssertionError("no output or feature reports declared");
            }
        }
        CoreTest.check(collections==0 && inputBits==8 && reportId==1,"balanced one-byte input report");
        CoreTest.check(IdleHidReport.error(1,1,0)==0 && IdleHidReport.error(1,1,1)==0,"valid GET_REPORT accepted");
        CoreTest.check(IdleHidReport.error(1,0,0)==2,"unknown report rejected");
        CoreTest.check(IdleHidReport.error(2,1,0)==3 && IdleHidReport.error(3,1,0)==3,"undeclared report types rejected");
        CoreTest.check(IdleHidReport.error(1,1,-1)==4 && IdleHidReport.error(1,1,1024)==4,"invalid report size rejected");
        byte[] first=IdleHidReport.released();first[0]=1;
        CoreTest.check(IdleHidReport.released()[0]==0,"every reply starts with no active control");
        descriptor[0]=0;
        CoreTest.check(IdleHidReport.descriptor()[0]==5,"descriptor is not mutable shared state");
    }
}
