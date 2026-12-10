package game.model;

import java.util.Objects;

/**
 * Fixed stat block for an NPC or companion in 1888 London.
 */
public record NpcProfile(
        String id,
        String name,
        String archetype,
        CharacterStats stats,
        int maxHealth,
        int gentleman
) {
    public NpcProfile {
        Objects.requireNonNull(id, "NpcProfile id must not be null");
        Objects.requireNonNull(name, "NpcProfile name must not be null");
        archetype = archetype == null ? "" : archetype;
        stats = stats == null ? CharacterStats.DEFAULT_AVERAGE : stats;
        maxHealth = maxHealth <= 0 ? stats.maxHealth() : maxHealth;
        if (gentleman < 0 || gentleman > 100) {
            throw new IllegalArgumentException("NPC gentleman must be between 0 and 100: " + gentleman);
        }
    }

    public int gentlemanModifier() {
        return Math.floorDiv(gentleman - 50, 10);
    }
}
