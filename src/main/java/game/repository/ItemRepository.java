package game.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import game.model.Item;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-only in-memory repository of Victorian items loaded from classpath JSON on startup.
 */
public class ItemRepository {

    public static final String DEFAULT_ITEMS_RESOURCE = "/data/items.json";

    private final List<Item> items;
    private final Map<String, Item> itemsById;

    /**
     * Loads items from the default classpath resource ({@value #DEFAULT_ITEMS_RESOURCE}).
     */
    public ItemRepository() {
        this(DEFAULT_ITEMS_RESOURCE, new ObjectMapper());
    }

    /**
     * Loads items from a specific classpath resource using the supplied {@link ObjectMapper}.
     */
    public ItemRepository(String resourcePath, ObjectMapper objectMapper) {
        Objects.requireNonNull(resourcePath, "resourcePath must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");

        String normalizedPath = resourcePath.startsWith("/") ? resourcePath : "/" + resourcePath;
        try (InputStream inputStream = ItemRepository.class.getResourceAsStream(normalizedPath)) {
            if (inputStream == null) {
                throw new IllegalStateException("Items resource not found on classpath: " + normalizedPath);
            }
            List<Item> loaded = loadFromStream(inputStream, objectMapper);
            this.items = List.copyOf(loaded);
            this.itemsById = indexById(this.items);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load items from classpath resource: " + normalizedPath, e);
        }
    }

    /**
     * Loads items directly from an {@link InputStream}.
     */
    public ItemRepository(InputStream inputStream, ObjectMapper objectMapper) {
        Objects.requireNonNull(inputStream, "inputStream must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        try {
            List<Item> loaded = loadFromStream(inputStream, objectMapper);
            this.items = List.copyOf(loaded);
            this.itemsById = indexById(this.items);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load items from input stream", e);
        }
    }

    private static List<Item> loadFromStream(InputStream inputStream, ObjectMapper objectMapper) throws IOException {
        List<Item> parsed = objectMapper.readValue(inputStream, new TypeReference<List<Item>>() {});
        if (parsed == null) {
            throw new IllegalStateException("Items JSON decoded to null");
        }
        return parsed;
    }

    private static Map<String, Item> indexById(List<Item> items) {
        Map<String, Item> index = new LinkedHashMap<>(items.size());
        for (Item item : items) {
            if (item == null) {
                throw new IllegalStateException("Items list must not contain null entries");
            }
            if (item.id().isBlank()) {
                throw new IllegalStateException("Item id must not be blank");
            }
            Item previous = index.putIfAbsent(item.id(), item);
            if (previous != null) {
                throw new IllegalStateException("Duplicate item id detected: " + item.id());
            }
        }
        return Collections.unmodifiableMap(index);
    }

    /**
     * Returns an item by its unique identifier, if present.
     */
    public Optional<Item> findById(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(itemsById.get(id));
    }

    /**
     * Returns an item by ID or throws {@link IllegalArgumentException} if not found.
     */
    public Item getById(String id) {
        return findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown item id: " + id));
    }

    /**
     * Checks whether an item with the given ID exists in the repository.
     */
    public boolean existsById(String id) {
        return findById(id).isPresent();
    }

    /**
     * Returns all loaded items in definition order.
     */
    public List<Item> findAll() {
        return items;
    }

    /**
     * Returns the total number of loaded items.
     */
    public int count() {
        return items.size();
    }

    /**
     * Finds all items carrying the given tag (case-insensitive).
     */
    public List<Item> findByTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return List.of();
        }
        String target = normalizeTag(tag);
        return items.stream()
                .filter(item -> hasNormalizedTag(item, target))
                .toList();
    }

    /**
     * Finds all items carrying at least one of the supplied tags (case-insensitive).
     */
    public List<Item> findByAnyTag(Collection<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        Set<String> targets = tags.stream()
                .filter(Objects::nonNull)
                .map(ItemRepository::normalizeTag)
                .filter(tag -> !tag.isEmpty())
                .collect(Collectors.toSet());
        if (targets.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .filter(item -> item.tags().stream()
                        .map(ItemRepository::normalizeTag)
                        .anyMatch(targets::contains))
                .toList();
    }

    /**
     * Finds all items carrying every one of the supplied tags (case-insensitive).
     */
    public List<Item> findByAllTags(Collection<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        Set<String> targets = tags.stream()
                .filter(Objects::nonNull)
                .map(ItemRepository::normalizeTag)
                .filter(tag -> !tag.isEmpty())
                .collect(Collectors.toSet());
        if (targets.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .filter(item -> {
                    Set<String> itemTags = item.tags().stream()
                            .map(ItemRepository::normalizeTag)
                            .collect(Collectors.toSet());
                    return itemTags.containsAll(targets);
                })
                .toList();
    }

    private static boolean hasNormalizedTag(Item item, String normalizedTarget) {
        return item.tags().stream()
                .map(ItemRepository::normalizeTag)
                .anyMatch(normalizedTarget::equals);
    }

    private static String normalizeTag(String tag) {
        return tag.trim().toLowerCase(Locale.ROOT);
    }
}
