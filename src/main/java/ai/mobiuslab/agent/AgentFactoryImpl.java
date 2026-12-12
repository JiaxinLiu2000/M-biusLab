package ai.mobiuslab.agent;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Default {@link AgentFactory}: mints one capability per master id and safety-gates every mutation. */
@Service
public class AgentFactoryImpl implements AgentFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentFactoryImpl.class);

    private final AgentRepository agents;
    private final GenomeService genomes;
    private final RevisionLog revisions;
    private final ObjectProvider<SafetyGate> safety;
    private final MonitorBus monitor;
    private final Map<String, FactoryCapability> issued = new ConcurrentHashMap<>();

    public AgentFactoryImpl(AgentRepository agents, GenomeService genomes, RevisionLog revisions,
                            ObjectProvider<SafetyGate> safety, MonitorBus monitor) {
        this.agents = agents;
        this.genomes = genomes;
        this.revisions = revisions;
        this.safety = safety;
        this.monitor = monitor;
    }

    /** {@inheritDoc} */
    @Override
    public FactoryCapability capabilityForMaster(String masterAgentId) {
        AgentRecord a = agents.find(masterAgentId).orElse(null);
        if (a == null || !"MASTER".equals(a.kind())) {
            log.warn("factory capability refused for non-master {}", masterAgentId);
            throw new MobiusException(ErrorCode.FORBIDDEN, "agent " + masterAgentId + " is not a registered master");
        }
        FactoryCapability cap = new FactoryCapability(masterAgentId);
        if (issued.putIfAbsent(masterAgentId, cap) != null) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "factory capability already issued for " + masterAgentId);
        }
        log.info("factory capability issued to master {}", masterAgentId);
        return cap;
    }

    /** {@inheritDoc} */
    @Override
    public AgentRecord registerMaster(String agentId, Genome initialGenome) {
        Objects.requireNonNull(agentId, "agentId");
        AgentRecord existing = agents.find(agentId).orElse(null);
        if (existing != null) {
            if (!"MASTER".equals(existing.kind())) {
                throw new MobiusException(ErrorCode.CONFLICT, "agent " + agentId + " exists and is not a master");
            }
            return existing;
        }
        try (Span span = monitor.start(SourceKind.MASTER, agentId, agentId, "register master")) {
            Genome g = withAgent(initialGenome, agentId, null);
            AgentRecord rec = new AgentRecord(agentId, g.role(), "MASTER", null, null, "ACTIVE", g.role(), Instant.now());
            if (agents.insert(rec, Actor.SYSTEM)) {
                revisions.record("agent", agentId, "INSERT", Actor.SYSTEM, "register master", null, rec);
            }
            Genome saved = genomes.save(g, Actor.SYSTEM, "initial master genome");
            genomes.activate(saved.id(), Actor.SYSTEM, "initial master genome");
            span.ok("master registered");
            return get(agentId);
        }
    }

    /** {@inheritDoc} */
    @Override
    public AgentRecord create(FactoryCapability cap, Genome genome, String reason) {
        String master = verify(cap);
        Actor actor = Actor.master(master);
        String agentId = genome.agentId() != null ? genome.agentId() : Ids.newId("agt");
        try (Span span = monitor.start(SourceKind.MASTER, master, master, "create agent " + agentId)) {
            Genome g = withAgent(genome, agentId, null);
            gate(actor, ActionKind.AGENT_CREATE, agentId, reason, Json.write(g));
            Genome masterGenome = activeOrNull(master);
            if (masterGenome == null || !Objects.equals(masterGenome.permissions(), g.permissions())) {
                gate(actor, ActionKind.PERMISSION_CHANGE, agentId, "grant permissions: " + reason, Json.write(g.permissions()));
            }
            AgentRecord rec = new AgentRecord(agentId, g.role(), "SUB", master, null, "ACTIVE", g.role(), Instant.now());
            if (!agents.insert(rec, actor)) {
                throw new MobiusException(ErrorCode.CONFLICT, "agent already exists: " + agentId);
            }
            revisions.record("agent", agentId, "INSERT", actor, reason, null, rec);
            Genome saved = genomes.save(g, actor, reason);
            genomes.activate(saved.id(), actor, reason);
            span.ok("created " + agentId);
            log.info("agent created id={} role={} by master {}", agentId, g.role(), master);
            return get(agentId);
        }
    }

    /** {@inheritDoc} */
    @Override
    public Genome edit(FactoryCapability cap, String agentId, Genome newGenome, String reason) {
        String master = verify(cap);
        get(agentId);
        return newVersion(Actor.master(master), master, agentId, newGenome, reason);
    }

    /** {@inheritDoc} */
    @Override
    public void delete(FactoryCapability cap, String agentId, String reason) {
        String master = verify(cap);
        Actor actor = Actor.master(master);
        if (agentId.equals(master)) {
            throw MobiusException.invalid("master cannot delete itself");
        }
        AgentRecord before = get(agentId);
        try (Span span = monitor.start(SourceKind.MASTER, master, master, "delete agent " + agentId)) {
            gate(actor, ActionKind.AGENT_DELETE, agentId, reason, null);
            agents.softDelete(agentId, actor);
            if (before.activeGenomeId() != null) {
                genomes.setState(before.activeGenomeId(), LifecycleState.RETIRED, actor, reason);
            }
            revisions.record("agent", agentId, "DELETE", actor, reason, before, null);
            span.ok("deleted " + agentId);
            log.info("agent soft-deleted id={} by master {}", agentId, master);
        }
    }

    /** {@inheritDoc} */
    @Override
    public Genome selfEdit(FactoryCapability cap, Genome newMasterGenome, String reason) {
        String master = verify(cap);
        return newVersion(Actor.master(master), master, master, newMasterGenome, reason);
    }

    /** {@inheritDoc} */
    @Override
    public List<AgentRecord> list() {
        return agents.list();
    }

    /** {@inheritDoc} */
    @Override
    public AgentRecord get(String agentId) {
        return agents.find(agentId).orElseThrow(() -> MobiusException.notFound("agent", agentId));
    }

    private Genome newVersion(Actor actor, String master, String agentId, Genome proposed, String reason) {
        try (Span span = monitor.start(SourceKind.MASTER, master, master, "edit genome of " + agentId)) {
            Genome current = activeOrNull(agentId);
            Genome g = withAgent(proposed, agentId, current);
            gate(actor, ActionKind.GENOME_CHANGE, agentId, reason, Json.write(g));
            if (current == null || !Objects.equals(current.permissions(), g.permissions())) {
                gate(actor, ActionKind.PERMISSION_CHANGE, agentId, "change permissions: " + reason, Json.write(g.permissions()));
            }
            Genome saved = genomes.save(g, actor, reason);
            span.ok("saved " + saved.id());
            return saved;
        }
    }

    private Genome activeOrNull(String agentId) {
        try {
            return genomes.active(agentId);
        } catch (MobiusException e) {
            if (e.code() == ErrorCode.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    private static Genome withAgent(Genome g, String agentId, Genome parent) {
        Objects.requireNonNull(g, "genome");
        String parentId = parent != null ? parent.id() : g.parentId();
        String lineage = g.lineageId() != null ? g.lineageId() : parent != null ? parent.lineageId() : null;
        int generation = parent != null ? parent.generation() + 1 : g.generation();
        return new Genome(null, agentId, lineage, parentId, generation, g.role(), g.description(), g.models(),
                g.nodes(), g.edges(), g.trigger(), g.permissions(), g.memory(), g.workspace(), g.params(),
                LifecycleState.DRAFT);
    }

    private String verify(FactoryCapability cap) {
        if (cap == null || issued.get(cap.masterAgentId()) != cap) {
            log.warn("factory call with invalid capability {}", cap);
            throw new MobiusException(ErrorCode.FORBIDDEN, "invalid factory capability");
        }
        return cap.masterAgentId();
    }

    private void gate(Actor actor, ActionKind kind, String target, String reason, String content) {
        safety.getObject().require(ActionProposal.of(actor, kind, target, reason, content));
    }
}
