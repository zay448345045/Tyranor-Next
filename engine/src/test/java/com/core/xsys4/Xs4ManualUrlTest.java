package com.core.xsys4;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class Xs4ManualUrlTest {
    private static final String ORIGIN = "https://appassets.androidplatform.net";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File game;
    private File manual;
    private File outside;
    private File index;

    @Before public void setUp() throws IOException {
        game = temp.newFolder("game").getCanonicalFile();
        manual = new File(game, "Manual");
        assertTrue(new File(manual, "sub").mkdirs());
        index = write(new File(manual, "index.html"));
        write(new File(manual, "sub/page.html"));
        assertTrue(new File(game, "images").mkdirs());
        write(new File(game, "images/a b.png"));
        outside = write(new File(game.getParentFile(), "outside.html"));
    }

    @Test public void readsManualPagesAndSiblingGameResources() {
        assertEquals(index, resolve("/Manual/index.html?anchor#top"));
        assertEquals(new File(manual, "sub/page.html"), resolve("/Manual/sub/page.html"));
        assertEquals(new File(game, "images/a b.png"), resolve("/Manual/../images/a%20b.png"));
    }

    @Test public void rejectsNonLocalOriginsAndMalformedUrls() {
        String[] blocked = {
                "http://appassets.androidplatform.net/Manual/index.html",
                "https://appassets.androidplatform.net.evil.example/Manual/index.html",
                "https://appassets.androidplatform.net:444/Manual/index.html",
                "https://user@appassets.androidplatform.net/Manual/index.html",
                outside.toURI().toString(),
                "content://com.example/Manual/index.html",
                "data:text/html,hi",
                "index.html",
                "",
                null,
        };
        for (String url : blocked) {
            assertNull(url, Xs4ManualActivity.resolveManualResource(game, url));
        }
        assertNull(Xs4ManualActivity.resolveManualResource(null, ORIGIN + "/Manual/index.html"));
    }

    @Test public void externalLinksRequireHttpOrHttpsAndAHost() {
        assertTrue(Xs4ManualActivity.isExternalWebLink("https://example.org/path?a=b#top"));
        assertTrue(Xs4ManualActivity.isExternalWebLink("http://localhost:8080/help"));
        assertFalse(Xs4ManualActivity.isExternalWebLink(ORIGIN + "/Manual/index.html"));
        assertFalse(Xs4ManualActivity.isExternalWebLink("https://user@example.org"));
        assertFalse(Xs4ManualActivity.isExternalWebLink("https:///index.html"));
        assertFalse(Xs4ManualActivity.isExternalWebLink("javascript:void(0)"));
        assertFalse(Xs4ManualActivity.isExternalWebLink("intent://example.org/#Intent;end"));
    }

    @Test public void rejectsTraversalOutsideGameIncludingPercentEncoded() throws IOException {
        File similarPrefix = temp.newFolder("gameX");
        write(new File(similarPrefix, "index.html"));
        assertNull(resolve("/Manual/../../outside.html"));
        assertNull(resolve("/Manual/%2e%2e/%2e%2e/outside.html"));
        assertNull(resolve("/..%2foutside.html"));
        assertNull(resolve("/../gameX/index.html"));
    }

    @Test public void rejectsFoldersAndMissingFiles() {
        assertNull(resolve("/"));
        assertNull(resolve("/Manual"));
        assertNull(resolve("/Manual/missing.html"));
    }

    @Test public void rejectsSymlinkedFileEscapingGameDirectory() throws IOException {
        Files.createSymbolicLink(new File(manual, "escape.html").toPath(), outside.toPath());
        assertNull(resolve("/Manual/escape.html"));
    }

    @Test public void rejectsSymlinkedDirectoryEscapingGameDirectory() throws IOException {
        Files.createSymbolicLink(new File(manual, "out").toPath(), game.getParentFile().toPath());
        assertNull(resolve("/Manual/out/outside.html"));
    }

    @Test public void allowsSymlinkToSiblingResourceInsideGameDirectory() throws IOException {
        File resource = new File(game, "images/a b.png");
        Files.createSymbolicLink(new File(manual, "alias.png").toPath(), resource.toPath());
        assertEquals(resource, resolve("/Manual/alias.png"));
    }

    @Test public void caseVariantIsAllowedOnCaseInsensitiveFilesystem() {
        Assume.assumeTrue("需要大小写不敏感文件系统", caseInsensitiveFilesystem());
        assertNotNull(resolve("/manual/index.html"));
    }

    @Test public void caseVariantIsRejectedOnCaseSensitiveFilesystem() {
        Assume.assumeFalse("需要大小写敏感文件系统", caseInsensitiveFilesystem());
        assertNull(resolve("/manual/index.html"));
    }

    @Test public void initialEntryStaysWithinManualAndGame() throws IOException {
        assertFalse(Xs4ManualActivity.isInsideManualDir(manual, manual));
        assertTrue(Xs4ManualActivity.isValidEntry(game, manual, index));
        assertFalse(Xs4ManualActivity.isValidEntry(game, manual, outside));
        assertFalse(Xs4ManualActivity.isValidEntry(game, game.getParentFile(), outside));
        File indexOutsideManual = write(new File(game, "index.html"));
        assertFalse(Xs4ManualActivity.isValidEntry(game, manual, indexOutsideManual));
    }

    private File resolve(String path) {
        return Xs4ManualActivity.resolveManualResource(game, ORIGIN + path);
    }

    /** 以已存在的 Manual 目录的大小写变体探测：能找到即为大小写不敏感。 */
    private boolean caseInsensitiveFilesystem() {
        return new File(game, "manual/index.html").exists();
    }

    private static File write(File file) throws IOException {
        Files.write(file.toPath(), new byte[] { 1 });
        return file;
    }
}
