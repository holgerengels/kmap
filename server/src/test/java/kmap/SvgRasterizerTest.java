package kmap;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

public class SvgRasterizerTest {

    @Test
    public void testRasterizeSvgToWebp() throws Exception {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 200\" width=\"400\" height=\"200\">"
                + "<rect width=\"400\" height=\"200\" fill=\"#336699\"/>"
                + "<circle cx=\"200\" cy=\"100\" r=\"50\" fill=\"#ffcc00\"/>"
                + "</svg>";

        File tempWebp = File.createTempFile("test-svg-", ".webp");
        tempWebp.deleteOnExit();

        try (ByteArrayInputStream in = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
            SvgRasterizer.rasterizeToWebpFile(in, tempWebp, 800f);
        }

        assertTrue(tempWebp.exists());
        assertTrue(tempWebp.length() > 0);

        BufferedImage img = ImageIO.read(new FileInputStream(tempWebp));
        assertNotNull(img, "WebP image should be readable by ImageIO");
        assertEquals(800, img.getWidth(), "Width should be scaled to 800");
        assertEquals(400, img.getHeight(), "Height should be proportionally scaled to 400");
    }

    @Test
    public void testRasterizeSvgWithMissingClipReference() throws Exception {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 200\">"
                + "<g clip-path=\"url(#clip1)\">"
                + "<rect width=\"400\" height=\"200\" fill=\"#336699\"/>"
                + "</g>"
                + "</svg>";

        File tempWebp = File.createTempFile("test-svg-clip-", ".webp");
        tempWebp.deleteOnExit();

        try (ByteArrayInputStream in = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
            SvgRasterizer.rasterizeToWebpFile(in, tempWebp, 800f);
        }

        assertTrue(tempWebp.exists());
        BufferedImage img = ImageIO.read(new FileInputStream(tempWebp));
        assertNotNull(img);
        assertEquals(800, img.getWidth());
    }

    @Test
    public void testRasterizeSvgWithMissingClipInStyle() throws Exception {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 200\">"
                + "<g style=\"clip-path: url(#clip1); fill: #336699;\">"
                + "<rect width=\"400\" height=\"200\"/>"
                + "</g>"
                + "</svg>";

        File tempWebp = File.createTempFile("test-svg-style-", ".webp");
        tempWebp.deleteOnExit();

        try (ByteArrayInputStream in = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
            SvgRasterizer.rasterizeToWebpFile(in, tempWebp, 800f);
        }

        assertTrue(tempWebp.exists());
        BufferedImage img = ImageIO.read(new FileInputStream(tempWebp));
        assertNotNull(img);
        assertEquals(800, img.getWidth());
    }

    @Test
    public void testAllowsStandardSvgDoctypeAndBlocksXxeAndExternalResources() throws Exception {
        // 1. Standard W3C SVG 1.1 DOCTYPE from Inkscape/Illustrator must continue to render cleanly
        String standardDoctypeSvg = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\">"
                + "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 50\">"
                + "<rect width=\"100\" height=\"50\" fill=\"#228844\"/>"
                + "</svg>";
        BufferedImage validImg = SvgRasterizer.rasterize(
                new ByteArrayInputStream(standardDoctypeSvg.getBytes(StandardCharsets.UTF_8)), 400f);
        assertNotNull(validImg);
        assertEquals(400, validImg.getWidth());

        // 2. Verify via local loopback listener that neither XXE/DOCTYPE nor external <image xlink:href>
        //    triggers any outbound fetch during rasterization.
        java.util.concurrent.atomic.AtomicInteger connections = new java.util.concurrent.atomic.AtomicInteger(0);
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())) {
            int port = probe.getLocalPort();
            Thread acceptor = new Thread(() -> {
                try {
                    while (!probe.isClosed()) {
                        try (java.net.Socket s = probe.accept()) {
                            connections.incrementAndGet();
                        }
                    }
                } catch (Exception ignored) {
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();

            String xxeSvg = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<!DOCTYPE svg [ <!ENTITY xxe SYSTEM \"http://127.0.0.1:" + port + "/xxe\"> ]>"
                    + "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 50\">"
                    + "<text x=\"10\" y=\"25\">&xxe;</text>"
                    + "</svg>";
            try {
                SvgRasterizer.rasterize(new ByteArrayInputStream(xxeSvg.getBytes(StandardCharsets.UTF_8)), 200f);
            } catch (Exception ignored) {
                // Throwing or silently ignoring external entities are both acceptable as long as no connection occurs
            }

            String externalImgSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" "
                    + "xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"0 0 100 50\">"
                    + "<image xlink:href=\"http://127.0.0.1:" + port + "/img.png\" width=\"100\" height=\"50\"/>"
                    + "</svg>";
            try {
                SvgRasterizer.rasterize(new ByteArrayInputStream(externalImgSvg.getBytes(StandardCharsets.UTF_8)), 200f);
            } catch (Exception ignored) {
            }
        }
        assertEquals(0, connections.get(), "SVG rasterizer must never connect to external XXE or xlink:href URLs");
    }

    @Test
    public void testClampsWidthAndExtremeAspectRatioDimensions() throws Exception {
        assertEquals(SvgRasterizer.DEFAULT_WIDTH, SvgRasterizer.clampWidth(Float.NaN));
        assertEquals(SvgRasterizer.DEFAULT_WIDTH, SvgRasterizer.clampWidth(-10f));
        assertEquals(SvgRasterizer.MIN_WIDTH, SvgRasterizer.clampWidth(1f));
        assertEquals(SvgRasterizer.MAX_WIDTH, SvgRasterizer.clampWidth(999999f));

        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 200 100\">"
                + "<rect width=\"200\" height=\"100\" fill=\"#336699\"/>"
                + "</svg>";
        BufferedImage clampedImg = SvgRasterizer.rasterize(
                new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)), 50_000f);
        assertEquals((int) SvgRasterizer.MAX_WIDTH, clampedImg.getWidth());

        // Extreme aspect-ratio SVG (width 800 -> unclamped height 80,000,000) must be bounded by MAX_DIMENSION without OOM
        String tallBombSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 100000\">"
                + "<rect width=\"1\" height=\"100000\" fill=\"#000\"/>"
                + "</svg>";
        BufferedImage boundedTall = SvgRasterizer.rasterize(
                new ByteArrayInputStream(tallBombSvg.getBytes(StandardCharsets.UTF_8)), 800f);
        assertNotNull(boundedTall);
        assertTrue(boundedTall.getHeight() <= SvgRasterizer.MAX_DIMENSION,
                "Height must be capped at MAX_DIMENSION, got " + boundedTall.getHeight());
        assertTrue(boundedTall.getWidth() <= SvgRasterizer.MAX_DIMENSION);
    }
}
