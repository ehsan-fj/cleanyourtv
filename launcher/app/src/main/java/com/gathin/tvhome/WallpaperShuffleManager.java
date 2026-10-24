package com.gathin.tvhome;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages background wallpapers with smooth crossfade and idle shuffling.
 * - Triggers on TV wake / return to Home (onResume).
 * - Shuffles every 30 seconds when idle.
 * - Pauses completely when in background (zero CPU/battery when in other apps).
 * - Resets 30s idle timer on remote key interaction.
 * - Decodes asynchronously on a background thread, at the display's own size, using RGB_565 to
 *   preserve RAM (~4 MB at 1080p).
 * - Recycles previous bitmaps to prevent memory leaks / OOM.
 */
public class WallpaperShuffleManager {
    private static final String TAG = "WallpaperShuffle";
    private static final long DEFAULT_IDLE_INTERVAL_MS = 15_000L;
    private static final long FADE_DURATION_MS = 600L;

    private final Activity activity;
    private final FrameLayout container;
    private final ImageView wallA;
    private final ImageView wallB;
    private final View scrim;
    /** Scrim opacity, 0-255: 0x40 is the 25% black that keeps the white clock and pills readable. */
    private static final int SCRIM_ALPHA = 0x40;
    private int scrimAlpha = SCRIM_ALPHA;
    private ValueAnimator scrimFade;
    private final File singleWallpaper;
    private final long idleIntervalMs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public interface OnWallpaperChangeListener {
        void onWallpaperChanged(String caption);
    }

    private OnWallpaperChangeListener wallpaperChangeListener;
    private String currentCaption = null;

    private ImageView currentWall;
    private ImageView nextWall;
    private final List<File> playlist = new ArrayList<>();
    private int playlistIndex = 0;
    private boolean isPaused = true;
    private boolean isTransitioning = false;
    private File lastShownFile = null;
    /** Photos stepped back from, newest last, so the remote's Left can walk back through them. */
    private final ArrayDeque<File> history = new ArrayDeque<>();
    /** True while the owner paused the slideshow: the idle countdown stops, the photo stays. */
    private boolean slideshowPaused = false;

    /** How many photos Left can walk back through before the oldest is forgotten. */
    private static final int HISTORY_LIMIT = 30;

    /** The photo frame is on screen: no scrim over the picture, since no text sits on it. */
    public void setFrameMode(boolean frame) {
        fadeScrim(frame ? 0 : SCRIM_ALPHA);
    }

    /**
     * Fade the scrim's own colour, never the view's alpha: on this TV a full-screen view whose alpha
     * animates keeps an extra full-screen buffer, about 10 MB, for as long as it stays transparent.
     * The colour fade looks the same and costs nothing.
     */
    private void fadeScrim(int target) {
        if (scrimFade != null) scrimFade.cancel();
        if (!(scrim.getBackground() instanceof ColorDrawable)) {
            scrim.setAlpha(target == 0 ? 0f : 1f);
            return;
        }
        final ColorDrawable colour = (ColorDrawable) scrim.getBackground();
        scrimFade = ValueAnimator.ofInt(scrimAlpha, target);
        scrimFade.setDuration(FADE_DURATION_MS);
        scrimFade.addUpdateListener(animation -> {
            scrimAlpha = (int) animation.getAnimatedValue();
            colour.setColor(Color.argb(scrimAlpha, 0, 0, 0));
        });
        scrimFade.start();
    }

    public boolean isSlideshowPaused() {
        return slideshowPaused;
    }

    /** Pushing OK in the photo frame: stop or restart the idle countdown, keep the photo. */
    public void setSlideshowPaused(boolean paused) {
        slideshowPaused = paused;
        resetIdleTimer();
    }

    public void setOnWallpaperChangeListener(OnWallpaperChangeListener listener) {
        this.wallpaperChangeListener = listener;
    }

    public String getCurrentCaption() {
        return currentCaption;
    }

    private final Runnable idleRunnable = new Runnable() {
        @Override
        public void run() {
            if (isPaused || slideshowPaused) return;
            shuffleNext(true);
            handler.postDelayed(this, idleIntervalMs);
        }
    };

    public WallpaperShuffleManager(Activity activity, FrameLayout root, File singleWallpaper, int backgroundColor) {
        this(activity, root, singleWallpaper, backgroundColor, 15);
    }

