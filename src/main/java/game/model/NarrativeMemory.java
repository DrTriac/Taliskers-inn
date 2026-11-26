package game.model;

import java.util.List;

/**
 * Immutable summary of prior narrative turns and clues retained across turns and saves.
 */
public record NarrativeMemory(
        String rollingSummary,
        List<String> recentTurns,
        List<String> discoveredClues
) {
    public NarrativeMemory {
        rollingSummary = rollingSummary == null ? "" : rollingSummary;
        recentTurns = recentTurns == null ? List.of() : List.copyOf(recentTurns);
        discoveredClues = discoveredClues == null ? List.of() : List.copyOf(discoveredClues);
    }

    public static NarrativeMemory empty() {
        return new NarrativeMemory("", List.of(), List.of());
    }
}
