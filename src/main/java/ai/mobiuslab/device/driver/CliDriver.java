package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec;
import ai.mobiuslab.workspace.WorkspaceManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Local software controlled through its command line: {@code connection.executable} plus per-command
 * {@code argv} templates ({arg} placeholders replaced token-wise). Never uses a shell: shells are refused as
 * executables, shell metacharacters are refused in every token, the process gets an argv list only, runs in
 * the calling agent's workspace and is killed on timeout.
 */
public class CliDriver implements DeviceDriver {

    /** Driver id. */
    public static final String ID = "cli";

    private static final Pattern META = Pattern.compile("[;&|<>$`\\r\\n*?^%!(){}\\[\\]\"']");
    private static final Set<String> SHELLS = Set.of("cmd", "sh", "bash", "zsh", "dash", "ksh", "csh", "fish",
            "powershell", "pwsh", "wsl", "env", "busybox");
    private static final int MAX_OUTPUT = 64 * 1024;

    private final Supplier<WorkspaceManager> workspace;
    private volatile DeviceSpec spec;
    private volatile String executable;

    /** Creates a driver resolving agent workspaces via the supplier (may return null in tests). */
    public CliDriver(Supplier<WorkspaceManager> workspace) {
        this.workspace = workspace;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void connect(DeviceSpec spec) {
        Object exe = spec.connection().get("executable");
        if (exe == null || exe.toString().isBlank()) {
            throw MobiusException.invalid("cli driver needs connection.executable");
        }
        String e = exe.toString();
        rejectMeta(e);
        String base = Path.of(e).getFileName().toString().toLowerCase(Locale.ROOT).replaceAll("\\.(exe|cmd|bat|com)$", "");
        if (SHELLS.contains(base)) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "Shell executables are not allowed as devices: " + e);
        }
        this.executable = e;
        this.spec = spec;
    }

    /** Builds the argv list for a command (visible for tests); throws on shell metacharacters. */
    public List<String> argv(String command, Map<String, Object> args) {
        DeviceSpec.CommandSpec c = spec.command(command);
        if (c == null) {
            throw MobiusException.invalid("Unknown command " + command);
        }
        List<String> argv = new ArrayList<>();
        argv.add(executable);
        for (String token : c.argv()) {
            String t = token;
            for (Map.Entry<String, Object> e : args.entrySet()) {
                t = t.replace("{" + e.getKey() + "}", String.valueOf(e.getValue()));
            }
            if (t.matches(".*\\{[A-Za-z0-9_]+}.*")) {
                throw MobiusException.invalid("Unbound placeholder in argv token " + token);
            }
            rejectMeta(t);
            argv.add(t);
        }
        return argv;
    }

    private static void rejectMeta(String token) {
        if (META.matcher(token).find()) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "Shell metacharacters are not allowed: " + token);
        }
    }

    @Override
    public Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout) {
        Map<String, Object> clean = new LinkedHashMap<>(args);
        Object agent = clean.remove(AGENT_ARG);
        List<String> argv = argv(command, clean);
        Path dir = workDir(agent == null ? null : agent.toString());
        ProcessBuilder pb = new ProcessBuilder(argv).directory(dir.toFile()).redirectErrorStream(true);
        long start = System.nanoTime();
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Cannot start " + executable + ": " + e.getMessage(), e);
        }
        CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> drain(p.getInputStream()),
                r -> Thread.ofVirtual().start(r));
        try {
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                throw new MobiusException(ErrorCode.TIMEOUT, "Device CLI command timed out after " + timeout);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("exitCode", p.exitValue());
            out.put("output", output.get(5, TimeUnit.SECONDS));
            out.put("durationMs", (System.nanoTime() - start) / 1_000_000);
            return out;
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new MobiusException(ErrorCode.INTERNAL, "Interrupted", e);
        } catch (MobiusException e) {
            throw e;
        } catch (Exception e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Device CLI output failure: " + e.getMessage(), e);
        }
    }

    private Path workDir(String agentId) {
        WorkspaceManager wm = workspace.get();
        try {
            if (wm != null && agentId != null) {
                return wm.agentRoot(agentId);
            }
            Path p = Path.of(System.getProperty("java.io.tmpdir"), "mobiuslab-device-cli");
            return Files.createDirectories(p);
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.INTERNAL, "Cannot prepare CLI working directory", e);
        }
    }

    private static String drain(InputStream in) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        try (in) {
            int n;
            while ((n = in.read(chunk)) >= 0) {
                if (buf.size() < MAX_OUTPUT) {
                    buf.write(chunk, 0, Math.min(n, MAX_OUTPUT - buf.size()));
                }
            }
        } catch (IOException ignored) {
            // process killed; keep what we have
        }
        return buf.toString(StandardCharsets.UTF_8);
    }

    @Override
    public void disconnect() {
        spec = null;
    }

    @Override
    public boolean healthy() {
        return spec != null;
    }
}
