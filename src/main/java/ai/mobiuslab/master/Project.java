package ai.mobiuslab.master;

import java.time.Instant;

/** A user project driven by one master agent. */
public record Project(String id, String name, String rootFolder, ProjectPhase phase, String goal, String boardId,
                      String teamId, String masterAgentId, String approvedDesignId, String evolutionRunId,
                      Instant createdAt, Instant updatedAt) {

    /** Copy with a new phase. */
    public Project withPhase(ProjectPhase p) {
        return new Project(id, name, rootFolder, p, goal, boardId, teamId, masterAgentId, approvedDesignId, evolutionRunId, createdAt, updatedAt);
    }

    /** Copy with a new goal. */
    public Project withGoal(String g) {
        return new Project(id, name, rootFolder, phase, g, boardId, teamId, masterAgentId, approvedDesignId, evolutionRunId, createdAt, updatedAt);
    }

    /** Copy with a new master agent id. */
    public Project withMaster(String m) {
        return new Project(id, name, rootFolder, phase, goal, boardId, teamId, m, approvedDesignId, evolutionRunId, createdAt, updatedAt);
    }

    /** Copy with a new approved design id. */
    public Project withApprovedDesign(String d) {
        return new Project(id, name, rootFolder, phase, goal, boardId, teamId, masterAgentId, d, evolutionRunId, createdAt, updatedAt);
    }

    /** Copy with a new team id. */
    public Project withTeam(String t) {
        return new Project(id, name, rootFolder, phase, goal, boardId, t, masterAgentId, approvedDesignId, evolutionRunId, createdAt, updatedAt);
    }

    /** Copy with a new evolution run id. */
    public Project withEvolutionRun(String r) {
        return new Project(id, name, rootFolder, phase, goal, boardId, teamId, masterAgentId, approvedDesignId, r, createdAt, updatedAt);
    }
}
