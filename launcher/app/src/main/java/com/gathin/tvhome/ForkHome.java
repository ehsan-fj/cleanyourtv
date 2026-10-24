package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything this fork adds on top of upstream Home, kept in one file so {@code git merge upstream/main}
 * only has to reconcile a handful of hook calls in {@link MainActivity}:
 *
 * <ul>
 *   <li>the local photo engine ({@link WallpaperShuffleManager}) and its EXIF caption;</li>
 *   <li>the dock's auto-hide while a photo is on screen;</li>
 *   <li>the weather pill ({@link WeatherManager}) and the larger header type;</li>
 *   <li>the Sony Bravia Sync audio route and the Bluetooth headset hand-off.</li>
 * </ul>
 *
 * The settings it reads are in {@link ForkConfig}; README_DEVICE.md documents them for the people who
 * use this fork. Upstream files are left as they are: the weather pill and the photo caption come from
 * fork-only layouts, and the header type is applied here rather than in activity_main.xml.
 */
final class ForkHome {
    private final MainActivity activity;
    private final FrameLayout root;
    private final RecyclerView grid;
    private final View glass;
    /** Upstream's shelf group: activity_main.xml ships it at alpha 0, so photo mode raises it here. */
    private final View hero;
    private final TextView heroName;
    private final View ambient;
    private final TextView photoCaption;
    private final TextView weatherPill;
    private final boolean reducedMotion;
    private final boolean advancedEffects;
    private final float density;
    /** Idle time before the dock fades away while a photo wallpaper is on; 0 keeps it. */
    private final long dockHideDelayMs;
    /** After the dock fades, the whole photo frame: header and top bar too, then Left/Right/OK step photos. */
    private final boolean photoFrameIdle;
    /** In the photo frame, leave the time and its AM/PM on screen. */
    private final boolean photoFrameClock;
    /** The views the photo frame fades: the header (all of it, or all but the clock) and the top bar. */
    private final List<View> frameChrome = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final WallpaperShuffleManager wallpaper;
    private final WeatherManager weather;
    private DockDecoration dockDecoration;
    private boolean isDockHidden;
    private boolean wakeKeyConsumed;
    /** A photo-frame key (Left, Right, OK) was taken, so its release must be taken too. */
    private boolean frameKeyConsumed;
    /** The photo-mode hero name is on screen (upstream's heroShown belongs to its shelf). */
    private boolean heroShown;
    private boolean bluetoothAudioAcquired;

    /** After a "Paused"/"Playing" note, put the photo's own caption back. */
    private final Runnable restoreCaption;

    private final Runnable hideDockRunnable = new Runnable() {
        @Override
        public void run() {
            if (activity.isFinishing() || activity.isDestroyed() || isDockHidden || dockHideDelayMs <= 0) return;
            if (activity.forkModalOpen()) {
                handler.postDelayed(this, dockHideDelayMs);
                return;
            }
            if (wallpaper.hasWallpapers()) hideDock();
        }
    };

