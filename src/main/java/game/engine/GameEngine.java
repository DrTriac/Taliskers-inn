package game.engine;

import game.gm.GameMasterService;
import game.gm.GmTools;
import game.gm.NarrativeMemory;
import game.model.CompanionState;
import game.model.GmTurnResult;
import game.model.Item;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import game.save.GameSavePayload;
import game.save.SaveManager;
import game.save.SaveMetadata;
import game.save.SaveType;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Deterministic core game loop coordinator bridging {@link SpatialGraph}, {@link SaveManager},
 * {@link NarrativeMemory}, and {@link GameMasterService}.
 */
public class GameEngine {

    public record TurnResponse(
            List<String> notices,
            GmTurnResult gmResult,
            boolean shouldExit
    ) {
        public TurnResponse {
            notices = notices == null ? List.of() : List.copyOf(notices);
        }

        public static TurnResponse notice(String message) {
            return new TurnResponse(List.of(message), null, false);
        }

        public static TurnResponse notices(List<String> messages) {
            return new TurnResponse(messages, null, false);
        }

        public static TurnResponse narrative(GmTurnResult gmResult) {
            return new TurnResponse(List.of(), gmResult, false);
        }
    }

    private static final String INITIAL_IN_GAME_TIME = "1888-11-09 22:15";

    private final ItemRepository itemRepository;
    private final SaveManager saveManager;
    private final GameMasterService gameMasterService;

    private SpatialGraph spatialGraph;
    private NarrativeMemory narrativeMemory;
    private PlayerState player;
    private CompanionState companion;
    private String inGameTime;

    public GameEngine(
            ItemRepository itemRepository,
            SpatialGraph spatialGraph,
            SaveManager saveManager,
            NarrativeMemory narrativeMemory,
            PlayerState player,
            CompanionState companion,
            GameMasterService gameMasterService
    ) {
        this.itemRepository = Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.spatialGraph = Objects.requireNonNull(spatialGraph, "spatialGraph must not be null");
        this.saveManager = Objects.requireNonNull(saveManager, "saveManager must not be null");
        this.narrativeMemory = Objects.requireNonNull(narrativeMemory, "narrativeMemory must not be null");
        this.player = Objects.requireNonNull(player, "player must not be null");
        this.companion = Objects.requireNonNull(companion, "companion must not be null");
        this.gameMasterService = Objects.requireNonNull(gameMasterService, "gameMasterService must not be null");
        this.inGameTime = INITIAL_IN_GAME_TIME;
    }

    public static PlayerState defaultPlayer() {
        return new PlayerState(
                100,
                12,
                List.of("brass_watch", "london_gazetteer"),
                0, 0, 0
        );
    }

    public static CompanionState defaultCompanion() {
        return new CompanionState(
                "Arthur",
                "Former Bow Street Runner",
                "loyal, dryly skeptical",
                List.of("bulls_eye_lantern", "bobbies_truncheon")
        );
    }

    public PlayerState getPlayer() {
        return player;
    }

    /**
     * Teleports the player to new coordinates, preserving health, shillings, and inventory.
     */
    public void teleportPlayer(int x, int y, int z) {
        this.player = new PlayerState(
                player.health(),
                player.shillings(),
                player.inventory(),
                x, y, z
        );
    }

    public CompanionState getCompanion() {
        return companion;
    }

    public SpatialGraph getSpatialGraph() {
        return spatialGraph;
    }

    public NarrativeMemory getNarrativeMemory() {
        return narrativeMemory;
    }

    public GmTools createGmTools() {
        return new GmTools(spatialGraph, itemRepository, this::getPlayer);
    }

    public RoomNode getCurrentRoom() {
        return spatialGraph.getRoomForPlayer(player)
                .orElseThrow(() -> new IllegalStateException(
                        "No room at player coordinates " + SpatialGraph.coordinateKey(player.x(), player.y(), player.z())
                ));
    }

    /**
     * Returns formatted lines describing the player's current room at startup or after loading.
     */
    public List<String> describeCurrentLocation() {
        RoomNode room = getCurrentRoom();
        List<String> lines = new ArrayList<>();
        lines.add(room.title() + " — " + room.district()
                + " (" + SpatialGraph.coordinateKey(room.x(), room.y(), room.z()) + ")");
        lines.add(room.description());
        if (!room.containers().isEmpty()) {
            lines.add("Visible containers: " + String.join(", ", room.containers().keySet()));
        }
        if (!room.exits().isEmpty()) {
            lines.add("Exits: " + formatExits(room));
        }
        return List.copyOf(lines);
    }

