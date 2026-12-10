package game.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable definition of a Victorian-era item loaded from static game data.
 */
public record Item(
        String id,
        String name,
        List<String> tags,
        int rarity,
        String description,
        Map<String, Integer> statBonuses,
        Map<String, Integer> meterEffects
) {
    public Item {
        Objects.requireNonNull(id, "Item id must not be null");
        Objects.requireNonNull(name, "Item name must not be null");
        tags = tags == null ? List.of() : List.copyOf(tags);
        if (rarity < 0) {
            throw new IllegalArgumentException("Item rarity must be non-negative: " + rarity);
        }
        description = description == null ? "" : description;
        statBonuses = normalizeMap(statBonuses);
        meterEffects = normalizeMap(meterEffects);
    }

    /**
     * Backwards-compatible constructor without stat bonuses or meter effects.
     */
    public Item(String id, String name, List<String> tags, int rarity, String description) {
        this(id, name, tags, rarity, description, Map.of(), Map.of());
    }

    @JsonCreator
    static Item fromJson(
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("tags") List<String> tags,
            @JsonProperty("rarity") int rarity,
            @JsonProperty("description") String description,
            @JsonProperty("statBonuses") Map<String, Integer> statBonuses,
            @JsonProperty("meterEffects") Map<String, Integer> meterEffects
    ) {
        return new Item(id, name, tags, rarity, description, statBonuses, meterEffects);
    }

    /**
     * Returns {@code true} when consuming/using this item removes one copy from inventory.
     * Ignored by Jackson so the derived property is not serialized into JSON.
     */
    @JsonIgnore
    public boolean isConsumable() {
        return tags.stream().anyMatch(tag -> "consumable".equalsIgnoreCase(tag));
    }

    /**
     * Returns the passive d20 bonus this item grants for a given skill or attribute, if any.
     */
    public int bonusFor(String attributeOrSkill) {
        if (attributeOrSkill == null || attributeOrSkill.isBlank() || statBonuses.isEmpty()) {
            return 0;
        }
        String key = normalizeKey(attributeOrSkill);
        // 1. Prefer an exact skill/attribute key match (e.g. "lockpicking")
        Integer direct = statBonuses.get(key);
        if (direct != null) {
            return direct;
        }
        // 2. Otherwise fall back to bonuses keyed by the governing D&D stat ("dexterity" / "dex")
        return CharacterStats.Stat.resolve(key)
                .map(stat -> {
                    Integer byName = statBonuses.get(stat.displayName().toLowerCase(Locale.ROOT));
                    if (byName != null) {
                        return byName;
                    }
                    return statBonuses.getOrDefault(stat.abbreviation().toLowerCase(Locale.ROOT), 0);
                })
                .orElse(0);
    }

    private static Map<String, Integer> normalizeMap(Map<String, Integer> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Integer> entry : source.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                copy.put(normalizeKey(entry.getKey()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static String normalizeKey(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
