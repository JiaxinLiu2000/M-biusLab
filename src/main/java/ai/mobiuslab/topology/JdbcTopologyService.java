package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** MySQL-backed versioned topology store; changes pass the safety gate and are audited. */
@Service
public class JdbcTopologyService implements TopologyService {

    private static final Logger log = LoggerFactory.getLogger(JdbcTopologyService.class);
    private static final String ENTITY = "team_topology";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final RevisionLog revisions;
    private final MonitorBus monitor;
    private final ObjectProvider<SafetyGate> safety;
    private final Cache<String, Optional<TeamTopology>> activeCache = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(10)).build();

    /** Creates the service. */
    public JdbcTopologyService(JdbcClient jdbc, TransactionTemplate tx, RevisionLog revisions, MonitorBus monitor,
                               ObjectProvider<SafetyGate> safety) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.revisions = revisions;
        this.monitor = monitor;
        this.safety = safety;
    }

    private record Row(TeamTopology topology, TopologyState state) {
    }

    @Override
    public TeamTopology save(TeamTopology draft, Actor actor, String reason) {
        validate(draft);
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "topology:" + draft.teamId(), null, "save topology version")) {
            safety.getObject().require(ActionProposal.of(actor, ActionKind.TOPOLOGY_CHANGE, "team:" + draft.teamId(),
                    reason == null ? "topology change" : reason, Json.write(draft)));
            for (int attempt = 0; ; attempt++) {
                try {
                    TeamTopology saved = tx.execute(s -> insertVersion(draft, actor, reason));
                    span.event(EventType.STATE_CHANGE, saved.id(), "topology v" + saved.version() + " DRAFT", null);
                    span.ok("saved " + saved.id());
                    log.info("Saved topology {} v{} for team {}", saved.id(), saved.version(), saved.teamId());
                    return saved;
                } catch (DuplicateKeyException e) {
                    if (attempt >= 3) {
                        span.fail(e);
                        throw new MobiusException(ErrorCode.CONFLICT, "concurrent topology save for team " + draft.teamId(), e);
                    }
                    log.warn("Version conflict saving topology for team {}, retrying", draft.teamId());
                }
            }
        }
    }

    private TeamTopology insertVersion(TeamTopology draft, Actor actor, String reason) {
        int next = jdbc.sql("SELECT COALESCE(MAX(version), 0) FROM team_topology WHERE team_id = :team")
                .param("team", draft.teamId()).query(Integer.class).single() + 1;
        String parent = draft.parentId();
        if (parent == null) {
            TeamTopology current = active(draft.teamId());
            parent = current == null ? null : current.id();
        }
        TeamTopology saved = draft.withIdentity(Ids.newId("top"), next, parent);
        jdbc.sql("""
                        INSERT INTO team_topology (id, team_id, version, parent_id, body, state, content_hash, created_by, updated_by)
                        VALUES (:id, :team, :version, :parent, :body, 'DRAFT', :hash, :actor, :actor)""")
                .param("id", saved.id())
                .param("team", saved.teamId())
                .param("version", saved.version())
                .param("parent", saved.parentId())
                .param("body", Json.write(saved))
                .param("hash", Json.sha256(saved.withIdentity(null, 0, null)))
                .param("actor", actor.asString())
                .update();
        revisions.record(ENTITY, saved.id(), "INSERT", actor, reason, null, saved);
        return saved;
    }

    @Override
    public void activate(String topologyId, Actor actor) {
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "topology:" + topologyId, null, "activate topology")) {
            Row row = load(topologyId).orElseThrow(() -> MobiusException.notFound("topology", topologyId));
            tx.executeWithoutResult(s -> {
                TeamTopology current = activeFromDb(row.topology().teamId());
                if (current != null && current.id().equals(topologyId)) {
                    return;
                }
                if (current != null) {
                    setState(current, TopologyState.ACTIVE, TopologyState.RETIRED, actor, "superseded by " + topologyId);
                }
                setState(row.topology(), row.state(), TopologyState.ACTIVE, actor, "activate");
            });
            activeCache.invalidate(row.topology().teamId());
            span.ok("active " + topologyId);
            log.info("Activated topology {} for team {}", topologyId, row.topology().teamId());
        }
    }

    @Override
    public TeamTopology rollback(String teamId, Actor actor, String reason) {
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "topology:" + teamId, null, "rollback topology")) {
            TeamTopology current = activeFromDb(teamId);
            if (current == null) {
                throw MobiusException.notFound("active topology of team", teamId);
            }
            safety.getObject().require(ActionProposal.of(actor, ActionKind.TOPOLOGY_CHANGE, "team:" + teamId,
                    "rollback: " + reason, current.id()));
            TeamTopology target = current.parentId() != null ? load(current.parentId()).map(Row::topology).orElse(null) : null;
            if (target == null) {
                target = jdbc.sql("""
                                SELECT body FROM team_topology WHERE team_id = :team AND version < :v AND deleted = 0
                                ORDER BY version DESC LIMIT 1""")
                        .param("team", teamId).param("v", current.version())
                        .query((rs, i) -> Json.read(rs.getString(1), TeamTopology.class)).optional().orElse(null);
            }
            if (target == null) {
                throw new MobiusException(ErrorCode.CONFLICT, "no earlier topology to roll back to for team " + teamId);
            }
            TeamTopology restore = target;
            TopologyState restoreState = load(restore.id()).map(Row::state).orElse(TopologyState.RETIRED);
            tx.executeWithoutResult(s -> {
                setState(current, TopologyState.ACTIVE, TopologyState.ROLLED_BACK, actor, reason);
                setState(restore, restoreState, TopologyState.ACTIVE, actor, "rollback target: " + reason);
            });
            activeCache.invalidate(teamId);
            span.ok("rolled back to " + restore.id());
            log.info("Rolled back team {} topology {} -> {}", teamId, current.id(), restore.id());
            return restore;
        }
    }

    @Override
    public TeamTopology active(String teamId) {
        return activeCache.get(teamId, t -> Optional.ofNullable(activeFromDb(t))).orElse(null);
    }

    @Override
    public List<TeamTopology> history(String teamId) {
        return jdbc.sql("""
                        SELECT body FROM team_topology WHERE team_id = :team AND deleted = 0
                        ORDER BY version DESC LIMIT 500""")
                .param("team", teamId)
                .query((rs, i) -> Json.read(rs.getString(1), TeamTopology.class)).list();
    }

    @Override
    public TeamTopology get(String topologyId) {
        return load(topologyId).map(Row::topology).orElse(null);
    }

    @Override
    public void discard(String topologyId, Actor actor, String reason) {
        Row row = load(topologyId).orElseThrow(() -> MobiusException.notFound("topology", topologyId));
        if (row.state() == TopologyState.ROLLED_BACK) {
            return;
        }
        if (row.state() != TopologyState.DRAFT) {
            throw new MobiusException(ErrorCode.CONFLICT, "only DRAFT topologies can be discarded, " + topologyId + " is " + row.state());
        }
        setState(row.topology(), TopologyState.DRAFT, TopologyState.ROLLED_BACK, actor, reason);
    }

    @Override
    public TeamTopology defaultStar(String teamId, String masterAgentId, List<String> subAgentIds) {
        return star(teamId, masterAgentId, subAgentIds);
    }

    /** Builds the default star topology (pure function, usable without a database). */
    public static TeamTopology star(String teamId, String masterAgentId, List<String> subAgentIds) {
        List<TeamMember> members = new ArrayList<>();
        members.add(new TeamMember(masterAgentId, "master", null, null));
        List<TeamEdge> edges = new ArrayList<>();
        for (String sub : subAgentIds) {
            members.add(new TeamMember(sub, "worker", null, masterAgentId));
            edges.add(new TeamEdge("dispatch-" + sub, List.of(masterAgentId), List.of(sub), null, List.of(),
                    ActivationPolicy.each(), true, null, false, null));
        }
        return new TeamTopology(null, teamId, null, null, members, List.of(), edges, Map.of("shape", "star"));
    }

    private void validate(TeamTopology t) {
        if (t.teamId() == null || t.teamId().isBlank()) {
            throw MobiusException.invalid("topology teamId is required");
        }
        Set<String> members = new HashSet<>();
        t.members().forEach(m -> members.add(m.agentId()));
        Set<String> edgeIds = new HashSet<>();
        for (TeamEdge e : t.edges()) {
            if (e.id() == null || !edgeIds.add(e.id())) {
                throw MobiusException.invalid("edge id missing or duplicate: " + e.id());
            }
            if (e.from().isEmpty() || e.to().isEmpty()) {
                throw MobiusException.invalid("edge " + e.id() + " needs from and to");
            }
            for (String a : concat(e.from(), e.to())) {
                if (!members.isEmpty() && !members.contains(a)) {
                    throw MobiusException.invalid("edge " + e.id() + " references non-member " + a);
                }
            }
            ActivationPolicy p = e.activation();
            if (p.kind() == ActivationPolicy.Kind.K_OF_N && (p.k() < 1 || p.k() > e.from().size())) {
                throw MobiusException.invalid("edge " + e.id() + " k must be in 1.." + e.from().size());
            }
            if (p.kind() == ActivationPolicy.Kind.BATCH && p.batchSize() < 1 && p.window() == null) {
                throw MobiusException.invalid("edge " + e.id() + " batch needs batchSize or window");
            }
        }
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private void setState(TeamTopology t, TopologyState from, TopologyState to, Actor actor, String reason) {
        int n = jdbc.sql("""
                        UPDATE team_topology SET state = :to, updated_by = :actor, row_version = row_version + 1
                        WHERE id = :id AND state = :from AND deleted = 0""")
                .param("to", to.name()).param("actor", actor.asString()).param("id", t.id()).param("from", from.name())
                .update();
        if (n != 1) {
            throw new MobiusException(ErrorCode.CONFLICT, "topology " + t.id() + " is not " + from);
        }
        revisions.record(ENTITY, t.id(), "STATE_" + to.name(), actor, reason, Map.of("state", from.name()), Map.of("state", to.name()));
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "topology:" + t.teamId(), null, EventType.STATE_CHANGE,
                t.id() + " " + from + " -> " + to).withTarget(t.id()));
    }

    private TeamTopology activeFromDb(String teamId) {
        return jdbc.sql("SELECT body FROM team_topology WHERE team_id = :team AND state = 'ACTIVE' AND deleted = 0 LIMIT 1")
                .param("team", teamId)
                .query((rs, i) -> Json.read(rs.getString(1), TeamTopology.class)).optional().orElse(null);
    }

    private Optional<Row> load(String id) {
        return jdbc.sql("SELECT body, state FROM team_topology WHERE id = :id AND deleted = 0")
                .param("id", id)
                .query((rs, i) -> new Row(Json.read(rs.getString(1), TeamTopology.class), TopologyState.valueOf(rs.getString(2))))
                .optional();
    }
}
