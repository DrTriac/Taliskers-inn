package game.model;

import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of an NPC companion travelling with the player.
 */
public record CompanionState(
        String name,
        String archetype,
        String disposition,
        List<String> inventory
) {
    public CompanionState {
        Objects.requireNonNull(name, "Companion name must not be null");
        Objects.requireNonNull(archetype, "Companion archetype must not be null");
        disposition = disposition == null ? "neutral" : disposition;
        inventory = inventory == null ? List.of() : List.copyOf(inventory);
    }
}
