package game.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable spatial node representing a location in 1888 London.
 */
public record RoomNode(
        String id,
        int x,
        int y,
        int z,
        String district,
        String title,
        String description,
        Map<String, String> exits,
        Map<String, List<String>> containers,
        List<String> floorItemIds
) {
    public RoomNode {
        Objects.requireNonNull(id, "RoomNode id must not be null");
        Objects.requireNonNull(district, "RoomNode district must not be null");
        Objects.requireNonNull(title, "RoomNode title must not be null");
        description = description == null ? "" : description;
        exits = exits == null ? Map.of() : Map.copyOf(exits);
        containers = immutableContainers(containers);
        floorItemIds = floorItemIds == null ? List.of() : List.copyOf(floorItemIds);
    }

    private static Map<String, List<String>> immutableContainers(Map<String, List<String>> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, List<String>> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "Container name must not be null");
            List<String> itemIds = entry.getValue() == null ? List.of() : List.copyOf(entry.getValue());
            copy.put(key, itemIds);
        }
        return Collections.unmodifiableMap(copy);
    }
}
