package game.engine;

import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic spatial world graph indexing {@link RoomNode} instances by {@code x:y:z} coordinates.
 */
public class SpatialGraph {

    /**
     * Cardinal and vertical movement directions mapped to 3D grid deltas.
     */
    public enum Direction {
        NORTH(0, 1, 0),
        SOUTH(0, -1, 0),
        EAST(1, 0, 0),
        WEST(-1, 0, 0),
        UP(0, 0, 1),
        DOWN(0, 0, -1);

        private final int dx;
        private final int dy;
        private final int dz;

        Direction(int dx, int dy, int dz) {
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
        }

        public int dx() {
            return dx;
        }

        public int dy() {
            return dy;
        }

        public int dz() {
            return dz;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** Parses full direction words or single-letter shortcuts (e.g. {@code n}, {@code north}). */
        public static Optional<Direction> parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "north", "n" -> Optional.of(NORTH);
                case "south", "s" -> Optional.of(SOUTH);
                case "east", "e" -> Optional.of(EAST);
                case "west", "w" -> Optional.of(WEST);
                case "up", "u" -> Optional.of(UP);
                case "down", "d" -> Optional.of(DOWN);
                default -> Optional.empty();
            };
        }
    }

    private final Map<String, RoomNode> rooms = new LinkedHashMap<>();

    /**
     * Creates a new graph seeded with the starting London Docks warehouse at (0, 0, 0).
     */
    public SpatialGraph(ItemRepository itemRepository) {
        Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        seedStartingRoom(itemRepository);
    }

    /**
     * Restores a graph from an existing coordinate-keyed map (for example from a loaded save).
     */
    public SpatialGraph(Map<String, RoomNode> existingRooms) {
        Objects.requireNonNull(existingRooms, "existingRooms must not be null");
        existingRooms.values().forEach(this::addRoom);
    }

    /** Builds the canonical {@code x:y:z} lookup key used across rooms and saves. */
    public static String coordinateKey(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }

    private void seedStartingRoom(ItemRepository itemRepository) {
        String candleId = itemRepository.getById("tallow_candle").id();
        String matchesId = itemRepository.getById("lucifer_matches").id();

        RoomNode startingWarehouse = new RoomNode(
                "london_docks_warehouse",
                0, 0, 0,
                "London Docks",
                "Damp Warehouse, Wapping Basin",
                "Thames fog creeps beneath warped timber doors into a cavernous brick warehouse "
                        + "reeking of hemp rope, bilge water, and wet soot. Stacked tea-chests flank "
                        + "a rusted iron locker bolted to the brickwork.",
                Map.of(),
                Map.of("rusted_locker", List.of(candleId, matchesId)),
                List.of()
        );
        addRoom(startingWarehouse);
    }

    /**
     * Adds or replaces a room node indexed by its {@code x:y:z} coordinate key.
     */
    public void addRoom(RoomNode room) {
        Objects.requireNonNull(room, "room must not be null");
        rooms.put(coordinateKey(room.x(), room.y(), room.z()), room);
    }

    /**
     * Replaces all rooms in-place from a loaded save's world graph.
     */
    public void restore(Map<String, RoomNode> worldGraph) {
        Objects.requireNonNull(worldGraph, "worldGraph must not be null");
        rooms.clear();
        worldGraph.values().forEach(this::addRoom);
    }

    public Optional<RoomNode> getRoom(int x, int y, int z) {
        return Optional.ofNullable(rooms.get(coordinateKey(x, y, z)));
    }

    public Optional<RoomNode> getRoom(String coordinateKey) {
        if (coordinateKey == null || coordinateKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(rooms.get(coordinateKey.trim()));
    }

    public Optional<RoomNode> getRoomForPlayer(PlayerState player) {
        Objects.requireNonNull(player, "player must not be null");
        return getRoom(player.x(), player.y(), player.z());
    }

    public Map<String, RoomNode> getWorldMap() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(rooms));
    }

    /**
     * Computes the target {@code x:y:z} coordinate key for one step in the given direction.
     */
    public static String stepCoordinate(int x, int y, int z, Direction direction) {
        Objects.requireNonNull(direction, "direction must not be null");
        return coordinateKey(x + direction.dx(), y + direction.dy(), z + direction.dz());
    }

    public Optional<RoomNode> north(int x, int y, int z) {
        return move(x, y, z, Direction.NORTH);
    }

    public Optional<RoomNode> south(int x, int y, int z) {
        return move(x, y, z, Direction.SOUTH);
    }

    public Optional<RoomNode> east(int x, int y, int z) {
        return move(x, y, z, Direction.EAST);
    }

    public Optional<RoomNode> west(int x, int y, int z) {
        return move(x, y, z, Direction.WEST);
    }

    public Optional<RoomNode> up(int x, int y, int z) {
        return move(x, y, z, Direction.UP);
    }

    public Optional<RoomNode> down(int x, int y, int z) {
        return move(x, y, z, Direction.DOWN);
    }

    /**
     * Attempts to move from {@code (x, y, z)} in the specified direction string
     * ({@code north}, {@code south}, {@code east}, {@code west}, {@code up}, {@code down}).
     */
    public Optional<RoomNode> move(int x, int y, int z, String direction) {
        return Direction.parse(direction).flatMap(dir -> move(x, y, z, dir));
    }

    /**
     * Attempts to move from {@code (x, y, z)} in the given {@link Direction}.
     * Follows explicit room exits if configured; otherwise checks the adjacent coordinate.
     */
    public Optional<RoomNode> move(int x, int y, int z, Direction direction) {
        Objects.requireNonNull(direction, "direction must not be null");
        RoomNode current = rooms.get(coordinateKey(x, y, z));
        if (current == null) {
            return Optional.empty();
        }

        // When explicit exits are defined on the room, restrict movement to those declared passages
        // (supporting both coordinate keys like "0:1:0" and room IDs like "wapping_alley").
        Map<String, String> exits = current.exits();
        if (!exits.isEmpty()) {
            String target = findExitTarget(exits, direction);
            if (target == null) {
                return Optional.empty();
            }
            RoomNode byCoord = rooms.get(target);
            if (byCoord != null) {
                return Optional.of(byCoord);
            }
            return rooms.values().stream()
                    .filter(room -> room.id().equals(target))
                    .findFirst();
        }

        // Otherwise allow free grid traversal to an adjacent populated coordinate
        return Optional.ofNullable(rooms.get(stepCoordinate(x, y, z, direction)));
    }

    /**
     * Returns an updated {@link PlayerState} moved to the destination room, if reachable.
     */
    public Optional<PlayerState> movePlayer(PlayerState player, String direction) {
        Objects.requireNonNull(player, "player must not be null");
        return move(player.x(), player.y(), player.z(), direction)
                .map(dest -> player.withCoordinates(dest.x(), dest.y(), dest.z()));
    }

    private static String findExitTarget(Map<String, String> exits, Direction direction) {
        String exact = exits.get(direction.key());
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, String> entry : exits.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(direction.key())) {
                return entry.getValue();
            }
        }
        return null;
    }
}
