package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** MySQL implementation of {@link MasterStore}. */
@Repository
public class JdbcMasterStore implements MasterStore {

    private static final String PROJECT_COLS = "id, name, root_folder, phase, goal, board_id, team_id, master_agent_id, "
            + "approved_design_id, evolution_run_id, created_at, updated_at";
    private static final String MSG_COLS = "id, seq, project_id, role, content, triage, forwarded, reply_to, created_at, researcher_id";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the store. */
    public JdbcMasterStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public Project insertProject(Project p, Actor actor) {
        jdbc.sql("""
                        INSERT INTO project (id, name, root_folder, phase, goal, board_id, team_id, master_agent_id,
                          approved_design_id, evolution_run_id, created_by, updated_by)
                        VALUES (:id, :name, :root, :phase, :goal, :board, :team, :master, :design, :run, :by, :by)""")
                .param("id", p.id()).param("name", p.name()).param("root", p.rootFolder())
                .param("phase", p.phase().name()).param("goal", p.goal()).param("board", p.boardId())
                .param("team", p.teamId()).param("master", p.masterAgentId()).param("design", p.approvedDesignId())
                .param("run", p.evolutionRunId()).param("by", actor.asString())
                .update();
        revisions.record("project", p.id(), "CREATE", actor, "project created", null, p);
        return project(p.id());
    }

    @Override
    public Project project(String projectId) {
        return jdbc.sql("SELECT " + PROJECT_COLS + " FROM project WHERE id = :id AND deleted = 0")
                .param("id", projectId).query(JdbcMasterStore::project).optional().orElse(null);
    }

    @Override
    public List<Project> projects() {
        return jdbc.sql("SELECT " + PROJECT_COLS + " FROM project WHERE deleted = 0 ORDER BY created_at DESC")
                .query(JdbcMasterStore::project).list();
    }

    @Override
    public Project updateProject(Project p, Actor actor, String reason) {
        Project before = project(p.id());
        jdbc.sql("""
                        UPDATE project SET phase = :phase, goal = :goal, team_id = :team, master_agent_id = :master,
                          approved_design_id = :design, evolution_run_id = :run, updated_by = :by,
                          row_version = row_version + 1
                        WHERE id = :id AND deleted = 0""")
                .param("phase", p.phase().name()).param("goal", p.goal()).param("team", p.teamId())
                .param("master", p.masterAgentId()).param("design", p.approvedDesignId())
                .param("run", p.evolutionRunId()).param("by", actor.asString()).param("id", p.id())
                .update();
        revisions.record("project", p.id(), "UPDATE", actor, reason, before, p);
        return project(p.id());
    }

    @Override
    public boolean claimPhase(String projectId, ProjectPhase from, ProjectPhase to, Actor actor) {
        int n = jdbc.sql("""
                        UPDATE project SET phase = :to, updated_by = :by, row_version = row_version + 1
                        WHERE id = :id AND phase = :from AND deleted = 0""")
                .param("to", to.name()).param("by", actor.asString()).param("id", projectId).param("from", from.name())
                .update();
        if (n == 1) {
            revisions.record("project", projectId, "UPDATE", actor, "phase " + from + " -> " + to,
                    Map.of("phase", from.name()), Map.of("phase", to.name()));
        }
        return n == 1;
    }

    @Override
    public ProjectMessage addMessage(String projectId, MessageRole role, String content, String triage,
                                     boolean forwarded, String replyTo, String researcherId) {
        String id = Ids.newId("pmsg");
        String owner = researcherId;
        if (owner == null && replyTo != null) {
            ProjectMessage parent = message(replyTo);
            owner = parent == null ? null : parent.researcherId();
        }
        jdbc.sql("""
                        INSERT INTO project_message (id, project_id, role, content, triage, forwarded, reply_to, created_at,
                          researcher_id)
                        VALUES (:id, :pid, :role, :content, :triage, :fwd, :reply, :at, :rid)""")
                .param("id", id).param("pid", projectId).param("role", role.name()).param("content", content)
                .param("triage", triage).param("fwd", forwarded ? 1 : 0).param("reply", replyTo)
                .param("at", Timestamp.from(Instant.now())).param("rid", owner)
                .update();
        return message(id);
    }

