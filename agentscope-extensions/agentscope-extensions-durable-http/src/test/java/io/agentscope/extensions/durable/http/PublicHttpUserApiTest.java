/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.agentscope.extensions.durable.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableMessages.Input;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.SessionBackend;
import io.agentscope.extensions.durable.jdbc.DurableUserApiTest;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PublicHttpUserApiTest extends DurableUserApiTest {
    private final List<HttpServer> servers = new ArrayList<>();
    private final List<DurableRuntime> hosts = new ArrayList<>();
    private final ExecutorService requests = Executors.newCachedThreadPool();

    @Test
    void submitHeaderAndRequestIdShareOneTurnWithinAThread() throws Exception {
        var accepted = submit("main", "hello", null, "order-12345");
        assertEquals(200, accepted.statusCode());
        var receipt = DurableJson.parse(accepted.body()).path("result");
        assertEquals("order-12345", receipt.path("requestId").asText());
        String turnId = receipt.path("turnId").asText();
        var turn = session.getTurn(turnId);
        assertEquals(TurnStatus.QUEUED, turn.status().status());

        var duplicate = submit("main", "hello", "order-12345", "order-12345");
        assertEquals(200, duplicate.statusCode());
        assertEquals(receipt, DurableJson.parse(duplicate.body()).path("result"));
        assertEquals(turnId, session.submit("order-12345", "hello").turnId());
        assertEquals(409, submit("main", "changed", null, "order-12345").statusCode());

        turn.cancel("cancel-order");
        assertEquals(accepted.body(), submit("main", "hello", null, "order-12345").body());
        assertEquals(TurnStatus.CANCELLED, turn.result().status());
        assertEquals(1, session.mainThread().history(null, 10).items().size());
        assertEquals(
                1,
                session.mainThread().listEvents(null, 10).events().stream()
                        .filter(event -> "turn.queued".equals(event.type()))
                        .count());

        session.createThread("other", "agent");
        var other = submit("other", "hello", null, "order-12345");
        assertEquals(200, other.statusCode());
        assertNotEquals(turnId, DurableJson.parse(other.body()).at("/result/turnId").asText());
    }

    private HttpResponse<String> submit(
            String threadId, String input, String requestId, String... keys) throws Exception {
        var payload =
                (ObjectNode)
                        DurableJson.value(
                                Map.of(
                                        "session",
                                        key,
                                        "threadId",
                                        threadId,
                                        "input",
                                        Input.text(input)));
        if (requestId != null) payload.put("requestId", requestId);
        var body =
                DurableJson.value(
                        Map.of(
                                "version",
                                DurableHttp.VERSION,
                                "operation",
                                "submit",
                                "payload",
                                payload));
        var request =
                HttpRequest.newBuilder(endpoint(servers.get(0)))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        for (String key : keys) request.header("Idempotency-Key", key);
        return HttpClient.newHttpClient()
                .send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static URI endpoint(HttpServer server) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api");
    }

    @Override
    protected DurableRuntime connect(SessionBackend backend) {
        try {
            var host = super.connect(backend);
            hosts.add(host);
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api", new DurableRuntimeHandler(host, (e, o, n, s) -> {}));
            server.setExecutor(requests);
            server.start();
            servers.add(server);
            return DurableRuntime.builder()
                    .transport(new DurableHttp(endpoint(server)))
                    .pollInterval(Duration.ofMillis(10))
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void stopServers() throws InterruptedException {
        if (api != null) api.close();
        hosts.forEach(DurableRuntime::close);
        servers.forEach(s -> s.stop(0));
        requests.shutdownNow();
        assertTrue(
                requests.awaitTermination(5, TimeUnit.SECONDS),
                "HTTP test executor did not terminate");
    }
}
