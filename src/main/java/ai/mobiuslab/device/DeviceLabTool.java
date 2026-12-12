package ai.mobiuslab.device;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.lab.ConcurrencyPolicy;
import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.lab.LabTool;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Exposes a device to agents as lab tool {@code device:<id>}: {@code operation} is the catalog command and
 * {@code args} its arguments; grant, safety, locking and journaling are enforced by {@link DeviceService}.
 */
public class DeviceLabTool implements LabTool {

    /** Lab tool id prefix. */
    public static final String PREFIX = "device:";

    /** Lab tool id for a device. */
    public static String toolId(String deviceId) {
        return PREFIX + deviceId;
    }

    private final DeviceSpec spec;
    private final DeviceService devices;

    /** Creates the adapter. */
    public DeviceLabTool(DeviceSpec spec, DeviceService devices) {
        this.spec = spec;
        this.devices = devices;
    }

    @Override
    public String id() {
        return PREFIX + spec.id();
    }

    @Override
    public String description() {
        return spec.kind() + " device '" + spec.name() + "'. Operations: " + spec.commands().stream()
                .map(c -> c.name() + "(" + c.args().stream().map(a -> a.name() + ":" + a.type()
                        + (a.min() != null || a.max() != null ? "[" + a.min() + ".." + a.max() + "]" : "")
                        + (a.values().isEmpty() ? "" : a.values().toString())).collect(Collectors.joining(", "))
                        + ")" + (c.mutating() ? "*" : ""))
                .collect(Collectors.joining("; ")) + " (* = mutating, needs CONTROL)";
    }

    @Override
    public ConcurrencyPolicy policy() {
        return ConcurrencyPolicy.exclusive();
    }

    @Override
    public LabResult invoke(LabRequest request) {
        long start = System.nanoTime();
        try {
            DeviceCommand c = devices.execute(spec.id(), request.agentId(), request.operation(),
                    request.args() == null ? Map.of() : request.args(), request.requestId());
            boolean ok = "OK".equals(c.status());
            return new LabResult(ok, c.result() == null ? Map.of() : c.result(), c.command() + " " + c.status(),
                    c.durationMs(), ok ? null : c.error());
        } catch (MobiusException e) {
            return new LabResult(false, Map.of("code", e.code().name()), null,
                    (System.nanoTime() - start) / 1_000_000, e.getMessage());
        }
    }
}
