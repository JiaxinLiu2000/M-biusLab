package ai.mobiuslab.llm;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

/** Typed decisions: schema construction, prompt payload and answer parsing on the local CLI. */
class DecisionClientTest {

    private static final String STATE = "Help! My payouts have been failing for 3 days.";

    private final ClaudeCliClient claude = Mockito.mock(ClaudeCliClient.class);

    private DecisionClient client(String replyJson) {
        Mockito.when(claude.configured()).thenReturn(true);
        Mockito.when(claude.complete(anyString(), any(), anyInt(), any(), any(), any(), any()))
                .thenReturn(new ClaudeCliClient.Reply(replyJson, null, "stop", new TokenUsage(307, 0, 20), "s1", 0.001));
        return new DecisionClient(claude, Duration.ofSeconds(30));
    }

    private static LinkedHashMap<String, DecisionQuestion> questions() {
        LinkedHashMap<String, DecisionQuestion> qs = new LinkedHashMap<>();
        qs.put("is_urgent", new DecisionQuestion.Noul("Does this convey urgency?",
                Map.of("true", "Explicitly time-sensitive", "false", "No urgency expressed")));
        LinkedHashMap<String, Object> options = new LinkedHashMap<>();
        options.put("billing", "Payments and payouts");
        options.put("technical", null);
        qs.put("department", new DecisionQuestion.Choice("Which team?", options));
        qs.put("frustration", new DecisionQuestion.Score("How frustrated?",
                List.of("Calm", "Frustrated", "Very angry")));
        return qs;
    }

    @Test
    void sendsStateAndQuestionsAndPinsOneSchemaPerAnswerType() {
        DecisionClient c = client("""
                {"answers":{"is_urgent":{"type":"noul","noul":0.95,"confidence":0.9},
                 "department":{"type":"choice","choice":"billing","confidence":0.8},
                 "frustration":{"type":"score","score":2,"confidence":0.7}}}""");

        DecisionClient.Reply reply = c.decide("haiku", STATE, questions());

        ArgumentCaptor<List<ChatMessage>> msgs = ArgumentCaptor.captor();
        ArgumentCaptor<String> schema = ArgumentCaptor.captor();
        Mockito.verify(claude).complete(Mockito.eq("haiku"), msgs.capture(), anyInt(), any(), any(),
                schema.capture(), any());
        String user = msgs.getValue().get(1).content();
        assertThat(user).contains(STATE).contains("\"type\":\"noul\"").contains("Explicitly time-sensitive");
        assertThat(schema.getValue())
                .contains("\"const\":\"noul\"")
                .contains("\"enum\":[\"billing\",\"technical\"]")
                .contains("\"maximum\":2")
                .contains("\"required\":[\"is_urgent\",\"department\",\"frustration\"]");
        assertThat(reply.answers()).hasSize(3);
        assertThat(reply.answers().get("is_urgent").yes(0.9)).isTrue();
        assertThat(reply.answers().get("department").choice()).isEqualTo("billing");
        assertThat(reply.answers().get("frustration").score()).isEqualTo(2.0);
        assertThat(reply.usage()).isEqualTo(new TokenUsage(307, 0, 20));
        assertThat(reply.costUsd()).isEqualTo(0.001);
    }

    @Test
    void probabilitiesAndFencedJsonAreAccepted() {
        DecisionClient c = client("""
                ```json
                {"answers":{"is_urgent":{"type":"noul","noul":0.4,"probabilities":{"true":0.4,"false":0.6},"confidence":0.5}}}
                ```""");
        LinkedHashMap<String, DecisionQuestion> qs = new LinkedHashMap<>();
        qs.put("is_urgent", new DecisionQuestion.Noul("Urgent?", null));

        DecisionAnswer a = c.decide("haiku", STATE, qs).answers().get("is_urgent");

        assertThat(a.yes(0.9)).isFalse();
        assertThat(a.probabilities()).containsEntry("false", 0.6);
        assertThat(a.confidence()).isEqualTo(0.5);
    }

    @Test
    void aMissingAnswerIsABadOutput() {
        DecisionClient c = client("{\"answers\":{}}");
        LinkedHashMap<String, DecisionQuestion> qs = new LinkedHashMap<>();
        qs.put("is_urgent", new DecisionQuestion.Noul("Urgent?", null));
        assertThatThrownBy(() -> c.decide("haiku", STATE, qs))
                .isInstanceOf(ai.mobiuslab.common.MobiusException.class)
                .hasMessageContaining("missing for question is_urgent");
    }
}
