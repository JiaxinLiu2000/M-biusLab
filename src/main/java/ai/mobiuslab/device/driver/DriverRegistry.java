package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.workspace.WorkspaceManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Pluggable driver catalog plus the live connection per device. Built-in drivers: simulated, http, cli,
 * serial; extra drivers can be added with {@link #register}. Thread-safe.
 */
@Component
public class DriverRegistry {

    private final Map<String, Supplier<DeviceDriver>> factories = new ConcurrentHashMap<>();
    private final Map<String, DeviceDriver> connections = new ConcurrentHashMap<>();

    /** Spring constructor wiring the built-in drivers; simulated devices share the {@link MockLabWorld} bean. */
    @Autowired
    public DriverRegistry(ObjectProvider<SafetyGate> safety, ObjectProvider<WorkspaceManager> workspace,
                          ObjectProvider<MockLabWorld> world) {
        this(builtins(safety, workspace, world.getIfAvailable(MockLabWorld::defaultWorld)));
    }

    /** Registry with explicit factories (tests, plugins). */
    public DriverRegistry(Map<String, Supplier<DeviceDriver>> factories) {
        this.factories.putAll(factories);
    }

    private static Map<String, Supplier<DeviceDriver>> builtins(ObjectProvider<SafetyGate> safety,
                                                                ObjectProvider<WorkspaceManager> workspace,
                                                                MockLabWorld world) {
        Map<String, Supplier<DeviceDriver>> m = new HashMap<>();
        m.put(SimulatedDriver.ID, () -> new SimulatedDriver(world));
        m.put(HttpDriver.ID, () -> new HttpDriver(safety::getIfAvailable));
        m.put(CliDriver.ID, () -> new CliDriver(workspace::getIfAvailable));
        m.put(SerialDriver.ID, SerialDriver::new);
        return m;
    }

    /** Adds or replaces a driver factory. */
    public void register(String driverId, Supplier<DeviceDriver> factory) {
        factories.put(driverId, factory);
    }

    /** Known driver ids. */
    public Set<String> drivers() {
        return Set.copyOf(factories.keySet());
    }

    /** True when the driver id is known. */
    public boolean supports(String driverId) {
        return factories.containsKey(driverId);
    }

    /**
     * Returns a healthy connected driver for the device, connecting outside any map lock; a concurrent
     * duplicate connection is discarded.
     */
    public DeviceDriver connection(DeviceSpec spec) {
        DeviceDriver existing = connections.get(spec.id());
        if (existing != null && existing.healthy()) {
            return existing;
        }
        Supplier<DeviceDriver> f = factories.get(spec.driver());
        if (f == null) {
            throw new MobiusException(ErrorCode.VALIDATION, "Unknown device driver " + spec.driver());
        }
        DeviceDriver fresh = f.get();
        fresh.connect(spec);
        DeviceDriver winner = connections.compute(spec.id(), (k, cur) -> cur != null && cur != existing && cur.healthy() ? cur : fresh);
        if (winner != fresh) {
            fresh.disconnect();
        } else if (existing != null) {
            existing.disconnect();
        }
        return winner;
    }

    /** Whether the device currently has a healthy connection. */
    public boolean connected(String deviceId) {
        DeviceDriver d = connections.get(deviceId);
        return d != null && d.healthy();
    }

    /** Drops and closes the device connection. */
    public void disconnect(String deviceId) {
        DeviceDriver d = connections.remove(deviceId);
        if (d != null) {
            d.disconnect();
        }
    }
}
