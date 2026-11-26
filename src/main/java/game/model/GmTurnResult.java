package game.model;

import java.util.List;

/**
 * Structured narrative output returned by the LLM Game Master for a single turn.
 */
public record GmTurnResult(
        String narration,
        String companionDialogue,
        List<String> sensoryCues,
        List<String> suggestedActions
) {
    public GmTurnResult {
        narration = narration == null ? "" : narration;
        companionDialogue = companionDialogue == null ? "" : companionDialogue;
        sensoryCues = sensoryCues == null ? List.of() : List.copyOf(sensoryCues);
        suggestedActions = suggestedActions == null ? List.of() : List.copyOf(suggestedActions);
    }
}
