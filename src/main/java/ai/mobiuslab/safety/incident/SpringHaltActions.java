package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.EvolutionStore;
import ai.mobiuslab.evolution.RunStatus;
import ai.mobiuslab.evolution.TeamEvolutionEngine;
import ai.mobiuslab.evolution.TeamEvolutionRequest;
import ai.mobiuslab.evolution.TeamEvolutionStore;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.master.MasterStore;
import ai.mobiuslab.master.MessageRole;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.DecisionStatus;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyEngine;
import ai.mobiuslab.topology.TopologyService;
import ai.mobiuslab.topology.TriggerScheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** {@link HaltActions} wired to the real modules; every collaborator is resolved lazily to keep the bean graph acyclic. */
@Component
public class SpringHaltActions implements HaltActions {

    private static final Logger log = LoggerFactory.getLogger(SpringHaltActions.class);
    private static final Actor ACTOR = new Actor(Actor.Kind.SYSTEM, "safety-officer");
    private static final long STOP_WAIT_MS = 5_000;

    private final ObjectProvider<MasterStore> masters;
    private final ObjectProvider<TopologyEngine> topology;
    private final ObjectProvider<TriggerScheduler> triggers;
    private final ObjectProvider<GenomeService> genomes;
    private final ObjectProvider<EvolutionEngine> evolution;
    private final ObjectProvider<TeamEvolutionEngine> teamEvolution;
    private final ObjectProvider<EvolutionStore> evolutionStore;
    private final ObjectProvider<TeamEvolutionStore> teamStore;
    private final ObjectProvider<DecisionService> decisions;
    private final ObjectProvider<TopologyService> topologies;
    private final ObjectProvider<RevisionLog> revisions;
    private final Set<String> watching = ConcurrentHashMap.newKeySet();
    private static final Duration WATCH = Duration.ofDays(7);

    public SpringHaltActions(ObjectProvider<MasterStore> masters, ObjectProvider<TopologyEngine> topology,
                             ObjectProvider<TriggerScheduler> triggers, ObjectProvider<GenomeService> genomes,
                             ObjectProvider<EvolutionEngine> evolution, ObjectProvider<TeamEvolutionEngine> teamEvolution,
                             ObjectProvider<EvolutionStore> evolutionStore, ObjectProvider<TeamEvolutionStore> teamStore,
                             ObjectProvider<DecisionService> decisions, ObjectProvider<TopologyService> topologies,
                             ObjectProvider<RevisionLog> revisions) {
        this.masters = masters;
        this.topology = topology;
        this.triggers = triggers;
        this.genomes = genomes;
        this.evolution = evolution;
        this.teamEvolution = teamEvolution;
        this.evolutionStore = evolutionStore;
        this.teamStore = teamStore;
        this.decisions = decisions;
        this.topologies = topologies;
        this.revisions = revisions;
    }

