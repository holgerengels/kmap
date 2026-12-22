package kmap;

import com.google.gson.*;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.regex.Matcher;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static kmap.JSON.string;
import static kmap.JsonLD.SERVER;
import static kmap.URLs.encodePath;

// http://jetty:8080/server/index/browser/Mathematik/Differentialrechnung/Differenzierbarkeit
public class IndexServlet extends JsonServlet {
    private static final Logger LOG = LoggerFactory.getLogger(IndexServlet.class);
    private Storage couch;
    private HttpClient httpClient;
    private String indexUrl;
    private volatile String cachedIndexHtml;
    private volatile long lastFetchTime = 0;
    private static final long CACHE_TTL_MS = 10_000; // 10 seconds
    private String fallback;

    @Override
    public void init() throws ServletException {
        super.init();
        couch = new Storage(properties);
        indexUrl = properties.getProperty("indexUrl", properties.getProperty("frontend.index.url", "http://frontend/app/index.html"));
        httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        fallback = loadFallbackIndex(properties.getProperty("index"));
    }

    static String loadFallbackIndex(String indexPath) {
        try {
            if (indexPath != null && !indexPath.isBlank()) {
                Path path = Paths.get(indexPath);
                if (Files.isRegularFile(path)) {
                    return Files.readString(path, StandardCharsets.UTF_8);
                }
            }

            String resource = (indexPath != null && !indexPath.isBlank())
                    ? (indexPath.startsWith("/") ? indexPath : "/" + indexPath)
                    : "/index.html";
            try (InputStream in = IndexServlet.class.getResourceAsStream(resource)) {
                if (in != null) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        catch (Exception e) {
            System.err.println("Note: Local fallback index.html not available: " + e.getMessage());
        }
        return null;
    }

    private String getIndexHtml() {
        long now = System.currentTimeMillis();
        if (cachedIndexHtml != null && (now - lastFetchTime) < CACHE_TTL_MS) {
            return cachedIndexHtml;
        }

        if (indexUrl != null && !indexUrl.isBlank() && !"none".equalsIgnoreCase(indexUrl)) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(indexUrl))
                        .timeout(Duration.ofSeconds(2))
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() == 200 && response.body() != null && !response.body().isBlank()) {
                    cachedIndexHtml = response.body();
                    lastFetchTime = now;
                    return cachedIndexHtml;
                }
                else {
                    System.err.println("Warning: GET " + indexUrl + " returned status " + response.statusCode());
                }
            }
            catch (Exception e) {
                if (cachedIndexHtml == null) {
                    System.err.println("Could not fetch index.html from " + indexUrl + ": " + e.getMessage());
                }
            }
        }

        if (cachedIndexHtml != null) {
            return cachedIndexHtml;
        }
        return fallback;
    }

    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String title = "KMap";
        String url = null;
        String description = "KMap kartographiert Wissen mit Zusammenhang";
        String image = "https://kmap.eu/app/icons/KMap.svg";
        String author = "KMap Team";
        String text = "";
        String created = null;
        String modified = null;
        String section = null;
        String keywords = null;
        String jsonld = null;

        String embeddedTopic = null;

        try {
            Server.CLIENT.set(extractClient(req));

            String pathInfo = req.getPathInfo();
            System.out.println("pathInfo = " + pathInfo);
            if (pathInfo != null) {
                String[] path = pathInfo.substring(1).split("/");
                System.out.println("path = " + Arrays.asList(path));
                String page = path.length > 0 ? path[0] : null;

                if ("browser".equals(page)) {
                    JsonObject card = null;
                    if (path.length >= 4) {
                        String subject = path[1];
                        String chapter = path[2];
                        String topic = path[3];
                        title = subject + " - " + chapter + " - " + topic;
                        url = SERVER + encodePath("app", "browser", subject, chapter, topic);
                        card = couch.loadTopic(subject, chapter, topic);
                        if (card != null) {
                            String thumb = JSON.string(card, "thumb");
                            if (thumb != null && !JsonLD.isImageFile(thumb))
                                thumb = null;
                            if (thumb != null) {
                                String thumbUrl = "https://kmap.eu/" + encodePath("server", "data", subject, chapter, topic, JSON.string(card, "thumb")) + "?instance=root";
                                if (thumb.toLowerCase().endsWith(".svg") || thumb.toLowerCase().endsWith(".svgz")) {
                                    thumbUrl += "&webp";
                                }
                                image = thumbUrl;
                            }
                            else {
                                image = "https://kmap.eu/" + encodePath("snappy", subject, chapter, topic + ".png");
                            }
                            embeddedTopic = card.toString();
                        }
                    }
                    else if (path.length == 3) {
                        String subject = path[1];
                        String chapter = path[2];
                        title = subject + " - " + chapter;
                        card = couch.loadTopic(subject, chapter, "_");
                        url = SERVER + encodePath("app", "browser", subject, chapter);
                        if (card == null) {
                            text = "<h1>" + escapeHtml(title) + "</h1><p>" + escapeHtml(description) + "</p>";
                        }
                    }
                    else if (path.length == 2) {
                        String subject = path[1];
                        title = subject;
                        description = "Wissenslandkarten zum Fach " + subject;
                        url = SERVER + encodePath("app", "browser", subject, subject);
                        text = "<h1>" + escapeHtml(title) + "</h1><p>" + escapeHtml(description) + "</p>";
                    }
                    if (card != null) {
                        String cardMeta = string(card, "meta");
                        String cardSummary = string(card, "summary");
                        String cardDescription = string(card, "description");
                        description = (cardMeta != null && !cardMeta.isBlank()) ? cardMeta
                                : (cardSummary != null && !cardSummary.isBlank()) ? cardSummary
                                : description;
                        StringBuilder textBuilder = new StringBuilder();
                        textBuilder.append("<h1>").append(escapeHtml(title)).append("</h1>");
                        if (cardSummary != null && !cardSummary.isBlank()) {
                            textBuilder.append("<p>").append(escapeHtml(cardSummary)).append("</p>");
                        }
                        if (cardDescription != null && !cardDescription.isBlank()) {
                            textBuilder.append("<div>").append(cardDescription).append("</div>");
                        }
                        text = textBuilder.toString();
                        author = string(card, "author");
                        created = JSON.date(card, "created");
                        modified = JSON.date(card, "modified");
                        section = title;
                        keywords = string(card, "keywords");
                        try {
                            jsonld = new JsonLD().articleLD(card);
                        }
                        catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                    Server.CLIENT.remove();
                }
                else if ("test".equals(page)) {
                    if (path.length >= 4) {
                        String subject = path[1];
                        String chapter = path[2];
                        String topic = path[3];
                        title = "Aufgaben zum Thema " + subject + " - " + chapter + " - " + topic;
                        url = SERVER + encodePath("app", "test", subject, chapter, topic);
                    }
                    else if (path.length == 3) {
                        String subject = path[1];
                        String chapter = path[2];
                        title = "Aufgaben zum Thema " + subject + " - " + chapter;
                        url = SERVER + encodePath("app", "test", subject, chapter);
                    }
                    else if (path.length == 2) {
                        String subject = path[1];
                        title = "Aufgaben zum Fach " + subject;
                        url = SERVER + encodePath("app", "test", subject);
                    }
                    else {
                        title = "Aufgaben auf KMap";
                        url = SERVER + encodePath("app", "test");
                    }
                    description = "Ermittle Deinen Wissensstand mit Hilfe von interaktiven Aufgaben!";
                    text = "<h1>" + escapeHtml(title) + "</h1><p>" + escapeHtml(description) + "</p>";
                }
                else if ("exercise".equals(page)) {
                    if (path.length >= 5) {
                        String subject = path[1];
                        String chapter = path[2];
                        String topic = path[3];
                        String key = path[4];
                        title = "Aufgabe " + key + " zum Thema " + subject + " - " + chapter + " - " + topic;
                        url = SERVER + encodePath("app", "exercise", subject, chapter, topic, key);
                        description = "Interaktive Aufgabe " + key + " zum Thema " + subject + " - " + chapter + " - " + topic + " auf KMap.";
                    }
                    else if (path.length == 4) {
                        String subject = path[1];
                        String chapter = path[2];
                        String topic = path[3];
                        title = "Aufgaben zum Thema " + subject + " - " + chapter + " - " + topic;
                        url = SERVER + encodePath("app", "exercise", subject, chapter, topic);
                        description = "Interaktive Aufgaben zum Thema " + subject + " - " + chapter + " - " + topic + " auf KMap.";
                    }
                    else if (path.length == 3) {
                        String subject = path[1];
                        String chapter = path[2];
                        title = "Aufgaben zum Thema " + subject + " - " + chapter;
                        url = SERVER + encodePath("app", "exercise", subject, chapter);
                        description = "Interaktive Aufgaben zum Thema " + subject + " - " + chapter + " auf KMap.";
                    }
                    else if (path.length == 2) {
                        String subject = path[1];
                        title = "Aufgaben zum Fach " + subject;
                        url = SERVER + encodePath("app", "exercise", subject);
                        description = "Interaktive Aufgaben zum Fach " + subject + " auf KMap.";
                    }
                    else {
                        title = "Aufgaben auf KMap";
                        url = SERVER + encodePath("app", "exercise");
                        description = "Ermittle Deinen Wissensstand mit Hilfe von interaktiven Aufgaben!";
                    }
                    text = "<h1>" + escapeHtml(title) + "</h1><p>" + escapeHtml(description) + "</p>";
                }
                else if ("blog".equals(page)) {
                    if (path.length == 2) {
                        String topic = path[1];
                        url = SERVER + encodePath("app", "blog", topic);
                        JsonObject card = couch.loadTopic("Blog", "Blog", topic);
                        if (card != null) {
                            String cardMeta = string(card, "meta");
                            String cardSummary = string(card, "summary");
                            String cardDescription = string(card, "description");
                            description = (cardMeta != null && !cardMeta.isBlank()) ? cardMeta
                                    : (cardSummary != null && !cardSummary.isBlank()) ? cardSummary
                                    : description;
                            author = string(card, "author");
                            created = JSON.date(card, "created");
                            modified = JSON.date(card, "modified");
                            section = title;
                            keywords = string(card, "keywords");
                            String thumb = JSON.string(card, "thumb");
                            if (thumb != null && !JsonLD.isImageFile(thumb))
                                thumb = null;
                            if (thumb != null) {
                                String thumbUrl = "https://kmap.eu/" + encodePath("server", "data", "Blog", "Blog", topic, JSON.string(card, "thumb")) + "?instance=root";
                                if (thumb.toLowerCase().endsWith(".svg")) {
                                    thumbUrl += "&webp";
                                }
                                image = thumbUrl;
                            }
                            try {
                                //jsonld = new JsonLD().postLD(card);
                            }
                            catch (Exception e) {
                                e.printStackTrace();
                            }
                            text = "<h1>" + escapeHtml(title) + "</h1>" + (cardDescription != null ? "<div>" + cardDescription + "</div>" : "<p>" + escapeHtml(description) + "</p>");
                        }
                        else {
                            title = "KMap News Blog";
                            description = "Was gibt es neues bei KMap";
                            text = "<h1>" + escapeHtml(title) + "</h1><p>" + escapeHtml(description) + "</p>";
                        }

                    }
                    else {
                        title = "KMap News Blog";
                        description = "Was gibt es neues bei KMap";
                        url = SERVER + encodePath("app", "blog");
                    }
                }
                if (url == null && page != null) {
                    String[] full = new String[path.length + 1];
                    full[0] = "app";
                    System.arraycopy(path, 0, full, 1, path.length);
                    url = SERVER + encodePath(full);
                }
                else if (url == null) {
                    url = SERVER + "app/";
                }
            }
            LOG.debug("title = {}, description = {}", title, description);
        }
        catch (Exception e) {
            LOG.error("Error rendering index page", e);
            sendError(req, resp, e);
            return;
        }
        finally {
            Server.CLIENT.remove();
        }

        boolean kcard = created != null || modified != null || section != null;
        String string = getIndexHtml();
        if (string == null) {
            resp.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Frontend index.html unavailable");
            return;
        }
        string = string.replaceFirst("<title>[^<]*</title>", "<title>" + Matcher.quoteReplacement(escapeHtml(title)) + "</title>");
        StringBuilder builder = new StringBuilder();
        builder.append("<meta name=\"description\" content=\"").append(escapeHtml(description)).append("\">");
        if (author != null)
            builder.append("<meta name=\"author\" content=\"").append(escapeHtml(author)).append("\">");
        if (keywords != null)
            builder.append("<meta name=\"keywords\" content=\"").append(escapeHtml(keywords)).append("\">");

        builder.append(kcard ? "<meta name=\"og:type\" content=\"article\">" : "<meta name=\"og:type\" content=\"website\">");
        if (url != null) {
            builder.append("<link rel=\"canonical\" href=\"").append(escapeHtml(url)).append("\">");
            builder.append("<meta property=\"og:url\" content=\"").append(escapeHtml(url)).append("\">");
        }
        builder.append("<meta property=\"og:title\" content=\"").append(escapeHtml(title)).append("\">");
        builder.append("<meta property=\"og:description\" content=\"").append(escapeHtml(description)).append("\">");
        builder.append("<meta property=\"og:image\" content=\"").append(escapeHtml(image)).append("\">");

        if (created != null)
            builder.append("<meta name=\"article:pulished_time\" content=\"").append(escapeHtml(created)).append("\">");
        if (modified != null)
            builder.append("<meta name=\"article:modified_time\" content=\"").append(escapeHtml(modified)).append("\">");
        if (section != null)
            builder.append("<meta name=\"article:section\" content=\"").append(escapeHtml(section)).append("\">");
        if (keywords != null)
            builder.append("<meta name=\"article:tag\" content=\"").append(escapeHtml(keywords)).append("\">");
        if (author != null)
            builder.append("<meta name=\"article:author\" content=\"").append(escapeHtml(author)).append("\">");

        if (embeddedTopic != null)
            builder.append("<script id=\"embedded-topic\" type=\"application/json\">").append(embeddedTopic.replace("</", "<\\/")).append("</script>");

        String metaTags = builder.toString();
        string = string.replace("<meta gen=\"\">", metaTags);
        string = string.replace("<meta gen>", metaTags);
        String jsonldTags = jsonld != null
                ? "<script id=\"ld\" type=\"application/ld+json\">" + jsonld.replace("</", "<\\/") + "</script><meta name=\"ld+generation\" content=\"server\">"
                : "";
        string = string.replace("<meta jsonld=\"\">", jsonldTags);
        string = string.replace("<meta jsonld>", jsonldTags);

        if (text != null && !text.isEmpty()) {
            string = string.replace("<ogtext></ogtext>", text);
            string = string.replace("<ogtext/>", text);
            string = string.replace("<ogtext>", text);
        }

        newSessionHeader(req, resp);
        corsHeaders(req, resp);
        resp.setContentType("text/html");
        resp.setCharacterEncoding("utf-8");
        resp.getWriter().print(string);
    }

    static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
