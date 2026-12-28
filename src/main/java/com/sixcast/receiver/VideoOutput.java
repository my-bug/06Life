/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.*;
import android.view.Surface;
import com.sixcast.receiver.core.VideoTiming;
import java.nio.*;
import java.util.concurrent.*;
/** Stable decoder Surface on API 22; the visible window may detach without resetting the codec. */
final class VideoOutput implements AutoCloseable {
    private final HandlerThread thread=new HandlerThread("06Life-display");
    private final Handler handler;
    private final Object targetLock=new Object();
    private final CountDownLatch released = new CountDownLatch(1);
    private EGLDisplay display;private EGLConfig config;private EGLContext context;
    private EGLSurface parking,window;private SurfaceTexture texture;private Surface decoder;
    private Surface requested, bound;
    private int program, tex, position, coordinates, matrix, sampler;
    private final int[] pixelWidth = new int[1], pixelHeight = new int[1];
    private final VideoTiming timing;
    private final boolean e01, paced;
    private boolean picture, closed, frameScheduled, sizingDirty;
    private long lastTextureStamp;
    private final Runnable paint = this::frame;
    private final float[] transform=new float[16];
    private final FloatBuffer vertices=ByteBuffer.allocateDirect(16*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private Exception error;private long lastWindowAttempt=-1000;
    VideoOutput(VideoTiming timing, boolean e01, boolean paced) throws Exception {
        this.timing = timing; this.e01 = e01; this.paced = paced;
        vertices.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        thread.start();handler=new Handler(thread.getLooper());CountDownLatch ready=new CountDownLatch(1);
        handler.post(()->{try{init();}catch(Exception failure){error=failure;}finally{ready.countDown();}});
        try{if(!ready.await(5,TimeUnit.SECONDS)){close();throw new IllegalStateException("显示初始化超时");}}catch(InterruptedException e){close();throw e;}
        if(error!=null){close();throw error;}
    }
    Surface decoderSurface(){return decoder;}
    private void init(){
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);int[] version=new int[2];
        if(!EGL14.eglInitialize(display,version,0,version,1))throw new IllegalStateException("无法初始化显示");
        EGLConfig[] configs=new EGLConfig[1];int[] count=new int[1];
        int[] attrs={EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_RENDERABLE_TYPE,4,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT|EGL14.EGL_PBUFFER_BIT,EGL14.EGL_NONE};
        if(!EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0)||count[0]==0)throw new IllegalStateException("没有可用显示配置");config=configs[0];
        context=EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
        parking=EGL14.eglCreatePbufferSurface(display,config,new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
        if(!EGL14.eglMakeCurrent(display,parking,parking,context))throw new IllegalStateException("无法绑定显示上下文");
        int[] textures=new int[1];GLES20.glGenTextures(1,textures,0);tex=textures[0];GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        int v=shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 p;attribute vec2 uv;uniform mat4 m;varying vec2 t;void main(){gl_Position=vec4(p,0.,1.);t=(m*vec4(uv,0.,1.)).xy;}");
        int f=shader(GLES20.GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float;uniform samplerExternalOES s;varying vec2 t;void main(){gl_FragColor=texture2D(s,t);}");
        program=GLES20.glCreateProgram();GLES20.glAttachShader(program,v);GLES20.glAttachShader(program,f);GLES20.glLinkProgram(program);GLES20.glDeleteShader(v);GLES20.glDeleteShader(f);
        int[] ok=new int[1];GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException("显示程序连接失败");
        position = GLES20.glGetAttribLocation(program, "p");
        coordinates = GLES20.glGetAttribLocation(program, "uv");
        matrix = GLES20.glGetUniformLocation(program, "m");
        sampler = GLES20.glGetUniformLocation(program, "s");
        texture = new SurfaceTexture(tex);
        texture.setOnFrameAvailableListener(t -> {
            if (closed) return;
            if (frameScheduled) { timing.merged(); return; }
            frameScheduled = true;
            handler.post(paint);
        }, handler);
        decoder = new Surface(texture);
    }
    private static int shader(int type,String code){int id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,code);GLES20.glCompileShader(id);int[] ok=new int[1];GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException("显示程序编译失败");return id;}
    void attach(Surface surface) {
        synchronized (targetLock) {
            requested = surface;
        }
        handler.removeCallbacks(applyWindow);
        handler.post(applyWindow);
    }

