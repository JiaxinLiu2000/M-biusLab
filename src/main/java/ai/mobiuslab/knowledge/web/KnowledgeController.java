package ai.mobiuslab.knowledge.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.knowledge.SeedKnowledgeLoader;
import ai.mobiuslab.knowledge.Skill;
import ai.mobiuslab.knowledge.SkillDraft;
import ai.mobiuslab.knowledge.SkillLibrary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** REST API for the skill library and the seed knowledge status. */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private final SkillLibrary skills;
    private final SeedKnowledgeLoader loader;

    /** Creates the controller. */
    public KnowledgeController(SkillLibrary skills, SeedKnowledgeLoader loader) {
        this.skills = skills;
        this.loader = loader;
    }

    /** Skill proposal body. */
    public record ProposeBody(@NotBlank String agentId, @NotNull SkillDraft draft, String reason) {
    }

    /** All latest skills, or the best matches for {@code q} (as seen by {@code agentId}, or public skills for the user). */
    @GetMapping("/skills")
    public List<Skill> list(@RequestParam(required = false) String q, @RequestParam(required = false) String agentId,
                            @RequestParam(defaultValue = "5") int limit) {
        if (q == null || q.isBlank()) {
            return skills.all();
        }
        if ((agentId == null || agentId.isBlank()) && skills instanceof ai.mobiuslab.knowledge.DefaultSkillLibrary d) {
            return d.findPublic(q, limit);
        }
        return skills.find(agentId, q, limit);
    }

    /** Latest version of one skill. */
    @GetMapping("/skills/{id}")
    public Skill get(@PathVariable String id) {
        return skills.get(id);
    }

    /** Proposes a new skill or version on behalf of an agent (safety-reviewed). */
    @PostMapping("/skills")
    public Skill propose(@Valid @RequestBody ProposeBody body) {
        return skills.propose(Actor.agent(body.agentId()), body.agentId(), body.draft(), body.reason());
    }

    /** Seed inventory and the last seeding pass. */
    @GetMapping("/seed-status")
    public SeedKnowledgeLoader.SeedStatus seedStatus() {
        return loader.status();
    }
}
