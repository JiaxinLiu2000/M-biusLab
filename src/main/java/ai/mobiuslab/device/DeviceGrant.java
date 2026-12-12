package ai.mobiuslab.device;

import java.time.Instant;

/**
 * An agent's operation right on a device.
 *
 * @param scope  READ (non-mutating commands only) or CONTROL
 * @param status PENDING | GRANTED | DENIED | REVOKED | EXPIRED
 */
public record DeviceGrant(String id, String deviceId, String agentId, Scope scope, Status status, String reason,
                          String decisionId, Instant expiresAt, Instant createdAt) {

    /** Grant scope. */
    public enum Scope { READ, CONTROL }

    /** Grant lifecycle status. */
    public enum Status { PENDING, GRANTED, DENIED, REVOKED, EXPIRED }

    /** True when the grant currently authorizes commands. */
    public boolean active(Instant now) {
        return status == Status.GRANTED && (expiresAt == null || expiresAt.isAfter(now));
    }

    /** Copy with a new status/reason/expiry. */
    public DeviceGrant with(Status newStatus, String newReason, Instant newExpiry) {
        return new DeviceGrant(id, deviceId, agentId, scope, newStatus, newReason, decisionId, newExpiry, createdAt);
    }
}
