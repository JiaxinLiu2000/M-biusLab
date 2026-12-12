package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.llm.ClaudeCliClient;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.SafetyGate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Registers the built-in {@code web-search} lab tool (local Claude CLI) once the application is ready. */
@Component
public class WebSearchToolRegistrar {

    private final LabRegistry registry;
    private final WebSearchTool tool;

    /** Spring constructor; searches run on the local CLI, so no API key is involved. */
    public WebSearchToolRegistrar(LabRegistry registry, ObjectProvider<SafetyGate> safety, MemoryService memory,
                                  MonitorBus bus, MasterProperties props, ClaudeCliClient claude) {
        this.registry = registry;
        this.tool = new WebSearchTool(safety, memory, bus, claude, props.searchModel(), props.researchTimeout(),
                props.fetchCapBytes());
    }

    /** Registers the tool as SYSTEM. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        registry.register(tool, Actor.SYSTEM);
    }
}
