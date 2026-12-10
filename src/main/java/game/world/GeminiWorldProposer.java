package game.world;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import java.util.Optional;
import java.util.function.Function;

/**
 * LLM-backed implementation of {@link WorldAgent}'s proposal function.
 * <p>
 * Reads {@code GEMINI_API_KEY} from the environment at construction time.
 * The key is never logged, never stored, and never committed.
 */
public class GeminiWorldProposer implements Function<String, Optional<String>> {

    private final ChatModel model;

    public GeminiWorldProposer() {
        String key = System.getenv("GEMINI_API_KEY");
        if (key == null || key.isBlank()) {
            throw new IllegalStateException(
                "GEMINI_API_KEY environment variable is not set. " +
                "Get one at https://aistudio.google.com/app/apikey"
            );
        }
        String modelName = System.getenv("GEMINI_MODEL");
        if (modelName == null || modelName.isBlank()) {
            modelName = "gemini-3.5-flash-lite";
        }
        this.model = GoogleAiGeminiChatModel.builder()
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
