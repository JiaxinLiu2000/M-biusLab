package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL-backed {@link UiProposalStore}; version allocation is serialized in-process and guarded by unique keys. */
@Repository
public class JdbcUiProposalStore implements UiProposalStore {

    private static final String COLS = "id, project_id, extension_id, version, title, description, files_json, status,"
            + " screenshot_path, reasons_json, requested_by, created_at";
    private static final String VCOLS = "extension_id, version, proposal_id, archive_path, status";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;
    private final Object versionLock = new Object();

    /** Creates the store. */
    public JdbcUiProposalStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    @Transactional
    public UiProposal insert(UiProposal d, Actor actor) {
        synchronized (versionLock) {
            int next = jdbc.sql("SELECT COALESCE(MAX(version), 0) + 1 FROM ui_proposal WHERE extension_id = :e")
                    .param("e", d.extensionId()).query(Integer.class).single();
            jdbc.sql("""
                            INSERT INTO ui_proposal (id, project_id, extension_id, version, title, description, files_json,
                              status, screenshot_path, reasons_json, requested_by, created_by, updated_by)
                            VALUES (:id, :p, :e, :v, :t, :d, :f, :s, :shot, :r, :rb, :by, :by)""")
                    .param("id", d.id()).param("p", d.projectId()).param("e", d.extensionId()).param("v", next)
                    .param("t", d.title()).param("d", d.description()).param("f", Json.write(d.files()))
                    .param("s", d.status()).param("shot", d.screenshotPath()).param("r", Json.write(d.reasons()))
                    .param("rb", d.requestedBy()).param("by", actor.asString()).update();
            UiProposal stored = find(d.id()).orElseThrow();
            revisions.record("ui_proposal", d.id(), "INSERT", actor, "proposed v" + next, null, stored);
            return stored;
        }
    }

    @Override
    public Optional<UiProposal> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM ui_proposal WHERE id = :id AND deleted = 0")
                .param("id", id).query(JdbcUiProposalStore::proposal).optional();
    }

    @Override
    @Transactional
    public UiProposal update(String id, String status, String shot, List<String> reasons, Actor actor) {
        UiProposal before = find(id).orElseThrow(() -> MobiusException.notFound("ui proposal", id));
        jdbc.sql("UPDATE ui_proposal SET status = :s, screenshot_path = :shot, reasons_json = :r, updated_by = :by,"
                        + " row_version = row_version + 1 WHERE id = :id")
                .param("s", status).param("shot", shot).param("r", Json.write(reasons == null ? List.of() : reasons))
                .param("by", actor.asString()).param("id", id).update();
        UiProposal after = find(id).orElseThrow();
        revisions.record("ui_proposal", id, "UPDATE", actor, before.status() + " -> " + status, before, after);
        return after;
    }

    @Override
    @Transactional
    public void setDecision(String id, String decisionId, Actor actor) {
        jdbc.sql("UPDATE ui_proposal SET decision_id = :d, updated_by = :by, row_version = row_version + 1 WHERE id = :id")
                .param("d", decisionId).param("by", actor.asString()).param("id", id).update();
        revisions.record("ui_proposal", id, "UPDATE", actor, "decision " + decisionId, null, Map.of("decisionId", decisionId));
    }

    @Override
    public Optional<String> decisionId(String id) {
        return jdbc.sql("SELECT decision_id FROM ui_proposal WHERE id = :id AND deleted = 0 AND decision_id IS NOT NULL")
                .param("id", id).query(String.class).optional();
    }

    @Override
    @Transactional
    public void addVersion(String ext, int version, String proposalId, String archivePath, Actor actor) {
        current(ext).ifPresent(c -> setVersionStatus(ext, c.version(), SUPERSEDED, actor));
        jdbc.sql("""
                        INSERT INTO ui_extension_version (extension_id, version, proposal_id, archive_path, status,
                          created_by, updated_by) VALUES (:e, :v, :p, :a, 'APPLIED', :by, :by)""")
                .param("e", ext).param("v", version).param("p", proposalId).param("a", archivePath)
                .param("by", actor.asString()).update();
        revisions.record("ui_extension_version", ext + "@" + version, "INSERT", actor, "applied", null,
                new AppliedVersion(ext, version, proposalId, archivePath, APPLIED));
    }

    @Override
    @Transactional
    public void setVersionStatus(String ext, int version, String status, Actor actor) {
        jdbc.sql("UPDATE ui_extension_version SET status = :s, updated_by = :by, row_version = row_version + 1"
                        + " WHERE extension_id = :e AND version = :v AND deleted = 0")
                .param("s", status).param("by", actor.asString()).param("e", ext).param("v", version).update();
        revisions.record("ui_extension_version", ext + "@" + version, "UPDATE", actor, status, null,
                Map.of("status", status));
    }

    @Override
    public Optional<AppliedVersion> current(String ext) {
        return jdbc.sql("SELECT " + VCOLS + " FROM ui_extension_version WHERE extension_id = :e AND status = 'APPLIED'"
                        + " AND deleted = 0 ORDER BY version DESC LIMIT 1")
                .param("e", ext).query(JdbcUiProposalStore::version).optional();
    }

    @Override
    public Optional<AppliedVersion> previous(String ext, int before) {
        return jdbc.sql("SELECT " + VCOLS + " FROM ui_extension_version WHERE extension_id = :e AND status = 'SUPERSEDED'"
                        + " AND version < :v AND deleted = 0 ORDER BY version DESC LIMIT 1")
                .param("e", ext).param("v", before).query(JdbcUiProposalStore::version).optional();
    }

    @Override
    public List<AppliedVersion> allCurrent() {
        return jdbc.sql("SELECT " + VCOLS + " FROM ui_extension_version WHERE status = 'APPLIED' AND deleted = 0"
                        + " ORDER BY extension_id")
                .query(JdbcUiProposalStore::version).list();
    }

    private static AppliedVersion version(ResultSet rs, int n) throws SQLException {
        return new AppliedVersion(rs.getString("extension_id"), rs.getInt("version"), rs.getString("proposal_id"),
                rs.getString("archive_path"), rs.getString("status"));
    }

    private static UiProposal proposal(ResultSet rs, int n) throws SQLException {
        Map<String, String> files = Json.read(rs.getString("files_json"), new TypeReference<Map<String, String>>() { });
        String r = rs.getString("reasons_json");
        List<String> reasons = r == null ? List.of() : Json.read(r, new TypeReference<List<String>>() { });
        Timestamp ts = rs.getTimestamp("created_at");
        return new UiProposal(rs.getString("id"), rs.getString("project_id"), rs.getString("extension_id"),
                rs.getInt("version"), rs.getString("title"), rs.getString("description"), files,
                rs.getString("status"), rs.getString("screenshot_path"), reasons, rs.getString("requested_by"),
                ts == null ? null : ts.toInstant());
    }
}
