package android.view;

public final class View {
    public int width=1920,height=720,unbufferedRequests;
    public int getWidth(){return width;}
    public int getHeight(){return height;}
    public void requestUnbufferedDispatch(MotionEvent event){unbufferedRequests++;}
}
