package ai.mobiuslab.evolution;

/** Lifecycle of one proposed candidate genome. */
public enum CandidateStatus { PROPOSED, REJECTED_CRITIC, DENIED, EVALUATED, KEPT, ROLLED_BACK }
