package ai.mobiuslab.agent;

import java.time.Instant;

/** A registered agent: kind MASTER/SUB, lifecycle ACTIVE/PAUSED/RETIRED. */
public record AgentRecord(String id, String role, String kind, String parentAgentId, String activeGenomeId,
                          String lifecycle, String displayName, Instant createdAt) {
}