    @Override
    public ProjectMessage message(String messageId) {
        return jdbc.sql("SELECT " + MSG_COLS + " FROM project_message WHERE id = :id")
                .param("id", messageId).query(JdbcMasterStore::message).optional().orElse(null);
    }

    @Override
    public List<ProjectMessage> messages(String projectId, long afterSeq, int limit, String researcherId) {
        return jdbc.sql("SELECT " + MSG_COLS + " FROM project_message WHERE project_id = :pid AND seq > :after "
                        + "AND (:rid IS NULL OR researcher_id = :rid) ORDER BY seq LIMIT :limit")
                .param("pid", projectId).param("after", afterSeq).param("limit", limit).param("rid", researcherId)
                .query(JdbcMasterStore::message).list();
    }

    @Override
    public List<ProjectMessage> recentMessages(String projectId, int limit) {
        List<ProjectMessage> desc = jdbc.sql("SELECT " + MSG_COLS + " FROM project_message WHERE project_id = :pid "
                        + "ORDER BY seq DESC LIMIT :limit")
                .param("pid", projectId).param("limit", limit).query(JdbcMasterStore::message).list();
        List<ProjectMessage> asc = new ArrayList<>(desc);
        java.util.Collections.reverse(asc);
        return asc;
    }

    @Override
    public void markForwarded(String messageId, String triage) {
        jdbc.sql("UPDATE project_message SET forwarded = 1, triage = :triage WHERE id = :id")
                .param("triage", triage).param("id", messageId).update();
    }

    @Override
    public boolean hasMasterReply(String messageId) {
        return jdbc.sql("SELECT COUNT(*) FROM project_message WHERE reply_to = :id AND role = 'MASTER'")
                .param("id", messageId).query(Integer.class).single() > 0;
    }

    @Override
    public List<ProjectMessage> pendingForwarded() {
        return jdbc.sql("SELECT m.id, m.seq, m.project_id, m.role, m.content, m.triage, m.forwarded, m.reply_to, m.created_at, m.researcher_id"
                        + " FROM project_message m WHERE m.forwarded = 1 AND m.role = 'USER' AND NOT EXISTS ("
                        + "SELECT 1 FROM project_message r WHERE r.reply_to = m.id AND r.role = 'MASTER') ORDER BY m.seq")
                .query(JdbcMasterStore::message).list();
    }

    @Override
    public ProjectUpload findUpload(String projectId, String sha256) {
        return jdbc.sql("""
                        SELECT id, project_id, file_name, workspace_path, size_bytes, sha256, created_at
                        FROM project_upload WHERE project_id = :pid AND sha256 = :sha AND deleted = 0""")
                .param("pid", projectId).param("sha", sha256).query(JdbcMasterStore::upload).optional().orElse(null);
    }

    @Override
    public ProjectUpload addUpload(ProjectUpload u, Actor actor) {
        jdbc.sql("""
                        INSERT INTO project_upload (id, project_id, file_name, workspace_path, size_bytes, sha256,
                          created_by, updated_by)
                        VALUES (:id, :pid, :name, :path, :size, :sha, :by, :by)""")
                .param("id", u.id()).param("pid", u.projectId()).param("name", u.fileName())
                .param("path", u.workspacePath()).param("size", u.sizeBytes()).param("sha", u.sha256())
                .param("by", actor.asString())
                .update();
        revisions.record("project_upload", u.id(), "CREATE", actor, "file uploaded", null, u);
        return findUpload(u.projectId(), u.sha256());
    }

