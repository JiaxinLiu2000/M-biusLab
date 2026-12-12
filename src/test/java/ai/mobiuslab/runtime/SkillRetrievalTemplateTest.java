package ai.mobiuslab.runtime;

import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeTemplates;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.knowledge.KnowledgeFakes;
import ai.mobiuslab.knowledge.SeedKnowledgeLoader;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.runtime.node.InputNode;
import ai.mobiuslab.runtime.node.LlmNode;
import ai.mobiuslab.runtime.node.MemoryReadNode;
import ai.mobiuslab.runtime.node.OutputNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The default sub-agent template retrieves skills before the LLM and renders them into agent.generic.task. */
class SkillRetrievalTemplateTest {

    private final List<ChatRequest> chats = new CopyOnWriteArrayList<>();

    private final LlmGateway llm = new LlmGateway() {
        @Override
        public ChatResult chat(ChatRequest request) {
            chats.add(request);
            return new ChatResult("ok", null, "stop", null, request.modelId(), 1, 0.0, "r1");
        }

        @Override
        public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DecisionResult decide(DecisionRequest request) {
            throw new UnsupportedOperationException();
        }
    };

    @Test
    void templateReadsSkillsBeforeLlmAndRendersThem() throws Exception {
        Genome g = GenomeTemplates.singleLlmAgent("agt_s", "scientist", "runs studies", "agent.generic.task", "m");
        assertEquals(List.of(NodeKind.INPUT, NodeKind.MEMORY_READ, NodeKind.LLM, NodeKind.OUTPUT),
                g.nodes().stream().map(n -> n.kind()).toList());
        assertTrue(g.edges().stream().anyMatch(e -> e.from().equals("skills") && e.to().equals("llm")));

        KnowledgeFakes.Memory memory = new KnowledgeFakes.Memory();
        new SeedKnowledgeLoader(new KnowledgeFakes.Store(), memory).load();
        GraphExecutor ex = new GraphExecutor(List.of(new InputNode(), new OutputNode(), new MemoryReadNode(memory),
                new LlmNode(RuntimeReviewFixesTest.seedLibrary(RuntimeReviewFixesTest.seedSegments()), llm)),
                RuntimeFakes.monitor());
        Map<String, Object> input = Map.of("task", "design a controlled experiment with baselines");
        ex.execute(RuntimeReviewFixesTest.ctx(g, input));
        List<ChatMessage> messages = chats.getFirst().messages();
        String system = messages.stream().filter(m -> m.role().name().equals("SYSTEM")).map(ChatMessage::content)
                .reduce("", String::concat);
        assertTrue(system.contains("Experiment design"), system);
        assertTrue(system.contains("mem_"), system);
        String user = messages.getLast().content();
        assertEquals(ai.mobiuslab.common.Json.write(input), user);
        assertFalse(user.contains("skills"));
    }
}
