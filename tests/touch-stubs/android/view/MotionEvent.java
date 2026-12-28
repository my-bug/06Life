package android.view;

public final class MotionEvent {
    public static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3;
    private final int action,index;
    private final int[] ids;
    private final long[] times;
    private final float[][] xs,ys;

    public MotionEvent(int action,int index,int[] ids,long[] times,float[][] xs,float[][] ys) {
        this.action=action;this.index=index;this.ids=ids;this.times=times;this.xs=xs;this.ys=ys;
    }

    public int getActionMasked(){return action;}
    public int getActionIndex(){return index;}
    public int getPointerCount(){return ids.length;}
    public int getPointerId(int i){return ids[i];}
    public int getHistorySize(){return times.length-1;}
    public long getEventTime(){return times[times.length-1];}
    public long getHistoricalEventTime(int h){return times[h];}
    public float getHistoricalX(int pointer,int h){return xs[h][pointer];}
    public float getHistoricalY(int pointer,int h){return ys[h][pointer];}
    public float getX(int i){return xs[xs.length-1][i];}
    public float getY(int i){return ys[ys.length-1][i];}
}
