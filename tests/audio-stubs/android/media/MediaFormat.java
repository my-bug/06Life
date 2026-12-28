package android.media;
import java.util.HashMap;
import java.nio.ByteBuffer;
public final class MediaFormat {
    public static final String KEY_SAMPLE_RATE="sample-rate",KEY_CHANNEL_COUNT="channel-count";
    private final HashMap<String,Object> fields=new HashMap<>();
    public static MediaFormat createAudioFormat(String mime,int rate,int channels){MediaFormat f=new MediaFormat();f.fields.put(KEY_SAMPLE_RATE,rate);f.fields.put(KEY_CHANNEL_COUNT,channels);return f;}
    public void setByteBuffer(String name,ByteBuffer value){fields.put(name,value);}
    public int getInteger(String name){return (Integer)fields.get(name);}
    public boolean containsKey(String name){return fields.containsKey(name);}
}
