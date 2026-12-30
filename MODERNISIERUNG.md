# Modernisierung KMap – Stand & Roadmap

## 1. Bereits abgeschlossen

Die Modernisierung von Datenbank, Server-Laufzeit, Snappy-Service und Deployment ist umgesetzt und getestet:

| Bereich | Vorher | Jetzt |
|---|---|---|
| **Datenbank** | CouchDB | **MongoDB 7** (`mongodb-driver-sync 5.17.0`), `Storage.java` & `MongoAuthConnection.java` |
| **Server-Laufzeit** | Externer Jetty 11 Container, WAR-Deployment | **Embedded Jetty 12.1.16** (`ee10`, Servlet 6.0), `kmap.Main` mit virtuellen Threads |
| **Java & Build** | Java 21, `war` | **Java 25 (LTS)** (`eclipse-temurin:25-jre`), dünnes `server.jar` + `lib/` |
| **Abhängigkeiten** | `javax.json`, `javaee-web-api`, Apache `httpclient` 4.x, `jakarta.mail` | Bereinigt; durchgehend **Gson 2.15**, **Angus Mail 2.0.5**, **Jsoup 1.24**, **Batik 1.20**, **JUnit 6.1** |
| **Concurrency & Security** | Globales `synchronized` auf Lese-Methoden, ungeschützte Dateipfade | Zustandslose Mongo-Reads parallelisiert, alle lokalen In-Memory-Caches synchronisiert; umfassendes Security-Hardening (AuthZ, SSRF-/XXE-/XSS-Schutz, Rate-Limiting, Security-Header, Non-Root-Container) |
| **Frontend-Build (`client/`)** | Rollup 2, `@open-wc/*`, `@babel/*`, `@web/dev-server`, TypeScript 4.9, mehrfach gebundeltes KaTeX | **Vite 8** + **TypeScript 5.9** + **`vite-plugin-pwa` 2**; `lit` / `katex` / `jsxgraph` / `asciimath2tex` dedupliziert (**> 1 MB kleineres Bundle**, 0 Prod-Audit-Findings) |
| **HTML-Editor (`kmap-html-editor`)** | Basis-CM6 ohne Toolbar/Linter, 2,1 s Throttle (Datenverlust-/Cursor-Bug) | **CodeMirror 6.36+** (`0.10.1`) mit KMap-Schema, Snippets (`lazy:...`, Test-Felder), `inline:`/`link:`-Autocomplete, JSXGraph-JS-Highlighting (`type="none"`), Mathe-Highlighting & Linter, Auto-Formatter, Toolbar & Vollbildmodus |
| **Snappy-Service** | `node:20-alpine`, `puppeteer ^10.1`, Precache-Pfad-Bug, Tab-Leak | **`node:24-alpine`**, **`puppeteer-core ^24.0`**, Precache-Pfad (`800x450/...`) & `page.close()`-Leak behoben, SSRF-/Auth-Härtung, `/health`-Endpunkt |
| **Betrieb & Rollback** | Nur `:latest`, kein Healthcheck, alte CouchDB/Jetty11-Dateien im Repo | `/server/health` (`Main --healthcheck`) + Snappy-Healthcheck, versionierte Docker-Tags (`<YYYYMMDD>-<git-hash>` / `sha-<commit>`), `--pull` beim Build, Altdateien bereinigt |
| **CI/CD & Updates** | Manueller Build & Push, nur CodeQL | GitHub Actions ([ci.yml](.github/workflows/ci.yml)) baut/testet Server, Frontend (`node:24-alpine`) & Snappy und pusht bei `master` sowie wöchentlich montags die GHCR-Images; [dependabot.yml](.github/dependabot.yml) + [dependabot-automerge.yml](.github/workflows/dependabot-automerge.yml) mergen grüne Minor-/Patch-Updates automatisch und publizieren neue Images |

---

## 2. Nächste Modernisierungsschritte (Offene Punkte)

### 2.1 Frontend & Editor (`client/`)
*Aufwand: je nach Schritt ca. 2 Stunden bis 1 Tag · Risiko: gering bis mittel*

Nachdem die Build-Toolchain auf **Vite 8 + TypeScript 5.9** umgestellt ist, stehen für den Client folgende nächsten Ausbauschritte offen:

- [ ] **Lit 2.8 → Lit 3.x aktualisieren:**
  - `lit` 3.x ist nahezu 100 % abwärtskompatibel zu `lit` 2.8 (gleiche Imports `lit`, `lit/decorators.js`, `lit/directives/...`), bringt aber kleinere Bundles und bessere Performance.
- [ ] *(Langfristig / nur bei Bedarf)* **`@material/mwc-*` (`0.27.0`):**
  - Die Pre-1.0 Material Web Components (`@material/mwc-*`) werden von Google nicht mehr weiterentwickelt. Solange sie im Browser stabil laufen, besteht **kein** akuter Handlungsbedarf. Bei künftigen UI-Überarbeitungen können einzelne Komponenten schrittweise durch eigene schlanke Lit-Komponenten, Web Awesome oder `@material/web` (`md-*`) ersetzt werden.

---

### 2.2 Verbleibendes / Optionales
*Aufwand: ca. 1–2 Stunden · Risiko: gering*

- [ ] **MongoDB-Integrationstest mit Seed-Daten in CI:**
  - [ci.yml](.github/workflows/ci.yml) prüft aktuell alle Unit- und Jetty-Integrationstests (`mvn -B test -Dtest=!MongoIntegrationTest`). Optional lässt sich ein CI-Job mit MongoDB-7-Service-Container + Seed-Daten für [MongoIntegrationTest.java](server/src/test/java/kmap/MongoIntegrationTest.java) ergänzen.
- [ ] *(Optional)* Verbleibende `System.out.println`-Ausgaben in den übrigen Backend-Klassen bei Gelegenheit schrittweise auf SLF4J umstellen.

---

## 3. Bewusst nicht vorgesehen

- **Framework-Wechsel im Backend (Spring Boot / Quarkus / Micronaut):** Würde ein Neuschreiben aller 17 Servlets bedeuten, ohne praktischen Nutzen bei ~8.700 Zeilen Code. Embedded Jetty 12 startet in < 0,3 Sekunden und ist minimal im Ressourcenverbrauch.
- **Gradle statt Maven:** Kein Mehrwert für dieses Projekt; Maven ist im Java-Ökosystem und in den bestehenden Docker-/CI-Builds gesetzt.
- **Persistente Server-Sessions:** Sessions liegen im Speicher; bei Bedarf authentifiziert sich der Client transparent neu.
