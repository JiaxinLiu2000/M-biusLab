package ai.mobiuslab.master;

import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.prompt.PromptLibrary;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** The master's internal committee: parallel structured votes aggregated by an evolvable rule. */
@Component
public class MasterCouncil {

    static final String VOTE_SCHEMA = """
            {"type":"object","required":["vote","rationale"],"properties":{
              "vote":{"type":"string","enum":["APPROVE","REJECT","ABSTAIN"]},"rationale":{"type":"string"}}}""";

    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final GenomeService genomes;
    private final MasterStore store;
    private final MonitorBus bus;
    private final MasterProperties props;

    /** Creates the council. */
    public MasterCouncil(LlmGateway llm, PromptLibrary prompts, GenomeService genomes, MasterStore store,
                         MonitorBus bus, MasterProperties props) {
        this.llm = llm;
        this.prompts = prompts;
        this.genomes = genomes;
        this.store = store;
        this.bus = bus;
        this.props = props;
    }

    /** Structured ballot returned by a committee member. */
    public record Ballot(Vote vote, String rationale) {
    }

    /** Asks every committee member in parallel, applies the master's rule, persists and emits the decision. */
    public CouncilDecision decide(String projectId, String kind, Map<String, Object> proposal) {
        String masterId = MasterSupport.masterId(projectId);
        Genome genome = genomes.active(masterId);
        List<NodeGene> members = genome.nodes().stream().filter(n -> n.geneId().startsWith("committee.")).toList();
        String proposalJson = Json.write(Map.of("kind", kind, "proposal", proposal));
        List<CouncilVote> votes = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<CouncilVote>> futures = new ArrayList<>();
            for (NodeGene m : members) {
                futures.add(pool.submit(() -> ask(projectId, masterId, genome, m, kind, proposalJson)));
            }
            for (int i = 0; i < futures.size(); i++) {
                String member = members.get(i).geneId();
                try {
                    votes.add(futures.get(i).get(props.councilTimeout().toMillis(), TimeUnit.MILLISECONDS));
                } catch (Exception e) {
                    futures.get(i).cancel(true);
                    votes.add(new CouncilVote(member, Vote.ABSTAIN, "no vote: " + e.getClass().getSimpleName()));
                }
            }
        }
        CouncilRule rule = rule(genome.params());
        boolean approved = tally(rule, weights(genome.params()), votes);
        CouncilDecision decision = new CouncilDecision(Ids.newId("cdec"), projectId, kind, proposal, rule, approved,
                List.copyOf(votes), Instant.now());
        store.saveDecision(decision, MasterAgentBootstrap.actor(projectId));
        MasterSupport.emit(bus, "council", masterId, EventType.DECISION, decision.id(),
                "council " + kind + " -> " + decision.outcome() + " (" + rule + ")", decision);
        return decision;
    }

    private CouncilVote ask(String projectId, String masterId, Genome genome, NodeGene member, String kind,
                            String proposalJson) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("persona", String.valueOf(member.config().getOrDefault("persona", member.geneId())));
        vars.put("projectId", projectId);
        vars.put("kind", kind);
        vars.put("proposal", proposalJson);
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.council.vote", vars);
        ChatRequest req = ChatRequest.of("master.council", masterId, r.messages())
                .withModel(genome.models() == null ? props.committeeModel() : genome.models().chatModelFor(member.geneId()))
                .withPrompt(r.key(), r.version())
                .withThinking(true)
                .withMaxTokens(ChatRequest.REASONING_MAX_TOKENS);
        Ballot b = llm.chatStructured(req, VOTE_SCHEMA, Ballot.class);
        return new CouncilVote(member.geneId(), b == null || b.vote() == null ? Vote.ABSTAIN : b.vote(),
                b == null ? "" : b.rationale());
    }

    /** Applies a council rule to votes; ABSTAIN never counts as approval. */
    public static boolean tally(CouncilRule rule, Map<String, Double> weights, List<CouncilVote> votes) {
        if (votes.isEmpty()) {
            return false;
        }
        long approve = votes.stream().filter(v -> v.vote() == Vote.APPROVE).count();
        return switch (rule) {
            case MAJORITY -> approve * 2 > votes.size();
            case UNANIMOUS -> approve == votes.size();
            case WEIGHTED -> {
                double yes = 0;
                double no = 0;
                for (CouncilVote v : votes) {
                    double w = weights.getOrDefault(v.member(), 1.0);
                    if (v.vote() == Vote.APPROVE) {
                        yes += w;
                    } else if (v.vote() == Vote.REJECT) {
                        no += w;
                    }
                }
                yield yes > no && yes > 0;
            }
        };
    }

    /** Reads the council rule from master genome params (default MAJORITY). */
    static CouncilRule rule(Map<String, Object> params) {
        Object r = params.get("council.rule");
        try {
            return r == null ? CouncilRule.MAJORITY : CouncilRule.valueOf(r.toString().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return CouncilRule.MAJORITY;
        }
    }

    /** Reads member weights from master genome params. */
    static Map<String, Double> weights(Map<String, Object> params) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (params.get("council.weights") instanceof Map<?, ?> m) {
            m.forEach((k, v) -> {
                if (v instanceof Number n) {
                    out.put(String.valueOf(k), n.doubleValue());
                }
            });
        }
        return out;
    }
}
