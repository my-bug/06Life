package android.content;

public final class Context {
    public static final String AUDIO_SERVICE="audio";
    private final Object audio;
    public Context(Object audio){this.audio=audio;}
    public Object getSystemService(String name){return audio;}
}