    @Override
    public List<ProjectUpload> uploads(String projectId) {
        return jdbc.sql("""
                        SELECT id, project_id, file_name, workspace_path, size_bytes, sha256, created_at
                        FROM project_upload WHERE project_id = :pid AND deleted = 0 ORDER BY created_at DESC, id DESC""")
                .param("pid", projectId).query(JdbcMasterStore::upload).list();
    }

    @Override
    @Transactional
    public DesignVersion addDesign(String projectId, DesignDoc body, Actor actor) {
        Integer max = jdbc.sql("SELECT MAX(version) FROM design_doc WHERE project_id = :pid")
                .param("pid", projectId).query(Integer.class).optional().orElse(null);
        int version = max == null ? 1 : max + 1;
        jdbc.sql("UPDATE design_doc SET status = 'SUPERSEDED', updated_by = :by, row_version = row_version + 1 "
                        + "WHERE project_id = :pid AND status = 'DRAFT'")
                .param("by", actor.asString()).param("pid", projectId).update();
        String id = Ids.newId("dsg");
        jdbc.sql("""
                        INSERT INTO design_doc (id, project_id, version, body, status, created_by, updated_by)
                        VALUES (:id, :pid, :v, :body, 'DRAFT', :by, :by)""")
                .param("id", id).param("pid", projectId).param("v", version).param("body", Json.write(body))
                .param("by", actor.asString())
                .update();
        revisions.record("design_doc", id, "CREATE", actor, "design version " + version, null, body);
        return design(projectId, version);
    }

    @Override
    public DesignVersion latestDesign(String projectId) {
        return jdbc.sql("SELECT id, project_id, version, body, status, created_by, created_at FROM design_doc "
                        + "WHERE project_id = :pid AND deleted = 0 ORDER BY version DESC LIMIT 1")
                .param("pid", projectId).query(JdbcMasterStore::design).optional().orElse(null);
    }

    @Override
    public DesignVersion approvedDesign(String projectId) {
        return jdbc.sql("SELECT id, project_id, version, body, status, created_by, created_at FROM design_doc "
                        + "WHERE project_id = :pid AND status = 'APPROVED' AND deleted = 0 ORDER BY version DESC LIMIT 1")
                .param("pid", projectId).query(JdbcMasterStore::design).optional().orElse(null);
    }

    @Override
    public DesignVersion design(String projectId, int version) {
        return jdbc.sql("SELECT id, project_id, version, body, status, created_by, created_at FROM design_doc "
                        + "WHERE project_id = :pid AND version = :v AND deleted = 0")
                .param("pid", projectId).param("v", version).query(JdbcMasterStore::design).optional().orElse(null);
    }

    @Override
    @Transactional
    public DesignVersion approveDesign(String projectId, int version, Actor actor) {
        DesignVersion target = design(projectId, version);
        if (target == null) {
            throw MobiusException.notFound("design version", projectId + "/" + version);
        }
        jdbc.sql("UPDATE design_doc SET status = 'SUPERSEDED', updated_by = :by, row_version = row_version + 1 "
                        + "WHERE project_id = :pid AND version <> :v AND status <> 'SUPERSEDED'")
                .param("by", actor.asString()).param("pid", projectId).param("v", version).update();
        jdbc.sql("UPDATE design_doc SET status = 'APPROVED', updated_by = :by, row_version = row_version + 1 "
                        + "WHERE project_id = :pid AND version = :v")
                .param("by", actor.asString()).param("pid", projectId).param("v", version).update();
        revisions.record("design_doc", target.id(), "APPROVE", actor, "design approved", target.status(),
                DesignStatus.APPROVED);
        return design(projectId, version);
    }

