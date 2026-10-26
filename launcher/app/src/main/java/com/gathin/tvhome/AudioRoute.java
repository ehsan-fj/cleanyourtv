package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The audio route: what the launcher asks the TV to do, and what it is doing right now.
 *
 * <p>Two routing systems sit side by side on this Sony. Sony's Bravia Sync picks between the TV's own
 * speakers and an ARC/CEC sound bar (the IPC in {@link AudioSystemEnforcer}); Android's A2DP picks the
 * Bluetooth headphones. They are independent, which is why forcing the sound bar while headphones are
 * connected plays out of both.
 *
 * <p>Until now the launcher always forced the sound bar on boot, screen-on and Home resume, and gave way
 * to the TV speakers while headphones were connected. That is {@link #AUTO}. A manual choice is saved in
 * the launcher's settings and the automatic paths leave it alone until the owner picks Auto again.
 *
 * <p>The route actually in effect is read back, not assumed: headphones when A2DP is up, otherwise Sony's
 * own flag ({@code hdmi_system_audio_control_enabled}, 1 = audio system, 0 = TV speakers).
 */
final class AudioRoute {

    static final String KEY = "audio_route";
    static final String AUTO = "auto";
    static final String BAR = "bar";
    static final String TV = "tv";
    static final String PHONES = "phones";

    private AudioRoute() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    /** The saved choice: Auto unless the owner picked a route. */
    static String mode(Context context) {
        String saved = prefs(context).getString(KEY, AUTO);
        if (BAR.equals(saved) || TV.equals(saved) || PHONES.equals(saved)) return saved;
        return AUTO;
    }

    static void setMode(Context context, String mode) {
        prefs(context).edit().putString(KEY, mode).apply();
    }

    /**
     * Put the saved route into effect. Called where the automatic path used to run unconditionally
     * (boot, screen-on, Home resume), so a manual choice is what actually happens then.
     */
    static void apply(Context context, long delayMillis) {
        if (context == null) return;
        switch (mode(context)) {
            case BAR:
                AudioSystemEnforcer.setAudioMode(context, AudioSystemEnforcer.MODE_AUDIO_SYSTEM, delayMillis);
                break;
            case TV:
                AudioSystemEnforcer.setAudioMode(context, AudioSystemEnforcer.MODE_TV_SPEAKERS, delayMillis);
                break;
            case PHONES:
                // Sony's side goes quiet, Android sends the stream to the headset.
                AudioSystemEnforcer.setAudioMode(context, AudioSystemEnforcer.MODE_TV_SPEAKERS, delayMillis);
                BluetoothAudioControl.connectHeadphones(context);
                break;
            default:
                AudioSystemEnforcer.ensureAudioSystem(context, delayMillis);
                break;
        }
    }

    /**
     * The route in effect now: {@link #PHONES} when A2DP is up, else Sony's own flag, else the saved
     * choice when the flag cannot be read.
     */
    static String current(Context context) {
        if (AudioSystemEnforcer.isA2dpConnected(context)) return PHONES;
        int sony = AudioSystemEnforcer.sonyAudioSystemOn(context);
        if (sony == 1) return BAR;
        if (sony == 0) return TV;
        return mode(context);
    }

    /** True when the owner picked a route by hand, so Bluetooth's own switching must keep its hands off. */
    static boolean isManual(Context context) {
        return !AUTO.equals(mode(context));
    }
}
