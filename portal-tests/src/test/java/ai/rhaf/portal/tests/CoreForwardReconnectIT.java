package ai.rhaf.portal.tests;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import static ai.rhaf.portal.tests.CoreHarness.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(95)
class CoreForwardReconnectIT {

    private static final String FORWARD = "/api/rhaf/v1/forwards/reconnect-probe";

    @Test
    void backsOffAcrossChangingFailuresAndQuietsRepeatedTransportErrors() throws Exception {
        try (var target = new FailingTarget(502, 502, 503, 502, 401);
                var harness = new CoreHarness("forward-reconnect-backoff")) {
            startCore(harness, target, "1");

            target.nextAttempt(); // Startup discovery.
            long firstRetry = target.nextAttempt();
            long repeatedFailure = target.nextAttempt();
            long changedFailure = target.nextAttempt();
            long denied = target.nextAttempt();
            assertDelay(firstRetry, repeatedFailure, 2);
            assertDelay(repeatedFailure, changedFailure, 4);
            assertDelay(changedFailure, denied, 8);
            target.assertQuiet(18);

            List<String> log = harness.coreLog().lines().toList();
            assertEquals(
                    1,
                    log.stream()
                            .filter(line -> line.contains("rmcp::transport::worker") && line.contains("ERROR"))
                            .count(),
                    "Only startup discovery should emit a raw transport error");
            assertTrue(
                    log.stream()
                            .anyMatch(line -> line.contains("DEBUG")
                                    && line.contains("forward discovery transport failed")
                                    && line.contains("reconnect-probe")),
                    "Expected the repeated failure at DEBUG");
            assertUnavailable(harness);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void authenticationDenialPausesReconnectUntilReplacement(int status) throws Exception {
        try (var target = new FailingTarget(status);
                var harness = new CoreHarness("forward-reconnect-auth-" + status)) {
            URI healthyTarget = harness.startFixture().resolve("/mcp");
            harness.startCore(reconnectEnvironment("1"));
            harness.request("POST", harness.management("/api/rhaf/v1/forwards"), registration(target.address()), 201);
            target.nextAttempt();
            assertUnavailable(harness);
            target.assertQuiet(6);

            var replacement = registration(healthyTarget);
            var available = harness.request("PUT", harness.management(FORWARD), replacement)
                    .at("/data/available");
            assertTrue(available.asBoolean());
        }
    }

    @Test
    void zeroIntervalDisablesReconnectAfterTransientFailure() throws Exception {
        try (var target = new FailingTarget(502);
                var harness = new CoreHarness("forward-reconnect-disabled")) {
            startCore(harness, target, "0");
            target.nextAttempt();
            assertUnavailable(harness);
            target.assertQuiet(6);
        }
    }

    private static void startCore(CoreHarness harness, FailingTarget target, String interval) throws Exception {
        harness.configureCore(
                """
                forwards:
                  - name: reconnect-probe
                    address: %s
                """
                        .formatted(target.address()));
        harness.startCore(reconnectEnvironment(interval));
    }

    private static Map<String, String> reconnectEnvironment(String interval) {
        return Map.of(
                "WANAKU_FORWARD_HEALTHCHECK_INTERVAL", interval,
                "RUST_LOG", "info,rmcp::transport::worker=debug,wanaku_server=debug",
                "NO_COLOR", "1");
    }

    private static JsonNode registration(URI address) throws IOException {
        return json(
                """
                {"name":"reconnect-probe","namespaceBase":"reconnect","address":"%s"}
                """
                        .formatted(address));
    }

    private static void assertUnavailable(CoreHarness harness) throws Exception {
        var available = harness.request("GET", harness.management("/api/v1/forwards/reconnect-probe"), null)
                .at("/data/available");
        assertTrue(available.isBoolean());
        assertFalse(available.asBoolean());
    }

    private static void assertDelay(long previous, long next, int seconds) {
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(next - previous);
        assertTrue(
                elapsedMillis >= seconds * 1000L - 200,
                () -> "Expected a retry delay of at least " + seconds + " seconds, got " + elapsedMillis + " ms");
    }

    private static final class FailingTarget implements AutoCloseable {
        private final HttpServer server;
        private final List<Integer> statuses;
        private final AtomicInteger requestIndex = new AtomicInteger();
        private final BlockingQueue<Long> attempts = new LinkedBlockingQueue<>();

        FailingTarget(Integer... statuses) throws IOException {
            this.statuses = List.of(statuses);
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/mcp", this::reject);
            server.start();
        }

        URI address() throws Exception {
            return new URI(
                    "http",
                    null,
                    server.getAddress().getAddress().getHostAddress(),
                    server.getAddress().getPort(),
                    "/mcp",
                    null,
                    null);
        }

        long nextAttempt() throws InterruptedException {
            Long attempt = attempts.poll(15, TimeUnit.SECONDS);
            assertNotNull(attempt, "Core did not attempt forward discovery");
            return attempt;
        }

        void assertQuiet(int seconds) throws InterruptedException {
            assertNull(attempts.poll(seconds, TimeUnit.SECONDS), "Core retried forward discovery");
        }

        private void reject(HttpExchange exchange) throws IOException {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                int status = statuses.get(Math.min(requestIndex.getAndIncrement(), statuses.size() - 1));
                if (status == 401) {
                    exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"fixture\"");
                } else if (status == 403) {
                    exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer error=\"insufficient_scope\"");
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                attempts.add(System.nanoTime());
                exchange.sendResponseHeaders(status, -1);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
