package com.gargolayt.autotap;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Base64;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;

@CapacitorPlugin(name = "AutoTap")
public class AutoTapPlugin extends Plugin {
    static AutoTapPlugin inst;
    static final Object LOCK = new Object();

    @Override
    public void load() { inst = this; }

    static void emit(String name, JSObject data) {
        if (inst != null) inst.notifyListeners(name, data);
    }

    @PluginMethod
    public void status(PluginCall c) {
        JSObject o = new JSObject();
        o.put("enabled", AutoTapService.instance != null);
        o.put("sdk", Build.VERSION.SDK_INT);
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        o.put("battery", pm != null && pm.isIgnoringBatteryOptimizations(getContext().getPackageName()));
        c.resolve(o);
    }

    @PluginMethod
    public void requestBattery(PluginCall c) {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception e) {
            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        }
        c.resolve();
    }

    @PluginMethod
    public void takeRecordings(PluginCall c) {
        SharedPreferences sp = getContext().getSharedPreferences("autotap", Context.MODE_PRIVATE);
        String q;
        synchronized (LOCK) {
            q = sp.getString("recs", "[]");
            sp.edit().remove("recs").apply();
        }
        JSObject o = new JSObject();
        o.put("items", q);
        c.resolve(o);
    }

    @PluginMethod
    public void minimize(PluginCall c) {
        getActivity().moveTaskToBack(true);
        c.resolve();
    }

    @PluginMethod
    public void openSettings(PluginCall c) {
        Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        c.resolve();
    }

    @PluginMethod
    public void setConfig(PluginCall c) {
        AutoTapService.config = c.getString("config", "{}");
        getContext().getSharedPreferences("autotap", Context.MODE_PRIVATE).edit().putString("config", AutoTapService.config).apply();
        c.resolve();
    }

    @PluginMethod
    public void showOverlay(PluginCall c) {
        AutoTapService s = AutoTapService.instance;
        if (s == null) { c.reject("no_service"); return; }
        s.showOverlay(c.getInt("points", 0));
        c.resolve();
    }

    @PluginMethod
    public void hideOverlay(PluginCall c) {
        AutoTapService s = AutoTapService.instance;
        if (s != null) s.hideOverlay();
        c.resolve();
    }

    @PluginMethod
    public void saveTemplate(PluginCall c) {
        try {
            String name = c.getString("name", "img").replaceAll("[^a-zA-Z0-9_-]", "");
            byte[] b = Base64.decode(c.getString("data", ""), Base64.DEFAULT);
            Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
            File d = new File(getContext().getFilesDir(), "tpl");
            d.mkdirs();
            FileOutputStream f = new FileOutputStream(new File(d, name + ".png"));
            bm.compress(Bitmap.CompressFormat.PNG, 100, f);
            f.close();
            JSObject o = new JSObject();
            o.put("w", bm.getWidth());
            o.put("h", bm.getHeight());
            c.resolve(o);
        } catch (Exception e) {
            c.reject("save_failed");
        }
    }

    @PluginMethod
    public void deleteTemplate(PluginCall c) {
        String name = c.getString("name", "").replaceAll("[^a-zA-Z0-9_-]", "");
        new File(new File(getContext().getFilesDir(), "tpl"), name + ".png").delete();
        c.resolve();
    }
}
