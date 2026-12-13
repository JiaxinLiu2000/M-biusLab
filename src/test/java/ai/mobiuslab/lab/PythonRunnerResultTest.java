package ai.mobiuslab.lab;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A sandboxed script prints one JSON object; its fields must reach the node output as prompt variables. */
class PythonRunnerResultTest {

    private static DockerSandbox.SandboxResult ok(String stdout) {
        return new DockerSandbox.SandboxResult(0, stdout, "", 12, "OK");
    }

    @Test
    void printedJsonFieldsBecomeOutputFields() {
        LabResult r = PythonRunnerTool.toResult(ok("{\"label\": \"promoter\", \"score\": 6.06}\n"));
        assertTrue(r.ok());
        assertEquals("promoter", r.data().get("label"));
        assertEquals(6.06, ((Number) r.data().get("score")).doubleValue(), 1e-9);
        assertEquals("{\"label\": \"promoter\", \"score\": 6.06}\n", r.data().get("stdout"));
    }

    @Test
    void sandboxMetadataIsNotShadowed() {
        LabResult r = PythonRunnerTool.toResult(ok("{\"status\": \"ERROR\", \"exitCode\": 9, \"label\": \"x\"}"));
        assertEquals("OK", r.data().get("status"));
        assertEquals(0, r.data().get("exitCode"));
        assertEquals("x", r.data().get("label"));
    }

    @Test
    void nonJsonOutputStaysPlainText() {
        LabResult r = PythonRunnerTool.toResult(ok("hello\n"));
        assertEquals(Map.of(), PythonRunnerTool.printedFields("hello\n"));
        assertEquals("hello\n", r.data().get("stdout"));
        assertEquals(4, r.data().size());
    }

    @Test
    void aFailedRunMergesNothing() {
        LabResult r = PythonRunnerTool.toResult(
                new DockerSandbox.SandboxResult(1, "{\"label\": \"x\"}", "boom", 7, "ERROR"));
        assertFalse(r.ok());
        assertFalse(r.data().containsKey("label"));
        assertEquals("exit code 1", r.error());
    }
}
