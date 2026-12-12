package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory MasterStore for unit tests. */
final class InMemoryMasterStore implements MasterStore {

    final Map<String, Project> projects = new ConcurrentHashMap<>();
    final List<ProjectMessage> messages = new CopyOnWriteArrayList<>();
    final List<ProjectUpload> uploads = new CopyOnWriteArrayList<>();
    final List<DesignVersion> designs = new CopyOnWriteArrayList<>();
    final List<CouncilDecision> decisions = new CopyOnWriteArrayList<>();
    private final AtomicLong seq = new AtomicLong();

    @Override
    public Project insertProject(Project p, Actor actor) {
        projects.put(p.id(), p);
        return p;
    }

    @Override
    public Project project(String id) {
        return projects.get(id);
    }

    @Override
    public List<Project> projects() {
        return List.copyOf(projects.values());
    }

    @Override
    public Project updateProject(Project p, Actor actor, String reason) {
        projects.put(p.id(), p);
        return p;
    }

    @Override
    public boolean claimPhase(String projectId, ProjectPhase from, ProjectPhase to, Actor actor) {
        boolean[] ok = {false};
        projects.computeIfPresent(projectId, (k, p) -> {
            if (p.phase() != from) {
                return p;
            }
            ok[0] = true;
            return p.withPhase(to);
        });
        return ok[0];
    }

    @Override
    public synchronized ProjectMessage addMessage(String projectId, MessageRole role, String content, String triage,
                                                  boolean forwarded, String replyTo, String researcherId) {
        String owner = researcherId;
        if (owner == null && replyTo != null) {
            ProjectMessage parent = message(replyTo);
            owner = parent == null ? null : parent.researcherId();
        }
        ProjectMessage m = new ProjectMessage(Ids.newId("pmsg"), seq.incrementAndGet(), projectId, role, content, triage,
                forwarded, replyTo, Instant.now(), owner);
        messages.add(m);
        return m;
    }

    @Override
    public ProjectMessage message(String id) {
        return messages.stream().filter(m -> m.id().equals(id)).findFirst().orElse(null);
    }

    @Override
    public List<ProjectMessage> messages(String projectId, long afterSeq, int limit, String researcherId) {
        return messages.stream().filter(m -> m.projectId().equals(projectId) && m.seq() > afterSeq
                && (researcherId == null || researcherId.equals(m.researcherId()))).limit(limit).toList();
    }

    @Override
    public List<ProjectMessage> recentMessages(String projectId, int limit) {
        return messages.stream().filter(m -> m.projectId().equals(projectId)).toList();
    }

    @Override
    public synchronized void markForwarded(String id, String triage) {
        for (int i = 0; i < messages.size(); i++) {
            ProjectMessage m = messages.get(i);
            if (m.id().equals(id)) {
                messages.set(i, new ProjectMessage(m.id(), m.seq(), m.projectId(), m.role(), m.content(), triage, true,
                        m.replyTo(), m.createdAt(), m.researcherId()));
            }
        }
    }

    @Override
    public boolean hasMasterReply(String id) {
        return messages.stream().anyMatch(m -> id.equals(m.replyTo()) && m.role() == MessageRole.MASTER);
    }

    @Override
    public List<ProjectMessage> pendingForwarded() {
        return messages.stream().filter(m -> m.forwarded() && !hasMasterReply(m.id())).toList();
    }

    @Override
    public ProjectUpload findUpload(String projectId, String sha256) {
        return uploads.stream().filter(u -> u.projectId().equals(projectId) && u.sha256().equals(sha256)).findFirst().orElse(null);
    }

    @Override
    public ProjectUpload addUpload(ProjectUpload upload, Actor actor) {
        uploads.add(upload);
        return upload;
    }

    @Override
    public List<ProjectUpload> uploads(String projectId) {
        return uploads.stream().filter(u -> u.projectId().equals(projectId)).toList();
    }

    @Override
    public synchronized DesignVersion addDesign(String projectId, DesignDoc body, Actor actor) {
        int v = (int) designs.stream().filter(d -> d.projectId().equals(projectId)).count() + 1;
        DesignVersion d = new DesignVersion(Ids.newId("dsg"), projectId, v, body, DesignStatus.DRAFT, actor.asString(), Instant.now());
        designs.add(d);
        return d;
    }

    @Override
    public DesignVersion latestDesign(String projectId) {
        return designs.stream().filter(d -> d.projectId().equals(projectId))
                .max(Comparator.comparingInt(DesignVersion::version)).orElse(null);
    }

    @Override
    public DesignVersion approvedDesign(String projectId) {
        return designs.stream().filter(d -> d.projectId().equals(projectId) && d.status() == DesignStatus.APPROVED)
                .findFirst().orElse(null);
    }

    @Override
    public DesignVersion design(String projectId, int version) {
        return designs.stream().filter(d -> d.projectId().equals(projectId) && d.version() == version).findFirst().orElse(null);
    }

    @Override
    public synchronized DesignVersion approveDesign(String projectId, int version, Actor actor) {
        List<DesignVersion> copy = new ArrayList<>(designs);
        designs.clear();
        for (DesignVersion d : copy) {
            DesignStatus s = !d.projectId().equals(projectId) ? d.status()
                    : d.version() == version ? DesignStatus.APPROVED : DesignStatus.SUPERSEDED;
            designs.add(new DesignVersion(d.id(), d.projectId(), d.version(), d.body(), s, d.createdBy(), d.createdAt()));
        }
        return design(projectId, version);
    }

    @Override
    public synchronized DesignVersion replaceDesignBody(String designId, DesignDoc body, Actor actor, String reason) {
        for (int i = 0; i < designs.size(); i++) {
            DesignVersion d = designs.get(i);
            if (d.id().equals(designId)) {
                DesignVersion n = new DesignVersion(d.id(), d.projectId(), d.version(), body, d.status(), d.createdBy(), d.createdAt());
                designs.set(i, n);
                return n;
            }
        }
        return null;
    }

    @Override
    public void saveDecision(CouncilDecision decision, Actor actor) {
        decisions.add(decision);
    }

    @Override
    public List<CouncilDecision> decisions(String projectId) {
        return decisions.stream().filter(d -> d.projectId().equals(projectId)).toList();
    }
}
