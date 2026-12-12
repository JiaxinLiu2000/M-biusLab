package ai.mobiuslab.workspace;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** WorkspaceArea.PROJECT: resolver-driven root, confinement, grant check and safety-gated writes. */
class ProjectAreaTest {

    @TempDir
    Path tmp;

    final List<ActionProposal> reviewed = new CopyOnWriteArrayList<>();
    boolean deny;

    private FileSystemWorkspaceManager manager() {
        SafetyGate gate = new SafetyGate() {
            @Override
            public SafetyVerdict review(ActionProposal p) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<SafetyVerdict> reviewAll(List<ActionProposal> p) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SafetyVerdict require(ActionProposal p) {
                reviewed.add(p);
                if (deny) {
                    throw new MobiusException(ErrorCode.SAFETY_DENIED, "denied");
                }
                return null;
            }
        };
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("gate", gate);
        Path project = tmp.resolve("proj");
        return new FileSystemWorkspaceManager(tmp.resolve("ws"), WorkspaceTestSupport.monitor(), null,
                id -> id.equals("reader") ? Optional.of(project) : Optional.empty(), bf.getBeanProvider(SafetyGate.class));
    }

    @Test
    void grantedAgentReadsAndListsProjectFiles() throws Exception {
        FileSystemWorkspaceManager m = manager();
        Files.createDirectories(tmp.resolve("proj/data"));
        Files.writeString(tmp.resolve("proj/data/a.csv"), "x");
        assertEquals(tmp.resolve("proj/data/a.csv").toAbsolutePath().normalize(),
                m.resolve("reader", WorkspaceArea.PROJECT, "data/a.csv"));
        assertEquals(List.of("data", "data/a.csv"), m.list("reader", WorkspaceArea.PROJECT, "").stream()
                .map(WorkspaceManager.FileEntry::path).toList());
    }

    @Test
    void escapesAndUngrantedAgentsAreForbidden() {
        FileSystemWorkspaceManager m = manager();
        MobiusException e = assertThrows(MobiusException.class, () -> m.resolve("reader", WorkspaceArea.PROJECT, "../ws/x"));
        assertEquals(ErrorCode.FORBIDDEN, e.code());
        MobiusException e2 = assertThrows(MobiusException.class, () -> m.resolve("other", WorkspaceArea.PROJECT, "a"));
        assertEquals(ErrorCode.FORBIDDEN, e2.code());
    }

    @Test
    void writesGoThroughSafetyGate() throws Exception {
        FileSystemWorkspaceManager m = manager();
        m.writeProjectFile("reader", "out/r.txt", "hello");
        assertEquals("hello", Files.readString(tmp.resolve("proj/out/r.txt")));
        assertEquals(ActionKind.PROJECT_FILE_WRITE, reviewed.getFirst().kind());
        deny = true;
        assertThrows(MobiusException.class, () -> m.writeProjectFile("reader", "out/s.txt", "no"));
        assertFalse(Files.exists(tmp.resolve("proj/out/s.txt")));
    }
}
