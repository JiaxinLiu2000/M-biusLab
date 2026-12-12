package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceBootstrap;
import ai.mobiuslab.device.DeviceSpec;
import ai.mobiuslab.visual.PresetCatalog;
import ai.mobiuslab.visual.SvgSanitizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Mock gene-analysis and visual-neuroscience instruments: data, structure, determinism, icons. */
class MockInstrumentsTest {

    MockLabWorld world;
    Map<String, SimulatedDriver> drivers;

    @BeforeEach
    void setUp() {
        world = new MockLabWorld(MockLabWorld.loadDataset(Path.of("demo/promoters/tasks.jsonl")));
        drivers = new HashMap<>();
        for (DeviceSpec s : DeviceBootstrap.demoDevices()) {
            SimulatedDriver d = new SimulatedDriver(world);
            d.connect(s);
            drivers.put(s.id(), d);
        }
    }

    private Map<String, Object> run(String device, String command, Map<String, Object> args) {
        DeviceSpec spec = DeviceBootstrap.demoDevices().stream().filter(s -> s.id().equals(device)).findFirst().orElseThrow();
        return drivers.get(device).execute(command, spec.validate(command, args), Duration.ofSeconds(5));
    }

    @Test
    void sequencerReturnsDatasetSequenceWithoutLabel() {
        assertTrue(world.isDatasetSample("p001"), "demo dataset should be readable from the repo root");
        run("sim-sample-robot", "pick", Map.of("well", "A1"));
        run("sim-sample-robot", "place", Map.of("target", "seq-1"));
        assertEquals("p001", run("sim-sequencer", "load_sample", Map.of("slot", 1)).get("sample_id"));
        assertEquals(List.of("p001"), run("sim-sequencer", "run", Map.of("read_length", 100)).get("sequenced"));
        Map<String, Object> r = run("sim-sequencer", "get_reads", Map.of("sample_id", "p001", "n", 5));
        assertTrue(r.get("consensus").toString().startsWith("CCTGTCCTTAAATCTCCAACGATACCC"));
        assertEquals(100, r.get("read_length"));
        assertEquals(5, ((List<?>) r.get("reads")).size());
        assertFalse(r.toString().contains("promoter"), "labels must never leak");
        Map<String, Object> synthetic = run("sim-sequencer", "get_reads", Map.of("sample_id", "zz-9", "n", 2));
        assertEquals(synthetic, run("sim-sequencer", "get_reads", Map.of("sample_id", "zz-9", "n", 2)));
    }

