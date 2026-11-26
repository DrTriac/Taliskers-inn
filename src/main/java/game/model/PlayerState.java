package game.model;

import java.util.List;

/**
 * Immutable snapshot of the player's deterministic state and world coordinates.
 */
public record PlayerState(
        int health,
        int shillings,
        List<String> inventory,
        int x,
        int y,
        int z
) {
    public PlayerState {
        if (health < 0) {
            throw new IllegalArgumentException("Player health must not be negative: " + health);
        }
        if (shillings < 0) {
            throw new IllegalArgumentException("Player shillings must not be negative: " + shillings);
        }
        inventory = inventory == null ? List.of() : List.copyOf(inventory);
    }
}
