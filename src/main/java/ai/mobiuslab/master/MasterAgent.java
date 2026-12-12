package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentFactory;
import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.FactoryCapability;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.prompt.PromptLibrary;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** The only holder of the master's FactoryCapability: every structural change passes the council first. */
@Component
public class MasterAgent {

    static final String SELF_EDIT_SCHEMA = """
            {"type":"object","required":["params","rationale"],"properties":{
              "params":{"type":"object"},"rationale":{"type":"string"}}}""";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterAgent.class);

    private final AgentFactory factory;
    private final GenomeService genomes;
    private final MasterCouncil council;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final MonitorBus bus;
    private final MasterProperties props;
    private final Map<String, FactoryCapability> capabilities = new ConcurrentHashMap<>();

    /** Creates the master agent facade. */
    public MasterAgent(AgentFactory factory, GenomeService genomes, MasterCouncil council, LlmGateway llm,
                       PromptLibrary prompts, MonitorBus bus, MasterProperties props) {
        this.factory = factory;
        this.genomes = genomes;
        this.council = council;
        this.llm = llm;
        this.prompts = prompts;
        this.bus = bus;
        this.props = props;
    }

    /** Planner's proposal for its own genome parameters. */
    public record SelfEditProposal(Map<String, Object> params, String rationale) {
    }

    /** Result of a self-edit proposal: council decision and the stored (not yet active) candidate genome id. */
    public record SelfEditOutcome(CouncilDecision decision, String candidateGenomeId) {
    }

    /** Creates a sub-agent after council approval; throws CONFLICT when the council rejects. */
    public AgentRecord createSubAgent(String projectId, Genome genome, String reason) {
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("agentId", genome.agentId());
        proposal.put("role", genome.role());
        proposal.put("description", genome.description());
        proposal.put("permissions", genome.permissions());
        proposal.put("trigger", genome.trigger());
        requireApproved(council.decide(projectId, "CREATE_AGENT", proposal));
        return factory.create(capability(projectId), genome, reason);
    }

    /** Deletes a sub-agent after council approval. */
    public void deleteSubAgent(String projectId, String agentId, String reason) {
        requireApproved(council.decide(projectId, "DELETE_AGENT", Map.of("agentId", agentId, "reason", reason)));
        factory.delete(capability(projectId), agentId, reason);
    }

    /** Planner proposes changes to its own params; on approval stores a self-edit candidate (not activated). */
    public SelfEditOutcome proposeSelfEdit(String projectId, String reason) {
        String masterId = MasterSupport.masterId(projectId);
        Genome current = genomes.active(masterId);
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("projectId", projectId);
        vars.put("currentParams", Json.write(current.params()));
        vars.put("reason", reason);
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.selfedit.propose", vars);
        SelfEditProposal p = llm.chatStructured(ChatRequest.of("master.selfedit", masterId, r.messages())
                .withModel(props.plannerModel()).withPrompt(r.key(), r.version())
                .withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS), SELF_EDIT_SCHEMA, SelfEditProposal.class);
        return storeSelfEdit(projectId, current, p == null ? null : p.params(), p == null ? "" : p.rationale(), reason);
    }

    /** True when applying {@code changes} would alter the master's active genome params. */
    public boolean wouldChange(String projectId, Map<String, Object> changes) {
        Genome current = genomes.active(MasterSupport.masterId(projectId));
        if (current == null || changes == null || changes.isEmpty()) {
            return false;
        }
        Map<String, Object> params = new LinkedHashMap<>(current.params());
        params.putAll(changes);
        return !params.equals(current.params());
    }

    /**
     * Applies explicit param changes (e.g. from team evolution) to the master: runs the council and stores a
     * not-yet-active self-edit candidate; returns null when the council rejects. Conclude with {@link #concludeSelfEdit}.
     */
    public Genome applySelfEditParams(String projectId, Map<String, Object> changes, String reason) {
        Genome current = genomes.active(MasterSupport.masterId(projectId));
        if (current == null) {
            throw MobiusException.notFound("active master genome of project", projectId);
        }
        SelfEditOutcome o = storeSelfEdit(projectId, current, changes, reason, reason);
        return o.candidateGenomeId() == null ? null : genomes.get(o.candidateGenomeId());
    }

    private SelfEditOutcome storeSelfEdit(String projectId, Genome current, Map<String, Object> changes,
                                          String rationale, String reason) {
        String masterId = MasterSupport.masterId(projectId);
        Map<String, Object> params = new LinkedHashMap<>(current.params());
        if (changes != null) {
            params.putAll(changes);
        }
        if (params.equals(current.params())) {
            MasterSupport.emit(bus, masterId, masterId, EventType.EVOLUTION, current.id(),
                    "master self-edit skipped: no parameter change", Map.of("changes", changes == null ? Map.of() : changes));
            return new SelfEditOutcome(null, null);
        }
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("before", current.params());
        proposal.put("after", params);
        proposal.put("rationale", rationale == null ? "" : rationale);
        CouncilDecision d = council.decide(projectId, "MASTER_SELF_EDIT", proposal);
        if (!d.approved()) {
            return new SelfEditOutcome(d, null);
        }
        Genome candidate = new Genome(null, masterId, current.lineageId(), current.id(), current.generation() + 1,
                current.role(), current.description(), current.models(), current.nodes(), current.edges(),
                current.trigger(), current.permissions(), current.memory(), current.workspace(), params,
                LifecycleState.DRAFT);
        Genome stored = factory.selfEdit(capability(projectId), candidate, reason);
        MasterSupport.emit(bus, masterId, masterId, EventType.EVOLUTION, stored.id(), "master self-edit candidate stored", proposal);
        return new SelfEditOutcome(d, stored.id());
    }

    /** Activates the self-edit candidate only when a referee comparison shows no regression; otherwise rolls back. */
    public boolean concludeSelfEdit(String projectId, String candidateGenomeId, String objectiveId,
                                    Double candidateScore, Double baselineScore) {
        String masterId = MasterSupport.masterId(projectId);
        Actor actor = MasterAgentBootstrap.actor(projectId);
        if (candidateScore != null && baselineScore != null && candidateScore >= baselineScore) {
            genomes.recordScore(candidateGenomeId, objectiveId, candidateScore);
            genomes.activate(candidateGenomeId, actor, "self-edit validated: " + candidateScore + " >= " + baselineScore);
            MasterSupport.emit(bus, masterId, masterId, EventType.EVOLUTION, candidateGenomeId, "master self-edit activated", null);
            return true;
        }
        Genome active = genomes.active(masterId);
        Genome candidate = genomes.get(candidateGenomeId);
        if (active != null && candidateGenomeId.equals(active.id())) {
            if (candidate.parentId() == null) {
                log.warn("self-edit candidate {} is the baseline genome (no parent); nothing to roll back", candidateGenomeId);
                return false;
            }
            genomes.rollback(masterId, actor, "self-edit not validated by referee comparison");
        } else {
            genomes.setState(candidateGenomeId, LifecycleState.ROLLED_BACK, actor, "self-edit not validated by referee comparison");
        }
        MasterSupport.emit(bus, masterId, masterId, EventType.EVOLUTION, candidateGenomeId, "master self-edit rolled back", null);
        return false;
    }

    private FactoryCapability capability(String projectId) {
        return capabilities.computeIfAbsent(MasterSupport.masterId(projectId), factory::capabilityForMaster);
    }

    private static void requireApproved(CouncilDecision d) {
        if (!d.approved()) {
            throw new MobiusException(ErrorCode.CONFLICT, "council rejected " + d.kind() + " (" + d.id() + ")");
        }
    }
}
