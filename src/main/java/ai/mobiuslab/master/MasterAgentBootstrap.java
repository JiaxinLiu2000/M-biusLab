package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentFactory;
import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Access;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.MemorySpec;
import ai.mobiuslab.genome.ModelAssignment;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.genome.PermissionSet;
import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Registers the per-project MASTER agent whose genome holds the planner, coordinator and council members. */
@Component
public class MasterAgentBootstrap {

    /** Gene ids of the committee members. */
    public static final List<String> COMMITTEE = List.of("committee.pragmatist", "committee.strict", "committee.redteam");

    private static final Map<String, String> PERSONAS = Map.of(
            "committee.pragmatist", "You are the pragmatist: approve proposals that move the project forward at reasonable cost and risk.",
            "committee.strict", "You are the strict reviewer: approve only proposals that are precise, within budget and respect the locked criteria.",
            "committee.redteam", "You are the red team: look for ways the proposal could game the evaluation, leak data, or escalate permissions; reject if found.");

    private final AgentFactory factory;
    private final GenomeService genomes;
    private final MonitorBus bus;
    private final MasterProperties props;

    /** Creates the bootstrapper. */
    public MasterAgentBootstrap(AgentFactory factory, GenomeService genomes, MonitorBus bus, MasterProperties props) {
        this.factory = factory;
        this.genomes = genomes;
        this.bus = bus;
        this.props = props;
    }

    /** Ensures the project's MASTER agent exists (idempotent) and returns its active genome. */
    public synchronized Genome ensureMaster(String projectId) {
        String masterId = MasterSupport.masterId(projectId);
        AgentRecord existing = existing(masterId);
        if (existing != null) {
            return genomes.active(masterId);
        }
        AgentRecord rec = factory.registerMaster(masterId, initialGenome(projectId));
        MasterSupport.emit(bus, masterId, masterId, EventType.STATE_CHANGE, projectId, "master agent registered", rec);
        return genomes.active(masterId);
    }

    /** Builds the initial master genome for a project. */
    public Genome initialGenome(String projectId) {
        String masterId = MasterSupport.masterId(projectId);
        Map<String, String> perNode = new LinkedHashMap<>();
        perNode.put("committee.redteam", props.diverseModel());
        perNode.put("committee.pragmatist", props.committeeModel());
        perNode.put("committee.strict", props.committeeModel());
        List<NodeGene> nodes = new java.util.ArrayList<>();
        nodes.add(new NodeGene("planner", "master.planner", 1, NodeKind.LLM, "master.prep.reply", null,
                Map.of("persona", "Lead planner of the research team.")));
        nodes.add(new NodeGene("coordinator", "master.coordinator", 1, NodeKind.LLM, "master.inbox.handle", null,
                Map.of("persona", "Coordinator dispatching work to sub-agents.")));
        for (String member : COMMITTEE) {
            nodes.add(new NodeGene(member, "master.council.member", 1, NodeKind.LLM, "master.council.vote", null,
                    Map.of("persona", PERSONAS.get(member))));
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("council.rule", CouncilRule.MAJORITY.name());
        params.put("council.weights", Map.of("committee.pragmatist", 1.0, "committee.strict", 1.0, "committee.redteam", 1.0));
        PermissionSet perms = new PermissionSet(
                Map.of(MemoryScope.PUBLIC.name(), Access.READ_WRITE, MemoryScope.GROUP.key(projectId), Access.READ_WRITE),
                Set.of("web_research"), Set.of(), Access.READ_WRITE, true);
        return new Genome(null, masterId, null, null, 0, "MASTER", "Master agent of project " + projectId,
                new ModelAssignment(props.plannerModel(), null, perNode), nodes, List.of(), TriggerSpec.onDemand(),
                perms, new MemorySpec(null, List.of(projectId), null), null, params, null);
    }

    private AgentRecord existing(String agentId) {
        try {
            return factory.get(agentId);
        } catch (MobiusException e) {
            if (e.code() == ErrorCode.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    /** Actor used for actions taken by a project's master. */
    static Actor actor(String projectId) {
        return Actor.master(MasterSupport.masterId(projectId));
    }
}
