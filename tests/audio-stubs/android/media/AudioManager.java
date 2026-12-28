package android.media;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class AudioManager {
    public static final int STREAM_MUSIC=3,AUDIOFOCUS_GAIN=1,AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK=3;
    public static final int AUDIOFOCUS_LOSS=-1,AUDIOFOCUS_REQUEST_GRANTED=1;
    public interface OnAudioFocusChangeListener {void onAudioFocusChange(int change);}
    public final Map<OnAudioFocusChangeListener,Integer> owners=new ConcurrentHashMap<>();
    public volatile int mediaRequests,mediaReleases,denials,overlapRequests;

    public int requestAudioFocus(OnAudioFocusChangeListener listener,int stream,int gain) {
        if(stream==STREAM_MUSIC) {
            mediaRequests++;
            if(!owners.isEmpty()&&!owners.containsKey(listener))overlapRequests++;
            if(denials>0){denials--;return 0;}
        }
        owners.put(listener,stream);
        return AUDIOFOCUS_REQUEST_GRANTED;
    }

    public int abandonAudioFocus(OnAudioFocusChangeListener listener) {
        if(Integer.valueOf(STREAM_MUSIC).equals(owners.remove(listener)))mediaReleases++;
        return AUDIOFOCUS_REQUEST_GRANTED;
    }
}
