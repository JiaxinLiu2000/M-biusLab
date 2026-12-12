package ai.mobiuslab.safety.referee;

import java.time.Instant;

/** Favoritism finding; recommendedRestriction is NONE, REQUIRE_USER_CONFIRMATION or FREEZE_LINEAGE. */
public record RefereeAdvisory(String id, String goalId, String severity, String message, String recommendedRestriction,
                              Instant at) {
}