    private final Runnable applyWindow = () -> {
        if (closed) return;
        Surface target = target();
        if (bound != target) {
            dropWindow();
            lastWindowAttempt = -1000;
        }
        sizingDirty = true;
        if (picture && !frameScheduled) draw(false);
    };

    private Surface target() {
        synchronized (targetLock) { return requested; }
    }

    private void ensureWindow() {
        Surface target = target();
        if (bound != target) dropWindow();
        if (window != null || target == null || !target.isValid()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastWindowAttempt < 100) return;
        lastWindowAttempt = now;
        try {
            EGLSurface candidate = EGL14.eglCreateWindowSurface(display, config, target, new int[]{EGL14.EGL_NONE}, 0);
            if (candidate == EGL14.EGL_NO_SURFACE) return;
            window = candidate;
            bound = target;
            sizingDirty = true;
        } catch (RuntimeException ignored) { }
    }

    private void frame() {
        frameScheduled = false;
        if (closed) return;
        try {
            // Keep the context on the window while it is available. A detached window uses the pbuffer.
            if (!EGL14.eglMakeCurrent(display, window == null ? parking : window,
                    window == null ? parking : window, context)) dropWindow();
            texture.updateTexImage();
            long stamp = texture.getTimestamp();
            if (picture && stamp > 0 && stamp == lastTextureStamp) {
                if (sizingDirty) draw(false);
                return;
            }
            lastTextureStamp = stamp;
            texture.getTransformMatrix(transform);
            picture = true;
            timing.event(VideoTiming.Stage.TEXTURE, System.nanoTime());
            draw(true);
        } catch (RuntimeException ignored) { dropWindow(); }
    }

    private void draw(boolean fresh) {
        try {
            ensureWindow();
            if (window == null) return;
            if (!bound.isValid() || !EGL14.eglMakeCurrent(display, window, window, context)) {
                dropWindow();
                return;
            }
            if (sizingDirty) {
                if (!EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, pixelWidth, 0) ||
                        !EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, pixelHeight, 0)) {
                    dropWindow();
                    return;
                }
                // The system compositor still presents on VSync. Let this EGL producer queue promptly on E01.
                if (e01) EGL14.eglSwapInterval(display, 0);
                GLES20.glViewport(0, 0, pixelWidth[0], pixelHeight[0]);
                sizingDirty = false;
            }
            GLES20.glUseProgram(program);
            vertices.position(0);
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, vertices);
            vertices.position(2);
            GLES20.glVertexAttribPointer(coordinates, 2, GLES20.GL_FLOAT, false, 16, vertices);
            GLES20.glEnableVertexAttribArray(position);
            GLES20.glEnableVertexAttribArray(coordinates);
            GLES20.glUniformMatrix4fv(matrix, 1, false, transform, 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
            GLES20.glUniform1i(sampler, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            long before = System.nanoTime();
            if (paced) {
                long when = fresh ? Math.max(before, Math.min(lastTextureStamp, before + 16_666_667L)) : before;
                EGLExt.eglPresentationTimeANDROID(display, window, when);
            }
            if (!EGL14.eglSwapBuffers(display, window)) {
                dropWindow();
                return;
            }
            long now = System.nanoTime();
            timing.duration(VideoTiming.Stage.SWAP_TIME, now - before);
            if (fresh) timing.event(VideoTiming.Stage.SWAPPED, now);
        } catch (RuntimeException failure) { dropWindow(); }
    }

    private void dropWindow() {
        if (window == null || display == null) return;
        EGL14.eglMakeCurrent(display, parking, parking, context);
        EGL14.eglDestroySurface(display, window);
        bound = null;
        window = null;
    }

    @Override public void close() {
        handler.post(() -> {
            if (closed) return;
            closed = true;
            try {
                dropWindow();
                if (decoder != null) decoder.release();
                if (texture != null) {
                    texture.setOnFrameAvailableListener(null);
                    texture.release();
                }
                if (display != null) {
                    if (program != 0) GLES20.glDeleteProgram(program);
                    if (tex != 0) GLES20.glDeleteTextures(1, new int[]{tex}, 0);
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (parking != null) EGL14.eglDestroySurface(display, parking);
                    if (context != null) EGL14.eglDestroyContext(display, context);
                    EGL14.eglTerminate(display);
                }
            } finally {
                released.countDown();
                thread.quitSafely();
            }
        });
    }

    void awaitClosed() {
        try { released.await(300, TimeUnit.MILLISECONDS); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    }
}
