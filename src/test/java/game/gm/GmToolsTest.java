package game.gm;

import game.engine.GameEngine;
import game.engine.SpatialGraph;
import game.model.CharacterStats;
import game.model.CompanionState;
import game.model.PlayerState;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @Test
    void resolveSkillCheckAppliesDndModifiersItemBonusesIntoxicationAndFixedNpcStats() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        CharacterStats rogueStats = new CharacterStats(10, 14, 10, 12, 10); // DEX +2, WIS +1
        PlayerState player = new PlayerState(
                100, 100, 50, 100, 80, rogueStats, 20,
                List.of("victorian_skeleton_key", "silver_snuffbox"),
                0, 0, 0
        );
        CompanionState arthur = GameEngine.defaultCompanion(); // STR 14 (+2)

        Random fixed10 = new Random() {
            @Override
            public int nextInt(int origin, int bound) {
                return 10;
            }
        };

        GmTools tools = new GmTools(
                graph,
                itemRepository,
                () -> player,
                updated -> {},
                () -> arthur,
                new NpcRegistry(),
                fixed10
        );

        // Player lockpicking: d20(10) + DEX(+2) + skeleton_key(+2) + drunk(-2) = 12 vs DC 12 -> SUCCESS
        String lockpick = tools.resolveSkillCheck("player", "lockpicking", 12);
        assertTrue(lockpick.contains("statMod=+2"));
        assertTrue(lockpick.contains("itemBonus=+2"));
        assertTrue(lockpick.contains("intoxPenalty=-2"));
        assertTrue(lockpick.contains("total=12"));
        assertTrue(lockpick.contains("outcome=SUCCESS"));

        // Player persuasion (Gentleman 80% -> +3, silver_snuffbox -> +2): 10 + 3 + 2 = 15
        String persuasion = tools.resolveSkillCheck("player", "persuasion", 15);
        assertTrue(persuasion.contains("statMod=+3"));
        assertTrue(persuasion.contains("itemBonus=+2"));
        assertTrue(persuasion.contains("total=15"));
        assertTrue(persuasion.contains("outcome=SUCCESS"));

        // Arthur fixed STR 14 (+2): 10 + 2 = 12
        String arthurForce = tools.resolveSkillCheck("Arthur", "strength", 12);
        assertTrue(arthurForce.contains("statMod=+2"));
        assertTrue(arthurForce.contains("total=12"));
        assertTrue(arthurForce.contains("outcome=SUCCESS"));

        // Inspector Thorne fixed WIS 16 (+3): 10 + 3 = 13
        String thorneNotice = tools.resolveSkillCheck("Inspector Thorne", "perception", 13);
        assertTrue(thorneNotice.contains("statMod=+3"));
        assertTrue(thorneNotice.contains("total=13"));
        assertTrue(thorneNotice.contains("outcome=SUCCESS"));
    }

    @Test
    void adjustPlayerMetersUpdatesStateAndErodesGentlemanOnIntoxication() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        AtomicReference<PlayerState> playerRef = new AtomicReference<>(
                PlayerState.withStartingStats(CharacterStats.DEFAULT_AVERAGE, 12, List.of("brass_watch"), 0, 0, 0)
        );
        GmTools tools = new GmTools(
                graph,
                itemRepository,
                playerRef::get,
                playerRef::set,
                () -> null,
                new NpcRegistry()
        );

        String result = tools.adjustPlayerMeters(-10, 40, -15, 0, "brawl and gin at the docks");
        assertTrue(result.contains("Health=100->90/100"));
        assertTrue(result.contains("Intoxication=0->40/100"));
        assertTrue(result.contains("Composure=100->85/100"));
        assertTrue(result.contains("Gentleman=50%->30%"));

        assertEquals(90, playerRef.get().health());
        assertEquals(40, playerRef.get().intoxication());
        assertEquals(85, playerRef.get().composure());
        assertEquals(30, playerRef.get().gentleman());

        String statsSummary = tools.inspectPlayerStats();
        assertTrue(statsSummary.contains("Brass Pocket Watch"));
        assertTrue(statsSummary.contains("Gentleman=30%"));
    }
}
