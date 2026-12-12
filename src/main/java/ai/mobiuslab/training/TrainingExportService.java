package ai.mobiuslab.training;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Exports evolution traces as JSONL fine-tuning data: SFT rows from KEPT candidate genomes on TRAIN tasks and
 * preference rows (kept vs rolled-back side of each decision, with the score delta). Exports pass the safety
 * gate, are recorded in the revision log and reported to the monitor. Stateless and thread-safe.
 */
@Service
public class TrainingExportService {

    /** Export row shape. */
    public enum Format {
        SFT, PREFERENCE;

        /** Parses "sft" / "preference" (case-insensitive). */
        public static Format parse(String v) {
            try {
                return Format.valueOf(v == null ? "" : v.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw MobiusException.invalid("format must be sft or preference");
            }
        }
    }

    /** Summary of a finished export. */
    public record ExportSummary(String goalId, Format format, int rows) {
    }

    private static final String KEEP = "KEEP";

    private final TraceRepository traces;
    private final ObjectProvider<SafetyGate> safety;
    private final RevisionLog revisions;
    private final MonitorBus monitor;
    private final TraceSanitizer sanitizer;

    /** Spring constructor using the built-in secret rules. */
    @Autowired
    public TrainingExportService(TraceRepository traces, ObjectProvider<SafetyGate> safety, RevisionLog revisions,
                                 MonitorBus monitor) {
        this(traces, safety, revisions, monitor, TraceSanitizer.defaults());
    }

    /** Constructor with an explicit sanitizer (tests). */
    public TrainingExportService(TraceRepository traces, ObjectProvider<SafetyGate> safety, RevisionLog revisions,
                                 MonitorBus monitor, TraceSanitizer sanitizer) {
        this.traces = traces;
        this.safety = safety;
        this.revisions = revisions;
        this.monitor = monitor;
        this.sanitizer = sanitizer;
    }

    /** Safety check before streaming; throws SAFETY_DENIED / NEEDS_USER_DECISION, fails closed without a gate. */
    public void authorize(String goalId, Format format, Actor actor) {
        if (goalId == null || goalId.isBlank()) {
            throw MobiusException.invalid("goalId is required");
        }
        SafetyGate gate = safety.getIfAvailable();
        if (gate == null) {
            throw new MobiusException(ErrorCode.SAFETY_DENIED, "No safety gate available; training export refused");
        }
        gate.require(ActionProposal.of(actor, ActionKind.DATA_EXPORT, "training-export:" + goalId,
                "Export evolution traces of goal " + goalId + " as " + format.name().toLowerCase(Locale.ROOT)
                        + " fine-tuning JSONL (TRAIN tasks only, secrets redacted)",
                "goalId=" + goalId + " format=" + format.name()));
    }

    /** Streams the export as JSONL into {@code out}, then audit-logs and reports it. Call {@link #authorize} first. */
    public ExportSummary export(String goalId, Format format, Actor actor, OutputStream out) {
        List<String> tasks = traces.trainTaskIds(goalId);
        int rows = 0;
        try {
            for (TraceRepository.DecisionTrace d : traces.decisions(goalId)) {
                rows += format == Format.SFT ? writeSft(d, tasks, out) : writePreference(d, tasks, out);
            }
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ExportSummary summary = new ExportSummary(goalId, format, rows);
        revisions.record("training_export", goalId, "EXPORT", actor, "training export " + format.name(), null, summary);
        MonitorEvent ev = MonitorEvent.of(SourceKind.SYSTEM, "training.export", null, EventType.DECISION,
                "exported " + rows + " " + format.name().toLowerCase(Locale.ROOT) + " row(s) for goal " + goalId);
        monitor.emit(ev);
        return summary;
    }

    private int writeSft(TraceRepository.DecisionTrace d, List<String> tasks, OutputStream out) throws IOException {
        if (!KEEP.equals(d.decision())) {
            return 0;
        }
        int n = 0;
        for (TraceRepository.RunTrace r : traces.trainRuns(d.runId(), d.generation(), d.candidateGenomeId(), tasks).values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("messages", List.of(message("user", r.input()), message("assistant", r.output())));
            row.put("meta", meta(d, r.taskId(), r.genomeId()));
            line(row, out);
            n++;
        }
        return n;
    }

    private int writePreference(TraceRepository.DecisionTrace d, List<String> tasks, OutputStream out) throws IOException {
        boolean kept = KEEP.equals(d.decision());
        String chosenGenome = kept ? d.candidateGenomeId() : d.parentGenomeId();
        String rejectedGenome = kept ? d.parentGenomeId() : d.candidateGenomeId();
        Map<String, TraceRepository.RunTrace> chosen = traces.trainRuns(d.runId(), d.generation(), chosenGenome, tasks);
        Map<String, TraceRepository.RunTrace> rejected = traces.trainRuns(d.runId(), d.generation(), rejectedGenome, tasks);
        int n = 0;
        for (Map.Entry<String, TraceRepository.RunTrace> e : chosen.entrySet()) {
            TraceRepository.RunTrace rej = rejected.get(e.getKey());
            if (rej == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("prompt", List.of(message("user", e.getValue().input())));
            row.put("chosen", List.of(message("assistant", e.getValue().output())));
            row.put("rejected", List.of(message("assistant", rej.output())));
            row.put("scoreDelta", kept ? d.candidateScore() - d.parentScore() : d.parentScore() - d.candidateScore());
            Map<String, Object> meta = meta(d, e.getKey(), chosenGenome);
            meta.put("rejectedGenomeId", rejectedGenome);
            row.put("meta", meta);
            line(row, out);
            n++;
        }
        return n;
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", sanitizer.redact(content));
        return m;
    }

    private static Map<String, Object> meta(TraceRepository.DecisionTrace d, String taskId, String genomeId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decisionId", d.decisionId());
        m.put("runId", d.runId());
        m.put("candidateId", d.candidateId());
        m.put("generation", d.generation());
        m.put("decision", d.decision());
        m.put("taskId", taskId);
        m.put("genomeId", genomeId);
        return m;
    }

    private static void line(Map<String, Object> row, OutputStream out) throws IOException {
        out.write(Json.write(row).getBytes(StandardCharsets.UTF_8));
        out.write('\n');
    }
}
