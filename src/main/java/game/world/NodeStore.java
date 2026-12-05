package game.world;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Append-friendly JSONL store for WorldNodes.
 * <p>
 * One node per line. Keeps an in-memory ConcurrentHashMap for fast lookups and
 * rewrites the whole file on {@link #save()} (safe up to the 10,000 node cap).
 */
public class NodeStore {

    private final Path path;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, WorldNode> nodes = new ConcurrentHashMap<>();

    public NodeStore(String filePath) throws IOException {
        this.path = java.nio.file.Path.of(filePath);
        load();
        ensureSeedNodes();
    }

    private void load() throws IOException {
        if (!Files.exists(path)) return;
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                try {
                    WorldNode node = mapper.readValue(line, WorldNode.class);
                    nodes.put(node.id(), node);
                } catch (IOException ignored) {
                    // skip corrupt lines
                }
            }
        }
    }

    /**
     * Persists all nodes to disk, truncating the file first.
     */
    public void save() throws IOException {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        try (BufferedWriter writer = Files.newBufferedWriter(path,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (WorldNode node : nodes.values()) {
                writer.write(mapper.writeValueAsString(node));
                writer.newLine();
            }
        }
    }

    public void put(WorldNode node) { nodes.put(node.id(), node); }

    public WorldNode get(String id) { return nodes.get(id); }

    public Collection<WorldNode> all() { return Collections.unmodifiableCollection(nodes.values()); }

    public int size() { return nodes.size(); }

    public boolean contains(String id) { return nodes.containsKey(id); }

    public void remove(String id) { nodes.remove(id); }

    public List<WorldNode> byLayer(Layer layer) {
        return nodes.values().stream()
                .filter(n -> n.layer() == layer)
                .collect(Collectors.toList());
    }

    public List<WorldNode> byDistrict(String district) {
        return nodes.values().stream()
                .filter(n -> district.equalsIgnoreCase(n.district()))
                .collect(Collectors.toList());
    }

    /**
     * Seeds the city of London and one starting district if the store is empty.
     */
    private void ensureSeedNodes() {
        if (!nodes.isEmpty()) return;

        WorldNode london = WorldNode.createCity("city_london", "London",
                "The great metropolis, capital of the world, wrapped in coal-smoke and fog.");
        WorldNode eastEnd = WorldNode.createDistrict("district_east_end", "East End",
                "Docklands, alleys, and the crowded courts of Whitechapel and Wapping.",
                london.id());

        put(london);
        put(eastEnd);
    }
}
