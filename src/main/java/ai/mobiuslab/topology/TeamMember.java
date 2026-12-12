package ai.mobiuslab.topology;

/** A team member agent, its role, group and manager. */
public record TeamMember(String agentId, String role, String groupId, String managerAgentId) {
}