    public WallpaperShuffleManager(Activity activity, FrameLayout root, File singleWallpaper, int backgroundColor, int shuffleSeconds) {
        this.activity = activity;
        this.singleWallpaper = singleWallpaper;
        this.idleIntervalMs = shuffleSeconds > 0 ? (shuffleSeconds * 1000L) : DEFAULT_IDLE_INTERVAL_MS;

        container = new FrameLayout(activity);
        container.setBackgroundColor(backgroundColor);

        wallA = new ImageView(activity);
        wallA.setScaleType(ImageView.ScaleType.FIT_CENTER);
        wallA.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        wallB = new ImageView(activity);
        wallB.setScaleType(ImageView.ScaleType.FIT_CENTER);
        wallB.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wallB.setAlpha(0f);

        // Apple TV-style dark scrim so white clock, date, and pill buttons stay crisp and readable
        scrim = new View(activity);
        scrim.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrim.setBackgroundColor(Color.argb(SCRIM_ALPHA, 0, 0, 0)); // 25% black scrim

        container.addView(wallA);
        container.addView(wallB);
        container.addView(scrim);

        currentWall = wallA;
        nextWall = wallB;

        // Insert behind all launcher UI views (index 0 of root)
        root.addView(container, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scanWallpapers();
    }

    /** Discovers photos in external files dir and Pictures/wallpapers. */
    public void scanWallpapers() {
        playlist.clear();
        playlistIndex = 0;

        List<File> searchDirs = new ArrayList<>();
        File appDir = Config.dir(activity);
        if (appDir != null) {
            searchDirs.add(new File(appDir, "wallpapers"));
        }
        File picturesDir = new File(Environment.getExternalStorageDirectory(), "Pictures/wallpapers");
        searchDirs.add(picturesDir);

        for (File dir : searchDirs) {
            if (dir.exists() && dir.isDirectory()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        String name = f.getName().toLowerCase();
                        if (f.isFile() && f.length() > 0 &&
                                (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp"))) {
                            playlist.add(f);
                        }
                    }
                }
            }
        }

        if (!playlist.isEmpty()) {
            Collections.shuffle(playlist);
            if (playlist.size() > 1 && playlist.get(0).equals(lastShownFile)) {
                Collections.swap(playlist, 0, 1);
            }
            scrim.setVisibility(View.VISIBLE);
        } else if (singleWallpaper != null && singleWallpaper.isFile() && singleWallpaper.length() > 0) {
            playlist.add(singleWallpaper);
            scrim.setVisibility(View.VISIBLE);
        } else {
            scrim.setVisibility(View.GONE);
        }
    }

    public boolean hasWallpapers() {
        return !playlist.isEmpty();
    }

    /** Triggered on TV wake / return to Home screen. */
    public void onResume() {
        isPaused = false;
        scanWallpapers();

        if (!playlist.isEmpty()) {
            shuffleNext(lastShownFile != null);
            resetIdleTimer();
        }
    }

    /** Triggered when opening an app or going into standby. */
    public void onPause() {
        isPaused = true;
        handler.removeCallbacks(idleRunnable);
    }

    /** Triggered on remote D-pad / button interaction: reset the 30-second idle countdown. */
    public void onUserInteraction() {
        if (!isPaused && playlist.size() > 1) {
            resetIdleTimer();
        }
    }

    public void onDestroy() {
        isPaused = true;
        handler.removeCallbacks(idleRunnable);
        executor.shutdownNow();
        if (scrimFade != null) scrimFade.cancel();
        wallA.animate().cancel();
        wallB.animate().cancel();
        recycleView(wallA);
        recycleView(wallB);
    }

    private void resetIdleTimer() {
        handler.removeCallbacks(idleRunnable);
        if (playlist.size() > 1 && !slideshowPaused) {
            handler.postDelayed(idleRunnable, idleIntervalMs);
        }
    }

    private static class DecodedResult {
        final Bitmap bitmap;
        final String caption;

        DecodedResult(Bitmap bitmap, String caption) {
            this.bitmap = bitmap;
            this.caption = caption;
        }
    }

    private synchronized void shuffleNext(boolean animate) {
        if (playlist.isEmpty() || isTransitioning) return;
        if (playlist.size() == 1 && lastShownFile != null) return;

        if (playlistIndex >= playlist.size()) {
            Collections.shuffle(playlist);
            if (playlist.size() > 1 && playlist.get(0).equals(lastShownFile)) {
                Collections.swap(playlist, 0, 1);
            }
            playlistIndex = 0;
        }

        File fileToLoad = playlist.get(playlistIndex++);
        remember(lastShownFile);
        load(fileToLoad, animate);
    }

    /** The remote's Right in the photo frame: the next photo, at once. */
    public synchronized void showNext() {
        if (isPaused || isTransitioning) return;
        shuffleNext(true);
        resetIdleTimer();
    }

    /** The remote's Left in the photo frame: back to the photo before this one. */
    public synchronized void showPrevious() {
        if (isPaused || isTransitioning) return;
        File previous = history.pollLast();
        // A photo deleted from the card drops out of the walk back; the next press tries the one before it.
        while (previous != null && !(previous.isFile() && previous.length() > 0)) {
            previous = history.pollLast();
        }
        if (previous == null) return;
        load(previous, true);
        resetIdleTimer();
    }

