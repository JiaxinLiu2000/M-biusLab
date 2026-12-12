package ai.mobiuslab.llm;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Catalog loading, role defaults, option merging and the cost estimate. */
class ModelRegistryTest {

    private final ModelRegistry registry = new ModelRegistry();

    @Test
    void loadsCatalogAndRoleDefaults() {
        assertEquals("sonnet", registry.defaultFor(null));
        assertEquals("opus", registry.defaultFor("master"));
        assertEquals("sonnet", registry.defaultFor("referee"));
        assertEquals("sonnet", registry.defaultFor("structured"));
        assertEquals("haiku", registry.defaultFor("judge"));
        assertEquals("sonnet", registry.defaultFor("vision"));
        assertEquals("haiku", registry.defaultFor("decision"));
        assertEquals(ModelRegistry.Provider.CLAUDE_LOCAL, registry.providerOf("haiku"));
        assertEquals(ModelRegistry.Provider.CLAUDE_LOCAL, registry.providerOf("unknown/model"));
    }

    @Test
    void costUsesUncachedCachedAndCompletionPrices() {
        TokenUsage u = new TokenUsage(10_000, 4_000, 2_000);
        double expected = (6_000 * 5.00 + 4_000 * 0.50 + 2_000 * 25.00) / 1_000_000;
        assertEquals(expected, registry.cost("opus", u), 1e-12);
        assertEquals(0, registry.cost("unknown/model", u));
    }

    @Test
    void requestBodyDeepMergesCallerOptionsOverCatalogDefaults() {
        Map<String, Object> merged = registry.requestBody("haiku", Map.of("reasoning", Map.of("thinking", true)));
        assertEquals(Map.of("effort", "low", "thinking", true), merged.get("reasoning"));
        assertEquals(Map.of("effort", "high"), registry.requestBody("opus", null).get("reasoning"));
        assertEquals(Map.of(), registry.requestBody("unknown/model", null));
    }

    @Test
    void exposesContextLengths() {
        assertEquals(200000, registry.contextLength("opus"));
        assertEquals(200000, registry.contextLength("sonnet"));
        assertEquals(0, registry.contextLength("unknown/model"));
    }
}
