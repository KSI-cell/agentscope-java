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
package io.agentscope.examples.documentation2.streaming;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.event.ToolProgressEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatModelBase;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolEmitter;
import io.agentscope.core.tool.Toolkit;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Reads tool progress in a plain Java loop and closes the stream to cancel the running tool.
 * The scripted model makes this example runnable without credentials or network access.
 *
 * <pre>
 * mvn -pl agentscope-examples/documentation compile exec:exec -Dexec.executable=java \
 *     -Dexec.args="-classpath %classpath io.agentscope.examples.documentation2.streaming.ToolStreamingCancellationExample"
 * </pre>
 */
public final class ToolStreamingCancellationExample {

    public static void main(String[] args) throws InterruptedException {
        ProgressTool tool = new ProgressTool();
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(tool);
        ReActAgent agent =
                ReActAgent.builder()
                        .name("ProgressAgent")
                        .model(new ScriptedModel())
                        .toolkit(toolkit)
                        .build();

        boolean receivedProgress = false;
        try (var events =
                agent.streamEvents("Start the progress tool.")
                        .timeout(Duration.ofSeconds(5))
                        .toStream()) {
            var iterator = events.iterator();
            while (iterator.hasNext()) {
                if (iterator.next() instanceof ToolProgressEvent progress) {
                    System.out.println("Tool progress: " + progress.getText());
                    receivedProgress = true;
                    // Leaving the try block closes the stream and cancels its subscription.
                    break;
                }
            }
        }

        if (!receivedProgress) {
            throw new IllegalStateException("The tool did not emit progress.");
        }
        if (!tool.cancelled.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Cancellation did not reach the tool.");
        }
        System.out.println("The running tool received cancellation.");
    }

    public static final class ProgressTool {
        private final CountDownLatch cancelled = new CountDownLatch(1);

        @Tool(name = "report_progress", description = "Report progress for a cancellable task")
        public Mono<ToolResultBlock> reportProgress(ToolEmitter emitter) {
            return Mono.create(
                    sink -> {
                        sink.onCancel(cancelled::countDown);
                        // Keep the tool pending until the caller cancels.
                        emitter.emit(ToolResultBlock.text("Started the task."));
                    });
        }
    }

    private static final class ScriptedModel extends ChatModelBase {
        @Override
        public String getModelName() {
            return "offline-progress-demo";
        }

        @Override
        protected Flux<ChatResponse> doStream(
                List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            ToolUseBlock toolCall =
                    ToolUseBlock.builder()
                            .id("progress-1")
                            .name("report_progress")
                            .input(Map.of())
                            .content("{}")
                            .build();
            return Flux.just(ChatResponse.builder().content(List.of(toolCall)).build());
        }
    }
}
