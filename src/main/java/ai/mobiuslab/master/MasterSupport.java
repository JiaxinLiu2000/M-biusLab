package ai.mobiuslab.master;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptTemplate;
import java.util.List;
import java.util.Map;

/** Shared helpers for prompt rendering and monitor events inside the master module. */
final class MasterSupport {

    /** Master agent id convention. */
    static String masterId(String projectId) {
        return "master-" + projectId;
    }

    /** Speaker block for prompts: who sent the message (falls back to the researcher id without a directory). */
    static String speaker(ai.mobiuslab.people.ResearcherService people, String researcherId, String masterId) {
        String rid = researcherId == null ? ai.mobiuslab.people.Researcher.DEFAULT_ID : researcherId;
        if (people == null) {
            return "Researcher " + rid + ".";
        }
        try {
            return people.speaker(rid, masterId);
        } catch (RuntimeException e) {
            return "Researcher " + rid + ".";
        }
    }

    /** Renders the latest version of a prompt. */
    static Rendered render(PromptLibrary prompts, String key, Map<String, Object> vars) {
        PromptTemplate t = prompts.latest(key);
        int version = t == null ? 1 : t.version();
        return new Rendered(key, version, prompts.render(key, version, vars));
    }

    /** Emits a master-sourced monitor event with an optional JSON payload. */
    static void emit(MonitorBus bus, String sourceId, String agentId, EventType type, String target, String summary,
                     Object payload) {
        MonitorEvent e = MonitorEvent.of(SourceKind.MASTER, sourceId, agentId, type, summary).withTarget(target);
        if (payload != null) {
            e = e.withPayload(payload instanceof String s ? s : Json.write(payload));
        }
        bus.emit(e);
    }

    /** Trims text to a maximum length. */
    static String cap(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** Rendered prompt with its key and version for usage attribution. */
    record Rendered(String key, int version, List<ChatMessage> messages) {
    }

    private MasterSupport() {
    }
}
