package ai.mobiuslab.training.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.training.TrainingExportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Locale;

/** Fine-tuning data export of the platform's own evolution traces. */
@RestController
@RequestMapping("/api/training")
public class TrainingController {

    private final TrainingExportService exports;

    /** Creates the controller. */
    public TrainingController(TrainingExportService exports) {
        this.exports = exports;
    }

    /** Streams JSONL ({@code format=sft|preference}) for a goal after the safety check passes. */
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(@RequestParam String goalId,
                                                        @RequestParam(defaultValue = "sft") String format) {
        TrainingExportService.Format f = TrainingExportService.Format.parse(format);
        exports.authorize(goalId, f, Actor.USER);
        StreamingResponseBody body = out -> exports.export(goalId, f, Actor.USER, out);
        String file = "training-" + goalId.replaceAll("[^A-Za-z0-9_.-]", "_") + "-" + f.name().toLowerCase(Locale.ROOT) + ".jsonl";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/x-ndjson"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file + "\"")
                .body(body);
    }
}
