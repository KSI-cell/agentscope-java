/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.agentscope.harness.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.test.MockModel;
import io.agentscope.core.journal.InMemoryThreadJournalStore;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.InMemoryAgentStateStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HarnessDefaultSessionIdTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String AGENT_NAME = "assistant";
    private static final String DEFAULT_SESSION = "conversation";

    @TempDir Path workspace;

    private final MockModel model = new MockModel("ok");

    @ParameterizedTest
    @CsvSource({"true, false", "true, true", "false, false", "false, true"})
    void clearContextClearsTheSessionUsedByCalls(boolean journalEnabled, boolean stream)
            throws Exception {
        try (HarnessAgent agent =
                agentBuilder(journalEnabled).defaultSessionId(DEFAULT_SESSION).build()) {
            RuntimeContext context = RuntimeContext.empty();
            List<Msg> firstTurn = List.of(new UserMessage("first turn"));
            if (stream) {
                agent.streamEvents(firstTurn, context).blockLast(TIMEOUT);
            } else {
                agent.call(firstTurn, context).block(TIMEOUT);
            }

            agent.call(List.of(new UserMessage("before clear")), context).block(TIMEOUT);
            assertEquals(List.of("first turn", "before clear"), lastUserMessages());

            agent.clearContext(context);
            agent.call(List.of(new UserMessage("after clear")), context).block(TIMEOUT);
            assertEquals(List.of("after clear"), lastUserMessages());
        }
    }

    @Test
    void blankSessionIdUsesConfiguredDefaultAndExplicitSessionStaysSeparate() throws Exception {
        try (HarnessAgent agent = agentBuilder(false).defaultSessionId(DEFAULT_SESSION).build()) {
            RuntimeContext blank = RuntimeContext.builder().sessionId(" ").build();
            RuntimeContext configured = RuntimeContext.builder().sessionId(DEFAULT_SESSION).build();
            RuntimeContext custom = RuntimeContext.builder().sessionId("custom").build();

            agent.call(List.of(new UserMessage("default first")), blank).block(TIMEOUT);
            agent.call(List.of(new UserMessage("custom first")), custom).block(TIMEOUT);
            assertEquals(List.of("custom first"), lastUserMessages());
            agent.call(List.of(new UserMessage("default second")), configured).block(TIMEOUT);
            assertEquals(List.of("default first", "default second"), lastUserMessages());

            agent.clearContext(RuntimeContext.empty());
            agent.call(List.of(new UserMessage("custom second")), custom).block(TIMEOUT);
            assertEquals(List.of("custom first", "custom second"), lastUserMessages());
        }
    }

    @Test
    void missingConfigurationUsesAgentName() throws Exception {
        try (HarnessAgent agent = agentBuilder(false).build()) {
            agent.call(List.of(new UserMessage("implicit session")), RuntimeContext.empty())
                    .block(TIMEOUT);

            RuntimeContext named = RuntimeContext.builder().sessionId(AGENT_NAME).build();
            agent.call(List.of(new UserMessage("named session")), named).block(TIMEOUT);
            assertEquals(List.of("implicit session", "named session"), lastUserMessages());
        }
    }

    private List<String> lastUserMessages() {
        return model.getLastMessages().stream()
                .filter(msg -> msg.getRole() == MsgRole.USER)
                .map(Msg::getTextContent)
                .toList();
    }

    private HarnessAgent.Builder agentBuilder(boolean journalEnabled) {
        return HarnessAgent.builder()
                .name(AGENT_NAME)
                .model(model)
                .workspace(workspace)
                .stateStore(new InMemoryAgentStateStore())
                .journalEnabled(journalEnabled)
                .threadJournalStore(new InMemoryThreadJournalStore())
                .disableMemoryHooks();
    }
}
