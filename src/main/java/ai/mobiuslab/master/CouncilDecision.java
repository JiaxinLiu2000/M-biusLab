package ai.mobiuslab.master;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Outcome of a council vote on a proposal. */
public record CouncilDecision(String id, String projectId, String kind, Map<String, Object> proposal,
                              CouncilRule rule, boolean approved, List<CouncilVote> votes, Instant createdAt) {

    /** Outcome label as persisted. */
    public String outcome() {
        return approved ? "APPROVED" : "REJECTED";
    }
}
