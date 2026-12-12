package ai.mobiuslab.device.driver;

import ai.mobiuslab.device.DeviceSpec;

import java.time.Duration;
import java.util.Map;

/**
 * Connection to one device through its native standard (simulation, REST, local CLI software, serial line).
 * One instance serves one device; {@link DriverRegistry} creates instances per device. Callers serialize
 * commands per device, but implementations must still be safe for concurrent {@link #healthy} calls.
 */
public interface DeviceDriver {

    /** Reserved argument key carrying the calling agent id (injected by DeviceService, never from agents). */
    String AGENT_ARG = "_agentId";

    /** Driver id referenced by {@link DeviceSpec#driver()}. */
    String id();

    /** Opens the connection; throws MobiusException on failure. */
    void connect(DeviceSpec spec);

    /** Executes one already-validated catalog command within {@code timeout}. */
    Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout);

    /** Closes the connection (idempotent). */
    void disconnect();

    /** Whether the connection is usable. */
    boolean healthy();
}