    private Optional<Project> project(String projectId) {
        try {
            MasterStore m = masters.getIfAvailable();
            return m == null ? Optional.empty() : Optional.ofNullable(m.project(projectId));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private String teamOf(String projectId) {
        return project(projectId).map(Project::teamId).filter(t -> !t.isBlank()).orElse(projectId);
    }

    /** {@inheritDoc} */
    @Override
    public void notifyProject(String projectId, String text) {
        MasterStore m = masters.getIfAvailable();
        if (m != null && project(projectId).isPresent()) {
            m.addMessage(projectId, MessageRole.SYSTEM, text, "SAFETY", false, null);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void stopTeam(String projectId) {
        TopologyEngine t = topology.getIfAvailable();
        if (t != null) {
            t.stop(teamOf(projectId));
        }
    }

    /** {@inheritDoc} */
    @Override
    public void startTeam(String projectId) {
        TopologyEngine t = topology.getIfAvailable();
        if (t != null) {
            t.start(teamOf(projectId));
        }
    }

    /** {@inheritDoc} */
    @Override
    public void unmountTriggers(List<String> agentIds) {
        TriggerScheduler s = triggers.getIfAvailable();
        if (s != null) {
            agentIds.forEach(s::unmount);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void remountTriggers(List<String> agentIds) {
        TriggerScheduler s = triggers.getIfAvailable();
        GenomeService g = genomes.getIfAvailable();
        if (s == null || g == null) {
            return;
        }
        for (String id : agentIds) {
            try {
                Genome active = g.active(id);
                if (active != null && active.trigger() != null && active.trigger().kind() != TriggerSpec.Kind.ON_DEMAND) {
                    s.mount(id, active.trigger());
                }
            } catch (RuntimeException e) {
                log.warn("Re-mounting trigger of {} after resume failed: {}", id, e.getMessage());
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public List<String> stopEvolution(String projectId) {
        EvolutionStore store = evolutionStore.getIfAvailable();
        if (store == null) {
            return List.of();
        }
        List<String> stopped = new ArrayList<>();
        for (EvolutionStatus run : store.running()) {
            if (!projectId.equals(run.projectId())) {
                continue;
            }
            try {
                if (run.agentId().startsWith("team:")) {
                    teamEvolution.getObject().stop(run.runId());
                } else {
                    evolution.getObject().stop(run.runId());
                }
                stopped.add(run.runId());
            } catch (RuntimeException e) {
                log.warn("Stopping evolution run {} for halt failed: {}", run.runId(), e.getMessage());
            }
        }
        return stopped;
    }

    /** {@inheritDoc} */
    @Override
    public List<String> restartEvolution(List<String> runIds) {
        EvolutionStore store = evolutionStore.getIfAvailable();
        if (store == null) {
            return List.of();
        }
        List<String> started = new ArrayList<>();
        for (String runId : runIds) {
            try {
                Optional<EvolutionStatus> old = awaitStopped(store, runId);
                if (old.isEmpty()) {
                    continue;
                }
                EvolutionStatus run = old.get();
                if (run.agentId().startsWith("team:")) {
                    TeamEvolutionStore.TeamRun team = teamStore.getObject().teamRun(runId).orElse(null);
                    if (team == null) {
                        continue;
                    }
                    var c = run.config();
                    started.add(teamEvolution.getObject().start(new TeamEvolutionRequest(run.goalId(), run.projectId(),
                            team.teamId(), team.entryAgentId(), c.boardId(), c.maxGenerations(), c.editBudget(),
                            c.budgetDecay())));
                } else {
                    started.add(evolution.getObject().start(run.config()));
                }
            } catch (RuntimeException e) {
                log.warn("Restarting evolution run {} after resume failed: {}", runId, e.getMessage());
            }
        }
        return started;
    }

    private Optional<EvolutionStatus> awaitStopped(EvolutionStore store, String runId) {
        long deadline = System.currentTimeMillis() + STOP_WAIT_MS;
        Optional<EvolutionStatus> r = store.run(runId);
        while (r.isPresent() && r.get().status() == RunStatus.RUNNING && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            r = store.run(runId);
        }
        return r;
    }

    /** {@inheritDoc} */
    @Override
    public String openDecision(String projectId, String question, List<String> options, String incidentId) {
        DecisionService d = decisions.getIfAvailable();
        if (d == null) {
            return null;
        }
        String board = project(projectId).map(Project::boardId).filter(b -> !b.isBlank()).orElse(projectId);
        return d.request(board, ACTOR, question, options, Map.of("projectId", projectId, "incidentId", incidentId)).id();
    }

    /** {@inheritDoc} */
    @Override
    public void answerDecision(String decisionId, String answer) {
        DecisionService d = decisions.getIfAvailable();
        if (d == null || decisionId == null) {
            return;
        }
        boolean open = d.open().stream().anyMatch(x -> x.id().equals(decisionId) && x.status() == DecisionStatus.OPEN);
        if (open) {
            try {
                d.answer(decisionId, answer, Actor.USER);
            } catch (RuntimeException e) {
                log.debug("Halt decision {} already answered: {}", decisionId, e.getMessage());
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public void watchDecision(String decisionId, Consumer<String> onAnswer) {
        DecisionService d = decisions.getIfAvailable();
        if (d == null || decisionId == null || !watching.add(decisionId)) {
            return;
        }
        Thread.ofVirtual().name("halt-decision-" + decisionId).start(() -> {
            try {
                d.await(decisionId, WATCH).filter(x -> x.answer() != null).ifPresent(x -> onAnswer.accept(x.answer()));
            } catch (RuntimeException e) {
                log.warn("Watching halt decision {} failed: {}", decisionId, e.getMessage());
            } finally {
                watching.remove(decisionId);
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public String rollbackLast(String projectId, List<String> agentIds, Instant from, Instant to) {
        RevisionLog log2 = revisions.getIfAvailable();
        GenomeService g = genomes.getIfAvailable();
        TopologyService t = topologies.getIfAvailable();
        if (log2 == null) {
            return "no revision log available; nothing rolled back";
        }
        List<String> done = new ArrayList<>();
        String bestAgent = null;
        Instant bestAt = null;
        if (g != null) {
            for (String agentId : agentIds) {
                try {
                    Genome active = g.active(agentId);
                    if (active == null || active.parentId() == null) {
                        continue;
                    }
                    for (RevisionLog.Revision r : log2.recent("genome", active.id(), 20)) {
                        if ("STATE".equals(r.operation()) && r.afterJson() != null && r.afterJson().contains("ACTIVE")
                                && inWindow(r.changedAt(), from, to) && (bestAt == null || r.changedAt().isAfter(bestAt))) {
                            bestAt = r.changedAt();
                            bestAgent = agentId;
                        }
                    }
                } catch (RuntimeException e) {
                    log.warn("Inspecting genome history of {} failed: {}", agentId, e.getMessage());
                }
            }
            if (bestAgent != null) {
                Genome back = g.rollback(bestAgent, ACTOR, "rollback after safety halt of " + projectId);
                done.add("genome of " + bestAgent + " -> " + back.id());
            }
        }
        if (t != null) {
            String team = teamOf(projectId);
            try {
                TeamTopology active = t.active(team);
                if (active != null && active.parentId() != null && log2.recent("team_topology", active.id(), 20).stream()
                        .anyMatch(r -> "STATE_ACTIVE".equals(r.operation()) && inWindow(r.changedAt(), from, to))) {
                    TeamTopology back = t.rollback(team, ACTOR, "rollback after safety halt of " + projectId);
                    done.add("topology of " + team + " -> " + back.id());
                }
            } catch (RuntimeException e) {
                log.warn("Topology rollback for {} failed: {}", team, e.getMessage());
            }
        }
        return done.isEmpty() ? "no genome or topology activation in the incident window; nothing rolled back"
                : "rolled back " + String.join(", ", done);
    }

    private static boolean inWindow(Instant at, Instant from, Instant to) {
        return at != null && !at.isBefore(from) && !at.isAfter(to);
    }
}
