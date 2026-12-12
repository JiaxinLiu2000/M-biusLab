package ai.mobiuslab.api;

import ai.mobiuslab.common.MobiusProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Platform health: DB, Qdrant, Docker and whether the local Claude CLI is available (booleans only). */
@RestController
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final MobiusProperties mobius;
    private final ai.mobiuslab.llm.ClaudeCliClient claude;
    private final JdbcClient jdbc;
    private final ApiProperties props;
    private final HttpClient http;
    private final AtomicReference<DockerStatus> docker = new AtomicReference<>();

    private record DockerStatus(boolean available, String detail, Instant checkedAt) {
    }

    public HealthController(MobiusProperties mobius, ai.mobiuslab.llm.ClaudeCliClient claude, JdbcClient jdbc,
                            ApiProperties props) {
        this.mobius = mobius;
        this.claude = claude;
        this.jdbc = jdbc;
        this.props = props;
        this.http = HttpClient.newBuilder().connectTimeout(props.healthProbeTimeout()).build();
    }

    /** Aggregated health report; {@code status} is UP only if DB and Qdrant respond. */
    @GetMapping("/api/health")
    public Map<String, Object> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean db = dbUp();
        boolean qdrant = qdrantUp();
        DockerStatus d = docker();
        out.put("status", db && qdrant ? "UP" : "DEGRADED");
        out.put("version", mobius.version());
        out.put("db", db);
        out.put("qdrant", qdrant);
        out.put("docker", Map.of("available", d.available(), "detail", d.detail()));
        out.put("providers", Map.of("claudeCli", claude.configured()));
        return out;
    }

    private boolean dbUp() {
        try {
            return jdbc.sql("SELECT 1").query(Integer.class).single() == 1;
        } catch (RuntimeException e) {
            log.warn("health: database ping failed: {}", e.getMessage());
            return false;
        }
    }

    private boolean qdrantUp() {
        if (mobius.qdrant() == null || mobius.qdrant().url() == null) {
            return false;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(mobius.qdrant().url().replaceAll("/+$", "") + "/readyz"))
                    .timeout(props.healthProbeTimeout()).GET().build();
            return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode() / 100 == 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("health: qdrant probe failed: {}", e.getMessage());
            return false;
        }
    }

    private DockerStatus docker() {
        DockerStatus cached = docker.get();
        if (cached != null && cached.checkedAt().plus(props.dockerCacheTtl()).isAfter(Instant.now())) {
            return cached;
        }
        DockerStatus fresh = probeDocker();
        docker.set(fresh);
        return fresh;
    }

    private static DockerStatus probeDocker() {
        try {
            Process p = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                    .redirectErrorStream(true).start();
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new DockerStatus(false, "timeout", Instant.now());
            }
            String text = new String(p.getInputStream().readAllBytes()).trim();
            boolean ok = p.exitValue() == 0;
            return new DockerStatus(ok, ok ? text : "unavailable", Instant.now());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new DockerStatus(false, "interrupted", Instant.now());
        } catch (Exception e) {
            return new DockerStatus(false, "docker CLI not found", Instant.now());
        }
    }
}
