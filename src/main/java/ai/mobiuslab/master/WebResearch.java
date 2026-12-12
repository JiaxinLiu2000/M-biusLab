package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.llm.ClaudeCliClient;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Safety-gated web research for the master agent's preparation phase: the local Claude CLI's WebSearch tool
 * when the message asks for a search, plus WebFetch for URLs the user mentions. Every source becomes a cited
 * PUBLIC SOURCE note in master memory.
 */
@Component
public class WebResearch {

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"')]+");
    private static final int MAX_SOURCES = 5;

    private final ObjectProvider<SafetyGate> safety;
    private final MemoryService memory;
    private final MonitorBus bus;
    private final MasterProperties props;
    private final ClaudeCliClient claude;

    /** Creates the research tool on the shared local CLI transport. */
    public WebResearch(ObjectProvider<SafetyGate> safety, MemoryService memory, MonitorBus bus, MasterProperties props,
                       ClaudeCliClient claude) {
        this.safety = safety;
        this.memory = memory;
        this.bus = bus;
        this.props = props;
        this.claude = claude;
    }

    /** One fetched source. */
    public record Source(String url, String title, String text) {
    }

    /** Researches a user message; sources are written to master memory (PUBLIC, kind SOURCE). */
    public List<Source> research(String projectId, String text) {
        List<Source> out = new ArrayList<>();
        Set<String> urls = mentionedUrls(text);
        if (urls.isEmpty() && wantsSearch(text) && claude.configured()) {
            out.addAll(search(projectId, text));
        }
        for (String url : urls) {
            if (out.size() >= MAX_SOURCES) {
                break;
            }
            try {
                out.add(new Source(url, url, MasterSupport.cap(fetch(projectId, url), props.fetchCapBytes())));
            } catch (RuntimeException e) {
                MasterSupport.emit(bus, "web_research", MasterSupport.masterId(projectId), EventType.TOOL_CALL, url,
                        "fetch failed: " + e.getMessage(), null);
            }
        }
        Actor actor = MasterAgentBootstrap.actor(projectId);
        for (Source s : out) {
            memory.write(actor, MasterSupport.masterId(projectId), new MemoryWrite(MemoryScope.PUBLIC, null, "SOURCE",
                    MasterSupport.cap(s.title(), 200), MasterSupport.cap(s.text(), 8000), List.of(projectId, "web"),
                    List.of(), s.url(), 0.6));
        }
        return out;
    }

    /** URLs explicitly mentioned in a text, in order. */
    static Set<String> mentionedUrls(String text) {
        Set<String> urls = new LinkedHashSet<>();
        Matcher m = URL.matcher(text == null ? "" : text);
        while (m.find() && urls.size() < MAX_SOURCES) {
            urls.add(m.group());
        }
        return urls;
    }

    private static boolean wantsSearch(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("search") || t.contains("research") || t.contains("look up") || t.contains("find ");
    }

    private List<Source> search(String projectId, String query) {
        String agent = MasterSupport.masterId(projectId);
        String capped = MasterSupport.cap(query, 400);
        safety.getObject().require(ActionProposal.of(MasterAgentBootstrap.actor(projectId), ActionKind.NETWORK,
                WebSearchTool.TARGET, "master web research: " + capped, null));
        List<Source> out = new ArrayList<>();
        try {
            for (ClaudeCliClient.SearchHit hit : claude.webSearch(props.searchModel(), capped, MAX_SOURCES,
                    props.researchTimeout())) {
                out.add(new Source(hit.url(), hit.title(), MasterSupport.cap(
                        hit.snippet() + "\n\nSource: " + hit.url(), props.fetchCapBytes())));
            }
            MasterSupport.emit(bus, "web_research", agent, EventType.TOOL_CALL, WebSearchTool.TARGET,
                    "search " + out.size() + " results", null);
        } catch (RuntimeException e) {
            MasterSupport.emit(bus, "web_research", agent, EventType.TOOL_CALL, WebSearchTool.TARGET,
                    "search failed: " + e.getMessage(), null);
        }
        return out;
    }

    private String fetch(String projectId, String url) {
        safety.getObject().require(ActionProposal.of(MasterAgentBootstrap.actor(projectId), ActionKind.NETWORK, url,
                "master web research fetch", null));
        String text = claude.webFetch(props.searchModel(), url, props.fetchCapBytes(), props.researchTimeout());
        MasterSupport.emit(bus, "web_research", MasterSupport.masterId(projectId), EventType.TOOL_CALL, url,
                "fetch " + text.length() + " chars", null);
        return text;
    }
}
