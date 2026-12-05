package game;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import game.engine.GameEngine;
import game.engine.SpatialGraph;
import game.gm.GameMasterService;
import game.gm.GmTools;
import game.gm.NarrativeMemory;
import game.model.CompanionState;
import game.model.GmTurnResult;
import game.model.PlayerState;
import game.repository.ItemRepository;
import game.save.SaveManager;
import game.world.GeminiWorldProposer;
import game.world.NodeStore;
import game.world.WorldAgent;
import game.world.WorldNode;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.Optional;

/**
 * CLI entry point for Victorian RPG (London, 1888) powered by JLine 3 and LangChain4j.
 */
public class Main {

    private static final String DEFAULT_GEMINI_MODEL = "gemini-3.8-flash";

    private static final AttributedStyle NARRATION_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.WHITE);
    private static final AttributedStyle COMPANION_LABEL_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW).bold();
    private static final AttributedStyle COMPANION_TEXT_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW);
    private static final AttributedStyle NOTICE_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN).faint();
    private static final AttributedStyle SUBTLE_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.WHITE).faint();

    public static void main(String[] args) throws IOException {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        SaveManager saveManager = new SaveManager();
        NarrativeMemory narrativeMemory = new NarrativeMemory();
        PlayerState initialPlayer = GameEngine.defaultPlayer();
        CompanionState arthur = GameEngine.defaultCompanion();

        final GameEngine[] engineRef = new GameEngine[1];
        GmTools gmTools = new GmTools(spatialGraph, itemRepository, () -> engineRef[0].getPlayer());

        String apiKey = resolveApiKey();
        GameMasterService gmService = buildGameMasterService(apiKey, gmTools);

        // World generation agent (LLM-powered cartography)
        NodeStore nodeStore = new NodeStore("data/world_nodes.jsonl");
        WorldAgent worldAgent;
        try {
            worldAgent = new WorldAgent(nodeStore, new GeminiWorldProposer());
            System.out.println("[WorldAgent ready — LLM mode | nodes: " + worldAgent.nodeCount() + "]");
        } catch (IllegalStateException e) {
            worldAgent = new WorldAgent(nodeStore, null);
            System.out.println("[WorldAgent ready — template mode (no GEMINI_API_KEY) | nodes: " + worldAgent.nodeCount() + "]");
        }

        GameEngine engine = new GameEngine(
                itemRepository,
                spatialGraph,
                saveManager,
                narrativeMemory,
                initialPlayer,
                arthur,
                gmService
        );
        engineRef[0] = engine;

        try (Terminal terminal = TerminalBuilder.builder().system(true).build()) {
            LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
            PrintWriter out = terminal.writer();

            printNotice(out, "=== LONDON, NOVEMBER 1888 ===");
            if (apiKey == null) {
                printNotice(out, "[GEMINI_API_KEY not set — running in offline mode. "
                        + "Meta-commands and navigation work; set GEMINI_API_KEY for live GM narration.]");
            }
            printNotice(out, "[Type /help for meta-commands (/quicksave, /quickload, /save, /load, /inventory, /quit)]");
            out.println();

            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            printCompanion(out, arthur.name(), "Keep your collar turned up. Fog like pea-soup down by Wapping Basin.");
            out.println();
            out.flush();

            runGameLoop(reader, out, engine, worldAgent);
        }
    }

    private static void runGameLoop(LineReader reader, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {
        while (true) {
            String input;
            try {
                input = reader.readLine("1888> ");
            } catch (UserInterruptException | EndOfFileException e) {
                printNotice(out, "[Session closed.]");
                out.flush();
                break;
            }

            // --- WorldAgent commands (intercepted before the engine) ---
            if (input != null && input.startsWith("/")) {
                WorldAgent.TurnResult result = handleWorldAgentCommand(input, out, engine, worldAgent);
                if (result.handled()) {
                    if (!result.notices().isEmpty()) {
                        for (String notice : result.notices()) {
                            printNotice(out, notice);
                        }
                        out.flush();
                    }
                    if (result.shouldExit()) {
                        break;
                    }
                    continue;
                }
            }

            GameEngine.TurnResponse response;
            try {
                response = engine.handleInput(input);
            } catch (RuntimeException e) {
                printNotice(out, "[Game Master error: " + e.getMessage() + "]");
                out.flush();
                continue;
            }
            for (String notice : response.notices()) {
                printNotice(out, notice);
            }

            if (response.gmResult() != null) {
                renderGmResult(out, engine.getCompanion().name(), response.gmResult());
            }

            out.flush();
            if (response.shouldExit()) {
                break;
            }
        }
    }

    private static void renderGmResult(PrintWriter out, String companionName, GmTurnResult result) {
        if (!result.narration().isBlank()) {
            printNarration(out, result.narration());
        }
        if (!result.sensoryCues().isEmpty()) {
            printSubtle(out, "Sensory cues: " + String.join(" | ", result.sensoryCues()));
        }
        if (!result.companionDialogue().isBlank()) {
            printCompanion(out, companionName, result.companionDialogue());
        }
        if (!result.suggestedActions().isEmpty()) {
            printSubtle(out, "Suggested: " + String.join(" | ", result.suggestedActions()));
        }
        out.println();
    }

    private static void printNarration(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(NARRATION_STYLE).append(text).toAnsi());
    }

    private static void printCompanion(PrintWriter out, String name, String speech) {
        String formatted = new AttributedStringBuilder()
                .style(COMPANION_LABEL_STYLE).append("[").append(name).append("]: ")
                .style(COMPANION_TEXT_STYLE).append("\"").append(speech).append("\"")
                .toAnsi();
        out.println(formatted);
    }

    private static void printNotice(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(NOTICE_STYLE).append(text).toAnsi());
    }

    private static void printSubtle(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(SUBTLE_STYLE).append(text).toAnsi());
    }

    private static String resolveApiKey() {
        String key = System.getenv("GEMINI_API_KEY");
        if (key == null || key.isBlank()) {
            key = System.getenv("GOOGLE_AI_GEMINI_API_KEY");
        }
        return (key == null || key.isBlank()) ? null : key.trim();
    }

    private static GameMasterService buildGameMasterService(String apiKey, GmTools gmTools) {
        if (apiKey != null) {
            String modelName = System.getenv("GEMINI_MODEL");
            if (modelName == null || modelName.isBlank()) {
                modelName = DEFAULT_GEMINI_MODEL;
            }
            ChatModel gemini = GoogleAiGeminiChatModel.builder()
                    .apiKey(apiKey)
                    .modelName(modelName.trim())
                    .temperature(0.4)
                    .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
                    .build();
            return GameMasterService.create(gemini, gmTools);
        }

        return (district, roomTitle, coordinates, roomDescription, exits, containers, floorItems,
                playerHealth, playerShillings, playerInventory, companionName, companionArchetype,
                companionDisposition, companionInventory, narrativeMemory, playerInput) -> new GmTurnResult(
                "No GEMINI_API_KEY is configured, so the AI Referee cannot improvise '" + playerInput
                        + "'. You remain in " + roomTitle + " (" + district + ").",
                "Set GEMINI_API_KEY in your environment if you want me to weigh in, guv.",
                List.of("damp brickwork", "lantern hiss"),
                List.of("/inventory", "/quicksave", "/help")
        );
    }

    /* --------------------------------------------------------------- WorldAgent CLI commands */

    private static WorldAgent.TurnResult handleWorldAgentCommand(
            String input, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        String[] parts = input.trim().split("\\s+", 2);
        String cmd = parts[0].toLowerCase(java.util.Locale.ROOT);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        return switch (cmd) {
            case "/travel" -> handleTravel(arg, out, engine, worldAgent);
            case "/teleport" -> handleTeleport(arg, out, engine, worldAgent);
            case "/ask" -> handleAsk(out, engine, worldAgent);
            case "/whereami" -> handleWhereami(out, engine, worldAgent);
            case "/world" -> handleWorldStats(out, worldAgent);
            default -> WorldAgent.TurnResult.unhandled();
        };
    }

    private static WorldAgent.TurnResult handleTravel(
            String destination, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        if (destination.isBlank()) {
            return WorldAgent.TurnResult.handled(List.of("[Usage: /travel <place>]"));
        }

        Optional<WorldNode> target = worldAgent.allNodes().stream()
                .filter(n -> n.name().equalsIgnoreCase(destination))
                .findFirst();

        if (target.isEmpty()) {
            return WorldAgent.TurnResult.handled(List.of(
                    "[You don't know any place called '" + destination + "'.]"
            ));
        }

        WorldNode node = target.get();

        if (worldAgent.isVisited(node.id())) {
            engine.teleportPlayer(node.x(), node.y(), node.z());
            worldAgent.toRoomNode(node.id()).ifPresent(engine.getSpatialGraph()::addRoom);
            printNarration(out, "[You step back into " + node.name() + ".]");
            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            return WorldAgent.TurnResult.handled(List.of());
        }

        if (worldAgent.isDiscovered(node.id())) {
            Optional<WorldNode> step = worldAgent.generateStreetByStreetPath(engine.getPlayer(), node);
            if (step.isEmpty()) {
                return WorldAgent.TurnResult.handled(List.of(
                        "[The way to " + destination + " is blocked. Try another route.]"
                ));
            }
            WorldNode next = step.get();
            worldAgent.toRoomNode(next.id()).ifPresent(engine.getSpatialGraph()::addRoom);
            engine.teleportPlayer(next.x(), next.y(), next.z());
            printNarration(out, "[You walk toward " + destination + ", arriving at " + next.name() + ".]");
            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            return WorldAgent.TurnResult.handled(List.of());
        }

        return WorldAgent.TurnResult.handled(List.of(
                "[You've never heard of '" + destination + "'. Ask someone on the street (/ask) to learn about it.]"
        ));
    }

    private static WorldAgent.TurnResult handleTeleport(
            String destination, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        if (destination.isBlank()) {
            return WorldAgent.TurnResult.handled(List.of("[Usage: /teleport <place>]"));
        }

        Optional<WorldNode> target = worldAgent.allNodes().stream()
                .filter(n -> n.name().equalsIgnoreCase(destination))
                .findFirst();

        if (target.isEmpty()) {
            return WorldAgent.TurnResult.handled(List.of(
                    "[You don't know any place called '" + destination + "'.]"
            ));
        }

        WorldNode node = target.get();
        if (!worldAgent.isVisited(node.id())) {
            return WorldAgent.TurnResult.handled(List.of(
                    "[You can't teleport somewhere you haven't visited. Travel there first, or use /travel.]"
            ));
        }

        engine.teleportPlayer(node.x(), node.y(), node.z());
        worldAgent.toRoomNode(node.id()).ifPresent(engine.getSpatialGraph()::addRoom);
        printNarration(out, "[You vanish into the fog and reappear at " + node.name() + ".]");
        for (String line : engine.describeCurrentLocation()) {
            printNarration(out, line);
        }
        return WorldAgent.TurnResult.handled(List.of());
    }

    private static WorldAgent.TurnResult handleAsk(
            PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        Optional<WorldNode> rumor = worldAgent.allNodes().stream()
                .filter(n -> !n.discovered() && !n.visited())
                .filter(n -> {
                    int dx = Math.abs(n.x() - engine.getPlayer().x());
                    int dy = Math.abs(n.y() - engine.getPlayer().y());
                    return dx <= 3 && dy <= 3;
                })
                .findFirst();

        if (rumor.isEmpty()) {
            return WorldAgent.TurnResult.handled(List.of(
                    "[You ask around, but nobody knows of any new places nearby.]"
            ));
        }

        WorldNode node = rumor.get();
        worldAgent.discover(node.id());
        printNarration(out, "[A street vendor tells you about '" + node.name() + "' — " + node.description() + "]");
        return WorldAgent.TurnResult.handled(List.of(
                "[You can now travel there street-by-street with /travel " + node.name() + "]"
        ));
    }

    private static WorldAgent.TurnResult handleWhereami(
            PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        game.model.PlayerState p = engine.getPlayer();
        Optional<WorldNode> here = worldAgent.findNodeAt(p.x(), p.y(), p.z());

        List<String> lines = new java.util.ArrayList<>();
        lines.add("[You are at (" + p.x() + ", " + p.y() + ", " + p.z() + ")]");
        here.ifPresent(n -> lines.add("  Place: " + n.name() + " (" + n.layer().label() + ")"));

        List<WorldNode> nearby = worldAgent.allNodes().stream()
                .filter(n -> n.discovered() || n.visited())
                .filter(n -> {
                    int dx = Math.abs(n.x() - p.x());
                    int dy = Math.abs(n.y() - p.y());
                    return (dx > 0 || dy > 0) && dx <= 2 && dy <= 2;
                })
                .toList();

        if (!nearby.isEmpty()) {
            lines.add("  Nearby known places:");
            for (WorldNode n : nearby) {
                lines.add("    - " + n.name() + " (" + (worldAgent.isVisited(n.id()) ? "visited" : "heard of") + ")");
            }
        }

        return WorldAgent.TurnResult.handled(lines);
    }

    private static WorldAgent.TurnResult handleWorldStats(
            PrintWriter out, WorldAgent worldAgent) {

        int total = worldAgent.nodeCount();
        int visited = (int) worldAgent.allNodes().stream().filter(WorldNode::visited).count();
        int discovered = (int) worldAgent.allNodes().stream()
                .filter(n -> n.discovered() && !n.visited()).count();
        int unknown = total - visited - discovered;

        return WorldAgent.TurnResult.handled(List.of(
                "[World: " + total + " nodes | " + visited + " visited | " + discovered + " heard of | " + unknown + " unknown]"
        ));
    }

}
