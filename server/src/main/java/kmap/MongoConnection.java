package kmap;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

public class MongoConnection {
    private static final Logger LOG = LoggerFactory.getLogger(MongoConnection.class);
    private static volatile MongoClient mongoClient;
    private final Properties properties;
    private final String dbName;
    private static final Gson GSON = new Gson();
    private static final JsonWriterSettings JSON_SETTINGS = JsonWriterSettings.builder()
            .outputMode(JsonMode.RELAXED)
            .build();

    public MongoConnection(Properties properties) {
        this.properties = properties;
        this.dbName = getProperty("mongo.db", "kmap");
        initClient();
    }

    private void initClient() {
        if (mongoClient == null) {
            synchronized (MongoConnection.class) {
                if (mongoClient == null) {
                    String uri = System.getenv("MONGO_URI");
                    if (uri == null || uri.trim().isEmpty()) {
                        uri = properties != null ? properties.getProperty("mongo.uri") : null;
                    }
                    if (uri == null || uri.trim().isEmpty()) {
                        String host = System.getenv("MONGO_HOST");
                        if (host == null || host.trim().isEmpty()) {
                            host = getProperty("mongo.host", "localhost");
                        }
                        int port = Integer.parseInt(getProperty("mongo.port", "27017"));
                        String user = getProperty("mongo.user", null);
                        String pass = getProperty("mongo.password", null);
                        if (user != null && !user.trim().isEmpty() && pass != null && !pass.isEmpty()) {
                            String encUser = URLEncoder.encode(user.trim(), StandardCharsets.UTF_8).replace("+", "%20");
                            String encPass = URLEncoder.encode(pass, StandardCharsets.UTF_8).replace("+", "%20");
                            uri = "mongodb://" + encUser + ":" + encPass + "@" + host + ":" + port + "/?authSource=admin";
                        } else {
                            uri = "mongodb://" + host + ":" + port;
                        }
                    }

                    MongoClientSettings settings = MongoClientSettings.builder()
                            .applyConnectionString(new ConnectionString(uri))
                            .applyToConnectionPoolSettings(builder ->
                                    builder.maxSize(50)
                                           .minSize(5)
                                           .maxWaitTime(5, TimeUnit.SECONDS))
                            .build();

                    mongoClient = MongoClients.create(settings);
                    LOG.info("MongoConnection initialized for {} (db: {})", maskMongoUri(uri), dbName);
                }
            }
        }
    }

    public MongoDatabase getDatabase() {
        return mongoClient.getDatabase(dbName);
    }

    public MongoCollection<Document> getCollection(String name) {
        return getDatabase().getCollection(name);
    }

    public String getInstance() {
        String client = Server.CLIENT.get();
        return (client != null && !client.isEmpty()) ? client : "root";
    }

    public static Gson getGson() {
        return GSON;
    }

    public static JsonObject toJsonObject(Document doc) {
        if (doc == null) return null;
        return JsonParser.parseString(doc.toJson(JSON_SETTINGS)).getAsJsonObject();
    }

    public static Document toDocument(JsonObject obj) {
        if (obj == null) return null;
        return Document.parse(obj.toString());
    }

    static String maskMongoUri(String uri) {
        if (uri == null) return "";
        int schemeEnd = uri.indexOf("://");
        if (schemeEnd < 0) return uri;
        int authStart = schemeEnd + 3;
        int slash = uri.indexOf('/', authStart);
        int query = uri.indexOf('?', authStart);
        int authEnd = (slash >= 0 && query >= 0) ? Math.min(slash, query)
                : (slash >= 0 ? slash : (query >= 0 ? query : uri.length()));
        String authority = uri.substring(authStart, authEnd);
        int at = authority.lastIndexOf('@');
        if (at < 0) return uri;
        int colon = authority.indexOf(':');
        if (colon < 0 || colon > at) return uri;
        return uri.substring(0, authStart + colon + 1) + "***" + uri.substring(authStart + at);
    }

    private String getProperty(String key, String def) {
        return properties != null ? properties.getProperty(key, def) : def;
    }

    public static void close() {
        if (mongoClient != null) {
            synchronized (MongoConnection.class) {
                if (mongoClient != null) {
                    mongoClient.close();
                    mongoClient = null;
                }
            }
        }
    }
}
