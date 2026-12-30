package android.content;
public interface ComponentCallbacks2 {
    int TRIM_MEMORY_RUNNING_LOW=10,TRIM_MEMORY_RUNNING_CRITICAL=15,TRIM_MEMORY_UI_HIDDEN=20;
    void onTrimMemory(int level);
    void onLowMemory();
    void onConfigurationChanged(android.content.res.Configuration configuration);
}
