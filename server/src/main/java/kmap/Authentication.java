package kmap;

import com.google.gson.*;
import com.opencsv.CSVReader;
import org.apache.commons.io.IOUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.*;

public class Authentication {
    private static final int MAX_AUTH_BODY_BYTES = 16 * 1024;
    static final RateLimiter LOGIN_FAILURE_LIMITER = new RateLimiter(20, 60_000L);

    private Properties properties;
    private Map<String, Map<String, Account>> csvs = new HashMap<>();

    public Authentication(Properties properties) {
        this.properties = properties;
    }

    private synchronized Map<String, Account> getCSV() {
        String client = Server.CLIENT.get();
        if (client == null || !client.matches("[a-zA-Z0-9._-]+") || client.contains("..")) {
            return null;
        }
        if (!csvs.containsKey(client)) {
            Path baseDir = Paths.get(properties.getProperty("auth.csv", ".")).toAbsolutePath().normalize();
            Path path = baseDir.resolve(client + "-users.csv").normalize();
            if (!path.startsWith(baseDir)) {
                return null;
            }
            if (Files.exists(path)) {
                System.out.println("instance csv: " + path + " - added");
                try (CSVReader reader = new CSVReader(Files.newBufferedReader(path))) {
                    Map<String, Account> csv = new HashMap<>();
                    reader.forEach(line -> {
                        if (line != null && line.length >= 2 && !line[0].trim().isEmpty()) {
                            csv.put(line[0].trim(), new Account(line));
                        }
                    });
                    csvs.put(client, csv);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            else {
                csvs.put(client, null);
                System.out.println("instance csv: " + path + " - does not exist");
            }
        }
        return csvs.get(client);
    }

    private String getProperty(String key) {
        String value = properties.getProperty(key);
        if (value == null)
            System.err.println("WARNING: Property " + key + " is not configured");
        return value;
    }

    static String currentInstance() {
        String client = Server.CLIENT.get();
        return (client != null && !client.isEmpty()) ? client : "root";
    }

    public boolean handle(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String login = request.getParameter("login");
        String logout = request.getParameter("logout");
        if (login != null) {
            if ("POST".equals(request.getMethod())) {
                String clientIp = request.getRemoteAddr();
                if (LOGIN_FAILURE_LIMITER.isRateLimited(clientIp)) {
                    JsonServlet.sendError(request, response, 429, "Zu viele fehlgeschlagene Anmeldeversuche. Bitte warte eine Minute.");
                    return false;
                }
                try {
                    String json = JsonServlet.readBoundedBody(request, MAX_AUTH_BODY_BYTES);
                    Gson gson = new GsonBuilder().create();
                    JsonObject object = gson.fromJson(json, JsonObject.class);
                    String password = object != null && object.has("password") && object.get("password").isJsonPrimitive()
                            ? object.getAsJsonPrimitive("password").getAsString()
                            : null;
                    String instance = currentInstance();
                    System.out.println("login = " + login + " (" + instance + ")");
                    Set<String> roles = authenticate(login, password);
                    if (roles != null) {
                        HttpSession session = request.getSession();
                        if (!session.isNew()) {
                            try {
                                request.changeSessionId();
                            } catch (IllegalStateException ignored) {
                            }
                        }
                        session.setAttribute("user", login);
                        session.setAttribute("roles", roles);
                        session.setAttribute("instance", instance);
                        writeRoles(request, response, roles);
                    }
                    else {
                        LOGIN_FAILURE_LIMITER.tryAcquire(clientIp);
                        JsonServlet.sendError(request, response, HttpServletResponse.SC_NOT_ACCEPTABLE, "invalid credentials");
                    }
                }
                catch (JsonServlet.PayloadTooLargeException e) {
                    JsonServlet.sendError(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Payload too large");
                }
                catch (Exception e) {
                    JsonServlet.sendError(request, response, e);
                }
            }
            else
                JsonServlet.sendError(request, response, HttpServletResponse.SC_NOT_ACCEPTABLE, "invalid login request");

            return false;
        }
        else if (logout != null) {
            logout = logout.toLowerCase();
            System.out.println("logout = " + logout);
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.removeAttribute("user");
                session.removeAttribute("roles");
                session.removeAttribute("instance");
                session.invalidate();
            }
            JsonServlet.writeResponse(request, response, new JsonPrimitive("logged out"));
            return false;
        }
        else if (request.getSession().getAttribute("user") != null) {
            String sessionInstance = (String) request.getSession().getAttribute("instance");
            String requestInstance = currentInstance();
            if (!requestInstance.equals(sessionInstance)) {
                System.out.println("session instance mismatch: session=" + sessionInstance + ", request=" + requestInstance);
                JsonServlet.sendError(request, response, HttpServletResponse.SC_UNAUTHORIZED, "session not authenticated for instance");
                return false;
            }
            return true;
        }
        else if (request.getSession().isNew()) {
            System.out.println("session new");
            JsonServlet.sendError(request, response, HttpServletResponse.SC_UNAUTHORIZED, "session timeout");
            return false;
        }
        else {
            System.out.println("session not authenticated");
            JsonServlet.sendError(request, response, HttpServletResponse.SC_UNAUTHORIZED, "session not authenticated");
            return false;
        }
    }

    private void writeRoles(HttpServletRequest request, HttpServletResponse resp, Collection<String> roles) throws IOException {
        JsonArray array = new JsonArray();
        roles.forEach(array::add);
        JsonServlet.writeResponse(request, resp, array);
    }

    boolean isAuthenticationRequired() {
        String configured = properties.getProperty("auth.authenticate");
        return configured == null || !"false".equalsIgnoreCase(configured.trim());
    }

    public Set<String> authenticate(String user, String password) {
        if (user == null || user.isBlank() || password == null || password.isEmpty()) {
            return null;
        }
        if (!isAuthenticationRequired() && "admin".equals(password)) {
            Set<String> roles = new HashSet<>();
            roles.add("user");
            roles.add("admin");
            roles.add("teacher");
            roles.add("student");
            return roles;
        }

        // 1. Primary Auth (MongoDB, LDAP, or NoConnection — depending on auth.type)
        AuthConnection connection = AuthConnection.get(properties);
        Set<String> roles = connection.doauthenticate(user, password);

        // 2. CSV role overlay (when primary auth succeeded)
        Map<String, Account> csv = getCSV();
        if (roles != null && csv != null) {
            Account account = csv.get(user);
            if (account != null)
                roles.addAll(account.roles);
        }

        // 3. CSV auth fallback (when primary auth failed)
        if (roles == null && csv != null) {
            Account account = csv.get(user);
            roles = account != null && account.match(password) ? new HashSet<>(account.roles) : null;

            if (roles == null)
                System.out.println("csv auth failed");
        }

        return roles;
    }

    void checkRole(HttpServletRequest request, String role) throws AuthException {
        HttpSession session = request.getSession(false);
        String requestInstance = currentInstance();
        if (session == null
                || session.getAttribute("user") == null
                || !requestInstance.equals(session.getAttribute("instance"))
                || !(session.getAttribute("roles") instanceof Set<?> roles)
                || !roles.contains(role))
            throw new AuthException(role);
    }

    void checkInstance(HttpServletRequest request, String expectedInstance) throws AuthException {
        HttpSession session = request.getSession(false);
        if (session == null
                || session.getAttribute("user") == null
                || !expectedInstance.equals(currentInstance())
                || !expectedInstance.equals(session.getAttribute("instance")))
            throw new AuthException("admin");
    }

    boolean isInstanceAdmin(HttpServletRequest request, String expectedInstance) {
        HttpSession session = request.getSession(false);
        if (session == null || session.getAttribute("user") == null)
            return false;
        if (!expectedInstance.equals(currentInstance()) || !expectedInstance.equals(session.getAttribute("instance")))
            return false;
        return (session.getAttribute("roles") instanceof Set<?> roles) && roles.contains("admin");
    }

    static class Account {
        String userid;
        String password;
        Set<String> roles;


        public Account(String[] cols) {
            this.userid = cols.length > 0 ? cols[0].trim() : "";
            this.password = cols.length > 1 ? cols[1].trim() : "";
            if (cols.length > 2)
                this.roles = new HashSet<>(Arrays.asList(Arrays.copyOfRange(cols, 2, cols.length)));
            else
                this.roles = Collections.singleton("student");
        }

        boolean match(String password) {
            return !this.password.isEmpty() && !"--".equals(this.password) && this.password.equals(password);
        }
    }

    static class AuthException extends Exception {
        public AuthException(String role) {
            super(role);
        }

        public String getMissingRole() {
            return getMessage();
        }
    }
}
