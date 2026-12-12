package ai.mobiuslab.vision;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.lab.ConcurrencyPolicy;
import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.lab.LabTool;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.ModelRegistry;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.workspace.WorkspaceArea;
import ai.mobiuslab.workspace.WorkspaceManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;

/** Built-in {@code vision.describe} lab tool: asks the {@code vision} role model about a workspace image through the local Claude CLI. */
public final class VisionDescribeTool implements LabTool {

    /** Tool id. */
    public static final String ID = "vision.describe";
    /** Model role used for image understanding. */
    public static final String ROLE = "vision";
    private static final int MAX_TOKENS = 2048;

    private final ObjectProvider<SafetyGate> safety;
    private final WorkspaceManager workspaces;
    private final LlmGateway llm;
    private final ModelRegistry models;
    private final MonitorBus bus;
    private final Duration timeout;

    /** Creates the tool. */
    public VisionDescribeTool(ObjectProvider<SafetyGate> safety, WorkspaceManager workspaces, LlmGateway llm,
                              ModelRegistry models, MonitorBus bus, Duration timeout) {
        this.safety = safety;
        this.workspaces = workspaces;
        this.llm = llm;
        this.models = models;
        this.bus = bus;
        this.timeout = timeout;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "Image understanding through the local Claude CLI. Operation: describe {path (image in your workspace: "
                + "png/jpg/webp/gif, <= 4 MB), question (default: describe the image), area (PRIVATE|SHARED, default "
                + "PRIVATE)}. Returns {text, model}.";
    }

    @Override
    public ConcurrencyPolicy policy() {
        return new ConcurrencyPolicy(ConcurrencyPolicy.Kind.POOLED, 2);
    }

    @Override
    public LabResult invoke(LabRequest request) {
        long start = System.nanoTime();
        Map<String, Object> args = request.args() == null ? Map.of() : request.args();
        String op = request.operation() == null || request.operation().isBlank() ? "describe" : request.operation();
        if (!"describe".equals(op) || !(args.get("path") instanceof String rel) || rel.isBlank()) {
            return fail(start, "vision.describe needs operation 'describe' and a non-blank path");
        }
        String question = args.get("question") instanceof String q && !q.isBlank() ? q : "Describe this image in detail.";
        WorkspaceArea area = "SHARED".equalsIgnoreCase(String.valueOf(args.get("area"))) ? WorkspaceArea.SHARED
                : WorkspaceArea.PRIVATE;
        String mime = mime(rel);
        if (mime == null) {
            return fail(start, "unsupported image type: " + rel);
        }
        Actor actor = request.agentId() == null ? Actor.SYSTEM : Actor.agent(request.agentId());
        Path file = workspaces.resolve(request.agentId(), area, rel);
        String model = models.defaultFor(ROLE);
        // The image leaves the platform: the gate reviews the file read (protected paths denied) and the outbound transfer.
        SafetyGate gate = safety.getObject();
        gate.require(ActionProposal.of(actor, ActionKind.WORKSPACE_READ, file.toString(),
                "vision.describe reads " + area + ":" + rel + " to send to " + model, question));
        gate.require(ActionProposal.of(actor, ActionKind.NETWORK, area + ":" + rel,
                "vision.describe sends workspace image to " + model, question));
        try {
            if (Files.size(file) > ChatMessage.MAX_IMAGE_BYTES) {
                return fail(start, "image too large (max " + ChatMessage.MAX_IMAGE_BYTES + " bytes)");
            }
            byte[] bytes = area == WorkspaceArea.SHARED
                    ? workspaces.withSharedRead(rel, timeout, () -> Files.readAllBytes(file))
                    : Files.readAllBytes(file);
            ChatMessage msg = ChatMessage.userWithImages(question, List.of(ChatMessage.ContentPart.image(mime, bytes)));
            ChatRequest req = new ChatRequest("lab." + ID, request.agentId(), model, List.of(msg), MAX_TOKENS, null,
                    null, null, null, request.timeout() == null ? timeout : request.timeout()).withThinking(false);
            emit(request.agentId(), rel, "vision.describe " + rel + " via " + model);
            ChatResult res = llm.chat(req);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("text", res.content());
            out.put("model", res.modelId());
            emit(request.agentId(), rel, "vision.describe done (" + res.content().length() + " chars)");
            return new LabResult(true, out, null, elapsed(start), null);
        } catch (Exception e) {
            emit(request.agentId(), rel, "vision.describe failed: " + e.getMessage());
            return fail(start, String.valueOf(e.getMessage()));
        }
    }

    private static String mime(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".png")) {
            return "image/png";
        }
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (p.endsWith(".webp")) {
            return "image/webp";
        }
        return p.endsWith(".gif") ? "image/gif" : null;
    }

    private void emit(String agentId, String target, String summary) {
        bus.emit(MonitorEvent.of(SourceKind.TOOL, ID, agentId, EventType.TOOL_CALL, summary).withTarget(target));
    }

    private static LabResult fail(long start, String error) {
        return new LabResult(false, Map.of(), null, elapsed(start), error);
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
