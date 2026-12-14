package ai.mobiuslab.llm;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.monitor.AsyncMonitorBus;
import ai.mobiuslab.monitor.MonitorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

/** Gateway behaviour against a scripted local Claude CLI client. */
class DefaultLlmGatewayTest {

    private DefaultLlmGateway gateway;
    private ClaudeCliClient claude;
    private UsageMeter meter;
    private AsyncMonitorBus bus;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<List<ChatMessage>> sent = new CopyOnWriteArrayList<>();
    private final List<Map<String, Object>> options = new CopyOnWriteArrayList<>();
    private final List<String> schemas = new CopyOnWriteArrayList<>();
    private volatile Function<Integer, ClaudeCliClient.Reply> handler = n -> reply("ok");

    private static ClaudeCliClient.Reply reply(String content) {
        return new ClaudeCliClient.Reply(content, "think", "stop", new TokenUsage(1000, 400, 100), "sess-1", 0.0125);
    }

    @BeforeEach
    void setUp() {
        MobiusProperties mobius = new MobiusProperties("test", "./target/test-home",
                new MobiusProperties.Claude("claude", Duration.ofSeconds(5), Duration.ofSeconds(5), 4, null),
                null, new MobiusProperties.Monitor(1000, 100, Duration.ofMillis(100), 100),
                new MobiusProperties.Budget(50, 0.8));
        LlmProperties props = new LlmProperties(null, null, null, null, Duration.ofMillis(5), Duration.ofMillis(20),
                null, null, null, Duration.ofMillis(50));
        bus = new AsyncMonitorBus(Mockito.mock(MonitorRepository.class), mobius);
        meter = new UsageMeter(Mockito.mock(LlmCallRepository.class), mobius, props);
        claude = Mockito.mock(ClaudeCliClient.class);
        Mockito.when(claude.configured()).thenReturn(true);
        Mockito.when(claude.complete(anyString(), any(), anyInt(), Mockito.isNull(Double.class), any(), any(), any()))
                .thenAnswer(inv -> record(inv));
        Mockito.when(claude.complete(anyString(), any(), anyInt(), anyDouble(), any(), any(), any()))
                .thenAnswer(inv -> record(inv));
        gateway = new DefaultLlmGateway(claude, new DecisionClient(claude, Duration.ofSeconds(5)),
                new ModelRegistry(), meter, bus, mobius, props);
    }

    @SuppressWarnings("unchecked")
    private ClaudeCliClient.Reply record(org.mockito.invocation.InvocationOnMock inv) {
        sent.add((List<ChatMessage>) inv.getArgument(1));
        options.add((Map<String, Object>) inv.getArgument(4));
        schemas.add(inv.getArgument(5));
        return handler.apply(calls.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        meter.shutdown();
        bus.shutdown();
    }

    private static ChatRequest req() {
        return ChatRequest.of("test.module", "agt_1", List.of(ChatMessage.system("sys"), ChatMessage.user("hi")));
    }

    /** Typed structured result. */
    record Plan(String title, int steps) {
    }

    private static final String SCHEMA = """
            {"type":"object","properties":{"title":{"type":"string"},"steps":{"type":"integer"}},
             "required":["title","steps"],"additionalProperties":false}""";

    @Test
    void retriesTransientFailureThenSucceedsAndRecordsUsage() {
        handler = n -> {
            if (n == 1) {
                throw new MobiusException(ErrorCode.TIMEOUT, "CLI timed out", true, null);
            }
            return reply("hello");
        };
        ChatResult r = gateway.chat(req());
        assertEquals("hello", r.content());
        assertEquals("think", r.reasoning());
        assertEquals("stop", r.finishReason());
        assertEquals(2, calls.get());
        assertEquals(new TokenUsage(1000, 400, 100), r.usage());
        UsageReport.Snapshot s = meter.snapshot();
        assertEquals(1, s.calls());
        assertEquals(1000, s.promptTokens());
        assertEquals(400, s.cachedTokens());
        // the CLI's own accounting wins over the catalog estimate
        assertEquals(0.0125, r.costUsd(), 1e-12);
        assertEquals(0.0125, s.costUsd(), 1e-12);
        UsageReport.Row module = s.byModule().get(0);
        assertEquals("test.module", module.key());
        assertEquals(1, module.callsLastMinute());
        assertEquals(0.4, module.cacheHitRatio(), 1e-9);
    }

    @Test
    void catalogCostIsUsedWhenTheCliReportsNone() {
        handler = n -> new ClaudeCliClient.Reply("ok", null, "stop", new TokenUsage(1000, 400, 100), "s", 0);
        ChatResult r = gateway.chat(req().withModel("haiku"));
        assertEquals((600 * 1.0 + 400 * 0.10 + 100 * 5.0) / 1_000_000d, r.costUsd(), 1e-12);
    }

    @Test
    void structuredPassesTheSchemaToTheCliAndRepairsInvalidOutput() {
        handler = n -> n == 1 ? reply("{\"title\":\"x\"}") : reply("```json\n{\"title\":\"plan\",\"steps\":3}\n```");
        Plan p = gateway.chatStructured(req(), SCHEMA, Plan.class);
        assertEquals(new Plan("plan", 3), p);
        assertEquals(2, calls.get());
        assertEquals(SCHEMA, schemas.get(0), "the CLI enforces the schema itself");
        assertTrue(sent.get(1).get(sent.get(1).size() - 1).content().contains("not valid"),
                "repair turn lists validation errors");
    }

    @Test
    void alwaysInvalidFailsAfterFourAttempts() {
        handler = n -> reply("not json at all");
        MobiusException e = assertThrows(MobiusException.class, () -> gateway.chatStructured(req(), SCHEMA, Plan.class));
        assertEquals(ErrorCode.LLM_BAD_OUTPUT, e.code());
        assertEquals(4, calls.get());
    }

    @Test
    void nonRetryableFailureIsNotRetried() {
        handler = n -> {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "CLI refused", false, null);
        };
        MobiusException e = assertThrows(MobiusException.class, () -> gateway.chat(req()));
        assertFalse(e.retryable());
        assertEquals(1, calls.get());
    }

