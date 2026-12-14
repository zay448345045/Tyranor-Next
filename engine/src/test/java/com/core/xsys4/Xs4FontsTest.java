package com.core.xsys4;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class Xs4FontsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void autoDoesNotOverrideGameEncoding() {
        assertEquals("gbk", Xs4Fonts.explicitEncoding(" GBK "));
        assertEquals("sjis", Xs4Fonts.explicitEncoding("sjis"));
        assertNull(Xs4Fonts.explicitEncoding("auto"));
        assertNull(Xs4Fonts.explicitEncoding(null));
        assertNull(Xs4Fonts.explicitEncoding("utf8"));
    }

    @Test public void collectionFaceIsPassedWithItsPath() throws IOException {
        String collection = temp.newFile("font.TTC").getAbsolutePath();
        assertEquals(collection + ":3", Xs4Fonts.argument(collection, 3));
        assertEquals(collection, Xs4Fonts.argument(collection, -1));
        assertEquals(collection, Xs4Fonts.argument(collection, 65536));
        String single = temp.newFile("font.ttf").getAbsolutePath();
        assertEquals(single, Xs4Fonts.argument(single, 3));
    }

    @Test public void unusableOverridesLeaveNativeFallbackAvailable() throws IOException {
        assertNull(Xs4Fonts.argument("relative.ttf", 0));
        assertNull(Xs4Fonts.argument(new File(temp.getRoot(), "missing.ttf").getPath(), 0));
        assertNull(Xs4Fonts.argument(temp.newFolder("directory.ttf").getAbsolutePath(), 0));
        assertNull(Xs4Fonts.argument(temp.newFile("wrong.txt").getAbsolutePath(), 0));
    }

    @Test public void fnlUsesASeparateFontOption() throws IOException {
        String fnl = temp.newFile("font.fnl").getAbsolutePath();
        assertEquals(fnl, Xs4Fonts.fnlArgument(fnl));
        assertNull(Xs4Fonts.argument(fnl, 0));
    }
}
