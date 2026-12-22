package kmap;

import org.apache.batik.anim.dom.SAXSVGDocumentFactory;
import org.apache.batik.bridge.EmbededExternalResourceSecurity;
import org.apache.batik.bridge.ExternalResourceSecurity;
import org.apache.batik.bridge.NoLoadScriptSecurity;
import org.apache.batik.bridge.ScriptSecurity;
import org.apache.batik.bridge.UserAgent;
import org.apache.batik.dom.util.DocumentFactory;
import org.apache.batik.transcoder.SVGAbstractTranscoder;
import org.apache.batik.transcoder.TranscoderException;
import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.image.ImageTranscoder;
import org.apache.batik.transcoder.image.PNGTranscoder;
import org.apache.batik.util.ParsedURL;
import org.apache.commons.io.IOUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.w3c.dom.DOMImplementation;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import javax.imageio.ImageIO;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SvgRasterizer {
    public static final float DEFAULT_WIDTH = 800f;
    public static final float MIN_WIDTH = 16f;
    public static final float MAX_WIDTH = 2400f;
    static final int MAX_DIMENSION = 4096;
    static final long MAX_PIXELS = (long) MAX_DIMENSION * MAX_DIMENSION;

    public static float clampWidth(float requestedWidth) {
        if (!Float.isFinite(requestedWidth) || requestedWidth <= 0f) {
            return DEFAULT_WIDTH;
        }
        return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, requestedWidth));
    }

    private static XMLReader createHardenedXmlReader() throws TranscoderException {
        try {
            SAXParserFactory spf = SAXParserFactory.newInstance();
            spf.setNamespaceAware(true);
            spf.setValidating(false);
            spf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            spf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            spf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            spf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            XMLReader reader = spf.newSAXParser().getXMLReader();
            try {
                reader.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            } catch (SAXException ignored) {
            }
            try {
                reader.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            } catch (SAXException ignored) {
            }
            return reader;
        } catch (ParserConfigurationException | SAXException e) {
            throw new TranscoderException(e);
        }
    }

    private static class HardenedSvgDocumentFactory extends SAXSVGDocumentFactory {
        HardenedSvgDocumentFactory(String parser) {
            super(parser);
        }

        @Override
        public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            InputSource bundled = super.resolveEntity(publicId, systemId);
            if (bundled != null) {
                return bundled;
            }
            // Block arbitrary external entity / DTD resolution (return empty source instead of fetching systemId)
            return new InputSource(new StringReader(""));
        }
    }

    private static class BufferedImageTranscoder extends ImageTranscoder {
        private BufferedImage image = null;

        BufferedImageTranscoder() {
            hints.put(SVGAbstractTranscoder.KEY_ALLOW_EXTERNAL_RESOURCES, Boolean.FALSE);
            hints.put(SVGAbstractTranscoder.KEY_EXECUTE_ONLOAD, Boolean.FALSE);
            hints.put(SVGAbstractTranscoder.KEY_ALLOWED_SCRIPT_TYPES, "");
            hints.put(SVGAbstractTranscoder.KEY_MAX_WIDTH, (float) MAX_DIMENSION);
            hints.put(SVGAbstractTranscoder.KEY_MAX_HEIGHT, (float) MAX_DIMENSION);
        }

        @Override
        protected UserAgent createUserAgent() {
            return new SVGAbstractTranscoderUserAgent() {
                @Override
                public ExternalResourceSecurity getExternalResourceSecurity(ParsedURL resourceURL, ParsedURL docURL) {
                    // Allow only inline data: URIs; block all file:, http:, https:, jar: external loads
                    return new EmbededExternalResourceSecurity(resourceURL);
                }

                @Override
                public ScriptSecurity getScriptSecurity(String scriptType, ParsedURL scriptURL, ParsedURL docURL) {
                    return new NoLoadScriptSecurity(scriptType);
                }
            };
        }

        @Override
        protected DocumentFactory createDocumentFactory(DOMImplementation domImpl, String parserClassname) {
            return new HardenedSvgDocumentFactory(parserClassname);
        }

        @Override
        public BufferedImage createImage(int width, int height) {
            if (width <= 0 || height <= 0
                    || width > MAX_DIMENSION || height > MAX_DIMENSION
                    || (long) width * (long) height > MAX_PIXELS) {
                throw new IllegalArgumentException("SVG dimensions out of bounds: " + width + "x" + height);
            }
            return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        }

        @Override
        public void writeImage(BufferedImage img, TranscoderOutput output) {
            this.image = img;
        }

        public BufferedImage getBufferedImage() {
            return image;
        }
    }

    public static BufferedImage rasterize(InputStream svgStream, float width) throws TranscoderException {
        float safeWidth = clampWidth(width);
        byte[] bytes;
        try {
            bytes = IOUtils.toByteArray(svgStream);
        } catch (IOException e) {
            throw new TranscoderException(e);
        }

        try {
            return doRasterize(bytes, safeWidth);
        } catch (TranscoderException e) {
            // Attempt recovery by sanitizing broken references like missing #clip1, #mask1, etc.
            byte[] sanitized = sanitizeSvg(bytes);
            if (sanitized != bytes) {
                return doRasterize(sanitized, safeWidth);
            }
            throw e;
        }
    }

    private static BufferedImage doRasterize(byte[] svgBytes, float width) throws TranscoderException {
        BufferedImageTranscoder transcoder = new BufferedImageTranscoder();
        if (width > 0) {
            transcoder.addTranscodingHint(PNGTranscoder.KEY_WIDTH, width);
        }
        TranscoderInput input = new TranscoderInput(new ByteArrayInputStream(svgBytes));
        input.setXMLReader(createHardenedXmlReader());
        input.setURI("https://kmap.invalid/kmap.svg");
        transcoder.transcode(input, null);
        return transcoder.getBufferedImage();
    }

    public static byte[] sanitizeSvg(byte[] svgBytes) {
        try {
            Document doc = Jsoup.parse(new ByteArrayInputStream(svgBytes), "UTF-8", "", Parser.xmlParser());
            doc.outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml);

            Set<String> existingIds = new HashSet<>();
            for (Element el : doc.select("[id]")) {
                String id = el.id();
                if (id != null && !id.trim().isEmpty()) {
                    existingIds.add(id.trim());
                }
            }

            Pattern urlPattern = Pattern.compile("url\\(\\s*['\"]?#([^)'\"]+)['\"]?\\s*\\)");
            boolean modified = false;

            for (Element el : doc.getAllElements()) {
                for (Attribute attr : el.attributes().asList()) {
                    String val = attr.getValue();
                    if (val == null || !val.contains("#")) {
                        continue;
                    }

                    if ("style".equalsIgnoreCase(attr.getKey())) {
                        Matcher matcher = urlPattern.matcher(val);
                        StringBuffer sb = new StringBuffer();
                        boolean styleChanged = false;
                        while (matcher.find()) {
                            String refId = matcher.group(1);
                            if (!existingIds.contains(refId)) {
                                matcher.appendReplacement(sb, "none");
                                styleChanged = true;
                            } else {
                                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(0)));
                            }
                        }
                        matcher.appendTail(sb);
                        if (styleChanged) {
                            el.attr(attr.getKey(), sb.toString());
                            modified = true;
                        }
                    } else {
                        Matcher matcher = urlPattern.matcher(val);
                        if (matcher.find()) {
                            String refId = matcher.group(1);
                            if (!existingIds.contains(refId)) {
                                el.removeAttr(attr.getKey());
                                modified = true;
                            }
                        } else if (("href".equalsIgnoreCase(attr.getKey()) || attr.getKey().toLowerCase().endsWith(":href")) && val.startsWith("#")) {
                            String refId = val.substring(1);
                            if (!existingIds.contains(refId)) {
                                el.removeAttr(attr.getKey());
                                modified = true;
                            }
                        }
                    }
                }
            }

            return modified ? doc.outerHtml().getBytes(StandardCharsets.UTF_8) : svgBytes;
        } catch (Exception e) {
            return svgBytes;
        }
    }

    public static void rasterizeToWebp(InputStream svgStream, OutputStream webpOut, float width) throws IOException, TranscoderException {
        BufferedImage img = rasterize(svgStream, width);
        if (img == null) {
            throw new IOException("Failed to transcode SVG to BufferedImage");
        }
        boolean written = ImageIO.write(img, "webp", webpOut);
        if (!written) {
            throw new IOException("No ImageWriter found for WebP format");
        }
    }

    public static void rasterizeToWebpFile(InputStream svgStream, File webpFile, float width) throws IOException, TranscoderException {
        File parent = webpFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tempFile = new File(parent, webpFile.getName() + ".tmp." + System.nanoTime());
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tempFile))) {
            rasterizeToWebp(svgStream, out, width);
        } catch (IOException | TranscoderException | RuntimeException e) {
            tempFile.delete();
            throw e;
        }
        if (!tempFile.renameTo(webpFile)) {
            if (webpFile.delete() && tempFile.renameTo(webpFile)) {
                return;
            }
            throw new IOException("Failed to rename temporary WebP file to " + webpFile);
        }
    }
}
