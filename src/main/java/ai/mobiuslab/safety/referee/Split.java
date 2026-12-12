package ai.mobiuslab.safety.referee;

/** Task split: TRAIN (feedback visible), VALIDATION (aggregate only), HELD_OUT (inputs never leave the referee). */
public enum Split { TRAIN, VALIDATION, HELD_OUT }
