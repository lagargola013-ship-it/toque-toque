package com.gargolayt.autotap;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.getcapacitor.JSObject;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public class AutoTapService extends AccessibilityService {
    public static AutoTapService instance;
    public static String config = "{}";

    private WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<View> markers = new ArrayList<>();
    private final List<WindowManager.LayoutParams> mlp = new ArrayList<>();
    private LinearLayout bar;
    private WindowManager.LayoutParams barLp;
    private TextView playBtn, recBtn;
    private View recView;
    private WindowManager.LayoutParams recLp;
    private volatile boolean running = false;
    private boolean recording = false;
    private Thread worker;
    private JSONArray recSteps = new JSONArray();
    private long lastEnd = -1;
    private final Random rnd = new Random();

    @Override
    public void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        config = getSharedPreferences("autotap", MODE_PRIVATE).getString("config", config);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent i) {
        hideOverlay();
        instance = null;
        return super.onUnbind(i);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void toast(final String s) {
        ui.post(() -> Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show());
    }

    private WindowManager.LayoutParams lp(int w, int h, int x, int y) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = x;
        p.y = y;
        if (Build.VERSION.SDK_INT >= 28)
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        return p;
    }

    private void setTouchable(View v, WindowManager.LayoutParams p, boolean touchable) {
        if (touchable) p.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(v, p); } catch (Exception e) {}
    }

    private void drag(View handle, final View target, final WindowManager.LayoutParams p) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy; int sx, sy;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = e.getRawX(); dy = e.getRawY(); sx = p.x; sy = p.y; return true;
                    case MotionEvent.ACTION_MOVE:
                        p.x = sx + (int) (e.getRawX() - dx);
                        p.y = sy + (int) (e.getRawY() - dy);
                        try { wm.updateViewLayout(target, p); } catch (Exception ex) {}
                        return true;
                }
                return true;
            }
        });
    }

    // ───────────── OVERLAY ─────────────
    public void showOverlay(final int n) {
        ui.post(() -> {
            if (bar == null) buildBar();
            buildMarkers(n);
        });
    }

    public void hideOverlay() {
        ui.post(() -> {
            stopRun();
            if (recording) stopRec();
            for (View v : markers) try { wm.removeView(v); } catch (Exception e) {}
            markers.clear(); mlp.clear();
            if (bar != null) try { wm.removeView(bar); } catch (Exception e) {}
            bar = null;
        });
    }

    private void buildMarkers(int n) {
        List<int[]> old = new ArrayList<>();
        for (WindowManager.LayoutParams p : mlp) old.add(new int[]{p.x, p.y});
        for (View v : markers) try { wm.removeView(v); } catch (Exception e) {}
        markers.clear(); mlp.clear();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int s = dp(44);
        for (int i = 0; i < n; i++) {
            TextView t = new TextView(this);
            t.setText(String.valueOf(i + 1));
            t.setTextColor(Color.WHITE);
            t.setGravity(Gravity.CENTER);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xCCE8102B);
            g.setStroke(dp(2), Color.WHITE);
            t.setBackground(g);
            int x = i < old.size() ? old.get(i)[0] : dm.widthPixels / 2 - s / 2 + (i % 3 - 1) * dp(60);
            int y = i < old.size() ? old.get(i)[1] : dm.heightPixels / 3 + (i / 3) * dp(60);
            WindowManager.LayoutParams p = lp(s, s, x, y);
            drag(t, t, p);
            wm.addView(t, p);
            markers.add(t); mlp.add(p);
        }
        if (bar != null) bringBarToFront();
    }

    private TextView barBtn(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(20);
        tv.setTextColor(Color.WHITE);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        return tv;
    }

    private void buildBar() {
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE19191D);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0xFFE8102B);
        bar.setBackground(bg);
        TextView grip = barBtn("⠿");
        playBtn = barBtn("▶");
        recBtn = barBtn("⏺");
        TextView close = barBtn("✕");
        playBtn.setOnClickListener(v -> { if (running) stopRun(); else startRun(); });
        recBtn.setOnClickListener(v -> { if (recording) stopRec(); else startRec(); });
        close.setOnClickListener(v -> hideOverlay());
        bar.addView(grip); bar.addView(playBtn); bar.addView(recBtn); bar.addView(close);
        barLp = lp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, dp(8), dp(120));
        barLp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        drag(grip, bar, barLp);
        wm.addView(bar, barLp);
    }

    private void bringBarToFront() {
        ui.post(() -> {
            try {
                if (bar == null) return;
                wm.removeViewImmediate(bar);
                wm.addView(bar, barLp);
            } catch (Exception e) {}
        });
    }

    private void refreshButtons() {
        if (playBtn != null) playBtn.setText(running ? "⏹" : "▶");
        if (recBtn != null) recBtn.setText(recording ? "⏹" : "⏺");
        JSObject o = new JSObject();
        o.put("running", running);
        o.put("recording", recording);
        AutoTapPlugin.emit("state", o);
    }

    // ───────────── GESTOS ─────────────
    private void dispatch(Path p, long dur, final Runnable done) {
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, Math.min(dur, 59000))));
        boolean ok = dispatchGesture(b.build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { if (done != null) done.run(); }
            @Override public void onCancelled(GestureDescription g) { if (done != null) done.run(); }
        }, null);
        if (!ok && done != null) done.run();
    }

    private void gesture(Path p, long dur) {
        CountDownLatch l = new CountDownLatch(1);
        dispatch(p, dur, l::countDown);
        try { l.await(dur + 2000, TimeUnit.MILLISECONDS); } catch (InterruptedException e) {}
    }

    private void tap(float x, float y, boolean jit, long dur) {
        if (jit) { x += rnd.nextInt(7) - 3; y += rnd.nextInt(7) - 3; }
        Path p = new Path();
        p.moveTo(x, y);
        gesture(p, dur);
    }

    private void sleep(long ms, boolean jit) {
        if (jit) ms = (long) (ms * (0.85 + rnd.nextDouble() * 0.3));
        try { Thread.sleep(Math.max(1, ms)); } catch (InterruptedException e) { running = false; }
    }

    private Path pathFrom(JSONArray a) throws Exception {
        Path p = new Path();
        for (int i = 0; i < a.length(); i++) {
            JSONArray pt = a.getJSONArray(i);
            if (i == 0) p.moveTo((float) pt.getDouble(0), (float) pt.getDouble(1));
            else p.lineTo((float) pt.getDouble(0), (float) pt.getDouble(1));
        }
        return p;
    }

    // ───────────── EJECUCIÓN ─────────────
    private void startRun() {
        if (running || recording) return;
        final JSONObject c;
        try { c = new JSONObject(config); } catch (Exception e) { toast("Configuración inválida"); return; }
        final List<int[]> pts = new ArrayList<>();
        int s = dp(44);
        for (WindowManager.LayoutParams p : mlp) pts.add(new int[]{p.x + s / 2, p.y + s / 2});
        String mode = c.optString("mode", "points");
        if (mode.equals("points") && pts.isEmpty()) { toast("Primero muestra los puntos desde la app"); return; }
        if (mode.equals("macro") && (c.optJSONArray("steps") == null || c.optJSONArray("steps").length() == 0)) { toast("Primero graba o selecciona una grabación"); return; }
        if (mode.equals("image") && (c.optJSONArray("targets") == null || c.optJSONArray("targets").length() == 0)) { toast("Sube y activa al menos una imagen"); return; }
        if (mode.equals("image") && Build.VERSION.SDK_INT < 30) { toast("Detección de imagen requiere Android 11+"); return; }
        running = true;
        for (int i = 0; i < markers.size(); i++) { setTouchable(markers.get(i), mlp.get(i), false); markers.get(i).setAlpha(0.45f); }
        refreshButtons();
        worker = new Thread(() -> {
            try { run(c, pts); } catch (Exception e) { toast("Error: " + e.getMessage()); }
            running = false;
            ui.post(() -> {
                for (int i = 0; i < markers.size(); i++) { setTouchable(markers.get(i), mlp.get(i), true); markers.get(i).setAlpha(1f); }
                refreshButtons();
            });
        });
        worker.start();
    }

    private void stopRun() {
        running = false;
        if (worker != null) worker.interrupt();
    }

    private void run(JSONObject c, List<int[]> pts) throws Exception {
        String mode = c.optString("mode", "points");
        long iv = Math.max(20, c.optLong("intervalMs", 200));
        int loops = c.optInt("loops", 0);
        long dur = c.optLong("durationSec", 0) * 1000;
        boolean jit = c.optBoolean("jitter", true);
        JSONArray steps = c.optJSONArray("steps");
        JSONArray tg = c.optJSONArray("targets");
        Map<String, Bitmap> tpl = new HashMap<>();
        long t0 = System.currentTimeMillis();
        int n = 0;
        while (running && (loops <= 0 || n < loops) && (dur <= 0 || System.currentTimeMillis() - t0 < dur)) {
            if (mode.equals("points")) {
                for (int[] p : pts) { if (!running) break; tap(p[0], p[1], jit, 40); sleep(iv, jit); }
            } else if (mode.equals("macro")) {
                for (int i = 0; i < steps.length() && running; i++) playStep(steps.getJSONObject(i), jit);
                if (running) sleep(iv, jit);
            } else if (mode.equals("image") && tg != null) {
                Bitmap shot = shot();
                if (shot != null) {
                    for (int i = 0; i < tg.length() && running; i++) {
                        JSONObject t = tg.getJSONObject(i);
                        String name = t.getString("name");
                        Bitmap tb = tpl.get(name);
                        if (tb == null) {
                            tb = BitmapFactory.decodeFile(new File(new File(getFilesDir(), "tpl"), name + ".png").getPath());
                            if (tb != null) tpl.put(name, tb);
                        }
                        if (tb == null) { toast("Falta la imagen " + name + ": vuelve a subirla"); continue; }
                        double[] m = match(shot, tb, t.optDouble("thr", 0.9));
                        if (m != null) { tap((float) m[0], (float) m[1], jit, 50); sleep(iv, jit); }
                    }
                    shot.recycle();
                }
                sleep(Math.max(iv, 400), false);
            } else break;
            n++;
            JSObject o = new JSObject();
            o.put("cycles", n);
            AutoTapPlugin.emit("progress", o);
        }
    }

    private void playStep(JSONObject s, boolean jit) throws Exception {
        sleep(s.optLong("delay", 0), jit);
        if (!running) return;
        if (s.has("path")) {
            JSONArray a = s.getJSONArray("path");
            gesture(pathFrom(a), Math.max(50, s.optLong("dur", 200)));
        } else {
            tap((float) s.getDouble("x"), (float) s.getDouble("y"), jit, s.optLong("dur", 50));
        }
    }

    // ───────────── GRABACIÓN ─────────────
    private void startRec() {
        if (running) return;
        recording = true;
        recSteps = new JSONArray();
        lastEnd = -1;
        recView = new View(this);
        recView.setBackgroundColor(0x22E8102B);
        recLp = lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0, 0);
        recView.setOnTouchListener(new View.OnTouchListener() {
            JSONArray path; long t0, delay; float lx, ly, maxD;
            public boolean onTouch(View v, MotionEvent e) {
                long now = System.currentTimeMillis();
                float x = e.getRawX(), y = e.getRawY();
                try {
                    switch (e.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            path = new JSONArray(); t0 = now; maxD = 0; lx = x; ly = y;
                            delay = lastEnd < 0 ? 0 : now - lastEnd;
                            path.put(new JSONArray().put(x).put(y).put(0));
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            if (path != null && Math.hypot(x - lx, y - ly) > 10) {
                                path.put(new JSONArray().put(x).put(y).put(now - t0));
                                maxD = Math.max(maxD, (float) Math.hypot(x - ((JSONArray) path.get(0)).getDouble(0), y - ((JSONArray) path.get(0)).getDouble(1)));
                                lx = x; ly = y;
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (path == null) return true;
                            long dur = Math.max(30, now - t0);
                            JSONObject st = new JSONObject();
                            st.put("delay", delay);
                            Path rp = new Path();
                            if (maxD < 25) {
                                st.put("t", "tap"); st.put("x", x); st.put("y", y); st.put("dur", Math.min(dur, 400));
                                rp.moveTo(x, y);
                                dur = Math.min(dur, 400);
                            } else {
                                path.put(new JSONArray().put(x).put(y).put(dur));
                                if (path.length() > 40) {
                                    JSONArray r = new JSONArray();
                                    float k = (path.length() - 1) / 39f;
                                    for (int i = 0; i < 40; i++) r.put(path.get(Math.round(i * k)));
                                    path = r;
                                }
                                st.put("t", "swipe"); st.put("path", path); st.put("dur", dur);
                                rp = pathFrom(path);
                            }
                            recSteps.put(st);
                            path = null;
                            setTouchable(recView, recLp, false);
                            dispatch(rp, dur, () -> {
                                lastEnd = System.currentTimeMillis();
                                if (recording) setTouchable(recView, recLp, true);
                            });
                            return true;
                    }
                } catch (Exception ex) {}
                return true;
            }
        });
        wm.addView(recView, recLp);
        bringBarToFront();
        for (int i = 0; i < markers.size(); i++) markers.get(i).setVisibility(View.GONE);
        refreshButtons();
        toast("Grabando: haz los toques y gestos");
    }

    private void stopRec() {
        recording = false;
        if (recView != null) try { wm.removeView(recView); } catch (Exception e) {}
        recView = null;
        for (View m : markers) m.setVisibility(View.VISIBLE);
        refreshButtons();
        if (recSteps.length() > 0) {
            try {
                SharedPreferences sp = getSharedPreferences("autotap", MODE_PRIVATE);
                synchronized (AutoTapPlugin.LOCK) {
                    JSONArray q = new JSONArray(sp.getString("recs", "[]"));
                    q.put(recSteps.toString());
                    JSONObject c = new JSONObject(config);
                    c.put("mode", "macro");
                    c.put("steps", recSteps);
                    config = c.toString();
                    sp.edit().putString("recs", q.toString()).putString("config", config).apply();
                }
            } catch (Exception e) {}
            AutoTapPlugin.emit("recorded", new JSObject());
        }
        toast("Grabados " + recSteps.length() + " pasos");
    }

    // ───────────── DETECCIÓN DE IMAGEN ─────────────
    private Bitmap shot() {
        if (Build.VERSION.SDK_INT < 30) return null;
        final Bitmap[] out = new Bitmap[1];
        final CountDownLatch l = new CountDownLatch(1);
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult r) {
                try {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                    out[0] = hw.copy(Bitmap.Config.ARGB_8888, false);
                    hw.recycle();
                    r.getHardwareBuffer().close();
                } catch (Throwable t) {}
                l.countDown();
            }
            @Override public void onFailure(int code) { l.countDown(); }
        });
        try { l.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) {}
        return out[0];
    }

    private int[] gray(Bitmap b, int f, int[] dim) {
        int w = Math.max(1, b.getWidth() / f), h = Math.max(1, b.getHeight() / f);
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        int[] px = new int[w * h];
        s.getPixels(px, 0, w, 0, 0, w, h);
        int[] g = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            g[i] = (((c >> 16) & 255) * 30 + ((c >> 8) & 255) * 59 + (c & 255) * 11) / 100;
        }
        dim[0] = w; dim[1] = h;
        return g;
    }

    /** Devuelve {x, y, score} del centro en píxeles de pantalla, o null si no supera el umbral. */
    private double[] match(Bitmap shot, Bitmap tpl, double thr) {
        int f = Math.min(tpl.getWidth(), tpl.getHeight()) < 32 ? 2 : 4;
        int[] sd = new int[2], td = new int[2];
        int[] S = gray(shot, f, sd), T = gray(tpl, f, td);
        int sw = sd[0], sh = sd[1], tw = td[0], th = td[1];
        if (tw > sw || th > sh) return null;
        long best = (long) ((1 - thr) * 255 * tw * th) + 1;
        int bx = -1, by = -1;
        for (int y = 0; y <= sh - th; y++) {
            for (int x = 0; x <= sw - tw; x++) {
                long sum = 0;
                boolean bad = false;
                for (int ty = 0; ty < th && !bad; ty++) {
                    int sb = (y + ty) * sw + x, tb = ty * tw;
                    for (int tx = 0; tx < tw; tx++) sum += Math.abs(S[sb + tx] - T[tb + tx]);
                    if (sum >= best) bad = true;
                }
                if (!bad) { best = sum; bx = x; by = y; }
            }
        }
        if (bx < 0) return null;
        double kx = (double) shot.getWidth() / sw, ky = (double) shot.getHeight() / sh;
        return new double[]{(bx + tw / 2.0) * kx, (by + th / 2.0) * ky, 1 - best / (255.0 * tw * th)};
    }
}
