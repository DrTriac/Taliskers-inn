package game;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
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
import game.world.OpenAiWorldProposer;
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

    private static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";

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
            worldAgent = new WorldAgent(nodeStore,
                    isOpenAiKey() ? new OpenAiWorldProposer() : new GeminiWorldProposer());
            System.out.println("[WorldAgent ready — LLM mode ("
                    + (isOpenAiKey() ? "OpenAI" : "Gemini") + ") | nodes: " + worldAgent.nodeCount() + "]");
        } catch (IllegalStateException e) {
            worldAgent = new WorldAgent(nodeStore, null);
            System.out.println("[WorldAgent ready — template mode (no API key) | nodes: " + worldAgent.nodeCount() + "]");
        }

        // API health check — verify LLM connectivity before launching
        if (apiKey != null) {
            String provider = isOpenAiKey() ? "OpenAI" : "Gemini";
            System.out.print("[Checking " + provider + " API connectivity...]");
            try {
                ChatModel healthCheck;
                if (isOpenAiKey()) {
                    String modelName = System.getenv("OPENAI_MODEL");
                    healthCheck = OpenAiChatModel.builder()
                            .apiKey(apiKey)
                            .modelName(modelName != null && !modelName.isBlank() ? modelName.trim() : DEFAULT_OPENAI_MODEL)
                            .build();
                } else {
                    String modelName = System.getenv("GEMINI_MODEL");
                    healthCheck = GoogleAiGeminiChatModel.builder()
                            .apiKey(apiKey)
                            .modelName(modelName != null && !modelName.isBlank() ? modelName.trim() : DEFAULT_GEMINI_MODEL)
                            .build();
                }
                String response = healthCheck.chat("Reply with exactly: OK");
                if (response != null && response.contains("OK")) {
                    System.out.println(" ✓ Connected");
                } else {
                    System.out.println(" ⚠ Unexpected response: " + response);
                }
            } catch (Exception e) {
                System.out.println(" ✗ FAILED");
                System.err.println(provider + " API error: " + e.getMessage());
                System.err.println("Check your API key and model environment variables.");
                System.exit(1);
            }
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
                printNotice(out, "[No API key set — running in offline mode. "
                        + "Meta-commands and navigation work; set OPENAI_API_KEY or GEMINI_API_KEY for live GM narration.]");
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

                // Natural-language travel intent from the GM (e.g. "let's go to Whitechapel")
                if (response.gmResult().hasTravelIntent()) {
                    handleTravelIntent(response.gmResult().travelIntent(), out, engine, worldAgent);
                }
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
        // Prefer OpenAI; fall back to Gemini
        String key = System.getenv("OPENAI_API_KEY");
        if (key != null && !key.isBlank()) {
            return key.trim();
        }
        key = System.getenv("GEMINI_API_KEY");
        if (key != null && !key.isBlank()) {
            return key.trim();
        }
        key = System.getenv("GOOGLE_AI_GEMINI_API_KEY");
        return (key == null || key.isBlank()) ? null : key.trim();
    }

    /** Returns true if the resolved API key is for OpenAI. */
    private static boolean isOpenAiKey() {
        String key = System.getenv("OPENAI_API_KEY");
        return key != null && !key.isBlank();
    }

    private static GameMasterService buildGameMasterService(String apiKey, GmTools gmTools) {
        if (apiKey != null) {
            ChatModel chatModel;
            if (isOpenAiKey()) {
                String modelName = System.getenv("OPENAI_MODEL");
                if (modelName == null || modelName.isBlank()) {
                    modelName = DEFAULT_OPENAI_MODEL;
                }
                chatModel = OpenAiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName.trim())
                        .temperature(0.4)
                        .build();
            } else {
                String modelName = System.getenv("GEMINI_MODEL");
                if (modelName == null || modelName.isBlank()) {
                    modelName = DEFAULT_GEMINI_MODEL;
                }
                chatModel = GoogleAiGeminiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName.trim())
                        .temperature(0.4)
                        .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
                        .build();
            }
            return GameMasterService.create(chatModel, gmTools);
        }

        return (district, roomTitle, coordinates, roomDescription, exits, containers, floorItems,
                playerHealth, playerShillings, playerInventory, companionName, companionArchetype,
                companionDisposition, companionInventory, narrativeMemory, playerInput) -> new GmTurnResult(
                "No API key is configured, so the AI Referee cannot improvise '" + playerInput
                        + "'. You remain in " + roomTitle + " (" + district + ").",
                "Set OPENAI_API_KEY or GEMINI_API_KEY in your environment if you want me to weigh in, guv.",
                List.of("damp brickwork", "lantern hiss"),
                List.of("/inventory", "/quicksave", "/help"),
                ""
        );
    }

    /* --------------------------------------------------------------- Travel intent from natural language */

    /**
     * Resolves a travel destination named by the Game Master after detecting natural-language
     * intent (e.g. "let's go to Whitechapel"). Visited places can be teleported to;
     * discovered places are approached street-by-street; unknown places require hearing
     * about them first.
     */
    private static void handleTravelIntent(
            String destination, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        if (destination == null || destination.isBlank()) {
            return;
        }

        Optional<WorldNode> target = worldAgent.allNodes().stream()
                .filter(n -> n.name().equalsIgnoreCase(destination))
                .findFirst();

        if (target.isEmpty()) {
            printNotice(out, "[You don't know any place called '" + destination + "'.]");
            return;
        }

        WorldNode node = target.get();

        if (worldAgent.isVisited(node.id())) {
            engine.teleportPlayer(node.x(), node.y(), node.z());
            worldAgent.toRoomNode(node.id()).ifPresent(engine.getSpatialGraph()::addRoom);
            printNarration(out, "[You step back into " + node.name() + ".]");
            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            return;
        }

        if (worldAgent.isDiscovered(node.id())) {
            Optional<WorldNode> step = worldAgent.generateStreetByStreetPath(engine.getPlayer(), node);
            if (step.isEmpty()) {
                printNotice(out, "[The way to " + destination + " is blocked. Try another route.]");
                return;
            }
            WorldNode next = step.get();
            worldAgent.toRoomNode(next.id()).ifPresent(engine.getSpatialGraph()::addRoom);
            engine.teleportPlayer(next.x(), next.y(), next.z());
            printNarration(out, "[You walk toward " + destination + ", arriving at " + next.name() + ".]");
            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            return;
        }

        printNotice(out, "[You've never heard of '" + destination + "'. Ask someone on the street about it.]");
    }

}