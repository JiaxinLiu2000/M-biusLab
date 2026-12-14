package ai.mobiuslab.llm;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The platform's only model transport: one local {@code claude -p} process per call, using the machine's
 * own Claude Code installation and session. No cloud HTTP client and no API key is involved. One attempt
 * per call; retries, circuit breaking and accounting live in {@link DefaultLlmGateway}.
 *
 * <p>Every process runs with {@code --safe-mode --no-session-persistence --strict-mcp-config} in a scratch
 * directory under {@code mobius.home}, so platform calls never pick up the repository's CLAUDE.md, MCP
 * servers, hooks or settings. Tools are off by default; a call that needs one (Read for images, WebSearch
 * and WebFetch for the research tools) enables exactly that tool for that call.</p>
 */
@Component
public class ClaudeCliClient {

    private static final Logger log = LoggerFactory.getLogger(ClaudeCliClient.class);

    /** Parsed single completion; {@code costUsd} is the CLI's own list-price accounting for this call. */
    public record Reply(String content, String reasoning, String finishReason, TokenUsage usage, String requestId,
                        double costUsd) {
    }

    /** One web search result. */
    public record SearchHit(String url, String title, String snippet) {
    }

    private static final String SEARCH_SCHEMA = """
            {"type":"object","properties":{"results":{"type":"array","items":{"type":"object",
            "properties":{"url":{"type":"string"},"title":{"type":"string"},"snippet":{"type":"string"}},
            "required":["url","title","snippet"],"additionalProperties":false}}},
            "required":["results"],"additionalProperties":false}""";

    private final MobiusProperties.Claude cfg;
    private final LlmProperties props;
    private final Path workDir;
    private final Map<String, Semaphore> permits = new ConcurrentHashMap<>();

    /** Creates the client from {@code mobius.claude} with scratch space under {@code mobius.home}. */
    @org.springframework.beans.factory.annotation.Autowired
    public ClaudeCliClient(MobiusProperties mobius, LlmProperties props) {
        this(mobius.claude(), mobius.homePath().resolve("llm"), props);
    }

    /** Creates the client for an explicit configuration and scratch directory (tests). */
    public ClaudeCliClient(MobiusProperties.Claude cfg, Path workDir, LlmProperties props) {
        this.cfg = cfg == null ? MobiusProperties.Claude.defaults() : cfg;
        this.props = props == null ? LlmProperties.defaults() : props;
        this.workDir = workDir.toAbsolutePath().normalize();
    }

    /** True when the configured CLI executable can be found. */
    public boolean configured() {
        return resolveCli() != null;
    }

    /**
     * Sends one completion.
     *
     * @param maxTokens   soft reply budget; the CLI exposes no max_tokens, so it is passed to the model as an
     *                    instruction and the reply is marked {@code length} when the model stops on its own cap
     * @param temperature ignored: the CLI exposes no sampling controls (the gateway still uses it as a cache key)
     * @param extraBody   merged model options; {@code reasoning.effort} / {@code reasoning.thinking} become --effort
     * @param jsonSchema  optional JSON Schema the reply must satisfy (sent as part of the system prompt)
     */
    public Reply complete(String model, List<ChatMessage> messages, int maxTokens, Double temperature,
                          Map<String, Object> extraBody, String jsonSchema, Duration timeout) {
        Path call = scratch();
        try {
            Prompt prompt = render(messages, maxTokens, call);
            return exec(model, prompt.system(), prompt.user(), prompt.needsRead() ? List.of("Read") : List.of(),
                    prompt.needsRead(), effort(extraBody), jsonSchema, timeout, call);
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Claude CLI I/O error: " + e.getMessage(), true, e);
        } finally {
            delete(call);
        }
    }

    /**
     * One web search through the CLI's own WebSearch tool: the model searches and returns at most
     * {@code count} results as structured hits. This is the platform's only search backend.
     */
    public List<SearchHit> webSearch(String model, String query, int count, Duration timeout) {
        Path call = scratch();
        try {
            Reply reply = exec(model,
                    "You are a literature and web search service. Use the WebSearch tool, then reply with JSON only. "
                            + "Report what the sources say, never your own knowledge, and keep each snippet under 800 "
                            + "characters. Return at most " + count + " results, best first, every one with its real URL.",
                    "Search the web for: " + query, List.of("WebSearch"), false, "low", SEARCH_SCHEMA, timeout, call);
            JsonNode results = Json.tree(DefaultLlmGateway.extractJson(reply.content())).path("results");
            List<SearchHit> out = new ArrayList<>();
            for (JsonNode r : results) {
                if (out.size() >= count) {
                    break;
                }
                String url = r.path("url").asText("");
                if (!url.isBlank()) {
                    out.add(new SearchHit(url, r.path("title").asText(url), r.path("snippet").asText("")));
                }
            }
            return out;
        } finally {
            delete(call);
        }
    }

