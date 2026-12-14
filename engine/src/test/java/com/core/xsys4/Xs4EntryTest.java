package com.core.xsys4;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class Xs4EntryTest {
    private static final byte[] COMPRESSED_HEADER = {'A', 'I', '2', 0, 0, 0, 0, 0};

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void selectsExplicitIniAndRejectsOutsideOrMissingFiles() throws IOException {
        File root = temp.newFolder();
        File standard = new File(root, "SYSTEM40.INI");
        File explicit = new File(root, "Custom.ini");
        Files.createFile(standard.toPath());
        Files.createFile(explicit.toPath());
        assertEquals(standard.getCanonicalFile(), Xs4Entry.resolve(root, null));
        assertEquals(explicit.getCanonicalFile(), Xs4Entry.resolve(root, "Custom.ini"));
        assertNull(Xs4Entry.resolve(root, "../Custom.ini"));
        assertNull(Xs4Entry.resolve(root, "Missing.ini"));
    }

    @Test public void choosesASingleRecognizedAinAndRequiresSelectionWhenAmbiguous() throws IOException {
        File root = temp.newFolder();
        Files.createFile(new File(root, "Empty.ain").toPath());
        File first = new File(root, "First.ain");
        Files.write(first.toPath(), COMPRESSED_HEADER);
        assertEquals(first.getCanonicalFile(), Xs4Entry.resolve(root, null));
        File second = new File(root, "Second.ain");
        Files.write(second.toPath(), COMPRESSED_HEADER);
        assertNull(Xs4Entry.resolve(root, null));
        assertEquals(second.getCanonicalFile(), Xs4Entry.resolve(root, "Second.ain"));
    }
}
