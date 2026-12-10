package game.world;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.util.Optional;
import java.util.function.Function;

/**
 * LLM-backed implementation of {@link WorldAgent}'s proposal function using OpenAI.
 * <p>
 * Reads {@code OPENAI_API_KEY} from the environment at construction time.
 * The key is never logged, never stored, and never committed.
 */
public class OpenAiWorldProposer implements Function<String, Optional<String>> {

    private final ChatModel model;

    public OpenAiWorldProposer() {
        String key = System.getenv("OPENAI_API_KEY");
        if (key == null || key.isBlank()) {
            throw new IllegalStateException(
                "OPENAI_API_KEY environment variable is not set. " +
                "Get one at https://platform.openai.com/api-keys"
            );
        }
        String modelName = System.getenv("OPENAI_MODEL");
        if (modelName == null || modelName.isBlank()) {
            modelName = "gpt-4o-mini";
        }
        this.model = OpenAiChatModel.builder()
            .apiKey(key)
            .modelName(modelName.trim())
            .temperature(0.4)
            .build();
    }

    @Override
    public Optional<String> apply(String prompt) {
        try {
            String content = model.chat(prompt);
            if (content == null || content.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(content.trim());
        } catch (Exception e) {
            // Returning empty lets WorldAgent fall back to deterministic templates safely
            return Optional.empty();
        }
    }
}
