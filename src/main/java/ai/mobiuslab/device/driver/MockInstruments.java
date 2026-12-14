package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.MobiusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * Command implementations of the mock gene-analysis, visual-neuroscience and low-vision (eye tracking,
 * gaze-contingent display) instruments. Stateless itself; all physical state lives in the shared
 * {@link MockLabWorld}. Results are deterministic functions of the arguments, the sample ids and the world state.
 */
public final class MockInstruments {

    /** Instrument types served here. */
    public static final Set<String> TYPES = Set.of("sequencer", "gene_analyzer", "qpcr", "sample_robot",
            "stimulus_display", "two_photon", "ephys_amp", "eye_tracker_lab", "vr_headset", "gaze_display");

    /** Clear-window eccentricity beyond the scotoma edge (deg): 12° scotoma + window at 8.5°, as in published PRL-training studies. */
    static final double PRL_MARGIN_DEG = 2.5;

    /** Samples returned verbatim per recording (the rest is summarised). */
    static final int MAX_SAMPLES = 2000;

    /** Neurons in the two-photon field of view. */
    public static final int NEURONS = 12;

    /** Default read length when a sample was never sequenced. */
    static final int DEFAULT_READ_LENGTH = 150;

    private MockInstruments() {
    }

    /** Executes one command of a mock instrument, writing result fields into {@code out}. */
    public static void execute(MockLabWorld world, String instrument, String command, Map<String, Object> args,
                               Map<String, Object> out) {
        switch (instrument + "." + command) {
            case "sequencer.load_sample" -> {
                int lane = intArg(args, "slot");
                out.put("lane", lane);
                out.put("sample_id", world.loadLane(lane));
            }
            case "sequencer.run" -> {
                int rl = intArg(args, "read_length");
                out.put("read_length", rl);
                out.put("sequenced", world.runSequencer(rl));
                out.put("run", world.sequencerRuns());
            }
            case "sequencer.get_reads" -> reads(world, str(args, "sample_id"), intArg(args, "n"), out);
            case "gene_analyzer.gc_content" -> {
                String seq = target(world, args, out);
                out.put("gc_content", round(gc(seq), 6));
                out.put("length", seq.length());
            }
            case "gene_analyzer.kmer_counts" -> {
                String seq = target(world, args, out);
                int k = intArg(args, "k");
                Map<String, Integer> counts = kmers(seq, k);
                out.put("k", k);
                out.put("distinct", counts.size());
                out.put("total", counts.values().stream().mapToInt(Integer::intValue).sum());
                out.put("counts", counts);
            }
            case "gene_analyzer.motif_scan" -> {
                String seq = target(world, args, out);
                String motif = str(args, "motif").toUpperCase();
                if (!motif.matches("[ACGTN]{1,30}")) {
                    throw MobiusException.invalid("motif must contain only A, C, G, T, N (wildcard), length 1..30");
                }
                List<Integer> fwd = scan(seq, motif);
                List<Integer> rev = scan(seq, revComp(motif));
                out.put("motif", motif);
                out.put("forward_positions", fwd);
                out.put("reverse_positions", rev);
                out.put("hits", fwd.size() + rev.size());
            }
            case "gene_analyzer.cpg_ratio" -> {
                String seq = target(world, args, out);
                out.put("cpg_observed_expected", round(cpgRatio(seq), 6));
                out.put("cpg_count", count(seq, "CG"));
            }
            case "qpcr.amplify" -> amplify(world, str(args, "sample_id"), intArg(args, "cycles"), out);
            case "sample_robot.pick" -> {
                String loc = str(args, "well");
                out.put("travel_ms", travel(loc));
                out.put("picked", world.pick(loc));
                out.put("from", loc);
            }
            case "sample_robot.place" -> {
                String loc = str(args, "target");
                out.put("travel_ms", travel(loc));
                out.put("placed", world.place(loc));
                out.put("at", loc);
            }
            case "sample_robot.status" -> out.putAll(world.robotStatus());
            case "stimulus_display.show_grating" -> {
                MockLabWorld.Stimulus s = new MockLabWorld.Stimulus(num(args, "orientation_deg"),
                        num(args, "contrast"), (long) num(args, "duration_ms"));
                world.show(s);
                out.put("stimulus", stimulusMap(s));
            }
            case "stimulus_display.blank" -> {
                world.show(MockLabWorld.Stimulus.BLANK);
                out.put("stimulus", stimulusMap(MockLabWorld.Stimulus.BLANK));
            }
            case "stimulus_display.status" -> out.put("stimulus", stimulusMap(world.stimulus()));
            case "two_photon.acquire" -> acquire(world, intArg(args, "duration_s"), intArg(args, "fps"), out);
            case "ephys_amp.record" -> record(world, intArg(args, "duration_ms"), intArg(args, "channel"), out);
            case "eye_tracker_lab.record" -> gaze(world, "lab", intArg(args, "duration_s"), intOr(args, "hz", 1000), 0.01, out);
            case "vr_headset.record" -> gaze(world, "headset", intArg(args, "duration_s"), intOr(args, "hz", 90), 0.35, out);
            case "vr_headset.set_degradation" -> {
                world.degrade(new MockLabWorld.Degradation(str(args, "type"), Math.min(1, Math.max(0, num(args, "level")))));
                out.put("degradation", degradationMap(world.degradation()));
            }
            case "vr_headset.status", "gaze_display.status" -> {
                out.put("degradation", degradationMap(world.degradation()));
                out.put("scotoma_radius_deg", world.scotomaRadiusDeg());
            }
            case "gaze_display.show_scotoma" -> {
                world.scotoma(num(args, "radius_deg"));
                out.put("scotoma_radius_deg", world.scotomaRadiusDeg());
            }
            case "gaze_display.latency_stats" -> latency(intOr(args, "samples", 400), out);
            default -> throw MobiusException.invalid("Mock " + instrument + " does not implement " + command);
        }
    }

