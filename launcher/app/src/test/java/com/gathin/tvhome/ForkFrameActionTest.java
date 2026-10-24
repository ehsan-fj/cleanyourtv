package com.gathin.tvhome;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The photo frame's key layout: Left and Right step the photos, OK and play/pause pause the
 * slideshow, every other key only wakes Home. Pinned here because a key that quietly wakes the
 * frame instead of stepping a photo is the failure nobody notices until the family complains.
 */
public class ForkFrameActionTest {

    @Test
    public void leftAndRightStepThePhotos() {
        assertEquals(ForkHome.FRAME_LEFT, ForkHome.frameAction(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN));
        assertEquals(ForkHome.FRAME_RIGHT, ForkHome.frameAction(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN));
    }

    @Test
    public void okPausesAndResumes() {
        assertEquals(ForkHome.FRAME_PAUSE, ForkHome.frameAction(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN));
        assertEquals(ForkHome.FRAME_PAUSE, ForkHome.frameAction(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN));
        assertEquals(ForkHome.FRAME_PAUSE, ForkHome.frameAction(KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.ACTION_DOWN));
        assertEquals(ForkHome.FRAME_PAUSE, ForkHome.frameAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN));
    }

    @Test
    public void everyOtherKeyOnlyWakesHome() {
        for (int keyCode : new int[]{KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_TV_INPUT}) {
            assertEquals("key " + keyCode, ForkHome.FRAME_WAKE, ForkHome.frameAction(keyCode, KeyEvent.ACTION_DOWN));
        }
    }

    @Test
    public void releasesDoNothingSoTheDownAlreadyActed() {
        for (int keyCode : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP}) {
            assertEquals("key " + keyCode, ForkHome.FRAME_NONE, ForkHome.frameAction(keyCode, KeyEvent.ACTION_UP));
        }
    }
}
