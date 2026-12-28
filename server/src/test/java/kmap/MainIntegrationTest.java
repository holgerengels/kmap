package kmap;

import org.eclipse.jetty.server.ForwardedRequestCustomizer;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class MainIntegrationTest {
    private String previousConfigProperty;

    @AfterEach
    void cleanup() {
        if (previousConfigProperty == null)
            System.clearProperty(Config.SYSTEM_PROPERTY);
        else
            System.setProperty(Config.SYSTEM_PROPERTY, previousConfigProperty);
        Config.reset();
        Instances.reset();
        AuthConnection.reset();
        MongoConnection.close();
        Authentication.LOGIN_FAILURE_LIMITER.clear();
        AuthServlet.REGISTER_RATE_LIMITER.clear();
        AuthServlet.RESET_RATE_LIMITER.clear();
        AuthServlet.CONFIRM_RATE_LIMITER.clear();
    }

    @Test
    void failsFastOnMissingConfig() throws Exception {
        previousConfigProperty = System.getProperty(Config.SYSTEM_PROPERTY);
        System.setProperty(Config.SYSTEM_PROPERTY, "/does/not/exist/config.json");
        Config.reset();

        Server server = Main.createServer(0);
        try {
            assertThrows(Exception.class, server::start);
        }
        finally {
            server.stop();
        }
    }

    @Test
    void servesEndpointsWithEmbeddedJetty(@TempDir Path tempDir) throws Exception {
        previousConfigProperty = System.getProperty(Config.SYSTEM_PROPERTY);

        Files.writeString(tempDir.resolve("root-users.csv"), "teacher,secret,teacher,admin\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("vu-users.csv"), "schooladmin,schoolsecret,teacher,admin\n", StandardCharsets.UTF_8);
        Path configFile = tempDir.resolve("config.json");
        Files.writeString(configFile, """
                {
                  "server": {
                    "cors": false,
                    "index": "/index.html",
                    "indexUrl": "none",
                    "mongo": {
                      "uri": "mongodb://localhost:27017",
                      "db": "kmap_test"
                    },
                    "auth": {
                      "authenticate": false,
                      "type": "mongo"
                    }
                  }
                }
                """, StandardCharsets.UTF_8);

        System.setProperty(Config.SYSTEM_PROPERTY, configFile.toString());
        Config.reset();

        Server server = Main.createServer(0);
        try {
            server.start();
            ServerConnector connector = (ServerConnector) server.getConnectors()[0];
            int port = connector.getLocalPort();

            boolean hasForwardedCustomizer = connector.getConnectionFactory(HttpConnectionFactory.class)
                    .getHttpConfiguration()
                    .getCustomizers()
                    .stream()
                    .anyMatch(ForwardedRequestCustomizer.class::isInstance);
            assertTrue(hasForwardedCustomizer, "ForwardedRequestCustomizer must be configured");

            HttpClient client = HttpClient.newHttpClient();

            // 0. Healthcheck endpoint and Main.checkHealth CLI probe
            HttpResponse<String> healthResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/health"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, healthResponse.statusCode());
            assertEquals("{\"status\":\"ok\"}", healthResponse.body());
            assertTrue(Main.checkHealth(port));

            // 1. IndexServlet SEO fallback + disabled Server header
            HttpResponse<String> indexResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/index/test/Mathematik"))
                            .header("X-Forwarded-For", "203.0.113.42")
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, indexResponse.statusCode());
            assertTrue(indexResponse.headers().firstValue("Server").isEmpty(), "Server header must be suppressed");
            assertTrue(indexResponse.body().contains("<title>Aufgaben zum Fach Mathematik</title>"));
            assertTrue(indexResponse.body().contains("<h1>Aufgaben zum Fach Mathematik</h1>"));
            assertTrue(indexResponse.body().contains("<kmap-main></kmap-main>"));

            // 1b. IndexServlet escapes special HTML characters in URL path segments across <title> and <meta> (H1)
            HttpResponse<String> escapedIndexResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/index/test/Mathe%22%3E%3Cb%3EX%3C"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, escapedIndexResponse.statusCode());
            assertFalse(escapedIndexResponse.body().contains("<b>X<"), "Unescaped HTML tags must never appear in IndexServlet output");
            assertTrue(escapedIndexResponse.body().contains("og:title\" content=\"Aufgaben zum Fach Mathe&quot;&gt;&lt;b&gt;X&lt;\""));

            // 2. AuthServlet login sets HttpOnly + Secure session cookie
            HttpResponse<String> loginResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/auth?login=teacher"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"admin\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, loginResponse.statusCode());
            assertTrue(loginResponse.body().contains("teacher"));
            assertTrue(loginResponse.headers().firstValue("X-New-Session").isPresent());

            List<String> setCookies = loginResponse.headers().allValues("Set-Cookie");
            assertFalse(setCookies.isEmpty(), "Session cookie must be issued");
            String sessionCookieHeader = setCookies.stream()
                    .filter(c -> c.startsWith("JSESSIONID="))
                    .findFirst()
                    .orElseThrow();
            String lowerCookie = sessionCookieHeader.toLowerCase();
            assertTrue(lowerCookie.contains("httponly"), "Session cookie must be HttpOnly: " + sessionCookieHeader);
            assertTrue(lowerCookie.contains("secure"), "Session cookie must be Secure: " + sessionCookieHeader);
            assertTrue(lowerCookie.contains("samesite=lax"), "Session cookie must have SameSite=Lax: " + sessionCookieHeader);
            String cookiePair = sessionCookieHeader.split(";", 2)[0];

            // 3. EditServlet multipart upload using authenticated session
            String boundary = "----KMapTestBoundary7MA4YWxkTrZu0gW";
            String multipartBody = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"note.txt\"\r\n"
                    + "Content-Type: text/plain\r\n\r\n"
                    + "hello embedded jetty\r\n"
                    + "--" + boundary + "--\r\n";
            HttpResponse<String> uploadResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/edit?upload=note.txt"))
                            .header("Cookie", cookiePair)
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofString(multipartBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, uploadResponse.statusCode());
            assertEquals("\"note.txt\"", uploadResponse.body());

            // 4. Cross-tenant isolation (K2): a session authenticated on 'vu' must be rejected on 'root'
            //    and must not be allowed to invoke global instance-admin actions even via 'vu'.
            HttpResponse<String> vuLoginResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/auth?login=schooladmin"))
                            .header("X-Instance", "vu")
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"admin\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, vuLoginResponse.statusCode());
            String vuCookiePair = vuLoginResponse.headers().allValues("Set-Cookie").stream()
                    .filter(c -> c.startsWith("JSESSIONID="))
                    .findFirst()
                    .orElseThrow()
                    .split(";", 2)[0];

            // Valid within its own 'vu' instance:
            HttpResponse<String> vuUploadSameInstance = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/edit?upload=note.txt"))
                            .header("Cookie", vuCookiePair)
                            .header("X-Instance", "vu")
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofString(multipartBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, vuUploadSameInstance.statusCode());

            // Rejected when switching header to 'root' with the 'vu' session cookie:
            HttpResponse<String> vuUploadCrossTenant = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/edit?upload=note.txt"))
                            .header("Cookie", vuCookiePair)
                            .header("X-Instance", "root")
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofString(multipartBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(401, vuUploadCrossTenant.statusCode());

            // Rejected when a 'vu' admin tries to invoke global instance drop even with X-Instance: vu:
            HttpResponse<String> vuDropAttempt = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/content?drop=other"))
                            .header("Cookie", vuCookiePair)
                            .header("X-Instance", "vu")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(403, vuDropAttempt.statusCode());

            // 5. StateServlet IDOR protection (H2): reading or writing another user's state/courses/timelines is forbidden
            HttpResponse<String> idorLoad = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/state?load=otheruser&subject=Mathematik"))
                            .header("Cookie", cookiePair)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(403, idorLoad.statusCode());

            HttpResponse<String> idorSave = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/state?save=otheruser&subject=Mathematik"))
                            .header("Cookie", cookiePair)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"id\":\"Kap.Top\",\"rate\":4}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(403, idorSave.statusCode());

            HttpResponse<String> idorCourses = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/state?courses=otherteacher"))
                            .header("Cookie", cookiePair)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(403, idorCourses.statusCode());

            HttpResponse<String> idorTimelines = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/state?timelines=otherstudent"))
                            .header("Cookie", cookiePair)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(403, idorTimelines.statusCode());

            // 6. TestsServlet upload works for teacher session and cleans up on logout (H5)
            HttpResponse<String> testUploadResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/tests?upload=note.txt"))
                            .header("Cookie", cookiePair)
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofString(multipartBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, testUploadResponse.statusCode());
            assertEquals("\"note.txt\"", testUploadResponse.body());

            // 7. SearchServlet removed (M5), FeedbackServlet auth + payload limit (M4), Password policy (M6)
            HttpResponse<String> removedSearch = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/search/Mathematik?search=test"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(404, removedSearch.statusCode(), "Unused SearchServlet must not be mounted");

            HttpResponse<String> unauthFeedbackLoad = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/feedback?load=all"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(401, unauthFeedbackLoad.statusCode(), "Unauthenticated feedback load must return 401");

            HttpResponse<String> oversizedBug = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/feedback?bug=test"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"" + "x".repeat(20_000) + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(413, oversizedBug.statusCode(), "Oversized bug report must return 413");

            HttpResponse<String> shortPasswordRegister = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/auth?register=true"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"userid\":\"u1\",\"email\":\"u1@example.com\",\"password\":\"short\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(400, shortPasswordRegister.statusCode(), "Short password registration must return 400");

            HttpResponse<String> logoutResponse = client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + port + "/server/auth?logout=teacher"))
                            .header("Cookie", cookiePair)
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, logoutResponse.statusCode());
        }
        finally {
            server.stop();
        }
    }
}
