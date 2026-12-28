/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
import java.io.IOException;
/** Phone-side geometry, not the negotiated projection geometry. */
public final class SourceDisplayState {
    public final int width,height,rotation,barWidth,projection;
    private SourceDisplayState(int w,int h,int rotation,int bar,int projection){width=w;height=h;this.rotation=rotation;barWidth=bar;this.projection=projection;}
    public static SourceDisplayState parse(Proto.Message message)throws IOException {
        long w=message.number(1,-1),h=message.number(2,-1),rotation=message.number(3,-1),bar=message.number(4,0),projection=message.number(5,-1);
        if(w<1||w>8192||h<1||h>8192||rotation<0||rotation>360||bar<0||bar>8192||projection< -1||projection>1)throw new IOException("无效手机窗口状态");
        return new SourceDisplayState((int)w,(int)h,(int)rotation,(int)bar,(int)projection);
    }
    public String summary(){return width+"×"+height+" rotate="+rotation+" projection="+projection;}
}
