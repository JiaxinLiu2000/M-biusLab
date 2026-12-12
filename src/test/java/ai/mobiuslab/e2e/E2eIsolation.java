package ai.mobiuslab.e2e;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Isolation for end-to-end ITs: a freshly re-created {@code mobiuslab_e2e} MySQL schema (via root), a temp MOBIUS_HOME
 * and a unique Qdrant collection, so the tests never touch the live dev database, vault or memory index.
 */
final class E2eIsolation {

    static final String DB = "mobiuslab_e2e";
    static final String HOST = "jdbc:mysql://localhost:53306/";
    static final String PARAMS = "?useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true&serverTimezone=UTC";
    static final String ROOT_USER = "root";
    static final String ROOT_PASSWORD = "mobiuslab-root";
    static final String QDRANT = "http://localhost:56333";

    private E2eIsolation() {
    }

    /** Drops and re-creates the e2e schema, then registers datasource, home and collection properties. */
    static void register(DynamicPropertyRegistry r, Path home, String collection) {
        try (Connection c = DriverManager.getConnection(HOST + PARAMS, ROOT_USER, ROOT_PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + DB);
            s.execute("CREATE DATABASE " + DB + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        } catch (Exception e) {
            throw new IllegalStateException("cannot re-create " + DB + " as root", e);
        }
        r.add("spring.datasource.url", () -> HOST + DB + PARAMS + "&createDatabaseIfNotExist=true");
        r.add("spring.datasource.username", () -> ROOT_USER);
        r.add("spring.datasource.password", () -> ROOT_PASSWORD);
        r.add("mobius.home", home::toString);
        r.add("mobius.memory.collection", () -> collection);
    }

    /** Unique Qdrant collection name for one test class. */
    static String collectionName(String prefix) {
        return "e2e_" + prefix + "_" + Long.toString(System.nanoTime(), 36);
    }

    /** Deletes the temp Qdrant collection (best effort). */
    static void dropCollection(String collection) {
        try {
            HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(QDRANT + "/collections/" + collection))
                    .timeout(Duration.ofSeconds(10)).DELETE().build(), HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            System.out.println("E2E could not delete Qdrant collection " + collection + ": " + e.getMessage());
        }
    }
}
