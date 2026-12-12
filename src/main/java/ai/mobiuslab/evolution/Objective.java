package ai.mobiuslab.evolution;

/** A fitness objective of a goal; each objective owns its own evolution tree per agent. */
public record Objective(String id, String goalId, String name, String description, Direction direction, double weight) {

    /** Optimisation direction. */
    public enum Direction { MAX, MIN }
}
