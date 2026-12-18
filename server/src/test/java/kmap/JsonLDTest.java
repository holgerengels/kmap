package kmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class JsonLDTest {

    @Test
    public void buildsArticleJsonLdWithAuthorAndOptionalFields() {
        JsonObject card = new JsonObject();
        card.addProperty("subject", "Mathematik");
        card.addProperty("chapter", "Differentialrechnung");
        card.addProperty("topic", "Ableitung");
        card.addProperty("meta", "Kurzbeschreibung");
        card.addProperty("thumb", "graph.png");
        card.addProperty("keywords", "Analysis");
        card.addProperty("author", "Max Mustermann");
        card.addProperty("educationalLevel", "Sekundarstufe II, Abitur");
        card.addProperty("educationalContext", "Gymnasium");
        card.addProperty("typicalAgeRange", "16-18");
        card.addProperty("created", 1700000000000L);
        card.addProperty("modified", 1700086400000L);

        String json = new JsonLD().articleLD(card);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();

        assertEquals("https://schema.org", root.get("@context").getAsString());
        assertEquals("WebPage", root.get("@type").getAsString());

        JsonObject breadcrumb = root.getAsJsonObject("breadcrumb");
        assertEquals("BreadcrumbList", breadcrumb.get("@type").getAsString());
        JsonArray items = breadcrumb.getAsJsonArray("itemListElement");
        assertEquals(3, items.size());
        assertEquals(1, items.get(0).getAsJsonObject().get("position").getAsInt());
        assertEquals("https://kmap.eu/app/browser/Mathematik/Mathematik", items.get(0).getAsJsonObject().get("item").getAsString());
        assertEquals("https://kmap.eu/app/browser/Mathematik/Differentialrechnung", items.get(1).getAsJsonObject().get("item").getAsString());
        assertEquals("https://kmap.eu/app/browser/Mathematik/Differentialrechnung/Ableitung", items.get(2).getAsJsonObject().get("item").getAsString());

        JsonObject mainEntity = root.getAsJsonObject("mainEntity");
        assertEquals("Article", mainEntity.get("@type").getAsString());
        assertEquals("Differentialrechnung - Ableitung", mainEntity.get("headline").getAsString());
        assertEquals("Kurzbeschreibung", mainEntity.get("description").getAsString());
        assertEquals("Analysis, Mathematik, Differentialrechnung, Ableitung", mainEntity.get("keywords").getAsString());
        assertEquals("https://kmap.eu/server/data/Mathematik/Differentialrechnung/Ableitung/graph.png?instance=root", mainEntity.get("image").getAsString());

        JsonObject author = mainEntity.getAsJsonObject("author");
        assertEquals("Person", author.get("@type").getAsString());
        assertEquals("Max Mustermann", author.get("name").getAsString());

        JsonArray levels = mainEntity.getAsJsonArray("educationalLevel");
        assertEquals(2, levels.size());
        assertEquals("Sekundarstufe II", levels.get(0).getAsString());
        assertEquals("Abitur", levels.get(1).getAsString());
        assertEquals("Gymnasium", mainEntity.getAsJsonArray("oeh:educationalContext").get(0).getAsString());
        assertEquals("16-18", mainEntity.get("typicalAgeRange").getAsString());
    }

    @Test
    public void fallsBackToDefaultAuthorAndSnappyImageWhenOptionalFieldsMissing() {
        JsonObject card = new JsonObject();
        card.addProperty("subject", "Physik");
        card.addProperty("chapter", "Mechanik");
        card.addProperty("topic", "Kraft");
        card.addProperty("meta", "");
        card.addProperty("summary", "Zusammenfassung");
        card.addProperty("thumb", "material.pdf");

        String json = new JsonLD().articleLD(card);
        JsonObject mainEntity = JsonParser.parseString(json)
                .getAsJsonObject()
                .getAsJsonObject("mainEntity");

        assertEquals("Zusammenfassung", mainEntity.get("description").getAsString());
        assertEquals("https://kmap.eu/snappy/Physik/Mechanik/Kraft.png", mainEntity.get("image").getAsString());
        assertEquals("Organization", mainEntity.getAsJsonObject("author").get("@type").getAsString());
        assertEquals("KMap Team", mainEntity.getAsJsonObject("author").get("name").getAsString());
        assertFalse(mainEntity.has("educationalLevel"));
        assertFalse(mainEntity.has("oeh:educationalContext"));
        assertFalse(mainEntity.has("typicalAgeRange"));
    }

    @Test
    public void appendsWebpParamForSvgThumbInJsonLd() {
        JsonObject card = new JsonObject();
        card.addProperty("subject", "Mathematik");
        card.addProperty("chapter", "Differentialrechnung");
        card.addProperty("topic", "Differenzierbarkeit");
        card.addProperty("meta", "");
        card.addProperty("summary", "Eine Funktion ist dort differenzierbar");
        card.addProperty("thumb", "betrag.svg");

        String json = new JsonLD().articleLD(card);
        JsonObject mainEntity = JsonParser.parseString(json)
                .getAsJsonObject()
                .getAsJsonObject("mainEntity");

        assertEquals("Eine Funktion ist dort differenzierbar", mainEntity.get("description").getAsString());
        assertEquals("https://kmap.eu/server/data/Mathematik/Differentialrechnung/Differenzierbarkeit/betrag.svg?instance=root&webp",
                mainEntity.get("image").getAsString());
    }
}
