package ai.mobiuslab.e2e;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Boots the full Spring context (isolated e2e schema) so bean-wiring breaks fail the build, not the demo. */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ContextLoadsIT {

    @TempDir
    static Path home;

    private static final String COLLECTION = E2eIsolation.collectionName("ctx");

    /** Points the context at the isolated e2e schema, a temp home and a temp Qdrant collection. */
    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry r) {
        E2eIsolation.register(r, home, COLLECTION);
    }

    /** Drops the temp collection. */
    @AfterAll
    static void cleanup() {
        E2eIsolation.dropCollection(COLLECTION);
    }

    @Autowired
    ApplicationContext context;

    /** The whole application context starts and core engines exist. */
    @Test
    void contextLoads() {
        assertNotNull(context.getBean("defaultEvolutionEngine"));
        assertNotNull(context.getBean("moduleIconBinder"));
    }
}
