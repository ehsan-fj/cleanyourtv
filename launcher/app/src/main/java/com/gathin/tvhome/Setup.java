package com.gathin.tvhome;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * A copy of the owner's tile order beside the launcher's own files, where a host can pull it.
 *
 * <p>The order is the one piece of setup only the launcher holds: dock apps, hidden apps and the rest
 * live in {@code device.json} on the host already. A reinstall wipes the app's files, and that is how
 * the last one lost the custom order, so {@link #backupFile(Context)} keeps the same text in the app's
 * external files folder ({@code /sdcard/Android/data/com.gathin.tvhome/files/setup-order.txt}) on every
 * launch and every reorder. Pull it with {@code tools/tv.py 'cat …'} and push it back after a reinstall:
 * {@link #restoreIfMissing(File, File)} puts it in place before the launcher reads the order.
 *
 * <p>No permission: the app's own external folder is writable without {@code WRITE_EXTERNAL_STORAGE}.
 * The backup is a plain copy of {@code order.txt}, not a new format, so nothing can drift.
 */
final class Setup {

    private static final String TAG = "TvHome.Setup";

    /** The file name in the app's external files folder, next to {@code device.json}. */
    static final String FILE_NAME = "setup-order.txt";

    private Setup() {}

    /** Where the copy lives: the app's external folder, or its private one when no card is mounted. */
    static File backupFile(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        return new File(dir, FILE_NAME);
    }

    /** Keep the copy in step with the real order. Silent when there is no order to copy yet. */
    static void mirror(File order, File backup) {
        if (order == null || backup == null || !order.isFile()) return;
        copy(order, backup);
    }

    /**
     * After a reinstall: if the launcher has no order but a backup was pushed back, put it in place
     * before it is read. False when there was nothing to restore.
     */
    static boolean restoreIfMissing(File order, File backup) {
        if (order == null || backup == null || order.exists() || !backup.isFile()) return false;
        return copy(backup, order);
    }

    private static boolean copy(File from, File to) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            out.flush();
            return true;
        } catch (IOException e) {
            Log.w(TAG, "cannot copy " + from.getName() + " to " + to.getName() + ": " + e);
            return false;
        } finally {
            try {
                if (in != null) in.close();
            } catch (IOException ignored) {}
            try {
                if (out != null) out.close();
            } catch (IOException ignored) {}
        }
    }
}