    private void remember(File file) {
        if (file == null) return;
        if (history.size() >= HISTORY_LIMIT) history.removeFirst();
        history.addLast(file);
    }

    /** Decode one photo and put it on screen; the tail shuffleNext and showPrevious share. */
    private void load(File fileToLoad, boolean animate) {
        lastShownFile = fileToLoad;
        isTransitioning = true;

        // Decode at the app's own surface size, nothing larger. Home is drawn at the display's
        // resolution (1920x1080 on the Sony KD-49X8000D even though its panel is 4K), so a 4K
        // bitmap is downscaled before it reaches the screen: it costs about 16 MB instead of 4 MB
        // and slows every crossfade, for no visible gain.
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        final int targetW = dm.widthPixels;
        final int targetH = dm.heightPixels;

        executor.execute(() -> {
            DecodedResult result = decodeSampled(fileToLoad, targetW, targetH);
            activity.runOnUiThread(() -> {
                if (isPaused || activity.isFinishing() || activity.isDestroyed()) {
                    if (result != null && result.bitmap != null) result.bitmap.recycle();
                    isTransitioning = false;
                    return;
                }

                if (result == null || result.bitmap == null) {
                    isTransitioning = false;
                    return;
                }

                applyBitmap(result.bitmap, result.caption, animate);
            });
        });
    }

    private void applyBitmap(Bitmap newBmp, String caption, boolean animate) {
        currentCaption = caption;
        if (wallpaperChangeListener != null) {
            wallpaperChangeListener.onWallpaperChanged(caption);
        }

        if (!animate) {
            recycleView(currentWall);
            currentWall.setImageBitmap(newBmp);
            currentWall.setAlpha(1f);
            nextWall.setAlpha(0f);
            recycleView(nextWall);
            isTransitioning = false;
            return;
        }

        currentWall.animate().alpha(0f).setDuration(FADE_DURATION_MS).start();
        nextWall.bringToFront();
        scrim.bringToFront();
        nextWall.setImageBitmap(newBmp);
        nextWall.setAlpha(0f);
        nextWall.animate()
                .alpha(1f)
                .setDuration(FADE_DURATION_MS)
                .withEndAction(() -> {
                    recycleView(currentWall);

                    ImageView temp = currentWall;
                    currentWall = nextWall;
                    nextWall = temp;

                    isTransitioning = false;
                })
                .start();
    }

    private void recycleView(ImageView iv) {
        if (iv == null) return;
        Drawable d = iv.getDrawable();
        iv.setImageDrawable(null);
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) {
                b.recycle();
            }
        }
    }

    private DecodedResult decodeSampled(File file, int reqWidth, int reqHeight) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), opts);

            int sample = 1;
            while ((opts.outWidth / (sample * 2)) >= reqWidth || (opts.outHeight / (sample * 2)) >= reqHeight) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeFile(file.getPath(), opts);
            if (bmp == null) return null;

            String caption = null;
            try {
                ExifInterface exif = new ExifInterface(file.getPath());
                int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                int rotation = 0;
                switch (orientation) {
                    case ExifInterface.ORIENTATION_ROTATE_90:
                        rotation = 90;
                        break;
                    case ExifInterface.ORIENTATION_ROTATE_180:
                        rotation = 180;
                        break;
                    case ExifInterface.ORIENTATION_ROTATE_270:
                        rotation = 270;
                        break;
                }
                if (rotation != 0) {
                    Matrix matrix = new Matrix();
                    matrix.postRotate(rotation);
                    Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), matrix, true);
                    if (rotated != bmp) {
                        bmp.recycle();
                        bmp = rotated;
                    }
                }

                String dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
                if (dateStr == null || dateStr.trim().isEmpty()) {
                    dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME);
                }
                if (dateStr != null && dateStr.length() >= 10) {
                    caption = formatExifDate(dateStr);
                }
                String desc = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION);
                if (desc != null && !desc.trim().isEmpty()) {
                    desc = desc.trim();
                    if (caption != null) {
                        caption = desc + " • " + caption;
                    } else {
                        caption = desc;
                    }
                }
            } catch (Throwable t) {
                // If EXIF reading fails, continue with original bitmap
            }

            return new DecodedResult(bmp, caption);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to decode wallpaper " + file.getName() + ": " + t);
            return null;
        }
    }

    private static String formatExifDate(String rawDate) {
        if (rawDate == null || rawDate.length() < 10) return null;
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy:MM:dd", Locale.US);
            Date date = parser.parse(rawDate.substring(0, 10));
            if (date != null) {
                SimpleDateFormat formatter = new SimpleDateFormat("d MMMM yyyy", Locale.getDefault());
                return formatter.format(date);
            }
        } catch (Exception ignored) {}
        return null;
    }
}
