package kmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.Arrays;

import static kmap.JSON.isMissingOrNull;
import static kmap.JSON.string;
import static kmap.Server.readProperties;
import static kmap.URLs.encodePath;

public class JsonLD {
    static String SERVER = "https://kmap.eu/";

    public String articleLD(JsonObject card) {
        String subject = JSON.string(card, "subject");
        String chapter = JSON.string(card, "chapter");
        String topic = JSON.string(card, "topic");
        String title = topic != null ? chapter + " - " + topic : chapter;
        String cardMeta = string(card, "meta");
        String cardSummary = string(card, "summary");
        String description = (cardMeta != null && !cardMeta.isBlank()) ? cardMeta
                : (cardSummary != null && !cardSummary.isBlank()) ? cardSummary
                : "KMap kartographiert Wissen mit Zusammenhang";
        String thumb = JSON.string(card, "thumb");
        boolean isImageThumb = isImageFile(thumb);
        String image;
        if (isImageThumb) {
            image = SERVER + encodePath("server", "data", subject, chapter, topic, thumb) + "?instance=root";
            String lowerThumb = thumb.toLowerCase();
            if (lowerThumb.endsWith(".svg") || lowerThumb.endsWith(".svgz")) {
                image += "&webp";
            }
        }
        else if (subject != null && chapter != null && topic != null && !"_".equals(topic)) {
            image = SERVER + encodePath("snappy", subject, chapter, topic) + ".png";
        }
        else {
            image = "https://kmap.eu/app/icons/KMap-Logo-cropped.png";
        }
        String keywords = JSON.string(card, "keywords", "");
        if (!keywords.isEmpty()) keywords += ", ";
        keywords += subject + ", " + chapter + ", " + topic;
        String created = JSON.date(card, "created", System.currentTimeMillis());
        String modified = JSON.date(card, "modified", JSON.loong(card, "created", System.currentTimeMillis()));

        String authorName = string(card, "author");
        JsonObject author = new JsonObject();
        if (authorName != null) {
            author.addProperty("@type", "Person");
            author.addProperty("name", authorName);
        }
        else {
            author.addProperty("@type", "Organization");
            author.addProperty("name", "KMap Team");
        }

        JsonObject logo = new JsonObject();
        logo.addProperty("@type", "ImageObject");
        logo.addProperty("url", "https://kmap.eu/app/icons/KMap-Logo-cropped.png");

        JsonObject publisher = new JsonObject();
        publisher.addProperty("@type", "Organization");
        publisher.addProperty("name", "KMap Team");
        publisher.addProperty("email", "hengels@gmail.com");
        publisher.add("logo", logo);

        JsonObject mainEntity = new JsonObject();
        mainEntity.addProperty("@type", "Article");
        mainEntity.addProperty("headline", title);
        mainEntity.addProperty("name", title);
        mainEntity.addProperty("description", description);
        mainEntity.addProperty("keywords", keywords);
        mainEntity.addProperty("mainEntityOfPage", SERVER + encodePath("app", "browser", subject, chapter, topic));
        mainEntity.addProperty("image", image);
        mainEntity.addProperty("datePublished", created);
        mainEntity.addProperty("dateModified", modified);
        mainEntity.add("author", author);
        mainEntity.add("publisher", publisher);
        mainEntity.addProperty("license", "https://creativecommons.org/licenses/by-sa/4.0/");
        mainEntity.add("inLanguage", stringArray("de"));
        mainEntity.add("audience", stringArray("Lerner/in"));
        mainEntity.add("about", stringArray(subject));
        mainEntity.add("learningResourceType", stringArray("Text"));
        mainEntity.addProperty("thumbnailUrl", SERVER + encodePath("snappy", subject, chapter, topic) + ".png");
        addArrayFromString(mainEntity, "educationalLevel", string(card, "educationalLevel"));
        addArrayFromString(mainEntity, "oeh:educationalContext", string(card, "educationalContext"));
        addOptional(mainEntity, "typicalAgeRange", string(card, "typicalAgeRange"));

        JsonObject root = new JsonObject();
        root.addProperty("@context", "https://schema.org");
        root.addProperty("@type", "WebPage");
        root.add("breadcrumb", breadCrumbs(subject, chapter, topic));
        root.add("mainEntity", mainEntity);

        return root.toString();
    }

    private JsonObject breadCrumbs(String... breadcrumbs) {
        JsonArray list = new JsonArray();
        for (int i = 0; i < breadcrumbs.length; i++) {
            int position = i + 1;
            String itemPath = i == 0
                    ? encodePath(breadcrumbs[0], breadcrumbs[0])
                    : encodePath(Arrays.copyOfRange(breadcrumbs, 0, position));

            JsonObject item = new JsonObject();
            item.addProperty("@type", "ListItem");
            item.addProperty("position", position);
            item.addProperty("name", breadcrumbs[i]);
            item.addProperty("item", SERVER + "app/browser/" + itemPath);
            list.add(item);
        }

        JsonObject result = new JsonObject();
        result.addProperty("@context", "https://schema.org");
        result.addProperty("@type", "BreadcrumbList");
        result.add("itemListElement", list);
        return result;
    }

    static boolean isImageFile(String filename) {
        if (filename == null || filename.isBlank())
            return false;
        String lower = filename.toLowerCase();
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".svg") || lower.endsWith(".webp") || lower.endsWith(".gif");
    }

    private static JsonArray stringArray(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static void addArrayFromString(JsonObject target, String name, String value) {
        if (value == null)
            return;
        JsonArray array = new JsonArray();
        for (String part : value.split(",")) {
            array.add(part.trim());
        }
        target.add(name, array);
    }

    private static void addOptional(JsonObject target, String name, String value) {
        if (value != null)
            target.addProperty(name, value);
    }

    public static void main(String[] args) throws IOException {
        Storage couch = new Storage(readProperties(args[0]));
        Server.CLIENT.set("root");
        JsonObject card = couch.loadTopic("Mathematik", "Differentialrechnung", "Momentane Änderungsrate");
        String jsonld = new JsonLD().articleLD(card);
        System.out.println("jsonld = " + jsonld);
    }
}
