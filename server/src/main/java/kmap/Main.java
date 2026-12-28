package kmap;

import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.http.HttpServlet;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.server.ForwardedRequestCustomizer;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * Application entry point configuring and starting the embedded Jetty 12 server.
 */
public class Main {
    private static final MultipartConfigElement MULTIPART =
            new MultipartConfigElement("", -1, -1, 52_428_800);

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        if (args.length > 0 && "--healthcheck".equals(args[0])) {
            System.exit(checkHealth(port) ? 0 : 1);
        }
        Server server = createServer(port);
        server.start();
        server.join();
    }

    static boolean checkHealth(int port) {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build()) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/server/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200;
        }
        catch (Exception e) {
            return false;
        }
    }

    /**
     * Builds the embedded Jetty server with all KMap servlets mounted under {@code /server}.
     */
    public static Server createServer(int port) {
        QueuedThreadPool threads = new QueuedThreadPool();
        threads.setVirtualThreadsExecutor(Executors.newVirtualThreadPerTaskExecutor());
        Server server = new Server(threads);

        HttpConfiguration http = new HttpConfiguration();
        http.addCustomizer(new ForwardedRequestCustomizer());
        http.setSendServerVersion(false);
        ServerConnector connector = new ServerConnector(server, new HttpConnectionFactory(http));
        connector.setPort(port);
        server.addConnector(connector);

        ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.SESSIONS);
        ctx.setContextPath("/server");
        ctx.setMaxFormContentSize(200_000_000);
        ctx.getSessionHandler().getSessionCookieConfig().setHttpOnly(true);
        ctx.getSessionHandler().getSessionCookieConfig().setSecure(true);
        ctx.getSessionHandler().setSameSite(HttpCookie.SameSite.LAX);

        add(ctx, EditServlet.class,           true,  "/edit");
        add(ctx, ContentManagerServlet.class, true,  "/content");
        add(ctx, DataServlet.class,           false, "/data", "/data/*");
        add(ctx, StateServlet.class,          false, "/state");
        add(ctx, TestsServlet.class,          true,  "/tests/*");
        add(ctx, IdentitiesServlet.class,     false, "/identities");
        add(ctx, FeedbackServlet.class,       false, "/feedback");
        add(ctx, IndexServlet.class,          false, "/index/*");
        add(ctx, RSSServlet.class,            false, "/feed/*");
        add(ctx, MundoServlet.class,          false, "/mundo/*");
        add(ctx, EduTagsServlet.class,        false, "/edutags/*");
        add(ctx, SitemapServlet.class,        false, "/sitemap/*");
        add(ctx, SEOServlet.class,            false, "/seo/*");
        add(ctx, AuthServlet.class,           false, "/auth");
        add(ctx, AIConnectorServlet.class,    false, "/aiconnector/*");
        add(ctx, HealthServlet.class,         false, "/health");

        server.setHandler(ctx);
        server.setStopAtShutdown(true);
        server.setStopTimeout(10_000);
        return server;
    }

    private static void add(ServletContextHandler ctx, Class<? extends HttpServlet> servlet,
                            boolean multipart, String... paths) {
        ServletHolder holder = new ServletHolder(servlet);
        holder.setInitOrder(1);
        if (multipart)
            holder.getRegistration().setMultipartConfig(MULTIPART);
        for (String path : paths)
            ctx.addServlet(holder, path);
    }
}
