package ai.mobiuslab.master;

/** A committee member's vote with rationale. */
public record CouncilVote(String member, Vote vote, String rationale) {
}
