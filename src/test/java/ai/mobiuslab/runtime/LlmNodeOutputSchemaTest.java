package ai.mobiuslab.runtime;

import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeTemplates;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.runtime.node.InputNode;
import ai.mobiuslab.runtime.node.LlmNode;
import ai.mobiuslab.runtime.node.OutputNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The genome-level output schema routes the last LLM node through chatStructured and merges its fields. */
class LlmNodeOutputSchemaTest {

    private final List<String> schemas = new CopyOnWriteArrayList<>();
    private final List<String> plain = new CopyOnWriteArrayList<>();

    private final LlmGateway llm = new LlmGateway() {
        @Override
        public ChatResult chat(ChatRequest request) {
            plain.add(request.callerModule());
            return new ChatResult("plain", null, "stop", null, request.modelId(), 1, 0.0, "r1");
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            schemas.add(jsonSchema);
            return (T) Map.of("label", "yes");
        }

        @Override
        public DecisionResult decide(DecisionRequest request) {
            throw new UnsupportedOperationException();
        }
    };

    private GraphExecutor executor() throws Exception {
        return new GraphExecutor(List.of(new InputNode(), new OutputNode(),
                new ai.mobiuslab.runtime.node.MemoryReadNode(org.mockito.Mockito.mock(ai.mobiuslab.memory.MemoryService.class)),
                new LlmNode(RuntimeReviewFixesTest.seedLibrary(RuntimeReviewFixesTest.seedSegments()), llm)), RuntimeFakes.monitor());
    }

    @Test
    void outputSchemaUsesStructuredCallAndMergesFields() throws Exception {
        Genome base = GenomeTemplates.singleLlmAgent("agt_s", "solver", "solves", "agent.generic.task", "m-chat");
        Map<String, Object> schema = Map.of("type", "object", "required", List.of("label"),
                "properties", Map.of("label", Map.of("type", "string", "enum", List.of("yes", "no"))));
        Genome g = new Genome(base.id(), base.agentId(), base.lineageId(), base.parentId(), base.generation(), base.role(),
                base.description(), base.models(), base.nodes(), base.edges(), base.trigger(), base.permissions(),
                base.memory(), base.workspace(), Map.of("outputSchema", schema), base.state());
        GraphExecutor.GraphResult r = executor().execute(RuntimeReviewFixesTest.ctx(g, Map.of("task", "q")));
        assertEquals(1, schemas.size());
        assertTrue(schemas.getFirst().contains("\"enum\""), schemas.getFirst());
        assertEquals("yes", r.output().get("label"));
        assertTrue(plain.isEmpty());
    }

    @Test
    void withoutSchemaUsesPlainChat() throws Exception {
        Genome g = GenomeTemplates.singleLlmAgent("agt_p", "solver", "solves", "agent.generic.task", "m-chat");
        GraphExecutor.GraphResult r = executor().execute(RuntimeReviewFixesTest.ctx(g, Map.of("task", "q")));
        assertEquals("plain", r.output().get("text"));
        assertTrue(schemas.isEmpty());
    }
}
