package ai.mobiuslab.device;

import java.time.Instant;
import java.util.Map;

/**
 * Journal entry of one device command.
 *
 * @param seq    keyset cursor (store sequence)
 * @param status RUNNING | OK | FAILED
 */
public record DeviceCommand(long seq, String commandId, String deviceId, String agentId, String command,
                            Map<String, Object> args, String status, Map<String, Object> result, String error,
                            long durationMs, Instant createdAt, Instant finishedAt) {

    /** True once the command reached a terminal state. */
    public boolean finished() {
        return !"RUNNING".equals(status);
    }
}
