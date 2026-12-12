package ai.mobiuslab.master;

/** Lifecycle phase of a project; DEPLOYING is the transient claim held by one running deploy. */
public enum ProjectPhase { PREPARING, DESIGN_REVIEW, DEPLOYING, DEPLOYED, PAUSED, DONE }
