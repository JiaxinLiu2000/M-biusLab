package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.device.DeviceSpec.ArgSpec;
import ai.mobiuslab.device.DeviceSpec.CommandSpec;
import ai.mobiuslab.device.driver.MockLabWorld;
import ai.mobiuslab.lab.LabRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Seeds the simulated demo instruments at startup (idempotent upsert), re-registers lab tools of still
 * granted devices, and runs the grant sweep (expiry + answered decisions) every 30 s.
 */
@Component
public class DeviceBootstrap {

    private static final Logger log = LoggerFactory.getLogger(DeviceBootstrap.class);

    private final DeviceService devices;
    private final DeviceStore store;
    private final LabRegistry labs;

    /** Creates the bootstrap. */
    public DeviceBootstrap(DeviceService devices, DeviceStore store, LabRegistry labs) {
        this.devices = devices;
        this.store = store;
        this.labs = labs;
    }

    /** The demo instruments. */
    public static List<DeviceSpec> demoDevices() {
        return List.of(
                new DeviceSpec("sim-spectrophotometer", "HARDWARE", "Spectrophotometer (simulated)", "simulated",
                        "spectrophotometer", Map.of("instrument", "spectrophotometer"), List.of(
                        CommandSpec.of("measure_absorbance", "Absorbance of a sample at a wavelength (nm)", false,
                                new ArgSpec("sample_id", "string", null, null, null, true),
                                ArgSpec.number("wavelength", 200, 900)))),
                new DeviceSpec("sim-thermal-cycler", "HARDWARE", "Thermal cycler (simulated)", "simulated",
                        "thermal_cycler", Map.of("instrument", "thermal_cycler"), List.of(
                        CommandSpec.of("set_temperature", "Set block temperature (C)", true, ArgSpec.number("c", 4, 99)),
                        CommandSpec.of("read_temperature", "Read block temperature", false),
                        CommandSpec.of("run_program", "Run a PCR program", true,
                                new ArgSpec("program", "string", null, null, List.of("pcr_standard", "pcr_touchdown"), false),
                                new ArgSpec("cycles", "integer", 1.0, 60.0, null, false)))),
                new DeviceSpec("sim-pipette", "HARDWARE", "Pipette (simulated)", "simulated", "pipette",
                        Map.of("instrument", "pipette"), List.of(
                        CommandSpec.of("aspirate", "Aspirate liquid (ul)", true, ArgSpec.number("volume_ul", 0.5, 1000)),
                        CommandSpec.of("dispense", "Dispense liquid (ul)", true, ArgSpec.number("volume_ul", 0.5, 1000)),
                        CommandSpec.of("status", "Currently held volume", false))),
                new DeviceSpec("sim-sequencer", "HARDWARE", "DNA sequencer (simulated)", "simulated", "sequencer",
                        Map.of("instrument", "sequencer"), List.of(
                        CommandSpec.of("load_sample", "Load the sample sitting in robot slot seq-<slot> into lane <slot>",
                                true, integer("slot", 1, 4)),
                        CommandSpec.of("run", "Sequence all loaded lanes", true, integer("read_length", 50, 300)),
                        CommandSpec.of("get_reads", "Reads + consensus sequence of a sample", false,
                                ArgSpec.string("sample_id"), integer("n", 1, 200)))),
                new DeviceSpec("sim-gene-analyzer", "HARDWARE", "Gene analyzer (simulated)", "simulated",
                        "gene_analyzer", Map.of("instrument", "gene_analyzer"), List.of(
                        CommandSpec.of("gc_content", "GC fraction of a sample or sequence", false, sampleId(), sequence()),
                        CommandSpec.of("kmer_counts", "Overlapping k-mer counts", false, sampleId(), sequence(),
                                integer("k", 1, 6)),
                        CommandSpec.of("motif_scan", "Motif hits on both strands (ACGT, N = any base)", false,
                                sampleId(), sequence(), ArgSpec.string("motif")),
                        CommandSpec.of("cpg_ratio", "CpG observed/expected ratio", false, sampleId(), sequence()))),
                new DeviceSpec("sim-qpcr", "HARDWARE", "qPCR machine (simulated)", "simulated", "qpcr",
                        Map.of("instrument", "qpcr"), List.of(
                        CommandSpec.of("amplify", "Amplify a sample; returns Ct triplicates (null = undetermined)", true,
                                ArgSpec.string("sample_id"), integer("cycles", 10, 45)))),
                new DeviceSpec("sim-sample-robot", "HARDWARE", "Sample robot arm (simulated)", "simulated",
                        "robot_arm", Map.of("instrument", "sample_robot"), List.of(
                        CommandSpec.of("pick", "Pick the sample at a plate well (A1..H12) or instrument slot", true,
                                ArgSpec.string("well")),
                        CommandSpec.of("place", "Place the held sample at an empty well or slot", true,
                                ArgSpec.string("target")),
                        CommandSpec.of("status", "Plate map, gripper and free slots", false))),
                new DeviceSpec("sim-stimulus-display", "HARDWARE", "Visual stimulus display (simulated)", "simulated",
                        "stimulus_display", Map.of("instrument", "stimulus_display"), List.of(
                        CommandSpec.of("show_grating", "Show a drifting grating until blank/next stimulus", true,
                                ArgSpec.number("orientation_deg", 0, 179), ArgSpec.number("contrast", 0, 1),
                                ArgSpec.number("duration_ms", 100, 5000)),
                        CommandSpec.of("blank", "Grey screen", true),
                        CommandSpec.of("status", "Currently displayed stimulus", false))),
                new DeviceSpec("sim-two-photon", "HARDWARE", "Two-photon microscope (simulated)", "simulated",
                        "two_photon", Map.of("instrument", "two_photon"), List.of(
                        CommandSpec.of("acquire", "Image the field of view; dF/F traces per neuron under the current stimulus",
                                false, integer("duration_s", 1, 60), integer("fps", 1, 30)))),
                new DeviceSpec("sim-ephys-amp", "HARDWARE", "Electrophysiology amplifier (simulated)", "simulated",
                        "ephys_amp", Map.of("instrument", "ephys_amp"), List.of(
                        CommandSpec.of("record", "Record spike times on one channel under the current stimulus", false,
                                integer("duration_ms", 10, 10000), integer("channel", 1, 32)))),
                new DeviceSpec("sim-eye-tracker-lab", "HARDWARE", "Lab eye tracker, EyeLink-class (simulated)", "simulated",
                        "sensor", Map.of("instrument", "eye_tracker_lab"), List.of(
                        CommandSpec.of("record", "Record gaze (deg) with fixation/saccade/blink labels, PRL estimate", false,
                                integer("duration_s", 1, 600), optionalInteger("hz", 250, 2000)))),
                new DeviceSpec("sim-vr-headset", "HARDWARE", "VR headset eye tracker (simulated)", "simulated",
                        "sensor", Map.of("instrument", "vr_headset"), List.of(
                        CommandSpec.of("record", "Record noisy headset gaze with event labels, PRL estimate", false,
                                integer("duration_s", 1, 600), optionalInteger("hz", 60, 120)),
                        CommandSpec.of("set_degradation", "Render a degradation (none, blur, contrast, phase-scramble, distortion, scotoma)",
                                true, new ArgSpec("type", "string", null, null, MockLabWorld.DEGRADATION_TYPES, true),
                                ArgSpec.number("level", 0, 1)),
                        CommandSpec.of("status", "Current degradation and scotoma", false))),
                new DeviceSpec("sim-gaze-display", "HARDWARE", "Gaze-contingent display, Unity (simulated)", "simulated",
                        "stimulus_display", Map.of("instrument", "gaze_display"), List.of(
                        CommandSpec.of("show_scotoma", "Lock a simulated central scotoma (radius deg, 0 = off) to gaze", true,
                                ArgSpec.number("radius_deg", 0, 10)),
                        CommandSpec.of("latency_stats", "Gaze-to-display latency distribution vs the 20 ms budget", false,
                                optionalInteger("samples", 10, 5000)),
                        CommandSpec.of("status", "Current degradation and scotoma", false))));
    }

