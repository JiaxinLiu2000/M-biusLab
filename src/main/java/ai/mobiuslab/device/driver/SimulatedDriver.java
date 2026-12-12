package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Virtual instruments for demos, selected by {@code connection.instrument}: spectrophotometer
 * (deterministic absorbance), thermal_cycler (temperature + programs), pipette (held volume) and the
 * {@link MockInstruments} (sequencer, gene analyzer, qPCR, sample robot, stimulus display, two-photon,
 * ephys amplifier) which share one {@link MockLabWorld}. State is guarded by the instance monitor.
 */
public class SimulatedDriver implements DeviceDriver {

    /** Driver id. */
    public static final String ID = "simulated";

    private final MockLabWorld world;

    /** Driver using the process-wide default mock world. */
    public SimulatedDriver() {
        this(MockLabWorld.defaultWorld());
    }

    /** Driver bound to a shared mock world. */
    public SimulatedDriver(MockLabWorld world) {
        this.world = world;
    }

    private String instrument;
    private volatile boolean connected;
    private double temperatureC = 22.0;
    private double heldUl;
    private int programsRun;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public synchronized void connect(DeviceSpec spec) {
        Object type = spec.connection().getOrDefault("instrument", spec.type());
        instrument = type == null ? "" : type.toString();
        connected = true;
    }

    @Override
    public synchronized Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout) {
        if (!connected) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Simulated device not connected");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("instrument", instrument);
        if (MockInstruments.TYPES.contains(instrument)) {
            MockInstruments.execute(world, instrument, command, args, out);
            return out;
        }
        switch (instrument + "." + command) {
            case "spectrophotometer.measure_absorbance" -> {
                String sample = String.valueOf(args.get("sample_id"));
                double wl = ((Number) args.get("wavelength")).doubleValue();
                CRC32 crc = new CRC32();
                crc.update((sample + "@" + Math.round(wl)).getBytes(StandardCharsets.UTF_8));
                double noise = (crc.getValue() % 1000) / 10_000.0;
                double peak = Math.exp(-Math.pow((wl - 450) / 80.0, 2));
                out.put("sample_id", sample);
                out.put("wavelength", wl);
                out.put("absorbance", Math.round((0.05 + 1.2 * peak + noise) * 10_000) / 10_000.0);
            }
            case "thermal_cycler.set_temperature" -> {
                temperatureC = ((Number) args.get("c")).doubleValue();
                out.put("temperature_c", temperatureC);
            }
            case "thermal_cycler.read_temperature" -> out.put("temperature_c", temperatureC);
            case "thermal_cycler.run_program" -> {
                programsRun++;
                out.put("program", args.getOrDefault("program", "pcr_standard"));
                out.put("cycles", args.getOrDefault("cycles", 30L));
                out.put("programs_run", programsRun);
                out.put("final_temperature_c", 4.0);
                temperatureC = 4.0;
            }
            case "pipette.aspirate" -> {
                double v = ((Number) args.get("volume_ul")).doubleValue();
                if (heldUl + v > 1000) {
                    throw MobiusException.invalid("Pipette capacity 1000 ul exceeded (holding " + heldUl + ")");
                }
                heldUl += v;
                out.put("held_ul", heldUl);
            }
            case "pipette.dispense" -> {
                double v = ((Number) args.get("volume_ul")).doubleValue();
                if (v > heldUl + 1e-9) {
                    throw MobiusException.invalid("Pipette holds only " + heldUl + " ul");
                }
                heldUl -= v;
                out.put("held_ul", heldUl);
            }
            case "pipette.status" -> out.put("held_ul", heldUl);
            default -> throw MobiusException.invalid("Simulated " + instrument + " does not implement " + command);
        }
        return out;
    }

    @Override
    public synchronized void disconnect() {
        connected = false;
    }

    @Override
    public boolean healthy() {
        return connected;
    }
}
