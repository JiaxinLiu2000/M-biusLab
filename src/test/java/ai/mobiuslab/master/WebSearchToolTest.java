package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.llm.ClaudeCliClient;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** The web-search lab tool over the local Claude CLI. */
class WebSearchToolTest {

    private final SafetyGate gate = mock(SafetyGate.class);
    private final MemoryService memory = mock(MemoryService.class);
    private final MonitorBus bus = mock(MonitorBus.class);
    private final ClaudeCliClient claude = mock(ClaudeCliClient.class);

    @SuppressWarnings("unchecked")
    private WebSearchTool tool() {
        ObjectProvider<SafetyGate> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(gate);
        return new WebSearchTool(provider, memory, bus, claude, "haiku", Duration.ofSeconds(30), 2000);
    }

    @Test
    void searchReturnsHitsAndStoresCitedSourceNotes() {
        when(claude.configured()).thenReturn(true);
        when(claude.webSearch(anyString(), anyString(), anyInt(), any())).thenReturn(List.of(
                new ClaudeCliClient.SearchHit("https://a.example/p", "A", "about a"),
                new ClaudeCliClient.SearchHit("https://b.example/q", "B", "about b")));

        LabResult r = tool().invoke(new LabRequest("r1", "a1", "search", Map.of("query", "promoter datasets"), null));

        assertThat(r.ok()).isTrue();
        List<?> results = (List<?>) r.data().get("results");
        assertThat(results).hasSize(2);
        Map<?, ?> first = (Map<?, ?>) results.get(0);
        assertThat(first.get("url")).isEqualTo("https://a.example/p");
        assertThat(first.get("title")).isEqualTo("A");
        ArgumentCaptor<ActionProposal> prop = ArgumentCaptor.forClass(ActionProposal.class);
        verify(gate).require(prop.capture());
        assertThat(prop.getValue().kind()).isEqualTo(ActionKind.NETWORK);
        ArgumentCaptor<MemoryWrite> notes = ArgumentCaptor.forClass(MemoryWrite.class);
        verify(memory, org.mockito.Mockito.times(2)).write(any(), anyString(), notes.capture());
        assertThat(notes.getAllValues().get(0).source()).isEqualTo("https://a.example/p");
        assertThat(notes.getAllValues().get(0).body()).contains("Source: https://a.example/p");
    }

    @Test
    void withoutTheLocalCliTheToolIsUnavailable() {
        when(claude.configured()).thenReturn(false);
        LabResult r = tool().invoke(new LabRequest("r2", "a1", "search", Map.of("query", "x"), null));
        assertThat(r.ok()).isFalse();
        assertThat(r.error()).startsWith(WebSearchTool.UNAVAILABLE);
        verify(gate, never()).require(any());
    }

    @Test
    void aBlankQueryIsRejectedBeforeAnyCall() {
        LabResult r = tool().invoke(new LabRequest("r3", "a1", "search", Map.of("query", " "), null));
        assertThat(r.ok()).isFalse();
        verify(claude, never()).webSearch(anyString(), anyString(), anyInt(), any());
    }
}