    @Override
    @Transactional
    public void saveDecision(CouncilDecision d, Actor actor) {
        jdbc.sql("""
                        INSERT INTO council_decision (id, project_id, kind, proposal, rule, outcome, created_by, updated_by)
                        VALUES (:id, :pid, :kind, :proposal, :rule, :outcome, :by, :by)""")
                .param("id", d.id()).param("pid", d.projectId()).param("kind", d.kind())
                .param("proposal", Json.write(d.proposal())).param("rule", d.rule().name())
                .param("outcome", d.outcome()).param("by", actor.asString())
                .update();
        for (CouncilVote v : d.votes()) {
            jdbc.sql("""
                            INSERT INTO council_vote (decision_id, member, vote, rationale, created_at)
                            VALUES (:d, :m, :v, :r, :at)""")
                    .param("d", d.id()).param("m", v.member()).param("v", v.vote().name())
                    .param("r", truncate(v.rationale(), 4000)).param("at", Timestamp.from(Instant.now()))
                    .update();
        }
        revisions.record("council_decision", d.id(), "CREATE", actor, d.kind(), null, d);
    }

    @Override
    public List<CouncilDecision> decisions(String projectId) {
        List<Object[]> rows = jdbc.sql("SELECT id, project_id, kind, proposal, rule, outcome, created_at "
                        + "FROM council_decision WHERE project_id = :pid AND deleted = 0 ORDER BY created_at DESC LIMIT 200")
                .param("pid", projectId)
                .query((rs, i) -> new Object[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()})
                .list();
        List<CouncilDecision> out = new ArrayList<>();
        for (Object[] r : rows) {
            List<CouncilVote> votes = jdbc.sql("SELECT member, vote, rationale FROM council_vote WHERE decision_id = :d ORDER BY id")
                    .param("d", r[0])
                    .query((rs, i) -> new CouncilVote(rs.getString(1), Vote.valueOf(rs.getString(2)), rs.getString(3)))
                    .list();
            Map<String, Object> proposal = Json.read((String) r[3], new TypeReference<Map<String, Object>>() { });
            out.add(new CouncilDecision((String) r[0], (String) r[1], (String) r[2], proposal,
                    CouncilRule.valueOf((String) r[4]), "APPROVED".equals(r[5]), votes, (Instant) r[6]));
        }
        return out;
    }

    private static Project project(ResultSet rs, int i) throws SQLException {
        return new Project(rs.getString(1), rs.getString(2), rs.getString(3), ProjectPhase.valueOf(rs.getString(4)),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getTimestamp(11).toInstant(), rs.getTimestamp(12).toInstant());
    }

    private static ProjectMessage message(ResultSet rs, int i) throws SQLException {
        return new ProjectMessage(rs.getString(1), rs.getLong(2), rs.getString(3), MessageRole.valueOf(rs.getString(4)),
                rs.getString(5), rs.getString(6), rs.getInt(7) != 0, rs.getString(8), rs.getTimestamp(9).toInstant(),
                rs.getString(10));
    }

    private static ProjectUpload upload(ResultSet rs, int i) throws SQLException {
        return new ProjectUpload(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                rs.getString(6), rs.getTimestamp(7).toInstant());
    }

    @Override
    @Transactional
    public DesignVersion replaceDesignBody(String designId, DesignDoc body, Actor actor, String reason) {
        DesignVersion before = jdbc.sql("SELECT id, project_id, version, body, status, created_by, created_at FROM design_doc "
                        + "WHERE id = :id AND deleted = 0")
                .param("id", designId).query(JdbcMasterStore::design).optional()
                .orElseThrow(() -> MobiusException.notFound("design", designId));
        jdbc.sql("UPDATE design_doc SET body = :body, updated_by = :by, row_version = row_version + 1 WHERE id = :id")
                .param("body", Json.write(body)).param("by", actor.asString()).param("id", designId).update();
        revisions.record("design_doc", designId, "UPDATE", actor, reason, "tasks:" + before.body().tasks().size(),
                "heldOutCount:" + body.heldOutCount());
        return design(before.projectId(), before.version());
    }

    private static DesignVersion design(ResultSet rs, int i) throws SQLException {
        return new DesignVersion(rs.getString(1), rs.getString(2), rs.getInt(3),
                Json.read(rs.getString(4), DesignDoc.class), DesignStatus.valueOf(rs.getString(5)), rs.getString(6),
                rs.getTimestamp(7).toInstant());
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
