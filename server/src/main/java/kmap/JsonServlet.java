package kmap;

import com.google.gson.JsonElement;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public class JsonServlet extends HttpServlet {
    private static final Logger LOG = LoggerFactory.getLogger(JsonServlet.class);
    protected Properties properties;
    protected Authentication authentication;

    @Override
    public void init() throws ServletException {
        super.init();
        try {
            properties = new Properties();
            properties.putAll(Config.get());
            getServletContext().setAttribute("properties", properties);
            authentication = new Authentication(properties);
        }
        catch (IOException e) {
            throw new ServletException(e);
        }
    }

    protected String getProperty(String key) {
        String value = properties.getProperty(key);
        if (value == null)
            System.err.println("WARNING: Property " + key + " is not configured");
        return value;
    }

    @Override
    protected void doOptions(HttpServletRequest request, HttpServletResponse resp) {
        newSessionHeader(request, resp);
        corsHeaders(request, resp);
    }

    static protected void writeResponse(HttpServletRequest request, HttpServletResponse resp, JsonElement object) throws IOException {
        newSessionHeader(request, resp);
        corsHeaders(request, resp);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("utf-8");
        resp.getWriter().print(object.toString());
    }

    static void sendError(HttpServletRequest req, HttpServletResponse resp, Exception e) {
        LOG.error("Internal server error on {} {}", req.getMethod(), req.getRequestURI(), e);
        if (resp.isCommitted()) {
            return;
        }
        newSessionHeader(req, resp);
        corsHeaders(req, resp);
        resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        resp.setContentType("text/plain");
        resp.setCharacterEncoding("utf-8");
        try {
            resp.getWriter().print("Internal server error");
        }
        catch (IOException ex) {
            LOG.debug("Failed writing 500 response", ex);
        }
    }

    static class PayloadTooLargeException extends IOException {
        PayloadTooLargeException(int maxBytes) {
            super("Payload exceeds limit of " + maxBytes + " bytes");
        }
    }

    static String readBoundedBody(HttpServletRequest req, int maxBytes) throws IOException {
        int contentLength = req.getContentLength();
        if (contentLength > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
        }
        InputStream in = req.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(Math.max(contentLength, 256), maxBytes));
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new PayloadTooLargeException(maxBytes);
            }
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    static void sendError(HttpServletRequest req, HttpServletResponse resp, int status, String message) {
        newSessionHeader(req, resp);
        corsHeaders(req, resp);
        resp.setStatus(status);
        resp.setContentType("text/plain");
        resp.setCharacterEncoding("utf-8");
        try {
            resp.getWriter().print(message);
        }
        catch (IOException ex) {
            ex.printStackTrace();
        }
    }

    static void newSessionHeader(HttpServletRequest request, HttpServletResponse resp) {
        if (request.getSession().isNew()) {
            resp.setHeader("Access-Control-Expose-Headers","X-New-Session");
            resp.setHeader("X-New-Session", "" + request.getSession().getMaxInactiveInterval());
        }
    }

    private static final String DEFAULT_CORS_ORIGINS =
            "https://kmap.eu,https://www.kmap.eu,"
            + "http://localhost:9000,http://localhost:8000,http://localhost:8080,"
            + "http://127.0.0.1:9000,http://127.0.0.1:8000,http://127.0.0.1:8080";

    static void corsHeaders(HttpServletRequest request, HttpServletResponse resp) {
        Properties properties = (Properties)request.getServletContext().getAttribute("properties");
        if (properties != null && Boolean.parseBoolean(properties.getProperty("cors"))) {
            String origin = extractOrigin(request);
            if (isAllowedCorsOrigin(origin, properties)) {
                LOG.debug("CORS origin: {}", origin);
                resp.setHeader("Access-Control-Allow-Origin", origin);
                resp.setHeader("Vary", "Origin");
                resp.setHeader("Access-Control-Allow-Credentials", "true");
                resp.setHeader("Access-Control-Allow-Methods", "GET, OPTIONS, HEAD, PUT, POST");
                resp.setHeader("Access-Control-Allow-Headers", "Origin, Accept, Content-Type, X-Requested-With, X-CSRF-Token, X-Instance");
            }
        }
    }

    static String extractOrigin(HttpServletRequest request) {
        String origin = getHeader(request, "Origin");
        if (origin != null) {
            return origin.trim();
        }
        String referer = getHeader(request, "referer");
        if (referer != null) {
            int i = referer.indexOf("/", 9);
            return (i != -1 ? referer.substring(0, i) : referer).trim();
        }
        return null;
    }

    static boolean isAllowedCorsOrigin(String origin, Properties properties) {
        if (origin == null || origin.isEmpty() || "*".equals(origin)) {
            return false;
        }
        String configured = null;
        if (properties != null) {
            configured = properties.getProperty("corsOrigins");
            if (configured == null || configured.trim().isEmpty()) {
                configured = properties.getProperty("cors.origins");
            }
        }
        if (configured == null || configured.trim().isEmpty()) {
            configured = DEFAULT_CORS_ORIGINS;
        }
        for (String entry : configured.split(",")) {
            String allowed = entry.trim();
            if (!allowed.isEmpty() && !"*".equals(allowed) && allowed.equalsIgnoreCase(origin)) {
                return true;
            }
        }
        return false;
    }

    String extractClient(HttpServletRequest request) {
        String client;

        if ((client = getHeader(request, "X-Instance")) != null) {
            //System.out.println("instance from header = " + client);
            return client;
        }

        if ((client = getHeader(request, "referer")) != null && client.length() != 0) {
            int start = client.indexOf("/", 9);
            int end = client.indexOf("/", start + 1);
            if (end != -1) {
                client = client.substring(start + 1, end);
                //System.out.println("instance from referer = " + client);
            }
        }

        if ((client = request.getParameter("instance")) != null) {
            //System.out.println("instance from parameter = " + client);
            return client;
        }

        LOG.debug("Instance not specified, defaulting to root");
        return "root";
    }

    private static String getHeader(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value != null && value.length() != 0 ? value : null;
    }

    protected static String getFileName(Part part) {
        String header = part.getHeader("content-disposition");
        if (header != null) {
            for (String content : header.split(";")) {
                if (content.trim().startsWith("filename")) {
                    String raw = content.substring(content.indexOf("=") + 2, content.length() - 1);
                    int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
                    String base = slash >= 0 ? raw.substring(slash + 1) : raw;
                    base = base.replace("..", "_").replaceAll("[\\p{Cntrl}]", "");
                    return base.isEmpty() ? "noname" : base;
                }
            }
        }
        return "noname";
    }
}
