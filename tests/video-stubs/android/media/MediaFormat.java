package android.media;

import java.nio.ByteBuffer;
import java.util.HashMap;

public final class MediaFormat {
    public static final String KEY_WIDTH = "width", KEY_HEIGHT = "height";
    public static final String KEY_MAX_INPUT_SIZE = "max-input-size", KEY_FRAME_RATE = "frame-rate";
    private final HashMap<String,Integer> ints = new HashMap<>();

    public static MediaFormat createVideoFormat(String codec, int width, int height) {
        MediaFormat value = new MediaFormat();
        value.setInteger(KEY_WIDTH, width);
        value.setInteger(KEY_HEIGHT, height);
        return value;
    }
    public void setInteger(String key, int value) { ints.put(key, value); }
    public boolean containsKey(String key) { return ints.containsKey(key); }
    public int getInteger(String key) { return ints.get(key); }
    public void setByteBuffer(String key, ByteBuffer value) { }
}
