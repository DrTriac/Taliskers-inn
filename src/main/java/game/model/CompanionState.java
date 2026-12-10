package game.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import game.repository.NpcRegistry;

import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of a fixed-stat NPC companion travelling with the player.
 */
public record CompanionState(
        String name,
        String archetype,
        String disposition,
        CharacterStats stats,
        int health,
        int maxHealth,
        int gentleman,
        List<String> inventory
) {
    public CompanionState {
        Objects.requireNonNull(name, "Companion name must not be null");
        Objects.requireNonNull(archetype, "Companion archetype must not be null");
        disposition = disposition == null ? "neutral" : disposition;
        stats = stats == null ? defaultStatsFor(name, archetype) : stats;
        maxHealth = maxHealth <= 0 ? stats.maxHealth() : maxHealth;
        if (health < 0 || health > maxHealth) {
            throw new IllegalArgumentException(
                    "Companion health must be between 0 and " + maxHealth + ": " + health);
        }
        if (gentleman < 0 || gentleman > 100) {
            throw new IllegalArgumentException("Companion gentleman must be between 0 and 100: " + gentleman);
        }
        inventory = inventory == null ? List.of() : List.copyOf(inventory);
    }

    /**
     * Backwards-compatible constructor assigning fixed archetype stats to the companion.
     */
    public CompanionState(String name, String archetype, String disposition, List<String> inventory) {
        this(
                name,
                archetype,
                disposition,
                defaultStatsFor(name, archetype),
                defaultStatsFor(name, archetype).maxHealth(),
                defaultStatsFor(name, archetype).maxHealth(),
                defaultGentlemanFor(name, archetype),
                inventory
        );
    }

    /**
     * Jackson deserializer using boxed {@link Integer} fields so legacy saves without
     * companion stats/meters fall back to fixed archetype defaults.
     */
    @JsonCreator
    static CompanionState fromJson(
            @JsonProperty("name") String name,
            @JsonProperty("archetype") String archetype,
            @JsonProperty("disposition") String disposition,
            @JsonProperty("stats") CharacterStats stats,
            @JsonProperty("health") Integer health,
            @JsonProperty("maxHealth") Integer maxHealth,
            @JsonProperty("gentleman") Integer gentleman,
            @JsonProperty("inventory") List<String> inventory
    ) {
        CharacterStats resolvedStats = stats != null ? stats : defaultStatsFor(name, archetype);
        int resolvedMaxHp = maxHealth != null ? maxHealth : resolvedStats.maxHealth();
        int resolvedHp = health != null ? health : resolvedMaxHp;
        int resolvedGentleman = gentleman != null ? gentleman : defaultGentlemanFor(name, archetype);
        return new CompanionState(
                name,
                archetype,
                disposition,
                resolvedStats,
                resolvedHp,
                resolvedMaxHp,
                resolvedGentleman,
                inventory
        );
    }

    private static CharacterStats defaultStatsFor(String name, String archetype) {
        if ("Arthur".equalsIgnoreCase(name)
                || (archetype != null && archetype.toLowerCase().contains("bow street"))) {
            return NpcRegistry.ARTHUR_STATS;
        }
        return CharacterStats.DEFAULT_AVERAGE;
    }

    private static int defaultGentlemanFor(String name, String archetype) {
        if ("Arthur".equalsIgnoreCase(name)
                || (archetype != null && archetype.toLowerCase().contains("bow street"))) {
            return NpcRegistry.ARTHUR_GENTLEMAN;
        }
        return PlayerState.DEFAULT_GENTLEMAN;
    }

    /** d20 social modifier derived from the companion's fixed Gentleman bearing. */
    public int gentlemanModifier() {
        return Math.floorDiv(gentleman - 50, 10);
    }
}
