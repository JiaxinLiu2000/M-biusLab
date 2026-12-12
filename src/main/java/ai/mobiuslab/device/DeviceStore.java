package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence of devices, grants and the command journal. */
public interface DeviceStore {

    /** Stored device row. */
    record DeviceRow(DeviceSpec spec, String status, String iconId) {
    }

    /** Inserts or updates a device (by id); returns the stored row. */
    DeviceRow saveDevice(DeviceSpec spec, String status, String iconId, Actor actor);

    /** Updates status (and icon when non-null). */
    void updateDevice(String deviceId, String status, String iconId, Actor actor);

    /** Device by id. */
    Optional<DeviceRow> findDevice(String deviceId);

    /** All devices ordered by id. */
    List<DeviceRow> listDevices();

    /** Inserts a PENDING grant; returns false when an open grant for (device, agent) already exists. */
    boolean insertGrant(DeviceGrant grant, Actor actor);

    /** Grant by id. */
    Optional<DeviceGrant> findGrant(String grantId);

    /** Open (PENDING/GRANTED) grant for a device and agent. */
    Optional<DeviceGrant> findOpenGrant(String deviceId, String agentId);

    /** Grants in a status. */
    List<DeviceGrant> grantsByStatus(DeviceGrant.Status status);

    /** Sets the decision id of a grant. */
    void setDecision(String grantId, String decisionId);

    /** Compare-and-set transition; false when the grant is no longer in {@code from}. */
    boolean transition(String grantId, DeviceGrant.Status from, DeviceGrant.Status to, String reason,
                       Instant expiresAt, Actor actor);

    /** Inserts a RUNNING journal row; false when the command id already exists. */
    boolean insertCommand(DeviceCommand command);

    /** Marks a command finished. */
    void finishCommand(String commandId, String status, java.util.Map<String, Object> result, String error,
                       long durationMs);

    /** Command by id. */
    Optional<DeviceCommand> findCommand(String commandId);

    /** Commands of a device with seq &lt; cursor (0 = newest), newest first. */
    List<DeviceCommand> commands(String deviceId, long cursor, int limit);
}
