package android.media;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
public final class MediaCodec {
    public static final int INFO_TRY_AGAIN_LATER=-1,INFO_OUTPUT_FORMAT_CHANGED=-2,BUFFER_FLAG_CODEC_CONFIG=2;
    public static final List<MediaCodec> codecs=new CopyOnWriteArrayList<>();
    public volatile boolean released;public volatile byte[] lastInput;
    private final ByteBuffer input=ByteBuffer.allocate(8192);
    private final ArrayDeque<byte[]> outputs=new ArrayDeque<>();
    private byte[] current;private MediaFormat format;private boolean formatPending;
    public static MediaCodec createDecoderByType(String mime){if(!"audio/mp4a-latm".equals(mime))throw new AssertionError(mime);MediaCodec c=new MediaCodec();codecs.add(c);return c;}
    public void configure(MediaFormat f,Object surface,Object crypto,int flags){format=f;}
    public void start(){formatPending=true;}
    public int dequeueInputBuffer(long timeout){return 0;}
    public ByteBuffer getInputBuffer(int index){return input;}
    public void queueInputBuffer(int index,int offset,int size,long stamp,int flags){ByteBuffer b=input.duplicate();b.position(offset);lastInput=new byte[size];b.get(lastInput);outputs.add(new byte[]{0,100,0,-100});}
    public int dequeueOutputBuffer(BufferInfo info,long timeout){if(formatPending){formatPending=false;return INFO_OUTPUT_FORMAT_CHANGED;}current=outputs.poll();if(current==null)return INFO_TRY_AGAIN_LATER;info.offset=0;info.size=current.length;info.flags=0;return 0;}
    public ByteBuffer getOutputBuffer(int slot){return ByteBuffer.wrap(current);}
    public MediaFormat getOutputFormat(){return format;}
    public void releaseOutputBuffer(int slot,boolean render){current=null;}
    public void stop(){outputs.clear();}
    public void release(){released=true;}
    public static final class BufferInfo{public int offset,size,flags;}
}
