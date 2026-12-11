package game.ui;

import game.engine.GameEngine;
import game.engine.SpatialGraph;
import game.gm.GameMasterService;
import game.gm.NarrativeMemory;
import game.model.CharacterStats;
import game.model.GmTurnResult;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import game.save.SaveManager;
import game.social.SocialAgent;
import game.world.NodeStore;
import game.world.WorldAgent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameSessionControllerTest {

    @TempDir
    Path tempDir;

    @Test
    void handlesTerminalMovementInventoryConsumptionMapAndSavesWithoutDisplay() throws Exception {
        ItemRepository itemRepo = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepo);
        spatialGraph.addRoom(new RoomNode(
                "wapping_alley", 0, 1, 0, "London Docks", "Wapping Cobble Alley",
                "Gaslamps hiss along slick cobbles.", Map.of(), Map.of(), List.of()
        ));

        CharacterStats stats = new CharacterStats(10, 12, 14, 13, 11); // maxHealth = 120
        PlayerState injuredPlayer = new PlayerState(
                85, stats.maxHealth(), 0, 90, 50, stats, 12,
                List.of("brass_watch", "carbolic_bandages"), 0, 0, 0
        );
        GameMasterService stubGm = (t, d, rt, c, rd, e, cnt, fi, ps, hp, mhp, intox, comp, gent, sh, inv, ib, cn, ca, cd, cs, ci, npcs, nm, in) ->
                new GmTurnResult("The watchman nods warily.", "", List.of(), List.of(), "");

        SaveManager saveManager = new SaveManager(tempDir.resolve("saves"));
        GameEngine engine = new GameEngine(
                itemRepo, spatialGraph, saveManager, new NarrativeMemory(),
                injuredPlayer, GameEngine.defaultCompanion(), stubGm, new SocialAgent()
        );
        WorldAgent worldAgent = new WorldAgent(
                new NodeStore(tempDir.resolve("world_nodes.jsonl").toString()), null
        );

        GameSessionController controller = new GameSessionController(
                itemRepo, saveManager, worldAgent, engine, "Offline Mode"
        );

        List<GameSessionController.TerminalEntry> opening = controller.buildOpeningEntries();
        assertFalse(opening.isEmpty());
        assertTrue(opening.getFirst().text().contains("LONDON, NOVEMBER 1888"));

        // Co-located NPC pills show names only, never hidden scores
        List<String> coLocated = controller.getCoLocatedNpcNames();
        assertTrue(coLocated.contains("Arthur"));
        assertTrue(coLocated.contains("Dock Watchman"));
        assertTrue(coLocated.stream().noneMatch(n -> n.contains("trust") || n.contains("warmth")));

        // Use bandages from Inventory drawer
        GameSessionController.TurnOutcome heal = controller.useItem("carbolic_bandages");
        assertEquals(110, controller.getPlayer().health());
        assertEquals(1, controller.getPlayerInventoryItems().size());
        assertTrue(heal.entries().stream().anyMatch(e -> e.kind() == GameSessionController.EntryKind.SUCCESS));

        // Save, move north via terminal, travel to Whitechapel via terminal, then quickload
        controller.quickSave();
        assertEquals(1, controller.listSavedGames().size());

        controller.submitInput("north");
        assertEquals(1, controller.getPlayer().y());
        assertEquals("1888-11-09 22:20", controller.getClock().formatted());

        controller.submitInput("/travel Whitechapel");
        assertTrue(controller.getKnownMapLocations().stream().anyMatch(l -> l.title().contains("Whitechapel")));

        controller.quickLoad();
        assertEquals(0, controller.getPlayer().x());
        assertEquals(0, controller.getPlayer().y());
    }
}
