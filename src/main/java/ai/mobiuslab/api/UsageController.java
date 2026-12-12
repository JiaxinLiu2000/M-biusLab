package ai.mobiuslab.api;

import ai.mobiuslab.llm.UsageReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes LLM token / cost aggregates. */
@RestController
public class UsageController {

    private final UsageReport usage;

    public UsageController(UsageReport usage) {
        this.usage = usage;
    }

    /** Current usage snapshot. */
    @GetMapping("/api/usage")
    public UsageReport.Snapshot usage() {
        return usage.snapshot();
    }
}
