package kmap;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class AuthenticationTest {

    @Test
    public void handlesCsvWithTrailingNewlineAndEmptyLines(@TempDir Path tempDir) throws IOException {
        Path csvPath = tempDir.resolve("root-users.csv");
        Files.writeString(csvPath, "admin,--,teacher,admin\n\n");

        Properties props = new Properties();
        props.setProperty("auth.csv", tempDir.toString() + "/");
        props.setProperty("auth.authenticate", "false");

        Server.CLIENT.set("root");
        try {
            Authentication auth = new Authentication(props);
            Set<String> roles = auth.authenticate("admin", "admin");
            assertNotNull(roles);
            assertTrue(roles.contains("admin"));
            assertTrue(roles.contains("teacher"));
        } finally {
            Server.CLIENT.remove();
        }
    }

    @Test
    public void instanceSummaryOmitsAuthconfUnlessExplicitlyIncluded() {
        JsonObject publicView = Instances.instanceSummary("vu", "Valckenburgschule", "paedml.password=topsecret", false);
        assertEquals("vu", publicView.get("name").getAsString());
        assertEquals("Valckenburgschule", publicView.get("description").getAsString());
        assertFalse(publicView.has("authconf"), "Public instance summary must never expose authconf");

        JsonObject adminView = Instances.instanceSummary("vu", "Valckenburgschule", "paedml.password=topsecret", true);
        assertEquals("paedml.password=topsecret", adminView.get("authconf").getAsString());
    }

    @Test
    public void failsClosedWhenAuthenticatePropertyIsMissingOrInvalid(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("k3test-users.csv"), "alice,RealSecret123,teacher\n");

        // Missing 'auth.authenticate' must default to authentication REQUIRED (fail-closed)
        Properties missingProp = new Properties();
        missingProp.setProperty("auth.csv", tempDir.toString() + "/");
        missingProp.setProperty("auth.type", "none");

        Authentication authMissing = new Authentication(missingProp);
        assertTrue(authMissing.isAuthenticationRequired(), "Missing auth.authenticate must fail closed");
        assertNull(authMissing.authenticate("alice", ""), "Empty password must always be rejected");
        assertNull(authMissing.authenticate("  ", "admin"), "Blank user must always be rejected");

        Properties blankProp = new Properties(missingProp);
        blankProp.setProperty("auth.authenticate", "  ");
        assertTrue(new Authentication(blankProp).isAuthenticationRequired(), "Blank auth.authenticate must fail closed");

        Properties typoProp = new Properties(missingProp);
        typoProp.setProperty("auth.authenticate", "yes");
        assertTrue(new Authentication(typoProp).isAuthenticationRequired(), "Non-'false' auth.authenticate must fail closed");

        Properties explicitFalse = new Properties(missingProp);
        explicitFalse.setProperty("auth.authenticate", "false");
        assertFalse(new Authentication(explicitFalse).isAuthenticationRequired(), "Explicit 'false' enables dev mode");

        // CSV role-overlay placeholder '--' or empty password must never match as a literal password
        Authentication.Account overlayAccount = new Authentication.Account(new String[]{"admin", "--", "teacher", "admin"});
        assertFalse(overlayAccount.match("--"), "Placeholder '--' must not be accepted as a literal CSV password");
        Authentication.Account emptyPwAccount = new Authentication.Account(new String[]{"admin", "", "teacher"});
        assertFalse(emptyPwAccount.match(""), "Empty CSV password must not match");
    }

    @Test
    public void escapesLdapFilterAndDnValuesAndValidatesUpn() {
        // H4: RFC 4515 filter escaping
        assertEquals("m.mustermann", AuthConnection.escapeLdapFilter("m.mustermann"));
        assertEquals("admin\\2a\\28\\29\\5c\\00", AuthConnection.escapeLdapFilter("admin*()\\\0"));

        // H4: RFC 2253 / 4514 DN value escaping
        assertEquals("m.mustermann", AuthConnection.escapeLdapDnValue("m.mustermann"));
        String escapedDn = AuthConnection.escapeLdapDnValue("alice,ou=admins+cn=bob");
        assertTrue(escapedDn.contains("\\,") && escapedDn.contains("\\+"), "DN special chars must be escaped: " + escapedDn);

        // H4: PaedML UPN local-part validation
        assertTrue(AuthConnection.isValidUpnLocalPart("h.engels"));
        assertFalse(AuthConnection.isValidUpnLocalPart(""));
        assertFalse(AuthConnection.isValidUpnLocalPart("user@other.domain"));
        assertFalse(AuthConnection.isValidUpnLocalPart("DOMAIN\\user"));
        assertFalse(AuthConnection.isValidUpnLocalPart("user\0admin"));
    }

    @Test
    public void enforcesCorsOriginAllowlist() {
        // H3: Default allowlist permits kmap.eu and localhost dev ports, blocks arbitrary origins and '*'
        Properties defaults = new Properties();
        assertTrue(JsonServlet.isAllowedCorsOrigin("https://kmap.eu", defaults));
        assertTrue(JsonServlet.isAllowedCorsOrigin("https://www.kmap.eu", defaults));
        assertTrue(JsonServlet.isAllowedCorsOrigin("http://localhost:9000", defaults));
        assertFalse(JsonServlet.isAllowedCorsOrigin("https://evil.example", defaults));
        assertFalse(JsonServlet.isAllowedCorsOrigin("https://kmap.eu.evil.example", defaults));
        assertFalse(JsonServlet.isAllowedCorsOrigin("*", defaults));
        assertFalse(JsonServlet.isAllowedCorsOrigin(null, defaults));

        // H3: Explicit corsOrigins overrides defaults and never honors wildcard '*'
        Properties custom = new Properties();
        custom.setProperty("corsOrigins", "https://schule.example.de, *");
        assertTrue(JsonServlet.isAllowedCorsOrigin("https://schule.example.de", custom));
        assertFalse(JsonServlet.isAllowedCorsOrigin("http://localhost:9000", custom));
        assertFalse(JsonServlet.isAllowedCorsOrigin("https://anywhere.example", custom));
        assertFalse(JsonServlet.isAllowedCorsOrigin("*", custom));
    }

    @Test
    public void sessionUploadsIsolatesAndCleansUpTempFiles() throws IOException {
        Upload.SessionUploads sessionA = new Upload.SessionUploads();
        Upload.SessionUploads sessionB = new Upload.SessionUploads();

        Path tmpA1 = Upload.writeTempUpload(new java.io.ByteArrayInputStream("first".getBytes()));
        Path tmpA2 = Upload.writeTempUpload(new java.io.ByteArrayInputStream("replaced".getBytes()));
        Path tmpB1 = Upload.writeTempUpload(new java.io.ByteArrayInputStream("other-session".getBytes()));

        assertTrue(Files.exists(tmpA1));
        assertTrue(tmpA1.getFileName().toString().endsWith(".tmp"), "Temp upload must use fixed .tmp suffix");

        sessionA.put("diagram.png", new Upload("diagram.png", "image/png", tmpA1));
        sessionB.put("diagram.png", new Upload("diagram.png", "image/png", tmpB1));

        // Overwriting same filename in session A deletes old temp file A1 without touching session B
        sessionA.put("diagram.png", new Upload("diagram.png", "image/png", tmpA2));
        assertFalse(Files.exists(tmpA1), "Replaced temp file must be deleted immediately");
        assertTrue(Files.exists(tmpA2));
        assertTrue(Files.exists(tmpB1));
        assertEquals(tmpB1, sessionB.snapshot().get("diagram.png").getTmp(), "Session B upload must remain isolated");

        // Session invalidation / unbinding cleans up all remaining temp files
        sessionA.valueUnbound(null);
        assertFalse(Files.exists(tmpA2), "Unbound session must delete staged temp files");
        assertTrue(Files.exists(tmpB1), "Other session's temp file must remain untouched");

        sessionB.clearAndDeleteFiles();
        assertFalse(Files.exists(tmpB1));
    }

    @Test
    public void masksMongoUriAndValidatesPasswordsAndRateLimits() {
        // M1: Mongo URI password masking
        assertEquals("mongodb://admin:***@localhost:27017/?authSource=admin",
                MongoConnection.maskMongoUri("mongodb://admin:s3cr3t!@localhost:27017/?authSource=admin"));
        assertEquals("mongodb+srv://kmap:***@cluster.example.net/kmap",
                MongoConnection.maskMongoUri("mongodb+srv://kmap:p@ss:w0rd@cluster.example.net/kmap"));
        assertEquals("mongodb://localhost:27017",
                MongoConnection.maskMongoUri("mongodb://localhost:27017"));

        // M6: Password length validation (8..72 UTF-8 bytes)
        assertNotNull(AuthServlet.validateNewPassword(null));
        assertNotNull(AuthServlet.validateNewPassword("short7!"));
        assertNull(AuthServlet.validateNewPassword("ValidPass123!"));
        assertNull(AuthServlet.validateNewPassword("a".repeat(72)));
        assertNotNull(AuthServlet.validateNewPassword("a".repeat(73)));
        // Multi-byte UTF-8 exceeding 72 bytes even if char count <= 72
        assertNotNull(AuthServlet.validateNewPassword("ä".repeat(37)));

        // M6 / M4: RateLimiter fixed window and reset
        long[] now = {1_000_000L};
        RateLimiter limiter = new RateLimiter(3, 60_000L, () -> now[0]);
        assertFalse(limiter.isRateLimited("203.0.113.10"));
        assertTrue(limiter.tryAcquire("203.0.113.10"));
        assertTrue(limiter.tryAcquire("203.0.113.10"));
        assertFalse(limiter.isRateLimited("203.0.113.10"));
        assertTrue(limiter.tryAcquire("203.0.113.10"));
        assertTrue(limiter.isRateLimited("203.0.113.10"));
        assertFalse(limiter.tryAcquire("203.0.113.10"));
        assertTrue(limiter.tryAcquire("203.0.113.11"), "Other IPs must not be affected");

        // Window expiry resets counter
        now[0] += 60_001L;
        assertFalse(limiter.isRateLimited("203.0.113.10"));
        assertTrue(limiter.tryAcquire("203.0.113.10"));
    }
}