    /** Screen wake: re-apply the sound bar route and bring the photo frame's dock back. */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                AudioSystemEnforcer.ensureAudioSystem(context, 3500L);
                AudioSystemEnforcer.ensureAudioSystem(context, 7000L);
                showDock();
            }
        }
    };

    ForkHome(MainActivity activity, Config cfg, FrameLayout root) {
        this.activity = activity;
        this.root = root;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.reducedMotion = cfg.reducedMotion;
        this.advancedEffects = cfg.animations && cfg.advancedEffects;
        this.grid = root.findViewById(R.id.grid);
        this.glass = root.findViewById(R.id.glass);
        this.hero = root.findViewById(R.id.hero);
        this.heroName = root.findViewById(R.id.heroName);
        this.ambient = root.findViewById(R.id.ambient);

        ForkConfig fork = ForkConfig.load(activity);
        this.dockHideDelayMs = fork.dockHideSeconds > 0 ? fork.dockHideSeconds * 1000L : 0L;
        this.photoFrameIdle = fork.photoFrameIdle;
        this.photoFrameClock = fork.photoFrameClock;

        this.wallpaper = new WallpaperShuffleManager(activity, root, cfg.wallpaper, cfg.backgroundColor,
                fork.wallpaperShuffleSeconds);
        this.restoreCaption = () -> updatePhotoCaption(this.wallpaper.getCurrentCaption());
        this.photoCaption = buildPhotoCaption();
        this.weatherPill = buildWeatherPill();
        wallpaper.setOnWallpaperChangeListener(this::updatePhotoCaption);
        this.weather = new WeatherManager(activity, weatherPill, fork.showWeather, fork.weatherCity);

        collectFrameChrome();
        applyPillMetrics();
        applyTypography();
        BluetoothAudioControl.acquire(activity);
        bluetoothAudioAcquired = true;
        activity.registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    // ---- the hooks MainActivity calls ------------------------------------------------------------

    /** True while the photo engine has a picture to draw: no ambient glow, and the photo-mode hero. */
    boolean hasWallpapers() {
        return wallpaper.hasWallpapers();
    }

    /** The dock's extra bottom room: less with a photo, so the picture keeps more of the screen. */
    int bottomRoom(float density) {
        return wallpaper.hasWallpapers() ? (int) (6 * density) : (int) (AppAdapter.BOTTOM_ROOM_DP * density);
    }

    /** Upstream creates the dock's decoration; the photo engine makes its band a lighter glass. */
    void decorateDock(DockDecoration decoration) {
        this.dockDecoration = decoration;
        decoration.setTranslucent(wallpaper.hasWallpapers());
    }

    /** The end of onResume, where upstream started its wallpaper: re-apply the sound bar route. */
    void afterResume() {
        AudioSystemEnforcer.ensureAudioSystem(activity, 3500L);
    }

    void onResume() {
        wallpaper.onResume();
        weather.onResume();
        if (dockDecoration != null) dockDecoration.setTranslucent(wallpaper.hasWallpapers());
        showDock();
        resetDockIdleTimer();
    }

    void onPause() {
        handler.removeCallbacks(hideDockRunnable);
        handler.removeCallbacks(restoreCaption);
        showDock();
        handler.removeCallbacks(hideDockRunnable);
        wallpaper.onPause();
    }

    void onDestroy() {
        handler.removeCallbacks(hideDockRunnable);
        handler.removeCallbacks(restoreCaption);
        wallpaper.onDestroy();
        weather.onDestroy();
        if (bluetoothAudioAcquired) {
            BluetoothAudioControl.release();
            bluetoothAudioAcquired = false;
        }
        try {
            activity.unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
            // Never registered, or already gone with the activity.
        }
    }

    /** Home was pressed while Home is already in front (singleTask): bring the frame back. */
    void homePressed() {
        showDock();
        resetDockIdleTimer();
    }

    /** Remote interaction: a hidden dock wakes on the first key and swallows its press and release. */
    boolean onKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        boolean isVolumeKey = keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE;
        if (isVolumeKey) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            resetDockIdleTimer();
            wallpaper.onUserInteraction();
            if (isDockHidden) {
                // The photo frame: Left/Right step the photos and OK pauses, before anything wakes Home.
                if (photoFrameIdle) {
                    int action = frameAction(keyCode, event.getAction());
                    if (action == FRAME_LEFT || action == FRAME_RIGHT || action == FRAME_PAUSE) {
                        frameKeyConsumed = true;
                        onFrameAction(action);
                        return true;
                    }
                }
                wakeKeyConsumed = true;
                showDock();
                return true;
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (wakeKeyConsumed) {
                wakeKeyConsumed = false;
                return true;
            }
            if (frameKeyConsumed) {
                frameKeyConsumed = false;
                return true;
            }
        }
        return false;
    }

    // ---- the photo frame's keys ------------------------------------------------------------------

    static final int FRAME_NONE = 0;
    static final int FRAME_LEFT = 1;
    static final int FRAME_RIGHT = 2;
    static final int FRAME_PAUSE = 3;
    static final int FRAME_WAKE = 4;

    /**
     * What a key does while the photo frame holds the screen. Static and free of Android calls so a
     * plain JVM test can pin the layout: Left and Right step photos, OK and play/pause pause the
     * slideshow, every other key only wakes Home.
     */
    static int frameAction(int keyCode, int action) {
        if (action != KeyEvent.ACTION_DOWN) return FRAME_NONE;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return FRAME_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return FRAME_RIGHT;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                return FRAME_PAUSE;
            default:
                return FRAME_WAKE;
        }
    }

    private void onFrameAction(int action) {
        if (action == FRAME_LEFT) {
            wallpaper.showPrevious();
        } else if (action == FRAME_RIGHT) {
            wallpaper.showNext();
        } else if (action == FRAME_PAUSE) {
            boolean paused = !wallpaper.isSlideshowPaused();
            wallpaper.setSlideshowPaused(paused);
            flashCaption(activity.getString(paused ? R.string.photo_frame_paused : R.string.photo_frame_playing));
        }
    }

    /** Show a short note in the caption's place, then put the photo's own caption back. */
    private void flashCaption(String text) {
        if (photoCaption == null) return;
        photoCaption.animate().cancel();
        photoCaption.setText(text);
        photoCaption.setAlpha(1f);
        handler.removeCallbacks(restoreCaption);
        handler.postDelayed(restoreCaption, 1500);
    }

    /** Any tile focus resets the idle countdown. */
    void onTileFocused() {
        resetDockIdleTimer();
    }

    /** A key or touch: restart the dock's idle countdown. */
    void onUserInteraction() {
        resetDockIdleTimer();
    }

    /**
     * With a photo behind Home, the dock app's name is plain light type, no shelf and no glow.
     * Returns false when no photo is drawn, so upstream's shelf runs unchanged.
     */
    boolean showPhotoHero(String label, float y) {
        if (!wallpaper.hasWallpapers()) return false;
        boolean changed = !label.contentEquals(heroName.getText());
        ambient.setVisibility(View.GONE);
        ambient.setAlpha(0f);
        // Upstream moves and fades the whole shelf group; the layout leaves that group at alpha 0, so
        // photo mode has to raise it itself or the name stays invisible (#fork). The slide-out stays
        // on the text, so the group's position is the only thing shared with upstream's shelf.
        hero.setY(y);
        heroName.setTranslationX(0f);
        if (!heroShown) {
            hero.animate().cancel();
            hero.setAlpha(0f);
            heroName.setText(label);
            heroName.setAlpha(1f);
            hero.animate().alpha(1f).setDuration(reducedMotion ? 100 : 260).start();
            heroShown = true;
        } else {
            // A grid tile or a reload may have hidden the group (showGlowOnly, reloadApps); bring it
            // back without a fade, as upstream does for its own shelf.
            hero.animate().cancel();
            if (!isDockHidden) hero.setAlpha(1f);
            if (changed) {
                heroName.animate().alpha(0f).translationX(-12 * density).setDuration(120).withEndAction(() -> {
                    heroName.setText(label);
                    heroName.setTranslationX(12 * density);
                    heroName.animate().alpha(1f).translationX(0f).setDuration(200).start();
                }).start();
            } else {
                heroName.setAlpha(1f);
            }
        }
        return true;
    }

    // ---- dock auto-hide --------------------------------------------------------------------------

    private void resetDockIdleTimer() {
        handler.removeCallbacks(hideDockRunnable);
        if (dockHideDelayMs > 0 && wallpaper.hasWallpapers()) {
            handler.postDelayed(hideDockRunnable, dockHideDelayMs);
        }
    }

    private void hideDock() {
        if (isDockHidden) return;
        isDockHidden = true;
        if (grid != null) grid.animate().alpha(0f).setDuration(400).start();
        if (glass != null) glass.animate().alpha(0f).setDuration(400).start();
        if (hero != null && heroShown) hero.animate().alpha(0f).setDuration(400).start();
        if (photoFrameIdle) {
            // The whole frame: header and top bar go too, and the scrim over the photo lifts.
            for (View view : frameChrome) view.animate().alpha(0f).setDuration(400).start();
            wallpaper.setFrameMode(true);
        }
        String caption = wallpaper.getCurrentCaption();
        if (caption != null && !caption.isEmpty()) {
            photoCaption.setText(caption);
            photoCaption.animate().alpha(1f).setDuration(400).start();
        }
    }

    private void showDock() {
        boolean wasHidden = isDockHidden;
        isDockHidden = false;
        handler.removeCallbacks(restoreCaption);
        photoCaption.animate().alpha(0f).setDuration(250).start();
        if (grid != null) {
            if (wasHidden) grid.animate().alpha(1f).setDuration(250).start();
            else grid.setAlpha(1f);
        }
        if (glass != null && activity.forkGlassShown()) {
            if (wasHidden) glass.animate().alpha(1f).setDuration(250).start();
            else glass.setAlpha(1f);
        }
        if (hero != null && heroShown) {
            hero.animate().cancel();
            if (wasHidden) hero.animate().alpha(1f).setDuration(250).start();
            else hero.setAlpha(1f);
        }
        if (wasHidden && photoFrameIdle) {
            for (View view : frameChrome) view.animate().alpha(1f).setDuration(250).start();
            wallpaper.setFrameMode(false);
        }
        resetDockIdleTimer();
    }

    /** The photo frame's EXIF caption: shown only while the dock is hidden. */
    private void updatePhotoCaption(String caption) {
        if (photoCaption == null) return;
        if (isDockHidden) {
            if (caption != null && !caption.isEmpty()) {
                if (photoCaption.getAlpha() > 0f) {
                    photoCaption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
                        photoCaption.setText(caption);
                        photoCaption.animate().alpha(1f).setDuration(350).start();
                    }).start();
                } else {
                    photoCaption.setText(caption);
                    photoCaption.animate().alpha(1f).setDuration(350).start();
                }
            } else {
                photoCaption.animate().alpha(0f).setDuration(250).start();
            }
        } else {
            photoCaption.setText(caption != null ? caption : "");
        }
    }

    // ---- the fork's widgets and type -------------------------------------------------------------

    /**
     * The chrome the photo frame hides once the dock has gone: the whole header, or with
     * {@code photo_frame_clock} the greeting and the date around the time, plus the stats line and
     * the top bar's buttons. Alpha only, so nothing moves and the clock stays exactly where it was.
     */
    private void collectFrameChrome() {
        if (!photoFrameIdle) return;
        if (!photoFrameClock) {
            addChrome(root.findViewById(R.id.leftBlock));
        } else {
            addChrome(root.findViewById(R.id.greeting));
            View clock = root.findViewById(R.id.clock);
            if (clock != null && clock.getParent() instanceof ViewGroup) {
                ViewGroup row = (ViewGroup) clock.getParent();
                for (int i = 0; i < row.getChildCount(); i++) {
                    View child = row.getChildAt(i);
                    // The time and its AM/PM are the row's only TextViews: the divider (a plain View)
                    // and the date block (a group) go with the rest of the header.
                    if (child instanceof TextView) continue;
                    addChrome(child);
                }
            }
        }
        addChrome(root.findViewById(R.id.stats));
        addChrome(root.findViewById(R.id.topButtons));
    }

    private void addChrome(View view) {
        if (view != null && !frameChrome.contains(view)) frameChrome.add(view);
    }

    /** The weather pill, as the top row's first button (last in a right-to-left layout). */
    private TextView buildWeatherPill() {
        LinearLayout topButtons = root.findViewById(R.id.topButtons);
        TextView pill = (TextView) activity.getLayoutInflater()
                .inflate(R.layout.fork_weather_pill, topButtons, false);
        boolean rtl = activity.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        topButtons.addView(pill, rtl ? topButtons.getChildCount() : 0);
        // Same end-of-row key handling upstream gives its pills (MainActivity's pillKeys).
        pill.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                activity.forkFocusTile(activity.forkLastFocused() % MainActivity.COLUMNS);
                return true;
            }
            return rtl ? keyCode == KeyEvent.KEYCODE_DPAD_RIGHT : keyCode == KeyEvent.KEYCODE_DPAD_LEFT;
        });
        if (advancedEffects) {
            pill.setOnFocusChangeListener((view, focused) -> view.animate()
                    .scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                    .setDuration(reducedMotion ? Motion.REDUCED_MS : 160).start());
        }
        return pill;
    }

    /**
     * The top bar's left end, for upstream's edge guard in MainActivity: the weather pill is inserted
     * before Inputs, so it is the end of the row whenever it is showing. Without this, Left on Inputs
     * is swallowed as "already at the left edge" and the pill is only reachable from below.
     */
    int forkTopBarLeftEnd(int upstreamLeft) {
        return weatherPill != null && weatherPill.getVisibility() == View.VISIBLE
                ? weatherPill.getId() : upstreamLeft;
    }

    private TextView buildPhotoCaption() {
        TextView caption = (TextView) activity.getLayoutInflater()
                .inflate(R.layout.fork_photo_caption, root, false);
        if (activity.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
            // The fork's Hebrew layout put the caption on the right too, with start-based margins.
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) caption.getLayoutParams();
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            lp.setMarginStart(dp(56));
            lp.setMarginEnd(0);
            caption.setLayoutParams(lp);
        }
        root.addView(caption);
        return caption;
    }

    /**
     * The fork's roomier pills: 8dp between them and 14/16dp of text padding, where upstream has 10 and
     * 16/20. Applied here so values/styles.xml stays upstream's.
     */
    private void applyPillMetrics() {
        int[] pills = {R.id.btnWeather, R.id.btnInputs, R.id.btnWifi, R.id.btnReorder,
                R.id.btnLibraryTop, R.id.btnSettings};
        for (int id : pills) {
            View pill = root.findViewById(id);
            if (pill == null) continue;
            ViewGroup.LayoutParams lp = pill.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) lp).setMarginStart(dp(8));
                pill.setLayoutParams(lp);
            }
            if (id != R.id.btnReorder && id != R.id.btnLibraryTop) {
                pill.setPaddingRelative(dp(14), pill.getPaddingTop(), dp(16), pill.getPaddingBottom());
            }
        }
    }

    /**
     * The fork's larger header type: a 16sp greeting and date, a 19sp Shamsi line and a taller divider, so
     * the header reads from the sofa. Applied here so activity_main.xml stays upstream's.
     */
    private void applyTypography() {
        View leftBlock = root.findViewById(R.id.leftBlock);
        // Only the default layout: the Hebrew one (layout-iw) has its own header and keeps upstream's type.
        if (!(leftBlock instanceof LinearLayout)
                || ((LinearLayout) leftBlock).getOrientation() != LinearLayout.VERTICAL) return;
        Typeface medium = activity.getResources().getFont(R.font.outfit_medium);
        TextView greeting = root.findViewById(R.id.greeting);
        if (greeting != null) {
            greeting.setTextColor(0xCCFFFFFF);
            greeting.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            greeting.setLetterSpacing(0.16f);
        }
        TextView shamsi = root.findViewById(R.id.shamsiDate);
        if (shamsi != null) {
            shamsi.setTypeface(medium);
            shamsi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
            shamsi.setLetterSpacing(0.02f);
        }
        TextView date = root.findViewById(R.id.date);
        if (date != null) {
            date.setTypeface(medium);
            date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            date.setLetterSpacing(0.02f);
            date.setTextColor(0xE6FFFFFF);
        }
        // The date block and the divider beside it have no ids upstream: find them from the date block's
        // parent (the header's bottom row), so no upstream layout edit is needed.
        View block = shamsi == null ? null : (View) shamsi.getParent();
        if (block != null && block.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) block.getLayoutParams();
            lp.bottomMargin = dp(6);
            block.setLayoutParams(lp);
        }
        View row = block == null ? null : (View) block.getParent();
        if (!(row instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            // The divider is the row's only plain View: the clocks are TextViews and the blocks are groups.
            if (child instanceof TextView || child instanceof ViewGroup) continue;
            if (child.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
                lp.height = dp(32);
                lp.bottomMargin = dp(6);
                child.setLayoutParams(lp);
            }
        }
    }

    private int dp(float value) {
        return Math.round(value * density);
    }
}
