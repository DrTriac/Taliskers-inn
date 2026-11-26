package game.save;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable header metadata describing a saved game state.
 */
public record SaveMetadata(
        UUID saveId,
        SaveType type,
        String slotName,
        Instant timestamp,
        String inGameTime,
        String location,
        int playerHealth
) {
    public SaveMetadata {
        Objects.requireNonNull(saveId, "saveId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(slotName, "slotName must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        inGameTime = inGameTime == null ? "" : inGameTime;
        location = location == null ? "" : location;
        if (playerHealth < 0) {
            throw new IllegalArgumentException("playerHealth must not be negative: " + playerHealth);
        }
    }
}
