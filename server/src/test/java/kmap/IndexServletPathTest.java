package kmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import static org.junit.jupiter.api.Assertions.*;

public class IndexServletPathTest {

    @Test
    public void testPathHandlingForShortUrls() {
        // Test /browser/Mathematik (path length 2)
        String[] path1 = "browser/Mathematik".split("/");
        assertEquals(2, path1.length);
        String page1 = path1[0];
        assertEquals("browser", page1);
        if ("browser".equals(page1)) {
            if (path1.length >= 4) {
                fail("Should not be topic level");
            } else if (path1.length == 3) {
                fail("Should not be chapter level");
            } else if (path1.length == 2) {
                String subject = path1[1];
                assertEquals("Mathematik", subject);
            }
        }

        // Test /test (path length 1)
        String[] path2 = "test".split("/");
        assertEquals(1, path2.length);
        String page2 = path2[0];
        assertEquals("test", page2);
        String title;
        if (path2.length >= 4) {
            title = "4";
        } else if (path2.length == 3) {
            title = "3";
        } else if (path2.length == 2) {
            title = "2";
        } else {
            title = "Aufgaben auf KMap";
        }
        assertEquals("Aufgaben auf KMap", title);
    }

    @Test
    public void testExercisePath() {
        String[] path = "exercise/Mathematik/Zufallsexperimente/Laplace-Experiment/Lostrommel".split("/");
        assertEquals(5, path.length);
        assertEquals("exercise", path[0]);
        String url = JsonLD.SERVER + URLs.encodePath("app", "exercise", path[1], path[2], path[3], path[4]);
        assertEquals("https://kmap.eu/app/exercise/Mathematik/Zufallsexperimente/Laplace-Experiment/Lostrommel", url);
    }

    @Test
    public void testIsImageFile() {
        assertTrue(JsonLD.isImageFile("test.png"));
        assertTrue(JsonLD.isImageFile("test.jpg"));
        assertTrue(JsonLD.isImageFile("test.svg"));
        assertFalse(JsonLD.isImageFile(""));
        assertFalse(JsonLD.isImageFile(null));
        assertFalse(JsonLD.isImageFile("test.ggb"));
        assertFalse(JsonLD.isImageFile("test.pdf"));
    }

    @Test
    public void testTitleReplacement() {
        String template1 = "<html><head><title>KMap - Wissen mit Zusammenhang</title></head></html>";
        String title = "Mathematik - Differentialrechnung";
        String replaced1 = template1.replaceFirst("<title>[^<]*</title>", "<title>" + Matcher.quoteReplacement(title) + "</title>");
        assertEquals("<html><head><title>Mathematik - Differentialrechnung</title></head></html>", replaced1);

        String template2 = "<html><head><title>KMap</title></head></html>";
        String replaced2 = template2.replaceFirst("<title>[^<]*</title>", "<title>" + Matcher.quoteReplacement(title) + "</title>");
        assertEquals("<html><head><title>Mathematik - Differentialrechnung</title></head></html>", replaced2);
    }

    @Test
    public void testLoadFallbackIndex(@TempDir Path tempDir) throws Exception {
        String classpathDefault = IndexServlet.loadFallbackIndex(null);
        assertNotNull(classpathDefault);
        assertTrue(classpathDefault.contains("<kmap-main></kmap-main>"));

        String classpathSlash = IndexServlet.loadFallbackIndex("/index.html");
        assertEquals(classpathDefault, classpathSlash);

        Path customFile = tempDir.resolve("custom.html");
        Files.writeString(customFile, "<html><title>Custom</title></html>");
        assertEquals("<html><title>Custom</title></html>", IndexServlet.loadFallbackIndex(customFile.toString()));

        assertNull(IndexServlet.loadFallbackIndex("/does/not/exist.html"));
    }

    @Test
    public void testEscapeHtmlPreventsMetaAndTitleBreakout() {
        String untrusted = "Mathe\"><meta http-equiv=\"refresh\" content=\"0\">&'test'";
        String escaped = IndexServlet.escapeHtml(untrusted);
        assertFalse(escaped.contains("\""), "Double quotes must be escaped");
        assertFalse(escaped.contains("<"), "Less-than must be escaped");
        assertFalse(escaped.contains(">"), "Greater-than must be escaped");
        assertFalse(escaped.contains("'"), "Single quotes must be escaped");
        assertEquals("Mathe&quot;&gt;&lt;meta http-equiv=&quot;refresh&quot; content=&quot;0&quot;&gt;&amp;&#39;test&#39;", escaped);
    }
}
