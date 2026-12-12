package ai.mobiuslab.uiext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Screenshots a URL with headless Chrome/Edge after probing that the page is reachable; kills the browser on timeout. */
@Component
public class HeadlessChromeScreenshotProvider implements ScreenshotProvider {

    private static final Logger log = LoggerFactory.getLogger(HeadlessChromeScreenshotProvider.class);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);
    private static final List<String> CANDIDATES = List.of(
            "C:/Program Files/Google/Chrome/Application/chrome.exe",
            "C:/Program Files (x86)/Google/Chrome/Application/chrome.exe",
            "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
            "C:/Program Files/Microsoft/Edge/Application/msedge.exe",
            "/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser",
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");

    private final String configuredBrowser;
    private final Duration timeout;
    // HTTP/1.1: the default HTTP/2 client sends an h2c Upgrade that the Vite dev server never answers (probe timed out).
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(PROBE_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    /** Spring constructor reading {@code mobius.uiext.browser-path} and {@code mobius.uiext.screenshot-timeout}. */
    @Autowired
    public HeadlessChromeScreenshotProvider(@Value("${mobius.uiext.browser-path:}") String browserPath,
                                            @Value("${mobius.uiext.screenshot-timeout:45s}") Duration timeout) {
        this.configuredBrowser = browserPath;
        this.timeout = timeout;
    }

    /** The browser binary to use: the configured path, else auto-detected Chrome then Edge. */
    public Optional<Path> browser() {
        if (configuredBrowser != null && !configuredBrowser.isBlank()) {
            Path p = Path.of(configuredBrowser);
            return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
        }
        return CANDIDATES.stream().map(Path::of).filter(Files::isRegularFile).findFirst();
    }

    @Override
    public Result capture(String url, Path png) {
        String probe = probe(url);
        if (probe != null) {
            return Result.failed(probe);
        }
        Optional<Path> bin = browser();
        if (bin.isEmpty()) {
            return Result.failed("no Chrome/Edge browser found (set mobius.uiext.browser-path)");
        }
        Path profile = null;
        Process proc = null;
        try {
            Files.createDirectories(png.toAbsolutePath().getParent());
            Files.deleteIfExists(png);
            profile = Files.createTempDirectory("mobius-shot-");
            List<String> cmd = new ArrayList<>(List.of(bin.get().toString(), "--headless=new", "--disable-gpu",
                    "--no-first-run", "--no-default-browser-check", "--hide-scrollbars",
                    "--user-data-dir=" + profile.toAbsolutePath(),
                    "--screenshot=" + png.toAbsolutePath(), "--window-size=1280,800", url));
            proc = new ProcessBuilder(cmd).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!proc.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                return Result.failed("browser timed out after " + timeout.toSeconds() + " s");
            }
            if (Files.isRegularFile(png) && Files.size(png) > 0) {
                return Result.ok(png.toAbsolutePath());
            }
            return Result.failed("browser exited " + proc.exitValue() + " without a screenshot");
        } catch (IOException e) {
            return Result.failed("browser failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed("interrupted");
        } finally {
            if (proc != null && proc.isAlive()) {
                proc.descendants().forEach(ProcessHandle::destroyForcibly);
                proc.destroyForcibly();
            }
            deleteQuietly(profile);
        }
    }

    /** Null when the URL answers 2xx/3xx within 2 s, else the reason. */
    private String probe(String url) {
        try {
            HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(PROBE_TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            return r.statusCode() < 400 ? null : "preview server answered HTTP " + r.statusCode() + " for " + url;
        } catch (IOException | IllegalArgumentException e) {
            return "preview server unreachable at " + url + ": " + e.getClass().getSimpleName();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrupted";
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            log.debug("Could not delete browser profile {}: {}", dir, e.getMessage());
        }
    }
}
