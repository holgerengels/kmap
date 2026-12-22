package kmap;

import com.google.gson.JsonObject;

import java.util.*;

import static java.util.Collections.EMPTY_LIST;

public abstract class AuthConnection {
    private static Map<String, AuthConnection> INSTANCES = new HashMap<>();

    public static synchronized AuthConnection get(Properties properties) {
        String instance = Authentication.currentInstance();
        AuthConnection connection = INSTANCES.get(instance);
        if (connection == null) {
            properties = new Properties(properties);
            properties.putAll(Instances.get(properties).authconf());
            if ("paedml".equals(properties.get("auth.type"))) {
                System.out.println("New LDAPConnection (" + instance + ")");
                connection = new PaedMLConnection(properties);
            }
            else if ("linuxmuster".equals(properties.get("auth.type"))) {
                System.out.println("New LinuxmusterConnection (" + instance + ")");
                connection = new LinuxmusterConnection(properties);
            }
            else if ("couchdb".equals(properties.get("auth.type"))
                    || "mongo".equals(properties.get("auth.type"))
                    || "mongodb".equals(properties.get("auth.type"))
                    || properties.get("auth.type") == null) {
                System.out.println("New MongoAuthConnection (" + instance + ")");
                connection = new MongoAuthConnection(properties);
            }
            else
                connection = new NoConnection();

            INSTANCES.put(instance, connection);
        }
        return connection;
    }

    public static synchronized void kick() {
        kick(Authentication.currentInstance());
    }

    public static synchronized void kick(String instance) {
        INSTANCES.remove(instance);
    }

    abstract Set<String> doauthenticate(String user, String password);

    public abstract List<JsonObject> readStudents();

    public abstract List<JsonObject> readClasses();

    public abstract List<JsonObject> filterIdentities(String search);

    public abstract List<JsonObject> expandClass(String expand);


    private static class NoConnection extends AuthConnection {
        @Override
        Set<String> doauthenticate(String user, String password) {
            return null;
        }

        @Override
        public List<JsonObject> readStudents() {
            return EMPTY_LIST;
        }

        @Override
        public List<JsonObject> readClasses() {
            return EMPTY_LIST;
        }

        @Override
        public List<JsonObject> filterIdentities(String search) {
            return EMPTY_LIST;
        }

        @Override
        public List<JsonObject> expandClass(String expand) {
            return EMPTY_LIST;
        }
    }
}
