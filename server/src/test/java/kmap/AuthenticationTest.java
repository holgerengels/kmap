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
}