    private static ArgSpec optionalInteger(String name, int min, int max) {
        return new ArgSpec(name, "integer", (double) min, (double) max, null, false);
    }

    private static ArgSpec integer(String name, int min, int max) {
        return new ArgSpec(name, "integer", (double) min, (double) max, null, true);
    }

    private static ArgSpec sampleId() {
        return new ArgSpec("sample_id", "string", null, null, null, false);
    }

    private static ArgSpec sequence() {
        return new ArgSpec("sequence", "string", null, null, null, false);
    }

    /** Seeds demo devices and restores lab tools for granted devices. */
    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        for (DeviceSpec spec : demoDevices()) {
            try {
                devices.register(spec, Actor.SYSTEM);
            } catch (RuntimeException e) {
                log.warn("Seeding device {} failed: {}", spec.id(), e.getMessage());
            }
        }
        Instant now = Instant.now();
        store.grantsByStatus(DeviceGrant.Status.GRANTED).stream().filter(g -> g.active(now))
                .map(DeviceGrant::deviceId).distinct().forEach(id -> {
                    try {
                        labs.register(new DeviceLabTool(devices.spec(id), devices), Actor.SYSTEM);
                    } catch (RuntimeException e) {
                        log.warn("Restoring lab tool for device {} failed: {}", id, e.getMessage());
                    }
                });
        log.info("Devices ready: {}", devices.list().size());
    }

    /** Periodic grant sweep. */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void sweep() {
        try {
            int n = devices.sweep();
            if (n > 0) {
                log.info("Expired {} device grants", n);
            }
        } catch (RuntimeException e) {
            log.warn("Device grant sweep failed: {}", e.getMessage());
        }
    }
}