    /** Fetches one URL through the CLI's WebFetch tool and returns its readable text, capped at {@code capChars}. */
    public String webFetch(String model, String url, int capChars, Duration timeout) {
        Path call = scratch();
        try {
            Reply reply = exec(model,
                    "You are a page reader. Fetch the given URL with the WebFetch tool and reply with the page's "
                            + "readable text only: no summary, no commentary, no markdown fences. Stop after about "
                            + capChars + " characters.",
                    "Fetch and return the text of " + url, List.of("WebFetch"), false, "low", null, timeout, call);
            String text = reply.content() == null ? "" : reply.content().strip();
            return text.length() <= capChars ? text : text.substring(0, capChars);
        } finally {
            delete(call);
        }
    }

    /** Absolute path of the CLI executable, or null when it is not installed. */
    private String resolveCli() {
        String path = cfg.cliPath();
        Path direct = Path.of(path);
        if (direct.isAbsolute()) {
            return Files.isExecutable(direct) ? direct.toString() : null;
        }
        String pathEnv = System.getenv("PATH");
        List<String> exts = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? List.of(".exe", ".cmd", ".bat", "") : List.of("");
        for (String dir : (pathEnv == null ? "" : pathEnv).split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            for (String ext : exts) {
                Path p = Path.of(dir, path + ext);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                    return p.toString();
                }
            }
        }
        return null;
    }

    private Reply exec(String model, String system, String user, List<String> tools, boolean addDir, String effort,
                       String jsonSchema, Duration timeout, Path call) {
        String cli = resolveCli();
        if (cli == null) {
            throw new MobiusException(ErrorCode.LLM_UNAVAILABLE,
                    "Claude CLI '" + cfg.cliPath() + "' not found; install Claude Code or set mobius.claude.cli-path");
        }
        Duration limit = timeout == null ? cfg.timeout() : timeout;
        try {
            Path systemFile = call.resolve("system.txt");
            // The schema travels in the system prompt, not on the command line: Windows strips the quotes
            // out of a JSON argument. The gateway validates and repairs the reply either way.
            String systemText = jsonSchema == null || jsonSchema.isBlank() ? system
                    : system + "\n\nReply with only a JSON value (no prose, no code fences) that is valid against "
                    + "this JSON Schema:\n" + jsonSchema;
            Files.writeString(systemFile, systemText, StandardCharsets.UTF_8);
            List<String> cmd = new ArrayList<>(List.of(cli, "-p",
                    "--output-format", "json",
                    "--model", model,
                    "--safe-mode",
                    "--no-session-persistence",
                    "--strict-mcp-config",
                    "--disable-slash-commands",
                    "--permission-prompts", "none",
                    "--system-prompt-file", systemFile.toString(),
                    "--tools", String.join(",", tools)));
            if (addDir) {
                cmd.add("--add-dir");
                cmd.add(call.toString());
            }
            if (effort != null) {
                cmd.add("--effort");
                cmd.add(effort);
            }
            return parse(run(cmd, user, limit, model));
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Claude CLI I/O error: " + e.getMessage(), true, e);
        }
    }

    private String run(List<String> cmd, String stdin, Duration limit, String model) throws IOException {
        Semaphore gate = permits.computeIfAbsent(model, m -> new Semaphore(props.maxConcurrencyPerModel(), true));
        try {
            if (!gate.tryAcquire(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new MobiusException(ErrorCode.TIMEOUT, "waited " + limit + " for a free slot on " + model, true, null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MobiusException(ErrorCode.INTERNAL, "interrupted waiting for a Claude CLI slot", e);
        }
        Process p = null;
        try {
            Files.createDirectories(workDir);
            p = new ProcessBuilder(cmd).directory(workDir.toFile()).start();
            try (OutputStream in = p.getOutputStream()) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
            String stdout = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String stderr = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                throw new MobiusException(ErrorCode.TIMEOUT, "Claude CLI call timed out after " + limit, true, null);
            }
            if (p.exitValue() != 0) {
                throw new MobiusException(ErrorCode.LLM_UNAVAILABLE,
                        "Claude CLI exited " + p.exitValue() + ": " + tail(stderr.isBlank() ? stdout : stderr), true, null);
            }
            return stdout;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MobiusException(ErrorCode.INTERNAL, "interrupted during a Claude CLI call", e);
        } finally {
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
            }
            gate.release();
        }
    }

    private static String tail(String s) {
        String t = s == null ? "" : s.strip();
        return t.length() <= 500 ? t : t.substring(t.length() - 500);
    }

    /** Parses the CLI's {@code --output-format json} envelope. */
    static Reply parse(String json) {
        JsonNode root;
        try {
            root = Json.tree(json);
        } catch (MobiusException e) {
            throw new MobiusException(ErrorCode.LLM_UNAVAILABLE, "Claude CLI returned a non-JSON envelope", true, e);
        }
        if (root.path("is_error").asBoolean(false)) {
            String subtype = root.path("subtype").asText("error");
            throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "Claude CLI reported " + subtype + ": "
                    + root.path("result").asText(""), !"error_max_turns".equals(subtype), null);
        }
        JsonNode u = root.path("usage");
        long input = u.path("input_tokens").asLong(0);
        long cached = u.path("cache_read_input_tokens").asLong(0);
        long created = u.path("cache_creation_input_tokens").asLong(0);
        TokenUsage usage = new TokenUsage(input + cached + created, cached, u.path("output_tokens").asLong(0));
        long thinking = u.path("output_tokens_details").path("thinking_tokens").asLong(0);
        return new Reply(root.path("result").asText(""),
                thinking > 0 ? thinking + " thinking tokens" : null,
                finishReason(root.path("stop_reason").asText(null)), usage,
                root.path("session_id").asText(null), root.path("total_cost_usd").asDouble(0));
    }

    /** Maps the CLI stop reason onto the platform's finish reasons. */
    static String finishReason(String stop) {
        if (stop == null) {
            return null;
        }
        return switch (stop) {
            case "end_turn", "tool_use", "stop_sequence" -> "stop";
            case "max_tokens" -> "length";
            default -> stop;
        };
    }

    /** CLI effort level from the merged model options, or null to leave the session default. */
    static String effort(Map<String, Object> extraBody) {
        Object r = extraBody == null ? null : extraBody.get("reasoning");
        if (!(r instanceof Map<?, ?> m)) {
            return null;
        }
        if (m.get("effort") instanceof String s && !s.isBlank()) {
            return s;
        }
        if (m.get("thinking") instanceof Boolean b) {
            return b ? "high" : "low";
        }
        return null;
    }

    record Prompt(String system, String user, boolean needsRead) {
    }

    /** Splits the conversation into a system prompt and the stdin turn; image parts are spilled to files. */
    Prompt render(List<ChatMessage> messages, int maxTokens, Path call) throws IOException {
        StringBuilder system = new StringBuilder();
        StringBuilder user = new StringBuilder();
        boolean needsRead = false;
        int image = 0;
        for (ChatMessage m : messages) {
            StringBuilder target = m.role() == ChatMessage.Role.SYSTEM ? system : user;
            if (!target.isEmpty()) {
                target.append("\n\n");
            }
            if (m.role() == ChatMessage.Role.ASSISTANT) {
                target.append("[your previous reply]\n");
            } else if (m.role() == ChatMessage.Role.USER && !user.isEmpty()) {
                target.append("[user]\n");
            }
            target.append(m.content() == null ? "" : m.content());
            for (ChatMessage.ContentPart part : m.parts()) {
                if (!part.isImage()) {
                    continue;
                }
                Path file = call.resolve("image-" + (++image) + part.imageExtension());
                Files.write(file, part.imageBytes());
                target.append("\n[image ").append(image).append(": read the file ").append(file).append("]");
                needsRead = true;
            }
        }
        if (system.isEmpty()) {
            system.append("You are a model called by the Mobius Lab research platform. Answer the request directly.");
        }
        // Last instruction, so it outranks a request that asks for another language: the lab's record (chat,
        // design documents, council rationales, lessons) is kept in one language.
        system.append("\n\nOutput language: ").append(cfg.outputLanguage())
                .append(". Write every reply in ").append(cfg.outputLanguage())
                .append(", even when the request is written in another language or asks for one. Do not mention this "
                        + "instruction unless the request explicitly asked for another language.");
        if (maxTokens > 0) {
            system.append("\n\nReply budget: keep the reply under about ").append(maxTokens).append(" tokens.");
        }
        if (user.isEmpty()) {
            user.append("Continue.");
        }
        return new Prompt(system.toString(), user.toString(), needsRead);
    }

    private Path scratch() {
        try {
            Files.createDirectories(workDir);
            return Files.createTempDirectory(workDir, "call-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void delete(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.debug("cannot delete {}: {}", p, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.debug("cannot clean {}: {}", dir, e.getMessage());
        }
    }
}
