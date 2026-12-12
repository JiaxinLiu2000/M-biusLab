package ai.mobiuslab.master.web;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.master.CouncilDecision;
import ai.mobiuslab.master.DesignVersion;
import ai.mobiuslab.master.MasterDeployer;
import ai.mobiuslab.master.PrepPipeline;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.master.ProjectMessage;
import ai.mobiuslab.master.ProjectService;
import ai.mobiuslab.master.ProjectUpload;
import ai.mobiuslab.people.ResearcherContext;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** REST API for projects: preparation chat, uploads, design review and deploy. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projects;
    private final MasterDeployer deployer;
    private final PrepPipeline prep;
    private final ResearcherContext researchers;

    /** Creates the controller. */
    public ProjectController(ProjectService projects, MasterDeployer deployer, PrepPipeline prep,
                             ResearcherContext researchers) {
        this.researchers = researchers;
        this.projects = projects;
        this.prep = prep;
        this.deployer = deployer;
    }

    /** Create request. */
    public record CreateProject(String name, String rootFolder) {
    }

    /** Message request. */
    public record PostMessage(String text) {
    }

    /** Deploy request. */
    public record DeployRequest(long holdMillis) {
    }

    /** Creates a project. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Project create(@RequestBody CreateProject req) {
        return projects.create(req.name(), req.rootFolder());
    }

    /** Lists projects. */
    @GetMapping
    public List<Project> list() {
        return projects.list();
    }

    /** Gets a project. */
    @GetMapping("/{id}")
    public Project get(@PathVariable String id) {
        return projects.get(id);
    }

    /** Conversation messages after a seq cursor, optionally only one researcher's thread. */
    @GetMapping("/{id}/messages")
    public List<ProjectMessage> messages(@PathVariable String id, @RequestParam(defaultValue = "0") long after,
                                         @RequestParam(required = false) String researcherId) {
        return projects.messages(id, after, researcherId);
    }

    /** Posts a message as the calling researcher (X-Mobius-Researcher header); returns it with the immediate replies. */
    @PostMapping("/{id}/messages")
    public List<ProjectMessage> post(@PathVariable String id, @RequestBody PostMessage req) {
        return projects.postUserMessage(id, req.text(), researchers.current().id());
    }

    /** Uploads a file into the project's shared workspace. */
    @PostMapping(value = "/{id}/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProjectUpload upload(@PathVariable String id, @RequestPart("file") MultipartFile file) throws IOException {
        return projects.upload(id, file.getOriginalFilename(), file.getBytes());
    }

    /** Latest design version. */
    @GetMapping("/{id}/design")
    public DesignVersion design(@PathVariable String id) {
        return projects.design(id);
    }

    /** Asks the planner to draft a design. */
    @PostMapping("/{id}/design/draft")
    public DesignVersion draft(@PathVariable String id) {
        return projects.draftDesign(id);
    }

    /** Stores a user-edited design as a new version. */
    @PutMapping("/{id}/design")
    public DesignVersion update(@PathVariable String id, @RequestBody JsonNode body) {
        return projects.updateDesign(id, Json.write(body));
    }

    /** Approves a design version. */
    @PostMapping("/{id}/design/{version}/approve")
    public DesignVersion approve(@PathVariable String id, @PathVariable int version) {
        return projects.approveDesign(id, version);
    }

    /** Runs self-rebuttal, alternatives, pilots, predictions and recommendation on the latest design (idempotent per version). */
    @PostMapping("/{id}/prep/run")
    public PrepPipeline.PrepResult runPrep(@PathVariable String id) {
        return prep.run(id);
    }

    /** Preparation results of the latest design version. */
    @GetMapping("/{id}/prep")
    public PrepPipeline.PrepResult prep(@PathVariable String id) {
        return prep.result(id);
    }

    /** Long-press deploy. */
    @PostMapping("/{id}/deploy")
    public MasterDeployer.DeployResult deploy(@PathVariable String id, @RequestBody DeployRequest req) {
        return deployer.deploy(id, req.holdMillis(), Actor.USER);
    }

    /** The project's agents. */
    @GetMapping("/{id}/agents")
    public List<AgentRecord> agents(@PathVariable String id) {
        return projects.agents(id);
    }

    /** Council decisions. */
    @GetMapping("/{id}/council")
    public List<CouncilDecision> council(@PathVariable String id) {
        return projects.council(id);
    }
}
