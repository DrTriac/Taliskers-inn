package game.model;

import java.util.List;
import java.util.Objects;

/**
 * Immutable definition of a Victorian-era item loaded from static game data.
 */
public record Item(
        String id,
        String name,
        List<String> tags,
        int rarity,
        String description
) {
    public Item {
        Objects.requireNonNull(id, "Item id must not be null");
        Objects.requireNonNull(name, "Item name must not be null");
        tags = tags == null ? List.of() : List.copyOf(tags);
        if (rarity < 0) {
            throw new IllegalArgumentException("Item rarity must be non-negative: " + rarity);
        }
        description = description == null ? "" : description;
    }
}
