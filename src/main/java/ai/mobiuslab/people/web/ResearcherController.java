package ai.mobiuslab.people.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.people.Researcher;
import ai.mobiuslab.people.ResearcherContext;
import ai.mobiuslab.people.ResearcherService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** REST API for researchers: directory, create/update and "who am I" for the calling client. */
@RestController
@RequestMapping("/api/researchers")
public class ResearcherController {

    private final ResearcherService service;
    private final ResearcherContext context;

    /** Creates the controller. */
    public ResearcherController(ResearcherService service, ResearcherContext context) {
        this.service = service;
        this.context = context;
    }

    /** Create/update request (idempotent by id). */
    public record SaveResearcher(String id, String displayName, String role, String description,
                                 Map<String, Object> preferences) {
    }

    /** All researchers. */
    @GetMapping
    public List<Researcher> list() {
        return service.list();
    }

    /** The researcher identified by the request header (default researcher when absent). */
    @GetMapping("/me")
    public Researcher me() {
        return context.current();
    }

    /** One researcher. */
    @GetMapping("/{id}")
    public Researcher get(@PathVariable String id) {
        return service.get(id);
    }

    /** Creates or updates a researcher. */
    @PostMapping
    public Researcher save(@RequestBody SaveResearcher req) {
        Actor actor = new Actor(Actor.Kind.USER, context.current().id());
        return service.save(req.id(), req.displayName(), req.role(), req.description(), req.preferences(), actor);
    }
}
