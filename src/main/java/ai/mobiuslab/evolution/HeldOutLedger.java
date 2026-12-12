package ai.mobiuslab.evolution;

import java.util.List;

/** Per-lineage HELD_OUT accountability: checks made, evaluations run, approvals, last result and evolution lock. */
public record HeldOutLedger(String lineageId, String goalId, String agentId, int checks, int evaluations,
                            int extraAllowance, List<String> checkedGenomeIds, int keepsAtLastCheck,
                            FinalComparison lastComparison, boolean locked, String checkDecisionId,
                            String unlockDecisionId) {

    /** Defensive copy of the genome id list. */
    public HeldOutLedger {
        checkedGenomeIds = checkedGenomeIds == null ? List.of() : List.copyOf(checkedGenomeIds);
    }

    /** Empty ledger of a lineage that was never checked. */
    public static HeldOutLedger empty(String lineageId, String goalId, String agentId) {
        return new HeldOutLedger(lineageId, goalId, agentId, 0, 0, 0, List.of(), 0, null, false, null, null);
    }

    /** Copy with new counters, genomes, KEEP mark, comparison, lock and pending check decision. */
    public HeldOutLedger withCheck(int checks, int evaluations, List<String> genomes, int keeps, FinalComparison fc,
                                   String checkDecisionId) {
        return new HeldOutLedger(lineageId, goalId, agentId, checks, evaluations, extraAllowance, genomes, keeps, fc,
                true, checkDecisionId, unlockDecisionId);
    }

    /** Copy with a changed allowance and pending check decision. */
    public HeldOutLedger withAllowance(int extraAllowance, String checkDecisionId) {
        return new HeldOutLedger(lineageId, goalId, agentId, checks, evaluations, extraAllowance, checkedGenomeIds,
                keepsAtLastCheck, lastComparison, locked, checkDecisionId, unlockDecisionId);
    }

    /** Copy with a changed lock and pending unlock decision. */
    public HeldOutLedger withLock(boolean locked, String unlockDecisionId) {
        return new HeldOutLedger(lineageId, goalId, agentId, checks, evaluations, extraAllowance, checkedGenomeIds,
                keepsAtLastCheck, lastComparison, locked, checkDecisionId, unlockDecisionId);
    }
}
