package game.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * Starting character presets available during character creation.
 */
public enum CharacterArchetype {
    AVERAGE_LONDONER(
            "Average Londoner",
            "Balanced ordinary citizen (all 10s).",
            CharacterStats.DEFAULT_AVERAGE
    ),
    GENTLEMAN_INVESTIGATOR(
            "Gentleman Investigator",
            "Sharp-eyed deductionist accustomed to Baker Street parlours and dark alleys.",
            new CharacterStats(10, 12, 10, 14, 14)
    ),
    FORMER_CONSTABLE(
            "Former Constable",
            "Sturdy H-Division veteran built for foot-chases and forcing locked doors.",
            new CharacterStats(14, 11, 14, 13, 8)
    ),
    EAST_END_ROGUE(
            "East End Rogue",
            "Quick-fingered street survivor skilled with locks, shadows, and tallies.",
            new CharacterStats(9, 16, 11, 13, 11)
    ),
    DISGRACED_APOTHECARY(
            "Disgraced Apothecary",
            "Trained in chemistry, anatomy, and tinctures—steady hands despite hard nights.",
            new CharacterStats(8, 12, 12, 13, 15)
    );

    private final String title;
    private final String summary;
    private final CharacterStats stats;

    CharacterArchetype(String title, String summary, CharacterStats stats) {
        this.title = title;
        this.summary = summary;
        this.stats = stats;
    }

    public String title() {
        return title;
    }

    public String summary() {
        return summary;
    }

    public CharacterStats stats() {
        return stats;
    }

    public static Optional<CharacterArchetype> fromChoice(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        try {
            int idx = Integer.parseInt(trimmed);
            CharacterArchetype[] values = values();
            if (idx >= 1 && idx <= values.length) {
                return Optional.of(values[idx - 1]);
            }
        } catch (NumberFormatException ignored) {
            // Try matching by name
        }
        return Arrays.stream(values())
                .filter(a -> a.title.equalsIgnoreCase(trimmed) || a.name().equalsIgnoreCase(trimmed))
                .findFirst();
    }
}
