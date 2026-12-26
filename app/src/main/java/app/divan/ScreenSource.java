package app.divan;

import android.content.Context;
import android.hardware.display.*;
import android.media.projection.MediaProjection;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import org.webrtc.*;

/** Снимает экран в VideoSource. Поворот меняет размер на лету: второй раз создать экран Android 14 не даёт. */
final class ScreenSource implements DisplayManager.DisplayListener {
    private static final int LONG_SIDE = 1280, FPS = 30;
    private final DisplayManager dm; private final Display display; private final SurfaceTextureHelper helper; private final Surface surface;
    private final Handler h; private final CapturerObserver out; private VirtualDisplay vd; private int w, hh; private long last, lastReal; private boolean dead;

    ScreenSource(Context c, MediaProjection mp, EglBase egl, CapturerObserver out) {
        this.out = out; dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE); display = dm.getDisplay(Display.DEFAULT_DISPLAY);
        helper = SurfaceTextureHelper.create("screen", egl.getEglBaseContext()); h = helper.getHandler();
        measure(); helper.setTextureSize(w, hh); surface = new Surface(helper.getSurfaceTexture());
        out.onCapturerStarted(true);
        helper.startListening(f -> {
            lastReal = SystemClock.elapsedRealtime();
            long t = f.getTimestampNs(); if (t - last < 900_000_000L / FPS && t > last) return;
            last = t; out.onFrameCaptured(f);
        });
        vd = mp.createVirtualDisplay("Divan", w, hh, 320, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, h);
        dm.registerDisplayListener(this, h); h.postDelayed(this::keepAlive, 2000);
    }
    private boolean measure() {
        DisplayMetrics m = new DisplayMetrics(); display.getRealMetrics(m);
        float k = Math.min(1f, (float) LONG_SIDE / Math.max(m.widthPixels, m.heightPixels));
        int a = Math.round(m.widthPixels * k / 16) * 16, b = Math.round(m.heightPixels * k / 16) * 16;
        boolean changed = a != w || b != hh; w = a; hh = b; return changed;
    }
    /** Неподвижный экран не даёт новых кадров, а новому зрителю нужен хотя бы один. */
    private void keepAlive() { if (dead) return; if (SystemClock.elapsedRealtime() - lastReal > 1500) redraw(); h.postDelayed(this::keepAlive, 2000); }
    private void redraw() { if (!dead && vd != null) { vd.setSurface(null); vd.setSurface(surface); } }
    void poke() { h.post(this::redraw); }
    @Override public void onDisplayChanged(int id) { if (!dead && id == Display.DEFAULT_DISPLAY && measure()) { helper.setTextureSize(w, hh); vd.resize(w, hh, 320); } }
    @Override public void onDisplayAdded(int id) { }
    @Override public void onDisplayRemoved(int id) { }
    void stop() {
        dm.unregisterDisplayListener(this); helper.stopListening();
        ThreadUtils.invokeAtFrontUninterruptibly(h, () -> { dead = true; if (vd != null) vd.release(); vd = null; });
        out.onCapturerStopped(); surface.release(); helper.dispose();
    }
}
