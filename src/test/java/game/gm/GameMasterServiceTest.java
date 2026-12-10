package game.gm;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import game.engine.SpatialGraph;
import game.model.GmTurnResult;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameMasterServiceTest {

    @Test
    void processesTurnViaLangChain4jToolExecutionAndStructuredGmTurnResult() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        PlayerState player = new PlayerState(100, 15, List.of("brass_watch"), 0, 0, 0);
        RoomNode room = spatialGraph.getRoomForPlayer(player).orElseThrow();
        GmTools gmTools = new GmTools(spatialGraph, itemRepository, () -> player);

        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> capturedSystemMessage = new AtomicReference<>();
        AtomicReference<String> capturedToolResult = new AtomicReference<>();

        ChatModel stubModel = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                int step = calls.incrementAndGet();
                if (step == 1) {
                    request.messages().stream()
                            .filter(m -> m instanceof SystemMessage)
                            .map(m -> ((SystemMessage) m).text())
                            .findFirst()
                            .ifPresent(capturedSystemMessage::set);

                    ToolExecutionRequest toolReq = ToolExecutionRequest.builder()
                            .id("call_1")
                            .name("searchContainer")
                            .arguments("{\"containerName\":\"rusted_locker\"}")
                            .build();
                    return ChatResponse.builder()
                            .aiMessage(AiMessage.from(toolReq))
                            .build();
                }

                request.messages().stream()
                        .filter(m -> m instanceof ToolExecutionResultMessage)
                        .map(m -> ((ToolExecutionResultMessage) m).text())
                        .findFirst()
                        .ifPresent(capturedToolResult::set);

                String json = """
                        {
                          "narration": "The rusted locker hinge screeches. Inside lie a tallow candle and a slide-box of lucifer matches.",
                          "companionDialogue": "Mind the damp on those matches—we'll need a dry spark soon enough.",
                          "sensoryCues": ["gritty rust flaking under your knuckles", "mutton-fat smell of tallow"],
                          "suggestedActions": ["take tallow_candle", "take lucifer_matches"]
                        }
                        """;
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from(json))
                        .build();
            }
        };

        GameMasterService gmService = GameMasterService.create(stubModel, gmTools);
        GmTurnResult result = gmService.processTurn(
                "1888-11-09 22:15",
                room.district(),
                room.title(),
                SpatialGraph.coordinateKey(room.x(), room.y(), room.z()),
                room.description(),
                "none",
                "rusted_locker",
                "none",
                player.stats().formatCompact(),
                player.health(),
                player.maxHealth(),
                player.intoxication() + "/100 (" + player.intoxicationStateLabel() + ")",
                player.composure(),
                player.gentlemanFilterGuidance(),
                player.shillings(),
                String.join(", ", player.inventory()),
                "Brass Pocket Watch (navigation +1, etiquette +1)",
                "Inspector Thorne",
                "Scotland Yard Detective",
                "cautious",
                "STR 12 (+1), DEX 12 (+1), CON 12 (+1), WIS 16 (+3), INT 15 (+2)",
                "bulls_eye_lantern",
                "None (only your companion is with you).",
                "No prior turns recorded.",
                "search rusted locker"
        );

        assertEquals(2, calls.get());
        assertTrue(capturedSystemMessage.get().contains("Impartial Referee"));
        assertTrue(capturedSystemMessage.get().contains("Objective Camera"));
        assertTrue(capturedSystemMessage.get().contains("GENTLEMAN'S BEARING"));
        assertTrue(capturedSystemMessage.get().contains("HIDDEN RELATIONSHIPS"));
        assertTrue(capturedToolResult.get().contains("tallow_candle"));
        assertTrue(capturedToolResult.get().contains("lucifer_matches"));
        assertTrue(result.narration().contains("tallow candle"));
        assertTrue(result.companionDialogue().contains("matches"));
        assertEquals(2, result.sensoryCues().size());
        assertEquals(2, result.suggestedActions().size());
    }
}
