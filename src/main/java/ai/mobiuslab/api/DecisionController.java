package ai.mobiuslab.api;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.UserDecision;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** User decision inbox. */
@RestController
@RequestMapping("/api/decisions")
public class DecisionController {

    private final DecisionService decisions;

    public DecisionController(DecisionService decisions) {
        this.decisions = decisions;
    }

    /** Answer body. */
    public record AnswerBody(@NotBlank String answer) {
    }

    /** Open decisions, oldest first. */
    @GetMapping("/open")
    public List<UserDecision> open() {
        return decisions.open();
    }

    /** Answers a decision as the user. */
    @PostMapping("/{id}/answer")
    public UserDecision answer(@PathVariable String id, @Valid @RequestBody AnswerBody body) {
        return decisions.answer(id, body.answer(), Actor.USER);
    }
}
