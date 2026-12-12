package com.orderandgo.order;

import com.orderandgo.common.ApiException;
import com.orderandgo.common.HttpClients;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Real local Gemma inference via the private Ollama Kubernetes service. */
@Component
class GemmaClient {
    private final RestClient client;
    private final RestClient statusClient;
    private final String model;
    private final Semaphore slot = new Semaphore(1);
    private final JsonMapper json = JsonMapper.builder().build();

    GemmaClient(@Value("${app.gemma-url:}") String url,
                @Value("${app.gemma-model:gemma3:4b}") String model) {
        this.model = model;
        client = url.isBlank() ? null : HttpClients.create(url, null, Duration.ofSeconds(105));
        statusClient = url.isBlank() ? null : HttpClients.create(url, null, Duration.ofSeconds(3));
    }

    Status status() {
        if (statusClient == null) return new Status(false, false, model);
        try {
            Tags tags = statusClient.get().uri("/api/tags").retrieve().body(Tags.class);
            boolean ready = tags != null && tags.models() != null &&
                tags.models().stream().anyMatch(m -> model.equals(m.name()));
            return new Status(true, ready, model);
        } catch (RuntimeException e) {
            return new Status(true, false, model);
        }
    }

    Generated generate(String prompt, List<String> choices) {
        if (client == null) throw unavailable();
        if (!slot.tryAcquire()) throw new ApiException(429, "AI_BUSY", "AI가 답변 중이에요. 잠시 후 다시 시도해 주세요.");
        try {
            var schema = Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("choice", Map.of("type", "string", "enum", choices),
                    "answer", Map.of("type", "string")),
                "required", List.of("choice", "answer"));
            var request = Map.of("model", model, "stream", false, "keep_alive", "10m",
                "format", schema,
                "options", Map.of("temperature", 0.2, "num_ctx", 4096, "num_predict", 220, "num_thread", 6),
                "messages", List.of(Map.of("role", "user", "content", prompt + """

                    Reply in Korean, only 1–2 short sentences. Use JSON:
                    {"choice":"an exact allowed choice","answer":"Korean answer"}.
                    Never fabricate prices, stock, ingredients, sales or personal order details.
                    """)));
            var reply = client.post().uri("/api/chat").body(request).retrieve().body(Reply.class);
            if (reply == null || !reply.done() || reply.message() == null ||
                !model.equals(reply.model()) || reply.eval_count() < 1) throw unavailable();
            Selection selection = json.readValue(reply.message().content(), Selection.class);
            if (selection == null || !choices.contains(selection.choice()) || selection.answer() == null ||
                selection.answer().isBlank()) throw unavailable();
            String answer = selection.answer().strip();
            if (answer.length() > 1000) throw unavailable();
            return new Generated(reply.model(), selection.choice(), answer, reply.eval_count());
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw unavailable();
        } finally {
            slot.release();
        }
    }

    private ApiException unavailable() {
        return new ApiException(503, "AI_UNAVAILABLE", "Gemma AI에 연결할 수 없어요. 잠시 후 다시 시도해 주세요.");
    }

    record Status(boolean configured, boolean ready, String model) {}
    record Generated(String model, String choice, String answer, int generatedTokens) {}
    record Tag(String name) {}
    record Tags(List<Tag> models) {}
    record Reply(String model, Message message, boolean done, int eval_count) {}
    record Message(String content) {}
    record Selection(String choice, String answer) {}
}
