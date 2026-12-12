package ai.mobiuslab.vision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.ModelRegistry;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.workspace.WorkspaceArea;
import ai.mobiuslab.workspace.WorkspaceManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

class VisionDescribeToolTest {

    private static final String OMNI = "sonnet";

    @TempDir
    Path dir;

    private final SafetyGate gate = mock(SafetyGate.class);
    private final WorkspaceManager ws = mock(WorkspaceManager.class);
    private final LlmGateway llm = mock(LlmGateway.class);
    private final ModelRegistry models = mock(ModelRegistry.class);
    private final MonitorBus bus = mock(MonitorBus.class);

    @SuppressWarnings("unchecked")
    private VisionDescribeTool tool() {
        ObjectProvider<SafetyGate> p = mock(ObjectProvider.class);
        when(p.getObject()).thenReturn(gate);
        when(models.defaultFor("vision")).thenReturn(OMNI);
        return new VisionDescribeTool(p, ws, llm, models, bus, Duration.ofSeconds(5));
    }

    @Test
    void describesWorkspaceImageViaVisionModel() throws Exception {
        Path img = Files.write(dir.resolve("plot.png"), new byte[] {1, 2, 3});
        when(ws.resolve("a1", WorkspaceArea.PRIVATE, "plot.png")).thenReturn(img);
        when(llm.chat(any())).thenReturn(new ChatResult("a bar chart", null, "stop", null, OMNI, 5, 0, "r"));
        VisionDescribeTool t = tool();

        LabResult r = t.invoke(new LabRequest("q1", "a1", "describe", Map.of("path", "plot.png", "question", "what?"), null));

        assertThat(r.ok()).isTrue();
        assertThat(r.data()).containsEntry("text", "a bar chart").containsEntry("model", OMNI);
        ArgumentCaptor<ChatRequest> req = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm).chat(req.capture());
        assertThat(req.getValue().modelId()).isEqualTo(OMNI);
        assertThat(((Map<?, ?>) req.getValue().extraBody().get("reasoning")).get("thinking")).isEqualTo(false);
        assertThat(req.getValue().messages().get(0).parts().get(1).imageUrl()).isEqualTo("data:image/png;base64,AQID");
        ArgumentCaptor<ActionProposal> prop = ArgumentCaptor.forClass(ActionProposal.class);
        verify(gate, org.mockito.Mockito.times(2)).require(prop.capture());
        assertThat(prop.getAllValues().get(0).kind()).isEqualTo(ActionKind.WORKSPACE_READ);
        assertThat(prop.getAllValues().get(0).target()).isEqualTo(img.toString());
        assertThat(prop.getAllValues().get(1).kind()).isEqualTo(ActionKind.NETWORK);
        verify(bus, org.mockito.Mockito.atLeastOnce()).emit(any());
    }

    @Test
    void rejectsOversizeAndNonImage() throws Exception {
        Path big = Files.write(dir.resolve("big.png"), new byte[ai.mobiuslab.llm.ChatMessage.MAX_IMAGE_BYTES + 1]);
        when(ws.resolve(eq("a1"), any(), eq("big.png"))).thenReturn(big);
        VisionDescribeTool t = tool();

        assertThat(t.invoke(new LabRequest("q", "a1", "describe", Map.of("path", "big.png"), null)).ok()).isFalse();
        assertThat(t.invoke(new LabRequest("q", "a1", "describe", Map.of("path", "notes.txt"), null)).ok()).isFalse();
        verify(llm, never()).chat(any());
    }

    @Test
    void deniedWorkspaceReadStopsBeforeTheModelCall() throws Exception {
        Path img = Files.write(dir.resolve("answers.png"), new byte[] {1});
        when(ws.resolve("a1", WorkspaceArea.SHARED, "referee/answers.png")).thenReturn(img);
        when(gate.require(org.mockito.ArgumentMatchers.argThat(p -> p != null && p.kind() == ActionKind.WORKSPACE_READ)))
                .thenThrow(new ai.mobiuslab.common.MobiusException(ai.mobiuslab.common.ErrorCode.SAFETY_DENIED, "denied"));
        VisionDescribeTool t = tool();

        org.junit.jupiter.api.Assertions.assertThrows(ai.mobiuslab.common.MobiusException.class, () -> t.invoke(
                new LabRequest("q", "a1", "describe", Map.of("path", "referee/answers.png", "area", "SHARED"), null)));
        verify(llm, never()).chat(any());
    }
}
