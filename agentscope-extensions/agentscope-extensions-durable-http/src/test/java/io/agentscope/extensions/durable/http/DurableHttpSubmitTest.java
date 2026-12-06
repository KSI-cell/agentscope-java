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
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agentscope.durable.DurableException;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableMessages.Input;
import io.agentscope.durable.DurableProtocol.Request;
import io.agentscope.durable.DurableTypes.SessionKey;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DurableHttpSubmitTest {
    @Test
    void submitHeaderAndBodyNormalizeToTheSameRequest() {
        var key = List.of("order-12345");
        var bodyOnly = DurableHttp.parseUserRequest(submitBody("order-12345"), null);
        assertEquals(bodyOnly, DurableHttp.parseUserRequest(submitBody(null), key));
        assertEquals(bodyOnly, DurableHttp.parseUserRequest(submitBody("order-12345"), key));
    }

    @Test
    void submitStillRequiresOneUnambiguousRequestId() {
        assertInvalid(submitBody(null), null);
        assertInvalid(submitBody("body"), List.of("header"));
        assertInvalid(submitBody("body"), List.of(" "));
        assertInvalid(submitBody(null), List.of("first", "second"));
        assertInvalid(submitBody(null), List.of("first, second"));
    }

    @Test
    void headerDoesNotChangeOtherOperations() {
        var payload =
                Map.of(
                        "session", new SessionKey("tenant", "session"),
                        "threadId", "main",
                        "turnId", "turn_123");
        var request = new Request(DurableHttp.VERSION, "getTurn", DurableJson.value(payload));
        assertEquals(request, DurableHttp.parseUserRequest(bytes(request), List.of("ignored")));
    }

    private static void assertInvalid(byte[] body, List<String> keys) {
        assertEquals(
                DurableException.Code.INVALID,
                assertThrows(DurableException.class, () -> DurableHttp.parseUserRequest(body, keys))
                        .code());
    }

    private static byte[] submitBody(String requestId) {
        var payload = new HashMap<String, Object>();
        payload.put("session", new SessionKey("tenant", "session"));
        payload.put("threadId", "main");
        payload.put("input", Input.text("process order"));
        if (requestId != null) payload.put("requestId", requestId);
        return bytes(new Request(DurableHttp.VERSION, "submit", DurableJson.value(payload)));
    }

    private static byte[] bytes(Request request) {
        return DurableJson.value(request).toString().getBytes(StandardCharsets.UTF_8);
    }
}
