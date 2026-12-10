package game.save;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import game.model.CompanionState;
import game.model.NarrativeMemory;
import game.model.NpcState;
import game.model.PlayerState;
import game.model.RelationshipGraph;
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
        NarrativeMemory narrativeMemory,
        Map<String, NpcState> npcStates,
        RelationshipGraph relationships
) {
    public GameSavePayload {
        Objects.requireNonNull(metadata, "metadata must not be null");
        Objects.requireNonNull(player, "player must not be null");
        Objects.requireNonNull(companion, "companion must not be null");
        worldGraph = worldGraph == null ? Map.of() : Map.copyOf(worldGraph);
        narrativeMemory = narrativeMemory == null ? NarrativeMemory.empty() : narrativeMemory;
        npcStates = npcStates == null ? Map.of() : Map.copyOf(npcStates);
        relationships = relationships == null ? RelationshipGraph.empty() : relationships;
    }

    /** Backwards-compatible 5-arg constructor for saves created before live NPC state existed. */
    public GameSavePayload(
            SaveMetadata metadata,
            PlayerState player,
            CompanionState companion,
            Map<String, RoomNode> worldGraph,
            NarrativeMemory narrativeMemory
    ) {
        this(metadata, player, companion, worldGraph, narrativeMemory, Map.of(), RelationshipGraph.empty());
    }

    @JsonCreator
    static GameSavePayload fromJson(
            @JsonProperty("metadata") SaveMetadata metadata,
            @JsonProperty("player") PlayerState player,
            @JsonProperty("companion") CompanionState companion,
            @JsonProperty("worldGraph") Map<String, RoomNode> worldGraph,
            @JsonProperty("narrativeMemory") NarrativeMemory narrativeMemory,
            @JsonProperty("npcStates") Map<String, NpcState> npcStates,
            @JsonProperty("relationships") RelationshipGraph relationships
    ) {
        return new GameSavePayload(
                metadata,
                player,
                companion,
                worldGraph,
                narrativeMemory,
                npcStates,
                relationships
        );
    }
}
