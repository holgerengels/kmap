package kmap;


import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.commons.io.IOUtils;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Created by holger on 09.05.16.
 */

public class DataServlet
    extends JsonServlet
{
    private Storage couch;

    @Override
    public void init() throws ServletException {
        super.init();
        couch = new Storage(properties);
    }

    protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
        try {
            Server.CLIENT.set(extractClient(req));

            req.setCharacterEncoding("UTF-8");
            String subjects = req.getParameter("subjects");
            String subject = req.getParameter("subject");
            String load = req.getParameter("load");
            String search = req.getParameter("search");
            String dependencies = req.getParameter("dependencies");
            String tree = req.getParameter("tree");
            String chapters = req.getParameter("chapters");
            String topics = req.getParameter("topics");
            String latest = req.getParameter("latest");
            String number = req.getParameter("number");
            String file = req.getPathInfo();
            String chapter = req.getParameter("chapter");
            String topic = req.getParameter("topic");
            if (subjects != null) {
                log("subjects");
                JsonArray result = couch.loadSubjects();
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (load != null) {
                log("load " + subject + " - " + load);
                JsonObject board = couch.chapter(subject, load);
                if (board != null)
                    writeResponse(req, resp, board);
            }
            else if (search != null) {
                log("search = " + search);
                JsonArray result = couch.search(search);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (dependencies != null) {
                log("dependencies = " + dependencies);
                JsonObject result = couch.dependencies(subject);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (tree != null) {
                log("tree = " + tree);
                JsonArray result = couch.tree(subject);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (chapters != null) {
                log("chapters = " + chapters);
                JsonArray result = couch.chapters(subject);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (topics != null) {
                log("topics = " + topics);
                JsonArray result = "all".equals(topics) ? couch.topics(subject) : couch.topics(subject, topics);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (latest != null) {
                int n = number != null ? Math.clamp(Integer.parseInt(number), 1, 1000) : 3;
                log("latest = " + latest + " " + n);
                JsonArray result = couch.latest(latest, n, false);
                if (result != null)
                    writeResponse(req, resp, result);
            }
            else if (file != null) {
                log("load file = " + file);
                String[] split = file.split("/");
                String[] dirs = Arrays.copyOfRange(split, 1, split.length);

                corsHeaders(req, resp);

                boolean webpRequested = req.getParameter("webp") != null;
                String fileName = dirs.length > 0 ? dirs[dirs.length - 1] : "";
                boolean isSvg = fileName.toLowerCase().endsWith(".svg");

                if (dirs.length < 4) {
                    sendError(req, resp, HttpServletResponse.SC_NOT_FOUND, "Invalid attachment path");
                    return;
                }

                if (webpRequested && isSvg) {
                    float width = SvgRasterizer.DEFAULT_WIDTH;
                    String widthParam = req.getParameter("width");
                    if (widthParam != null) {
                        try {
                            width = Float.parseFloat(widthParam);
                        } catch (NumberFormatException ignored) {}
                    }
                    width = SvgRasterizer.clampWidth(width);
                    sendSvgAsWebp(resp, dirs, width);
                }
                else {
                    boolean found = couch.loadAttachment(attachment -> {
                        sendAttachment(resp, attachment);
                    }, dirs);
                    if (!found) {
                        sendError(req, resp, HttpServletResponse.SC_NOT_FOUND, "Attachment not found");
                    }
                }
            }
            else if (topic != null) {
                log("load topic = " + topic);
                JsonObject card = couch.loadTopic(subject, chapter, topic);
                if (card != null)
                    writeResponse(req, resp, card);
            }
        }
        catch (Exception e) {
            String referrer = req.getHeader("referer");
            if (referrer != null)
                System.err.println(referrer);
            e.printStackTrace(System.err);
            sendError(req, resp, e);
        }
        finally {
            Server.CLIENT.remove();
        }
    }

    private void sendAttachment(HttpServletResponse resp, AttachmentInputStream attachment) {
        String fileName = attachment.fileName != null ? attachment.fileName.replaceAll("[\"\\\\\\r\\n]", "_") : "attachment";
        String mimeType = attachment.mimeType != null ? attachment.mimeType : MimeTypes.guessType(fileName);
        resp.setContentType(mimeType);
        resp.setContentLength((int) attachment.contentLength);
        resp.setHeader("X-Content-Type-Options", "nosniff");
        if (!"text/html".equals(mimeType))
            resp.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
        resp.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        resp.setHeader("Expires", "0");
        resp.setHeader("Pragma", "no-cache");
        try {
            long millis = System.currentTimeMillis();
            IOUtils.copy(attachment.stream, resp.getOutputStream());
            resp.getOutputStream().flush();
            System.out.println("millis = " + (System.currentTimeMillis() - millis));
        }
        catch (Exception e) {
            e.printStackTrace(System.err);
            throw new RuntimeException(e);
        }
    }

    private void sendSvgAsWebp(HttpServletResponse resp, String[] dirs, float width) throws IOException {
        File cacheDir = new File(properties.getProperty("cache", System.getProperty("java.io.tmpdir") + File.separator + "kmap-cache"), "webp");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }

        boolean found = couch.loadAttachment(attachment -> {
            try {
                java.nio.file.Path cacheBase = cacheDir.toPath().toAbsolutePath().normalize();
                String digestPart = attachment.digest != null ? attachment.digest.replaceAll("[^a-zA-Z0-9]", "") : "nodigest";
                String safePrefix = String.join("_", dirs).replaceAll("[^a-zA-Z0-9._-]", "_").replace("..", "_");
                String safeName = safePrefix + "." + digestPart + "." + (int) width + ".webp";
                java.nio.file.Path cachedPath = cacheBase.resolve(safeName).normalize();
                if (!cachedPath.startsWith(cacheBase)) {
                    throw new SecurityException("Invalid cache file path");
                }
                File cachedFile = cachedPath.toFile();

                if (cachedFile.exists()) {
                    resp.setContentType("image/webp");
                    resp.setContentLength((int) cachedFile.length());
                    resp.setHeader("Cache-Control", "public, max-age=86400");
                    try (InputStream fis = new BufferedInputStream(new FileInputStream(cachedFile))) {
                        IOUtils.copy(fis, resp.getOutputStream());
                    }
                    resp.getOutputStream().flush();
                    return;
                }

                byte[] rawBytes = IOUtils.toByteArray(attachment.stream);
                try {
                    SvgRasterizer.rasterizeToWebpFile(new ByteArrayInputStream(rawBytes), cachedFile, width);
                    resp.setContentType("image/webp");
                    resp.setContentLength((int) cachedFile.length());
                    resp.setHeader("Cache-Control", "public, max-age=86400");
                    try (InputStream fis = new BufferedInputStream(new FileInputStream(cachedFile))) {
                        IOUtils.copy(fis, resp.getOutputStream());
                    }
                    resp.getOutputStream().flush();
                }
                catch (Exception rasterErr) {
                    System.err.println("Failed to rasterize SVG to WebP, falling back to original SVG: " + rasterErr.getMessage());
                    sendAttachmentBytes(resp, rawBytes, attachment.fileName, attachment.mimeType);
                }
            }
            catch (Exception e) {
                e.printStackTrace(System.err);
                throw new RuntimeException(e);
            }
        }, dirs);

        if (!found) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void sendAttachmentBytes(HttpServletResponse resp, byte[] data, String fileName, String mimeType) throws IOException {
        String type = mimeType != null ? mimeType : MimeTypes.guessType(fileName);
        resp.setContentType(type);
        resp.setContentLength(data.length);
        resp.setHeader("X-Content-Type-Options", "nosniff");
        resp.setHeader("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'");
        resp.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        if (type == null || !type.startsWith("image/")) {
            resp.setHeader("X-Robots-Tag", "noindex");
        }
        resp.getOutputStream().write(data);
        resp.getOutputStream().flush();
    }
}
