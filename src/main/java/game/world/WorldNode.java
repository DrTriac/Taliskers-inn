package game.world;

import game.model.RoomNode;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight world node stored as a single JSON line in {@code data/world_nodes.jsonl}.
 * <p>
 * A WorldNode is the authoritative cartographic record. It can be converted into a
 * {@link game.model.RoomNode} so the existing {@code SpatialGraph} can traverse it without
 * any changes to the core engine.
 *
 * <p>Discovery lifecycle:
 * <ul>
 *   <li>{@code undiscovered} — player has never heard of it.</li>
 *   <li>{@code discovered} — player heard about it (asked someone on the street).</li>
 *   <li>{@code visited} — player has been there; may teleport directly.</li>
 * </ul>
 */
public record WorldNode(
        String id,
        Layer layer,
        String district,     // containing district name (or "London" for CITY layer)
        String name,         // e.g. "Wapping High Street", "The Rusty Anchor — Room 3"
        String description,  // hard-capped at 300 chars
        int x, int y, int z, // cartesian coordinates used by SpatialGraph
        Map<String, String> exits,       // direction -> target node id
        String parentId,                 // containing node id (street -> district, district -> city)
        List<String> childrenIds,        // node ids contained in this layer node
        List<String> items,              // item ids present on the floor
        List<String> tags,               // e.g. "foggy", "thoroughfare", "residential"
        boolean discovered,
        boolean visited,
        boolean fictional,               // true when fictional-but-plausible Victorian
        String generatedBy,              // "llm" or "template"
        long generatedAt                 // epoch ms
) {
    public WorldNode {
        id = id == null ? java.util.UUID.randomUUID().toString() : id;
        district = district == null ? "" : district;
        name = name == null ? "" : name;
        description = description == null ? "" : description;
        exits = exits == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(exits));
        childrenIds = childrenIds == null ? List.of() : List.copyOf(childrenIds);
        items = items == null ? List.of() : List.copyOf(items);
        tags = tags == null ? List.of() : List.copyOf(tags);
        generatedAt = generatedAt == 0L ? System.currentTimeMillis() : generatedAt;
    }

    public static WorldNode createCity(String id, String name, String description) {
        return new WorldNode(
                id, Layer.CITY, "London", name, description, 0, 0, 0,
                Map.of(), null, List.of(), List.of(), List.of(),
                true, true, false, "seed", System.currentTimeMillis()
        );
    }

    public static WorldNode createDistrict(String id, String name, String description, String parentCityId) {
        return new WorldNode(
                id, Layer.DISTRICT, name, name, description, 0, 0, 0,
                Map.of(), parentCityId, List.of(), List.of(), List.of(),
                false, false, false, "llm", System.currentTimeMillis()
        );
    }

    public static WorldNode createStreet(String id, String district, String name, String description,
                                         int x, int y, int z, String parentDistrictId) {
        return new WorldNode(
                id, Layer.STREET, district, name, description, x, y, z,
                Map.of(), parentDistrictId, List.of(), List.of(), List.of(),
                false, false, false, "llm", System.currentTimeMillis()
        );
    }

    public static WorldNode createRoom(String id, String district, String name, String description,
                                       int x, int y, int z, String parentStreetId,
                                       List<String> items) {
        return new WorldNode(
                id, Layer.ROOM, district, name, description, x, y, z,
                Map.of(), parentStreetId, List.of(), items, List.of(),
                true, true, false, "seed", System.currentTimeMillis()
        );
    }
    public WorldNode withExits(Map<String, String> exits) {
        return new WorldNode(id, layer, district, name, description, x, y, z, exits,
                parentId, childrenIds, items, tags, discovered, visited, fictional, generatedBy, generatedAt);
    }

    public WorldNode withDiscovered(boolean discovered) {
        return new WorldNode(id, layer, district, name, description, x, y, z, exits,
                parentId, childrenIds, items, tags, discovered, visited, fictional, generatedBy, generatedAt);
    }

    public WorldNode withVisited(boolean visited) {
        return new WorldNode(id, layer, district, name, description, x, y, z, exits,
                parentId, childrenIds, items, tags, discovered, visited, fictional, generatedBy, generatedAt);
    }

    public WorldNode withParent(String parentId) {
        return new WorldNode(id, layer, district, name, description, x, y, z, exits,
                parentId, childrenIds, items, tags, discovered, visited, fictional, generatedBy, generatedAt);
    }

    public String coordinateKey() {
        return x + ":" + y + ":" + z;
    }

    public boolean isCity() { return layer == Layer.CITY; }
    public boolean isStreet() { return layer == Layer.STREET; }
    public boolean isRoom() { return layer == Layer.ROOM; }

    /**
     * Convert this WorldNode into a RoomNode for SpatialGraph.
     * Only ROOM and STREET nodes are meaningful as traversable coordinates.
     */
    public RoomNode toRoomNode() {
        return new RoomNode(
                id, x, y, z,
                district,
                name,
                description,
                exits,
                Map.of(), // containers — filled later by ItemRepository / SaveManager
                items
        );
    }
}

