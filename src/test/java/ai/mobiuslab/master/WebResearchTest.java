package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.mobiuslab.llm.ClaudeCliClient;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** Prep-phase web research over the local Claude CLI. */
class WebResearchTest {

    private final SafetyGate gate = mock(SafetyGate.class);
    private final MemoryService memory = mock(MemoryService.class);
    private final MonitorBus bus = mock(MonitorBus.class);
    private final ClaudeCliClient claude = mock(ClaudeCliClient.class);

    @SuppressWarnings("unchecked")
    private WebResearch research() {
        ObjectProvider<SafetyGate> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(gate);
        return new WebResearch(provider, memory, bus, MasterProperties.defaults(), claude);
    }

    @Test
    void searchesWhenTheMessageAsksForItAndStoresSources() {
        when(claude.configured()).thenReturn(true);
        when(claude.webSearch(anyString(), anyString(), anyInt(), any())).thenReturn(List.of(
                new ClaudeCliClient.SearchHit("https://nv.example/a", "A", "desc a")));

        List<WebResearch.Source> out = research().research("p1", "please search for promoter benchmarks");

        assertThat(out).hasSize(1);
        assertThat(out.get(0).url()).isEqualTo("https://nv.example/a");
        assertThat(out.get(0).text()).contains("Source: https://nv.example/a");
        ArgumentCaptor<MemoryWrite> note = ArgumentCaptor.forClass(MemoryWrite.class);
        verify(memory).write(any(), anyString(), note.capture());
        assertThat(note.getValue().scope()).isEqualTo(MemoryScope.PUBLIC);
        assertThat(note.getValue().kind()).isEqualTo("SOURCE");
        ArgumentCaptor<ActionProposal> prop = ArgumentCaptor.forClass(ActionProposal.class);
        verify(gate).require(prop.capture());
        assertThat(prop.getValue().kind()).isEqualTo(ActionKind.NETWORK);
    }

    @Test
    void mentionedUrlsAreFetchedInsteadOfSearching() {
        when(claude.configured()).thenReturn(true);
        when(claude.webFetch(anyString(), anyString(), anyInt(), any())).thenReturn("page text");

        List<WebResearch.Source> out = research().research("p1", "please read https://nv.example/paper");

        assertThat(out).hasSize(1);
        assertThat(out.get(0).text()).isEqualTo("page text");
        verify(claude, never()).webSearch(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void aPlainMessageTriggersNothing() {
        when(claude.configured()).thenReturn(true);
        assertThat(research().research("p1", "let us start the experiment")).isEmpty();
        verify(claude, never()).webSearch(anyString(), anyString(), anyInt(), any());
        verify(memory, never()).write(any(), anyString(), any());
    }

    @Test
    void mentionedUrlsAreExtractedInOrder() {
        assertThat(WebResearch.mentionedUrls("see https://a.example and http://b.example/x)"))
                .containsExactly("https://a.example", "http://b.example/x");
    }
}
