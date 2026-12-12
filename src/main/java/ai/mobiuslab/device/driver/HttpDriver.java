package ai.mobiuslab.device.driver;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Backoff;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * REST-controlled devices/software: {@code connection.baseUrl} plus per-command {@code method}/{@code path}
 * templates ({arg} placeholders, URL-encoded); remaining args go in a JSON body (non-GET). The base URL must
 * pass a NETWORK safety review (allowlist) on connect. Calls use timeouts and {@link Backoff} on 429/5xx.
 */
public class HttpDriver implements DeviceDriver {

    /** Driver id. */
    public static final String ID = "http";

    private final Supplier<SafetyGate> safety;
    private final Backoff backoff = new Backoff(3, Duration.ofMillis(300), Duration.ofSeconds(5));
    private volatile HttpClient client;
    private volatile DeviceSpec spec;
    private volatile String baseUrl;

    /** Creates a driver that consults the given safety gate supplier (may return null). */
    public HttpDriver(Supplier<SafetyGate> safety) {
        this.safety = safety;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void connect(DeviceSpec spec) {
        Object url = spec.connection().get("baseUrl");
        if (url == null || !(url.toString().startsWith("http://") || url.toString().startsWith("https://"))) {
            throw MobiusException.invalid("http driver needs connection.baseUrl (http/https)");
        }
        SafetyGate gate = safety.get();
        if (gate == null) {
            throw new MobiusException(ErrorCode.SAFETY_DENIED, "No safety gate to approve network access to " + url);
        }
        gate.require(ActionProposal.of(Actor.SYSTEM, ActionKind.NETWORK, url.toString(),
                "Device " + spec.id() + " REST driver connects to its base URL", url.toString()));
        this.baseUrl = url.toString().replaceAll("/+$", "");
        this.spec = spec;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout) {
        DeviceSpec.CommandSpec c = spec.command(command);
        String method = c.method() == null ? "POST" : c.method().toUpperCase();
        String path = c.path() == null ? "/" + command : c.path();
        Map<String, Object> body = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : args.entrySet()) {
            if (e.getKey().equals(AGENT_ARG)) {
                continue;
            }
            String token = "{" + e.getKey() + "}";
            if (path.contains(token)) {
                path = path.replace(token, URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8));
            } else {
                body.put(e.getKey(), e.getValue());
            }
        }
        HttpRequest.BodyPublisher pub = "GET".equals(method) || "DELETE".equals(method)
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(Json.write(body));
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout)
                .header("Content-Type", "application/json").method(method, pub).build();
        return backoff.call("device " + spec.id() + " " + command, () -> send(req));
    }

    private Map<String, Object> send(HttpRequest req) {
        HttpResponse<String> resp;
        try {
            resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new MobiusException(ErrorCode.TIMEOUT, "Device HTTP timeout", true, e);
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Device HTTP failure: " + e.getMessage(), true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MobiusException(ErrorCode.INTERNAL, "Interrupted", e);
        }
        int s = resp.statusCode();
        if (s == 429 || s == 503 || s == 529) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Device HTTP " + s, true, null);
        }
        if (s >= 400) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Device HTTP " + s + ": " + abbreviate(resp.body()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", s);
        String text = resp.body() == null ? "" : resp.body();
        try {
            JsonNode node = Json.tree(text);
            out.put("body", Json.convert(node, Object.class));
        } catch (MobiusException notJson) {
            out.put("body", abbreviate(text));
        }
        return out;
    }

    private static String abbreviate(String s) {
        return s == null || s.length() <= 4000 ? s : s.substring(0, 4000);
    }

    @Override
    public void disconnect() {
        client = null;
    }

    @Override
    public boolean healthy() {
        return client != null;
    }
}