    /**
     * Parses meta-commands and directional movement directly; forwards narrative actions to the LLM GM.
     */
    public TurnResponse handleInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return TurnResponse.notices(List.of());
        }
        String trimmed = rawInput.trim();

        if (trimmed.startsWith("/")) {
            return handleMetaCommand(trimmed);
        }

        Optional<SpatialGraph.Direction> direction = SpatialGraph.Direction.parse(trimmed);
        if (direction.isPresent()) {
            return handleMove(direction.get());
        }

        return handleNarrativeTurn(trimmed);
    }

    private TurnResponse handleMetaCommand(String commandLine) {
        String[] parts = commandLine.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        return switch (cmd) {
            case "/quicksave" -> {
                Path saved = saveManager.quickSave(buildSavePayload(SaveType.QUICKSAVE, "quicksave"));
                yield TurnResponse.notice("[Saved to " + saved.getFileName() + "]");
            }
            case "/quickload" -> {
                try {
                    GameSavePayload payload = saveManager.loadQuickSave();
                    applyLoadedPayload(payload);
                    List<String> lines = new ArrayList<>();
                    lines.add("[Loaded " + SaveManager.QUICKSAVE_FILENAME + "]");
                    lines.addAll(describeCurrentLocation());
                    yield TurnResponse.notices(lines);
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Quickload failed: " + e.getMessage() + "]");
                }
            }
            case "/save" -> {
                if (arg.isBlank()) {
                    yield TurnResponse.notice("[Usage: /save <name>]");
                }
                try {
                    Path saved = saveManager.manualSave(arg, buildSavePayload(SaveType.MANUAL, arg));
                    yield TurnResponse.notice("[Saved to " + saved.getFileName() + "]");
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Save failed: " + e.getMessage() + "]");
                }
            }
            case "/load" -> {
                if (arg.isBlank()) {
                    yield TurnResponse.notice("[Usage: /load <name>]");
                }
                try {
                    GameSavePayload payload = saveManager.loadManualSave(arg);
                    applyLoadedPayload(payload);
                    List<String> lines = new ArrayList<>();
                    lines.add("[Loaded " + arg + ".sav]");
                    lines.addAll(describeCurrentLocation());
                    yield TurnResponse.notices(lines);
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Load failed: " + e.getMessage() + "]");
                }
            }
            case "/inventory", "/inv" -> TurnResponse.notices(formatInventoryLines());
            case "/help" -> TurnResponse.notices(List.of(
                    "[Meta-commands: /quicksave, /quickload, /save <name>, /load <name>, /inventory, /help, /quit]",
                    "[Navigation: north, south, east, west, up, down]"
            ));
            case "/quit", "/exit" -> new TurnResponse(List.of("[Stepping back into the London fog. Farewell.]"), null, true);
            default -> TurnResponse.notice("[Unknown command: " + cmd + ". Type /help for options.]");
        };
    }

    private TurnResponse handleMove(SpatialGraph.Direction direction) {
        Optional<PlayerState> moved = spatialGraph.movePlayer(player, direction.key());
        if (moved.isEmpty()) {
            RoomNode current = getCurrentRoom();
            return TurnResponse.notice("[No passage leads " + direction.key() + " from " + current.title() + ".]");
        }
        this.player = moved.get();
        List<String> lines = new ArrayList<>();
        lines.add("[Moved " + direction.key() + "]");
        lines.addAll(describeCurrentLocation());
        return TurnResponse.notices(lines);
    }

    private TurnResponse handleNarrativeTurn(String playerInput) {
        RoomNode room = getCurrentRoom();
        GmTurnResult result = gameMasterService.processTurn(
                room.district(),
                room.title(),
                SpatialGraph.coordinateKey(room.x(), room.y(), room.z()),
                room.description(),
                formatExits(room),
                room.containers().isEmpty() ? "none" : String.join(", ", room.containers().keySet()),
                formatItemList(room.floorItemIds()),
                player.health(),
                player.shillings(),
                formatItemList(player.inventory()),
                companion.name(),
                companion.archetype(),
                companion.disposition(),
                formatItemList(companion.inventory()),
                narrativeMemory.formatForPrompt(),
                playerInput
        );
        narrativeMemory.recordTurn(playerInput, result);
        return TurnResponse.narrative(result);
    }

    private GameSavePayload buildSavePayload(SaveType saveType, String slotName) {
        RoomNode room = getCurrentRoom();
        String location = room.district() + " — " + room.title()
                + " (" + SpatialGraph.coordinateKey(room.x(), room.y(), room.z()) + ")";
        SaveMetadata metadata = new SaveMetadata(
                UUID.randomUUID(),
                saveType,
                slotName,
                Instant.now(),
                inGameTime,
                location,
                player.health()
        );
        return new GameSavePayload(
                metadata,
                player,
                companion,
                spatialGraph.getWorldMap(),
                narrativeMemory.toSaveSnapshot()
        );
    }

    private void applyLoadedPayload(GameSavePayload payload) {
        this.player = payload.player();
        this.companion = payload.companion();
        this.spatialGraph.restore(payload.worldGraph());
        this.narrativeMemory = NarrativeMemory.fromSaveSnapshot(payload.narrativeMemory());
        this.inGameTime = payload.metadata().inGameTime();
    }

    private List<String> formatInventoryLines() {
        List<String> lines = new ArrayList<>();
        lines.add("[Player — Health: " + player.health() + " | Shillings: " + player.shillings() + "s]");
        lines.add("  Bag: " + formatItemList(player.inventory()));
        lines.add("[" + companion.name() + " (" + companion.archetype() + ")]");
        lines.add("  Kit: " + formatItemList(companion.inventory()));
        return List.copyOf(lines);
    }

    private String formatItemList(List<String> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return "none";
        }
        return itemIds.stream()
                .map(id -> itemRepository.findById(id)
                        .map(item -> item.name() + " (" + item.id() + ")")
                        .orElse(id))
                .collect(Collectors.joining(", "));
    }

    private static String formatExits(RoomNode room) {
        if (room.exits().isEmpty()) {
            return "none";
        }
        return room.exits().entrySet().stream()
                .map(e -> e.getKey() + " -> " + e.getValue())
                .collect(Collectors.joining(", "));
    }
}
