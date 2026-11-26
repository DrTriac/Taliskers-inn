package game.save;

import game.model.CompanionState;
import game.model.NarrativeMemory;
import game.model.PlayerState;
import game.model.RoomNode;

import java.util.Map;
import java.util.Objects;

/**
 * Complete, immutable save snapshot serialized to GZIP-compressed JSON.
 */
public record GameSavePayload(
        SaveMetadata metadata,
        PlayerState player,
        CompanionState companion,
        Map<String, RoomNode> worldGraph,
        NarrativeMemory narrativeMemory
) {
    public GameSavePayload {
        Objects.requireNonNull(metadata, "metadata must not be null");
        Objects.requireNonNull(player, "player must not be null");
        Objects.requireNonNull(companion, "companion must not be null");
        worldGraph = worldGraph == null ? Map.of() : Map.copyOf(worldGraph);
        narrativeMemory = narrativeMemory == null ? NarrativeMemory.empty() : narrativeMemory;
    }
}
