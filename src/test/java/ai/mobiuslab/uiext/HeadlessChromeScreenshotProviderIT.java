package ai.mobiuslab.uiext;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real smoke: headless Chrome/Edge screenshots a tiny local page into a non-empty PNG. */
@Tag("integration")
class HeadlessChromeScreenshotProviderIT {

    @TempDir
    Path tmp;

    @Test
    void screenshotsLocalPage() throws Exception {
        HeadlessChromeScreenshotProvider p = new HeadlessChromeScreenshotProvider("", Duration.ofSeconds(60));
        Assumptions.assumeTrue(p.browser().isPresent(), "no Chrome/Edge installed");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] page = "<html><body style='background:#08f'><h1>Mobius preview</h1></body></html>"
                .getBytes(StandardCharsets.UTF_8);
        server.createContext("/", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, page.length);
            ex.getResponseBody().write(page);
            ex.close();
        });
        server.start();
        try {
            Path png = tmp.resolve("shot.png");
            ScreenshotProvider.Result r = p.capture("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/__preview__/uip1", png);
            assertTrue(r.ok(), String.valueOf(r.reason()));
            byte[] bytes = Files.readAllBytes(png);
            assertTrue(bytes.length > 100 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G');
        } finally {
            server.stop(0);
        }
    }
}