    // ---------------------------------------------------------------- genomics

    private static void reads(MockLabWorld world, String sampleId, int n, Map<String, Object> out) {
        String seq = world.sequence(sampleId);
        Integer sequencedRl = world.sequencedReadLength(sampleId);
        int rl = Math.min(sequencedRl == null ? DEFAULT_READ_LENGTH : sequencedRl, seq.length());
        SplittableRandom r = new SplittableRandom(MockLabWorld.seed("reads:" + sampleId + ":" + rl));
        List<String> reads = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int start = seq.length() == rl ? 0 : r.nextInt(seq.length() - rl + 1);
            reads.add(seq.substring(start, start + rl));
        }
        out.put("sample_id", sampleId);
        out.put("read_length", rl);
        out.put("sequenced_on_instrument", sequencedRl != null);
        out.put("consensus", seq);
        out.put("reads", reads);
    }

    private static String target(MockLabWorld world, Map<String, Object> args, Map<String, Object> out) {
        Object seq = args.get("sequence");
        if (seq != null && !seq.toString().isBlank()) {
            String s = seq.toString().toUpperCase();
            if (!s.matches("[ACGTN]+")) {
                throw MobiusException.invalid("sequence must contain only A, C, G, T, N");
            }
            return s;
        }
        Object id = args.get("sample_id");
        if (id == null || id.toString().isBlank()) {
            throw MobiusException.invalid("Pass sample_id or sequence");
        }
        out.put("sample_id", id.toString());
        return world.sequence(id.toString());
    }

    /** GC fraction over unambiguous bases. */
    public static double gc(String seq) {
        int gc = 0;
        int acgt = 0;
        for (char c : seq.toCharArray()) {
            if (c == 'G' || c == 'C') {
                gc++;
            }
            if (c != 'N') {
                acgt++;
            }
        }
        return acgt == 0 ? 0 : (double) gc / acgt;
    }

    /** Overlapping k-mer counts (k-mers with N skipped), sorted by k-mer. */
    public static Map<String, Integer> kmers(String seq, int k) {
        Map<String, Integer> m = new TreeMap<>();
        for (int i = 0; i + k <= seq.length(); i++) {
            String km = seq.substring(i, i + k);
            if (km.indexOf('N') < 0) {
                m.merge(km, 1, Integer::sum);
            }
        }
        return m;
    }

    /** CpG observed/expected ratio: count(CG) * length / (count(C) * count(G)). */
    public static double cpgRatio(String seq) {
        long c = seq.chars().filter(x -> x == 'C').count();
        long g = seq.chars().filter(x -> x == 'G').count();
        return c == 0 || g == 0 ? 0 : (double) count(seq, "CG") * seq.length() / (c * g);
    }

    private static int count(String seq, String pat) {
        int n = 0;
        for (int i = seq.indexOf(pat); i >= 0; i = seq.indexOf(pat, i + 1)) {
            n++;
        }
        return n;
    }

    private static List<Integer> scan(String seq, String motif) {
        List<Integer> hits = new ArrayList<>();
        outer:
        for (int i = 0; i + motif.length() <= seq.length(); i++) {
            for (int j = 0; j < motif.length(); j++) {
                char m = motif.charAt(j);
                if (m != 'N' && m != seq.charAt(i + j)) {
                    continue outer;
                }
            }
            hits.add(i);
        }
        return hits;
    }

    private static String revComp(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = s.length() - 1; i >= 0; i--) {
            char c = s.charAt(i);
            b.append(switch (c) {
                case 'A' -> 'T';
                case 'T' -> 'A';
                case 'C' -> 'G';
                case 'G' -> 'C';
                default -> c;
            });
        }
        return b.toString();
    }

    private static void amplify(MockLabWorld world, String sampleId, int cycles, Map<String, Object> out) {
        String seq = world.sequence(sampleId);
        SplittableRandom base = new SplittableRandom(MockLabWorld.seed("qpcr:" + sampleId));
        double ct = 34 - 12 * Math.min(cpgRatio(seq), 1.0) + (base.nextDouble() - 0.5) * 2;
        List<Object> reps = new ArrayList<>();
        SplittableRandom noise = new SplittableRandom(MockLabWorld.seed("qpcr:" + sampleId + ":" + cycles));
        for (int i = 0; i < 3; i++) {
            double v = ct + gauss(noise) * 0.25;
            reps.add(v > cycles ? null : round(v, 2));
        }
        out.put("sample_id", sampleId);
        out.put("cycles", cycles);
        out.put("ct_replicates", reps);
        out.put("undetermined", reps.stream().filter(x -> x == null).count());
    }

    private static long travel(String loc) {
        int d = loc == null ? 0 : Math.abs(loc.hashCode()) % 20;
        long ms = 5 + d * 2L;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ms;
    }

    // ---------------------------------------------------------------- neuroscience

    /** Hidden preferred orientation (deg, 0..179) of two-photon neuron {@code i}. */
    public static double preferredOrientation(int neuron) {
        return Math.floorMod(MockLabWorld.seed("neuron:" + neuron), 180L);
    }

    /** Hidden tuning sharpness of neuron {@code i}; the last neuron is untuned (kappa 0). */
    static double kappa(int neuron) {
        return neuron == NEURONS - 1 ? 0 : 1.5 + Math.floorMod(MockLabWorld.seed("kappa:" + neuron), 20L) / 10.0;
    }

    /** Orientation-tuned von-Mises response (period 180 deg) scaled by contrast. */
    static double tuning(double prefDeg, double kappa, double amp, MockLabWorld.Stimulus s) {
        if (s.blank()) {
            return 0;
        }
        double d = Math.toRadians(2 * (s.orientationDeg() - prefDeg));
        double vm = kappa == 0 ? 0.35 : Math.exp(kappa * (Math.cos(d) - 1));
        return amp * s.contrast() * vm;
    }

    private static void acquire(MockLabWorld world, int durationS, int fps, Map<String, Object> out) {
        MockLabWorld.Stimulus s = world.stimulus();
        int frames = durationS * fps;
        List<Map<String, Object>> neurons = new ArrayList<>(NEURONS);
        for (int i = 0; i < NEURONS; i++) {
            double amp = 0.6 + Math.floorMod(MockLabWorld.seed("amp:" + i), 80L) / 100.0;
            double r = tuning(preferredOrientation(i), kappa(i), amp, s);
            SplittableRandom noise = new SplittableRandom(MockLabWorld.seed("2p:" + i + ":" + key(s) + ":" + frames));
            List<Double> trace = new ArrayList<>(frames);
            double sum = 0;
            for (int f = 0; f < frames; f++) {
                double t = (double) f / fps;
                double v = round(r * (1 - Math.exp(-t / 0.4)) + gauss(noise) * 0.04, 4);
                trace.add(v);
                sum += v;
            }
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("neuron", i);
            n.put("mean_dff", round(frames == 0 ? 0 : sum / frames, 5));
            n.put("trace", trace);
            neurons.add(n);
        }
        out.put("stimulus", stimulusMap(s));
        out.put("frames", frames);
        out.put("fps", fps);
        out.put("neurons", neurons);
    }

    private static void record(MockLabWorld world, int durationMs, int channel, Map<String, Object> out) {
        MockLabWorld.Stimulus s = world.stimulus();
        double pref = Math.floorMod(MockLabWorld.seed("unit:" + channel), 180L);
        double rate = 3 + 35 * tuning(pref, 2.0, 1.0, s);
        SplittableRandom r = new SplittableRandom(MockLabWorld.seed("ephys:" + channel + ":" + key(s) + ":" + durationMs));
        List<Double> spikes = new ArrayList<>();
        double t = 0;
        while (true) {
            t += -Math.log(1 - r.nextDouble()) / rate * 1000;
            if (t >= durationMs) {
                break;
            }
            spikes.add(round(t, 3));
        }
        out.put("channel", channel);
        out.put("duration_ms", durationMs);
        out.put("stimulus", stimulusMap(s));
        out.put("spike_times_ms", spikes);
        out.put("spike_count", spikes.size());
        out.put("rate_hz", round(spikes.size() * 1000.0 / durationMs, 3));
    }

    private static String key(MockLabWorld.Stimulus s) {
        return s.blank() ? "blank" : s.orientationDeg() + "/" + s.contrast();
    }

    private static Map<String, Object> stimulusMap(MockLabWorld.Stimulus s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("blank", s.blank());
        m.put("orientation_deg", s.orientationDeg());
        m.put("contrast", s.contrast());
        m.put("duration_ms", s.durationMs());
        return m;
    }

    // ---------------------------------------------------------------- low vision

    /**
     * Reading-like gaze recording with labelled events (fixation / saccade / blink). Degradation lengthens fixations
     * and shortens saccades (direction as reported for degraded reading); a central scotoma moves fixations onto an
     * eccentric PRL left of the scotoma at radius + 2.5°, as in published PRL-training studies and makes them less stable.
     */
    private static void gaze(MockLabWorld world, String tracker, int durationS, int hz, double noiseDeg, Map<String, Object> out) {
        if (durationS < 1 || durationS > 600 || hz < 30 || hz > 2000) {
            throw MobiusException.invalid("duration_s must be 1..600 and hz 30..2000");
        }
        MockLabWorld.Degradation d = world.degradation();
        double r = Math.max(world.scotomaRadiusDeg(), "scotoma".equals(d.type()) ? d.level() * 5 : 0);
        double s = "scotoma".equals(d.type()) ? 0 : d.level();
        double fixMeanMs = 250 * (1 + 0.6 * s) + 15 * r;
        double ampDeg = 2.0 * (1 - 0.35 * s) + 0.1 * r;
        double dispersion = 0.08 * (1 + s) + (r > 0 ? 0.35 : 0);
        double prlX = r > 0 ? -(r + PRL_MARGIN_DEG) : 0;
        SplittableRandom rnd = new SplittableRandom(MockLabWorld.seed("gaze:" + tracker + ":" + durationS + ":" + hz + ":"
                + d.type() + "/" + d.level() + ":" + r));
        int n = durationS * hz;
        double dt = 1000.0 / hz;
        List<Map<String, Object>> samples = new ArrayList<>(Math.min(n, MAX_SAMPLES));
        List<Map<String, Object>> events = new ArrayList<>();
        String label = "fixation";
        double left = fixMeanMs, start = 0, target = -10, from = target, nextBlinkMs = 3000;
        double fixX = 0, fixY = 0, sumX = 0, sumY = 0, sumSq = 0, fixMs = 0, sacAmp = 0;
        int fixN = 0, fixations = 0, saccades = 0, blinks = 0;
        for (int i = 0; i < n; i++) {
            double t = i * dt;
            if (left <= 0) {
                events.add(event(label, start, t, "saccade".equals(label) ? Math.abs(target - from) : null));
                if ("fixation".equals(label)) {
                    fixations++;
                    fixMs += t - start;
                }
                start = t;
                if ("fixation".equals(label) && t >= nextBlinkMs) {
                    label = "blink";
                    left = 120;
                    blinks++;
                    nextBlinkMs = t + 2500 + rnd.nextDouble() * 1000;
                } else if ("fixation".equals(label)) {
                    label = "saccade";
                    from = target;
                    target = target + ampDeg * (0.7 + 0.6 * rnd.nextDouble());
                    if (target > 10) {
                        target = -10;
                    }
                    left = 20 + 2.2 * Math.abs(target - from);
                    saccades++;
                    sacAmp += Math.abs(target - from);
                } else {
                    label = "fixation";
                    left = Math.max(80, fixMeanMs * (1 + 0.3 * gauss(rnd)));
                    fixX = gauss(rnd) * dispersion;
                    fixY = gauss(rnd) * dispersion;
                }
            }
            boolean blink = "blink".equals(label);
            // The eye looks away from the target so the target lands on the PRL: gaze = target - PRL.
            double gx = "saccade".equals(label) ? from + (target - from) * Math.min(1, (t - start) / (left + t - start)) - prlX
                    : target - prlX + fixX + gauss(rnd) * dispersion * 0.2;
            double gy = "saccade".equals(label) ? 0 : fixY + gauss(rnd) * dispersion * 0.2;
            double mx = gx + gauss(rnd) * noiseDeg;
            double my = gy + gauss(rnd) * noiseDeg;
            if ("fixation".equals(label)) {
                // PRL = where the target lands on the retina relative to the fovea (target - gaze)
                double px = target - mx;
                sumX += px;
                sumY += -my;
                sumSq += px * px + my * my;
                fixN++;
            }
            if (samples.size() < MAX_SAMPLES) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("t_ms", round(t, 2));
                m.put("x_deg", blink ? null : round(mx, 3));
                m.put("y_deg", blink ? null : round(my, 3));
                m.put("label", label);
                samples.add(m);
            }
            left -= dt;
        }
        double px = fixN == 0 ? 0 : sumX / fixN;
        double py = fixN == 0 ? 0 : sumY / fixN;
        double sd = fixN == 0 ? 0 : Math.sqrt(Math.max(0, sumSq / fixN - px * px - py * py));
        out.put("tracker", tracker);
        out.put("hz", hz);
        out.put("duration_s", durationS);
        out.put("degradation", degradationMap(d));
        out.put("scotoma_radius_deg", r);
        out.put("sample_count", n);
        out.put("samples", samples);
        out.put("events", events);
        out.put("fixations", fixations);
        out.put("saccades", saccades);
        out.put("blinks", blinks);
        out.put("mean_fixation_ms", round(fixations == 0 ? 0 : fixMs / fixations, 1));
        out.put("mean_saccade_amp_deg", round(saccades == 0 ? 0 : sacAmp / saccades, 3));
        out.put("prl_x_deg", round(px, 3));
        out.put("prl_y_deg", round(py, 3));
        out.put("prl_ecc_deg", round(Math.hypot(px, py), 3));
        out.put("fixation_sd_deg", round(sd, 3));
    }

    private static Map<String, Object> event(String type, double startMs, double endMs, Double amplitudeDeg) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type);
        e.put("start_ms", round(startMs, 2));
        e.put("end_ms", round(endMs, 2));
        if (amplitudeDeg != null) {
            e.put("amplitude_deg", round(amplitudeDeg, 3));
        }
        return e;
    }

    /** Gaze-to-display latency samples; a published desktop photocell measure was 16 ± 6 ms, budget 20 ms. */
    private static void latency(int n, Map<String, Object> out) {
        if (n < 10 || n > 5000) {
            throw MobiusException.invalid("samples must be 10..5000");
        }
        SplittableRandom r = new SplittableRandom(MockLabWorld.seed("latency:" + n));
        double[] xs = new double[n];
        double sum = 0;
        int within = 0;
        for (int i = 0; i < n; i++) {
            xs[i] = Math.max(4, 12.5 + gauss(r) * 3.2);
            sum += xs[i];
            within += xs[i] <= 20 ? 1 : 0;
        }
        double[] sorted = xs.clone();
        java.util.Arrays.sort(sorted);
        out.put("samples", n);
        out.put("median_ms", round(sorted[n / 2], 2));
        out.put("p95_ms", round(sorted[(int) Math.floor(0.95 * (n - 1))], 2));
        out.put("mean_ms", round(sum / n, 2));
        out.put("budget_ms", 20);
        out.put("within_budget", round((double) within / n, 4));
    }

    private static Map<String, Object> degradationMap(MockLabWorld.Degradation d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", d.type());
        m.put("level", d.level());
        return m;
    }

    private static int intOr(Map<String, Object> args, String k, int fallback) {
        return args.get(k) instanceof Number n ? n.intValue() : fallback;
    }

    // ---------------------------------------------------------------- helpers

    private static double gauss(SplittableRandom r) {
        double u = Math.max(r.nextDouble(), 1e-12);
        return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    private static double round(double v, int digits) {
        double p = Math.pow(10, digits);
        return Math.round(v * p) / p;
    }

    private static int intArg(Map<String, Object> args, String k) {
        Object v = args.get(k);
        if (!(v instanceof Number n)) {
            throw MobiusException.invalid("Missing numeric argument " + k);
        }
        return n.intValue();
    }

    private static double num(Map<String, Object> args, String k) {
        Object v = args.get(k);
        if (!(v instanceof Number n)) {
            throw MobiusException.invalid("Missing numeric argument " + k);
        }
        return n.doubleValue();
    }

    private static String str(Map<String, Object> args, String k) {
        Object v = args.get(k);
        if (v == null || v.toString().isBlank()) {
            throw MobiusException.invalid("Missing argument " + k);
        }
        return v.toString();
    }
}
