package game.gm;

import game.engine.SpatialGraph;
import game.model.PlayerState;
import game.repository.ItemRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

class GmToolsTest {

    @Test
    void searchContainerReturnsRealItemsAndRejectsHallucinatedContainers() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        PlayerState player = new PlayerState(100, 10, List.of("brass_watch"), 0, 0, 0);

        GmTools tools = new GmTools(graph, itemRepository, () -> player);

        String found = tools.searchContainer("rusted locker");
        assertTrue(found.contains("tallow_candle"));
        assertTrue(found.contains("lucifer_matches"));

        String missing = tools.searchContainer("golden_safe");
        assertTrue(missing.contains("does not exist"));
        assertTrue(missing.contains("rusted_locker"));
    }

    @Test
    void inspectObjectChecksRoomFeaturesContainersAndInventoryWithoutInventing() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        PlayerState player = new PlayerState(100, 10, List.of("brass_watch"), 0, 0, 0);

        GmTools tools = new GmTools(graph, itemRepository, () -> player);

        String lockerInspection = tools.inspectObject("rusted_locker");
        assertTrue(lockerInspection.contains("container"));

        String watchInspection = tools.inspectObject("brass_watch");
        assertTrue(watchInspection.contains("Brass Pocket Watch"));

        String teaChestsInspection = tools.inspectObject("tea-chests");
        assertTrue(teaChestsInspection.contains("Damp Warehouse"));

        String phantomInspection = tools.inspectObject("secret_trapdoor");
        assertTrue(phantomInspection.contains("No object, item, or feature matching"));
    }

    @Test
    void resolveSkillCheckUsesDeterministicD20RollAgainstDc() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        PlayerState player = new PlayerState(100, 10, List.of(), 0, 0, 0);

        // Fixed RNG returning 15 on nextInt(1, 21) -> d20=15
        GmTools fixed15 = new GmTools(graph, itemRepository, () -> player, new Random() {
            @Override
            public int nextInt(int origin, int bound) {
                return 15;
            }
        });
        String pass = fixed15.resolveSkillCheck("player", "lockpicking", 12);
        assertTrue(pass.contains("d20=15"));
        assertTrue(pass.contains("dc=12"));
        assertTrue(pass.contains("outcome=SUCCESS"));

        String fail = fixed15.resolveSkillCheck("player", "lockpicking", 18);
        assertTrue(fail.contains("d20=15"));
        assertTrue(fail.contains("dc=18"));
        assertTrue(fail.contains("outcome=FAILURE"));

        // Fixed RNG returning 20 -> CRITICAL_SUCCESS
        GmTools fixed20 = new GmTools(graph, itemRepository, () -> player, new Random() {
            @Override
            public int nextInt(int origin, int bound) {
                return 20;
            }
        });
        assertTrue(fixed20.resolveSkillCheck("Inspector Thorne", "perception", 25).contains("CRITICAL_SUCCESS"));
    }
}
