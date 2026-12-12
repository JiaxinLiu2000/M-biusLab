package ai.mobiuslab.vision;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.ModelRegistry;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.workspace.WorkspaceManager;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Registers the built-in {@code vision.describe} lab tool once the application is ready. */
@Component
public class VisionDescribeToolRegistrar {

    private final LabRegistry registry;
    private final VisionDescribeTool tool;

    /** Spring constructor. */
    public VisionDescribeToolRegistrar(LabRegistry registry, ObjectProvider<SafetyGate> safety,
                                       WorkspaceManager workspaces, LlmGateway llm, ModelRegistry models,
                                       MonitorBus bus) {
        this.registry = registry;
        this.tool = new VisionDescribeTool(safety, workspaces, llm, models, bus, Duration.ofSeconds(120));
    }

    /** Registers the tool as SYSTEM. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        registry.register(tool, Actor.SYSTEM);
    }
}
