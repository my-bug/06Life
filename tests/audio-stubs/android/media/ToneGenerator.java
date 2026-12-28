package android.media;
public final class ToneGenerator {
    public static final int TONE_PROP_BEEP=1;
    public static int started,stopped,released,stream;
    public ToneGenerator(int stream,int volume){ToneGenerator.stream=stream;}
    public boolean startTone(int tone,int duration){started++;return true;}
    public void stopTone(){stopped++;}
    public void release(){released++;}
}
