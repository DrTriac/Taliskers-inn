package game.model;

import java.util.List;

/**
 * Structured narrative output returned by the LLM Game Master for a single turn.
 * <p>
 * The {@code travelIntent} field carries a destination name when the Game Master
 * detects that the player wants to travel somewhere (e.g. "let's go to Whitechapel").
 * The game loop resolves this via the World Agent — teleport if visited, street-by-street
 * if discovered, or a "haven't heard of it" notice if unknown.
 * Null/empty means no travel intent this turn.
 */
public record GmTurnResult(
        String narration,
        String companionDialogue,
        List<String> sensoryCues,
        List<String> suggestedActions,
        String travelIntent
) {
    public GmTurnResult {
        narration = narration == null ? "" : narration;
        companionDialogue = companionDialogue == null ? "" : companionDialogue;
        sensoryCues = sensoryCues == null ? List.of() : List.copyOf(sensoryCues);
        suggestedActions = suggestedActions == null ? List.of() : List.copyOf(suggestedActions);
        travelIntent = travelIntent == null ? "" : travelIntent.trim();
    }

    public boolean hasTravelIntent() {
        return !travelIntent.isEmpty();
    }
}
