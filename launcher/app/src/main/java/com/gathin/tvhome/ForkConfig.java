package com.gathin.tvhome;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The settings only this fork reads. They live outside upstream's {@link Config} so an upstream merge
 * does not have to reapply fields to a constructor with twenty parameters.
 *
 * <p>Read from the same {@code device.json} that carries this TV's upstream keys; {@link Config} reads
 * the whole file under a theme's {@code config.json}. Three layers, each optional, later wins:
 * <ol>
 *   <li>the defaults below, which match the fork's usual look;</li>
 *   <li>{@code device.json} in the app's files folder, this TV's own values, pushed by
 *       {@code tools/push_device_config.sh};</li>
 *   <li>{@code config.json}, a theme pushed by {@code tools/theme.sh}, so a theme can still override
 *       the device.</li>
 * </ol>
 * The same keys are documented in README_DEVICE.md.
 */
final class ForkConfig {
    private static final String TAG = "TvHome.ForkConfig";
    /** This TV's own settings; see device/sony-kd49x8000d/config.json. */
    static final String DEVICE_FILE = "device.json";

    /** Idle seconds before the dock fades while a photo wallpaper is on; 0 keeps it. */
    final int dockHideSeconds;
    /** After the dock fades, fade the top bar and the header too, leaving the photo and its caption. */
    final boolean photoFrameIdle;
    /** In the photo frame, keep the time and its AM/PM on screen, with the date and greeting gone. */
    final boolean photoFrameClock;
    /** Seconds between photo changes while Home is idle. */
    final int wallpaperShuffleSeconds;
    /** Whether the low-power weather pill shows in the top bar. */
    final boolean showWeather;
    /** City for the weather pill; empty lets wttr.in guess from the IP. */
    final String weatherCity;

    private ForkConfig(int dockHideSeconds, boolean photoFrameIdle, boolean photoFrameClock,
                       int wallpaperShuffleSeconds, boolean showWeather, String weatherCity) {
        this.dockHideSeconds = dockHideSeconds;
        this.photoFrameIdle = photoFrameIdle;
        this.photoFrameClock = photoFrameClock;
        this.wallpaperShuffleSeconds = wallpaperShuffleSeconds;
        this.showWeather = showWeather;
        this.weatherCity = weatherCity;
    }

    static ForkConfig load(Context ctx) {
        int dockHide = 60;
        boolean frameIdle = false;
        boolean frameClock = false;
        int shuffle = 15;
        boolean weather = true;
        String city = "";

        JSONObject device = readDevice(ctx);
        if (device != null) {
            dockHide = seconds(device, dockHide);
            frameIdle = bool(device, "photo_frame_idle", frameIdle);
            frameClock = bool(device, "photo_frame_clock", frameClock);
            shuffle = integer(device, "wallpaper_shuffle_seconds", shuffle, 1, 86400);
            weather = bool(device, "show_weather", weather);
            city = string(device, "weather_city", city);
        }
        JSONObject theme = readTheme(ctx);
        if (theme != null) {
            dockHide = seconds(theme, dockHide);
            frameIdle = bool(theme, "photo_frame_idle", frameIdle);
            frameClock = bool(theme, "photo_frame_clock", frameClock);
            shuffle = integer(theme, "wallpaper_shuffle_seconds", shuffle, 1, 86400);
            weather = bool(theme, "show_weather", weather);
            city = string(theme, "weather_city", city);
        }
        return new ForkConfig(dockHide, frameIdle, frameClock, shuffle, weather, city);
    }

    /** dock_hide_seconds, with dock_hide_minutes accepted as an alias that wins when both are present. */
    private static int seconds(JSONObject o, int fallback) {
        int value = integer(o, "dock_hide_seconds", fallback, 0, 86400);
        if (o.has("dock_hide_minutes")) {
            int minutes = integer(o, "dock_hide_minutes", -1, 0, 1440);
            if (minutes >= 0) value = minutes * 60;
        }
        return value;
    }

    /** This TV's own file; absent before tools/push_device_config.sh has run, and the defaults stand. */
    private static JSONObject readDevice(Context ctx) {
        File dir = Config.dir(ctx);
        return mounted() && dir != null ? read(new File(dir, DEVICE_FILE)) : null;
    }

    /** A theme's config.json, or the copy Config keeps while external storage is unmounted. */
    private static JSONObject readTheme(Context ctx) {
        if (!mounted()) return read(new File(ctx.getFilesDir(), Config.FILE_NAME));
        File dir = Config.dir(ctx);
        return read(dir == null ? null : new File(dir, Config.FILE_NAME));
    }

    private static boolean mounted() {
        return Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState());
    }

    private static JSONObject read(File file) {
        if (file == null || !file.isFile()) return null;
        if (file.length() > 64 * 1024) {
            Log.w(TAG, "ignoring " + file + ": larger than 64 KB");
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) file.length()];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            String text = new String(buf, 0, n, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);   // Windows editors add a BOM
            return new JSONObject(text);
        } catch (Exception e) {
            Log.w(TAG, "ignoring " + file + ": " + e.getMessage());
            return null;
        }
    }

    private static String string(JSONObject o, String key, String fallback) {
        Object v = o.opt(key);
        return v instanceof String ? ((String) v).trim() : fallback;
    }

    private static boolean bool(JSONObject o, String key, boolean fallback) {
        Object v = o.opt(key);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    private static int integer(JSONObject o, String key, int fallback, int min, int max) {
        Object v = o.opt(key);
        if (!(v instanceof Number)) return fallback;
        int i = ((Number) v).intValue();
        return i < min || i > max ? fallback : i;
    }
}
