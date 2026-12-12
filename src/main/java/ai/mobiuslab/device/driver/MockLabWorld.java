package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.zip.CRC32;

/**
 * Shared physical state of the mock wet/dry lab: the sample plate and instrument slots operated by the robot,
 * sequencer lanes, the currently displayed visual stimulus and the demo sample sequences. All methods are
 * synchronized on the instance so cross-device experiments (display + imaging, robot + sequencer) are consistent.
 */
@Component
public class MockLabWorld {

    private static final Logger log = LoggerFactory.getLogger(MockLabWorld.class);

    /** Instrument slots the robot can place samples into. */
    public static final List<String> SLOTS = List.of("seq-1", "seq-2", "seq-3", "seq-4",
            "qpcr-1", "qpcr-2", "qpcr-3", "qpcr-4", "analyzer-1");

    /** Number of pre-filled wells (A1..B12). */
    public static final int FILLED_WELLS = 24;

    private static volatile MockLabWorld defaultWorld;

    private final Map<String, String> datasetSequences;
    private final Map<String, String> positions = new TreeMap<>();
    private String held;
    private String heldFrom;
    private final Map<Integer, String> lanes = new TreeMap<>();
    private final Map<String, Integer> sequenced = new LinkedHashMap<>();
    private int runs;
    private Stimulus stimulus = Stimulus.BLANK;
    private volatile SampleGuard guard = SampleGuard.ALLOW_ALL;

    /** The visual stimulus on the display; orientation is null when blank. */
    public record Stimulus(Double orientationDeg, double contrast, long durationMs) {
        /** Blank (grey) screen. */
        public static final Stimulus BLANK = new Stimulus(null, 0, 0);

        /** True when nothing is displayed. */
        public boolean blank() {
            return orientationDeg == null || contrast <= 0;
        }
    }

    /** Spring constructor reading {@code mobius.device.demo-dataset} (absence tolerated). */
    @Autowired
    public MockLabWorld(@Value("${mobius.device.demo-dataset:demo/promoters/tasks.jsonl}") String datasetPath) {
        this(loadDataset(datasetPath == null ? null : Path.of(datasetPath)));
    }

    /** World with explicit demo sequences (sample id → sequence). */
    public MockLabWorld(Map<String, String> datasetSequences) {
        this.datasetSequences = Map.copyOf(datasetSequences);
        List<String> ids = new ArrayList<>(new TreeMap<>(this.datasetSequences).keySet());
        int i = 0;
        for (String well : wells()) {
            if (i >= FILLED_WELLS) {
                break;
            }
            positions.put(well, i < ids.size() ? ids.get(i) : "s-" + well.toLowerCase());
            i++;
        }
    }

    /** Process-wide world for drivers created without Spring (default dataset path). */
    public static MockLabWorld defaultWorld() {
        MockLabWorld w = defaultWorld;
        if (w == null) {
            synchronized (MockLabWorld.class) {
                w = defaultWorld;
                if (w == null) {
                    w = new MockLabWorld("demo/promoters/tasks.jsonl");
                    defaultWorld = w;
                }
            }
        }
        return w;
    }

    /** Loads {@code id → input.sequence} from a JSONL file; labels are never read. Missing file → empty. */
    static Map<String, String> loadDataset(Path path) {
        Map<String, String> out = new LinkedHashMap<>();
        if (path == null || !Files.isRegularFile(path)) {
            log.info("Mock lab dataset {} not found; sequencer serves synthetic sequences only", path);
            return out;
        }
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    JsonNode n = Json.tree(line);
                    String seq = n.path("input").path("sequence").asText("");
                    if (n.hasNonNull("id") && !seq.isEmpty()) {
                        out.put(n.get("id").asText(), seq.toUpperCase());
                    }
                } catch (RuntimeException e) {
                    log.debug("Skipping malformed dataset line: {}", e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Reading mock lab dataset {} failed: {}", path, e.getMessage());
        }
        return out;
    }

    /** All 96 plate wells A1..H12, row-major. */
    public static List<String> wells() {
        List<String> w = new ArrayList<>(96);
        for (char r = 'A'; r <= 'H'; r++) {
            for (int c = 1; c <= 12; c++) {
                w.add(r + String.valueOf(c));
            }
        }
        return w;
    }

    /** Whether a location name is a plate well or instrument slot. */
    public static boolean isLocation(String loc) {
        return SLOTS.contains(loc) || wells().contains(loc);
    }

    /** Deterministic 64-bit seed for a key. */
    public static long seed(String key) {
        CRC32 a = new CRC32();
        a.update(key.getBytes(StandardCharsets.UTF_8));
        CRC32 b = new CRC32();
        b.update(("mobius:" + key).getBytes(StandardCharsets.UTF_8));
        return (a.getValue() << 32) ^ b.getValue();
    }

    /** Installs the guard consulted before any sample sequence is served (the referee's held-out check). */
    @Autowired(required = false)
    public void setSampleGuard(SampleGuard guard) {
        this.guard = guard == null ? SampleGuard.ALLOW_ALL : guard;
    }

    /**
     * Sequence of a sample: the demo dataset sequence when known, otherwise a deterministic synthetic one.
     * Throws FORBIDDEN (via the {@link SampleGuard}) when the sample is a HELD_OUT task input.
     */
    public String sequence(String sampleId) {
        String s = datasetSequences.get(sampleId);
        if (s != null) {
            guard.check(sampleId, s);
            return s;
        }
        SplittableRandom r = new SplittableRandom(seed("seq:" + sampleId));
        double gc = 0.3 + 0.4 * r.nextDouble();
        StringBuilder sb = new StringBuilder(250);
        for (int i = 0; i < 250; i++) {
            boolean strong = r.nextDouble() < gc;
            sb.append(strong ? (r.nextBoolean() ? 'G' : 'C') : (r.nextBoolean() ? 'A' : 'T'));
        }
        String synthetic = sb.toString();
        guard.check(sampleId, synthetic);
        return synthetic;
    }