    @Test
    void temperatureZeroResultIsCached() {
        handler = n -> reply("same");
        ChatRequest r = new ChatRequest("m", null, null, List.of(ChatMessage.user("q")), null, 0.0, null, null, null, null);
        gateway.chat(r);
        gateway.chat(r);
        assertEquals(1, calls.get());
    }

    @Test
    void decisionAnswersAreParsedPerType() {
        handler = n -> new ClaudeCliClient.Reply("""
                {"answers":{
                  "q1":{"type":"noul","noul":0.95,"confidence":0.9},
                  "q2":{"type":"choice","choice":"billing","probabilities":{"billing":0.88,"technical":0.12},"confidence":0.81},
                  "q3":{"type":"score","score":1.4,"probabilities":{"0":0.1,"1":0.4,"2":0.5},"confidence":0.6}}}""",
                null, "stop", new TokenUsage(296, 0, 20), "sess-42", 0.0004);
        LinkedHashMap<String, DecisionQuestion> qs = new LinkedHashMap<>();
        qs.put("q1", new DecisionQuestion.Noul("Urgent?", null));
        LinkedHashMap<String, Object> opts = new LinkedHashMap<>();
        opts.put("billing", "Payments");
        opts.put("technical", null);
        qs.put("q2", new DecisionQuestion.Choice("Team?", opts));
        qs.put("q3", new DecisionQuestion.Score("Frustration?", List.of("Calm", "Frustrated", "Very angry")));
        DecisionResult r = gateway.decide(new DecisionRequest("test", null, null, "payouts failing", qs));
        assertTrue(r.answer("q1").yes(0.9));
        assertEquals("billing", r.answer("q2").choice());
        assertEquals(0.81, r.answer("q2").confidence());
        assertEquals(0.88, r.answer("q2").probabilities().get("billing"));
        assertEquals(1.4, r.answer("q3").score());
        assertEquals(0.5, r.answer("q3").probabilities().get("2"));
        assertEquals("sess-42", r.requestId());
        assertEquals(new TokenUsage(296, 0, 20), r.usage());
        assertEquals(0.0004, r.costUsd(), 1e-12);
        assertEquals("haiku", r.model());
        String schema = schemas.get(0);
        assertTrue(schema.contains("\"const\":\"score\""), schema);
        assertTrue(schema.contains("\"enum\":[\"billing\",\"technical\"]"), schema);
    }

    @Test
    void missingCliFailsFast() {
        ClaudeCliClient absent = Mockito.mock(ClaudeCliClient.class);
        Mockito.when(absent.configured()).thenReturn(false);
        MobiusProperties mobius = new MobiusProperties("t", ".", MobiusProperties.Claude.defaults(), null, null, null);
        DefaultLlmGateway g = new DefaultLlmGateway(absent, new DecisionClient(absent, Duration.ofSeconds(1)),
                new ModelRegistry(), meter, bus, mobius, LlmProperties.defaults());
        MobiusException e = assertThrows(MobiusException.class, () -> g.chat(req()));
        assertEquals(ErrorCode.LLM_UNAVAILABLE, e.code());
        assertTrue(e.getMessage().contains("Claude CLI"));
        assertNotNull(meter.snapshot());
    }

    @Test
    void catalogReasoningDefaultsApplyAndCallerOverridesWin() {
        gateway.chat(req().withModel("opus"));
        assertEquals(Map.of("effort", "high"), options.get(0).get("reasoning"));
        gateway.chat(req().withModel("opus").withThinking(false));
        Map<?, ?> merged = (Map<?, ?>) options.get(1).get("reasoning");
        assertEquals("high", merged.get("effort"));
        assertEquals(Boolean.FALSE, merged.get("thinking"));
        gateway.chat(req().withModel("opus").withEffort("low"));
        assertEquals("low", ((Map<?, ?>) options.get(2).get("reasoning")).get("effort"));
    }

    @Test
    void reasoningOptionsBecomeCliEffortLevels() {
        assertEquals("low", ClaudeCliClient.effort(Map.of("reasoning", Map.of("thinking", false))));
        assertEquals("high", ClaudeCliClient.effort(Map.of("reasoning", Map.of("thinking", true))));
        assertEquals("max", ClaudeCliClient.effort(Map.of("reasoning", Map.of("thinking", false, "effort", "max"))));
        assertNull(ClaudeCliClient.effort(Map.of()));
    }

    @Test
    void imagesAndPlainMessagesReachTheClient() {
        ChatMessage img = ChatMessage.userWithImages("what?",
                List.of(ChatMessage.ContentPart.image("image/png", new byte[]{1, 2, 3})));
        gateway.chat(new ChatRequest("test.module", "agt_1", "sonnet", List.of(ChatMessage.system("sys"), img),
                256, null, null, null, null, null));
        ArgumentCaptor<Integer> budget = ArgumentCaptor.forClass(Integer.class);
        Mockito.verify(claude).complete(Mockito.eq("sonnet"), any(), budget.capture(), any(), any(), any(), any());
        assertEquals(256, budget.getValue());
        ChatMessage.ContentPart part = sent.get(0).get(1).parts().get(1);
        assertTrue(part.isImage());
        assertEquals(".png", part.imageExtension());
    }
}