    @Test
    void geneAnalyzerValuesAreExact() {
        Map<String, Object> gc = run("sim-gene-analyzer", "gc_content", Map.of("sequence", "ACGTGGCC"));
        assertEquals(0.75, gc.get("gc_content"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> k2 = (Map<String, Integer>) run("sim-gene-analyzer", "kmer_counts",
                Map.of("sequence", "AAAC", "k", 2)).get("counts");
        assertEquals(Map.of("AA", 2, "AC", 1), k2);
        Map<String, Object> m = run("sim-gene-analyzer", "motif_scan", Map.of("sequence", "TATAAAGGTATA", "motif", "TATN"));
        assertEquals(List.of(0, 8), m.get("forward_positions"));
        assertThrows(MobiusException.class, () -> run("sim-gene-analyzer", "motif_scan",
                Map.of("sequence", "ACGT", "motif", "XYZ")));
        assertEquals(2.0, run("sim-gene-analyzer", "cpg_ratio", Map.of("sequence", "CGCG")).get("cpg_observed_expected"));
        Map<String, Object> q = run("sim-qpcr", "amplify", Map.of("sample_id", "p001", "cycles", 40));
        assertEquals(q, run("sim-qpcr", "amplify", Map.of("sample_id", "p001", "cycles", 40)));
    }

    @Test
    void robotRejectsDoubleOccupancyAndEmptyWells() {
        run("sim-sample-robot", "pick", Map.of("well", "A1"));
        assertThrows(MobiusException.class, () -> run("sim-sample-robot", "place", Map.of("target", "A2")));
        run("sim-sample-robot", "place", Map.of("target", "qpcr-1"));
        assertThrows(MobiusException.class, () -> run("sim-sample-robot", "pick", Map.of("well", "H12")));
        run("sim-sample-robot", "pick", Map.of("well", "A2"));
        assertThrows(MobiusException.class, () -> run("sim-sample-robot", "place", Map.of("target", "qpcr-1")));
        assertNotNull(run("sim-sample-robot", "status", Map.of()).get("occupied"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoPhotonTracesPeakAtPreferredOrientation() {
        double[][] mean = new double[12][MockInstruments.NEURONS];
        for (int o = 0; o < 12; o++) {
            run("sim-stimulus-display", "show_grating", Map.of("orientation_deg", o * 15, "contrast", 1.0, "duration_ms", 1000));
            Map<String, Object> a = run("sim-two-photon", "acquire", Map.of("duration_s", 4, "fps", 10));
            assertEquals(a, run("sim-two-photon", "acquire", Map.of("duration_s", 4, "fps", 10)));
            List<Map<String, Object>> ns = (List<Map<String, Object>>) a.get("neurons");
            for (Map<String, Object> n : ns) {
                mean[o][(Integer) n.get("neuron")] = (Double) n.get("mean_dff");
            }
        }
        int hits = 0;
        for (int i = 0; i < MockInstruments.NEURONS; i++) {
            int best = 0;
            for (int o = 1; o < 12; o++) {
                if (mean[o][i] > mean[best][i]) {
                    best = o;
                }
            }
            double d = Math.abs(best * 15 - MockInstruments.preferredOrientation(i)) % 180;
            if (Math.min(d, 180 - d) <= 15) {
                hits++;
            }
        }
        assertTrue(hits >= 10, "neurons peaking at preferred orientation: " + hits);
        run("sim-stimulus-display", "blank", Map.of());
        Map<String, Object> blank = run("sim-ephys-amp", "record", Map.of("duration_ms", 2000, "channel", 3));
        run("sim-stimulus-display", "show_grating", Map.of("orientation_deg",
                Math.floorMod(MockLabWorld.seed("unit:3"), 180L), "contrast", 1.0, "duration_ms", 1000));
        Map<String, Object> pref = run("sim-ephys-amp", "record", Map.of("duration_ms", 2000, "channel", 3));
        assertTrue((Integer) pref.get("spike_count") > (Integer) blank.get("spike_count") * 3);
    }

    @Test
    void gazeRecordingsAreDeterministicAndLabelled() {
        Map<String, Object> a = run("sim-vr-headset", "record", Map.of("duration_s", 5));
        Map<String, Object> b = run("sim-vr-headset", "record", Map.of("duration_s", 5));
        assertEquals(a, b);
        assertEquals(90, a.get("hz"));
        assertEquals(450, a.get("sample_count"));
        Map<String, Object> lab = run("sim-eye-tracker-lab", "record", Map.of("duration_s", 2));
        assertEquals(1000, lab.get("hz"));
        assertEquals(MockInstruments.MAX_SAMPLES, ((List<?>) lab.get("samples")).size());
        assertTrue((Integer) lab.get("fixations") > 3 && (Integer) lab.get("saccades") > 3);
        assertTrue((Double) lab.get("prl_ecc_deg") < 0.5, "no scotoma: PRL is the fovea");
    }

    @Test
    void scotomaShiftsPrlAwayFromFovea() {
        double fovea = (Double) run("sim-eye-tracker-lab", "record", Map.of("duration_s", 5)).get("prl_ecc_deg");
        run("sim-gaze-display", "show_scotoma", Map.of("radius_deg", 6));
        Map<String, Object> with = run("sim-eye-tracker-lab", "record", Map.of("duration_s", 5));
        double ecc = (Double) with.get("prl_ecc_deg");
        assertTrue(ecc > 7 && ecc > fovea + 6, "PRL should sit outside the 6° scotoma, was " + ecc);
        assertTrue((Double) with.get("prl_x_deg") < 0);
    }

    @Test
    void degradationLengthensFixationsAndLatencyMeetsBudget() {
        double clear = (Double) run("sim-vr-headset", "record", Map.of("duration_s", 20)).get("mean_fixation_ms");
        run("sim-vr-headset", "set_degradation", Map.of("type", "blur", "level", 1.0));
        double blurred = (Double) run("sim-vr-headset", "record", Map.of("duration_s", 20)).get("mean_fixation_ms");
        assertTrue(blurred > clear * 1.3, clear + " -> " + blurred);
        Map<String, Object> lat = run("sim-gaze-display", "latency_stats", Map.of());
        assertTrue((Double) lat.get("median_ms") < 20);
        assertEquals(lat, run("sim-gaze-display", "latency_stats", Map.of()));
    }

    @Test
    void newPresetIconsPassSanitizer() {
        SvgSanitizer sanitizer = new SvgSanitizer();
        for (String hint : List.of("hardware:sequencer", "hardware:gene-analyzer", "hardware:qpcr",
                "hardware:stimulus-display", "hardware:two-photon", "hardware:ephys-amp", "hardware:robot-arm", "hardware:sensor")) {
            assertNotNull(sanitizer.sanitize(PresetCatalog.loadOne(hint).svg()), hint);
        }
    }
}