    /** Whether the sample id comes from the demo dataset. */
    public boolean isDatasetSample(String sampleId) {
        return datasetSequences.containsKey(sampleId);
    }

    // ------------------------------------------------------------------ robot

    /** Picks the sample at a location into the gripper; rejects empty locations or a full gripper. */
    public synchronized String pick(String location) {
        requireLocation(location);
        if (held != null) {
            throw MobiusException.invalid("Gripper already holds " + held + " (from " + heldFrom + "); place it first");
        }
        String s = positions.get(location);
        if (s == null) {
            throw MobiusException.invalid("Location " + location + " is empty");
        }
        positions.remove(location);
        lanes.values().removeIf(location::equals);
        held = s;
        heldFrom = location;
        return s;
    }

    /** Places the held sample at a location; rejects occupied locations or an empty gripper. */
    public synchronized String place(String location) {
        requireLocation(location);
        if (held == null) {
            throw MobiusException.invalid("Gripper is empty; pick a sample first");
        }
        if (positions.containsKey(location)) {
            throw MobiusException.invalid("Location " + location + " is occupied by " + positions.get(location));
        }
        positions.put(location, held);
        String s = held;
        held = null;
        heldFrom = null;
        return s;
    }

    /** Snapshot of the robot: occupied locations, gripper content, free instrument slots. */
    public synchronized Map<String, Object> robotStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("occupied", new TreeMap<>(positions));
        out.put("held", held);
        out.put("free_slots", SLOTS.stream().filter(s -> !positions.containsKey(s)).toList());
        out.put("plate_wells", 96);
        return out;
    }

    /** Sample at a location or null. */
    public synchronized String at(String location) {
        return positions.get(location);
    }

    private static void requireLocation(String loc) {
        if (loc == null || !isLocation(loc)) {
            throw MobiusException.invalid("Unknown location " + loc + "; use a well A1..H12 or a slot " + SLOTS);
        }
    }

    // ------------------------------------------------------------------ sequencer

    /** Loads the sample sitting in robot slot {@code seq-<lane>} into the sequencer lane. */
    public synchronized String loadLane(int lane) {
        String s = positions.get("seq-" + lane);
        if (s == null) {
            throw MobiusException.invalid("Slot seq-" + lane + " is empty; place a sample there with the robot first");
        }
        lanes.put(lane, "seq-" + lane);
        return s;
    }

    /** Runs the sequencer over loaded lanes; returns the sequenced sample ids. */
    public synchronized List<String> runSequencer(int readLength) {
        List<String> done = new ArrayList<>();
        for (String slot : lanes.values()) {
            String s = positions.get(slot);
            if (s != null) {
                sequenced.put(s, readLength);
                done.add(s);
            }
        }
        lanes.clear();
        runs++;
        return done;
    }

    /** Read length of the last run that sequenced the sample, or null. */
    public synchronized Integer sequencedReadLength(String sampleId) {
        return sequenced.get(sampleId);
    }

    /** Number of sequencer runs. */
    public synchronized int sequencerRuns() {
        return runs;
    }

    // ------------------------------------------------------------------ stimulus

    /** Sets the displayed stimulus. */
    public synchronized void show(Stimulus s) {
        stimulus = s == null ? Stimulus.BLANK : s;
    }

    /** Currently displayed stimulus. */
    public synchronized Stimulus stimulus() {
        return stimulus;
    }

    // ------------------------------------------------------------------ low vision (gaze-contingent display)

    /** Image degradation on the headset / display: type (none, blur, contrast, phase-scramble, distortion, scotoma), level 0..1. */
    public record Degradation(String type, double level) {
        /** No degradation. */
        public static final Degradation NONE = new Degradation("none", 0);
    }

    /** Supported degradation types (phase-scramble and distortion are project additions to the papers' blur/contrast/scotoma). */
    public static final List<String> DEGRADATION_TYPES = List.of("none", "blur", "contrast", "phase-scramble", "distortion", "scotoma");

    private Degradation degradation = Degradation.NONE;
    private double scotomaRadiusDeg;

    /** Sets the degradation rendered on the gaze-contingent display. */
    public synchronized void degrade(Degradation d) {
        if (!DEGRADATION_TYPES.contains(d.type())) {
            throw MobiusException.invalid("degradation type must be one of " + DEGRADATION_TYPES);
        }
        degradation = d.level() <= 0 ? Degradation.NONE : d;
    }

    /** Current degradation. */
    public synchronized Degradation degradation() {
        return degradation;
    }

    /** Sets the radius (deg) of the gaze-locked simulated central scotoma; 0 removes it. */
    public synchronized void scotoma(double radiusDeg) {
        scotomaRadiusDeg = Math.max(0, radiusDeg);
    }

    /** Radius (deg) of the simulated central scotoma. */
    public synchronized double scotomaRadiusDeg() {
        return scotomaRadiusDeg;
    }

    /** Immutable view of the demo dataset ids. */
    public List<String> datasetIds() {
        return Collections.unmodifiableList(new ArrayList<>(new TreeMap<>(datasetSequences).keySet()));
    }
}
