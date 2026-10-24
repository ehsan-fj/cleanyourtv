package com.gathin.tvhome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The tile order's copy: kept in step on every save, and put back only when the launcher has no order
 * of its own (the reinstall case). No Android calls, so the copy is tested as a copy.
 */
public class SetupTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void mirrorCopiesTheOrderOnce() throws Exception {
        File order = folder.newFile("order.txt");
        Files.write(order.toPath(), "tvhome-order 1\ndock com.a\ncom.a\n".getBytes(StandardCharsets.UTF_8));
        File backup = new File(folder.getRoot(), "setup-order.txt");

        Setup.mirror(order, backup);

        assertTrue(backup.isFile());
        assertEquals(read(order), read(backup));
    }

    @Test
    public void mirrorDoesNothingWithoutAnOrder() throws Exception {
        File backup = new File(folder.getRoot(), "setup-order.txt");
        Setup.mirror(new File(folder.getRoot(), "absent.txt"), backup);
        assertFalse(backup.exists());
    }

    @Test
    public void restoreFillsOnlyAMissingOrder() throws Exception {
        File backup = folder.newFile("setup-order.txt");
        Files.write(backup.toPath(), "tvhome-order 1\ndock com.a\ncom.a\n".getBytes(StandardCharsets.UTF_8));

        File order = new File(folder.getRoot(), "order.txt");
        assertTrue(Setup.restoreIfMissing(order, backup));
        assertEquals(read(backup), read(order));

        // The owner's own order is never overwritten by the copy.
        Files.write(order.toPath(), "tvhome-order 1\ndock com.b\ncom.b\n".getBytes(StandardCharsets.UTF_8));
        assertFalse(Setup.restoreIfMissing(order, backup));
        assertEquals("tvhome-order 1\ndock com.b\ncom.b\n", read(order));
    }

    @Test
    public void restoreWithoutABackupIsANoOp() throws Exception {
        File order = new File(folder.getRoot(), "order.txt");
        assertFalse(Setup.restoreIfMissing(order, new File(folder.getRoot(), "absent.txt")));
        assertFalse(order.exists());
    }
}
