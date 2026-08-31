package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The debug web server binds loopback only, but without further guards any local web page
 * could make the victim's browser forge simple cross-origin requests against it. State-
 * changing endpoints therefore require the {@code X-Simlib-Write} header (custom headers
 * are impossible for cross-origin img/script/form requests and force a CORS preflight the
 * server never answers), non-loopback Origin/Referer requests are rejected outright, and
 * responses never carry a wildcard {@code Access-Control-Allow-Origin}.
 */
class LodDebugWebServerSecurityTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void writeEndpointsRequireHeaderAndCrossOriginRequestsAreRejected() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19095, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                // Plain read without any headers: allowed (curl/tests/same-origin).
                HttpResponse<String> read = get(client, webServer.url() + "api/stats");
                assertEquals(200, read.statusCode());
                assertTrue(read.headers().firstValue("Access-Control-Allow-Origin").isEmpty(),
                        "responses must not carry a wildcard ACAO");

                // Destructive endpoint without the write header: rejected.
                HttpResponse<String> forgedClear = get(client, webServer.url() + "api/clear?world=main");
                assertEquals(403, forgedClear.statusCode());
                HttpResponse<String> forgedMode = get(client,
                        webServer.url() + "api/guidance/mode?action=on");
                assertEquals(403, forgedMode.statusCode());
                HttpResponse<String> forgedPut = get(client,
                        webServer.url() + "api/put/block?world=main&x=0&y=0&z=0");
                assertEquals(403, forgedPut.statusCode());

                // Same endpoints with the write header: accepted.
                HttpResponse<String> clear = client.send(
                        HttpRequest.newBuilder(URI.create(webServer.url() + "api/clear?world=main"))
                                .header("X-Simlib-Write", "1").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, clear.statusCode());

                // Cross-origin page (evil Origin or Referer): rejected even for reads.
                HttpResponse<String> evilOrigin = client.send(
                        HttpRequest.newBuilder(URI.create(webServer.url() + "api/stats"))
                                .header("Origin", "http://evil.example.com").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(403, evilOrigin.statusCode());
                HttpResponse<String> evilReferer = client.send(
                        HttpRequest.newBuilder(URI.create(webServer.url() + "api/clear?world=main"))
                                .header("Referer", "http://evil.example.com/page")
                                .header("X-Simlib-Write", "1").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(403, evilReferer.statusCode());

                // Loopback Origin (same-machine dev tool): allowed and reflected, never wildcard.
                HttpResponse<String> loopbackOrigin = client.send(
                        HttpRequest.newBuilder(URI.create(webServer.url() + "api/stats"))
                                .header("Origin", "http://127.0.0.1:19095").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, loopbackOrigin.statusCode());
                assertEquals("http://127.0.0.1:19095",
                        loopbackOrigin.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
            }
        }
    }

    private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
