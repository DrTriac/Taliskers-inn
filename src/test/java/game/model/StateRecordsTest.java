package game.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StateRecordsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void recordsDefensivelyCopyCollections() {
        List<String> tags = new ArrayList<>(List.of("light_source", "wax"));
        Item item = new Item("tallow_candle", "Tallow Candle", tags, 1, "A mutton-fat dip.");
        tags.add("mutated");
        assertEquals(List.of("light_source", "wax"), item.tags());
        assertThrows(UnsupportedOperationException.class, () -> item.tags().add("extra"));

        List<String> chestItems = new ArrayList<>(List.of("brass_watch"));
        Map<String, List<String>> containers = new HashMap<>();
        containers.put("oak_desk", chestItems);
        Map<String, String> exits = new HashMap<>();
        exits.put("north", "whitechapel_lane");
        List<String> floor = new ArrayList<>(List.of("tallow_candle"));

        RoomNode room = new RoomNode(
                "baker_street_study",
                0, 0, 0,
                "Marylebone",
                "Gaslit Study",
                "Coal smoke clings to the velvet curtains.",
                exits,
                containers,
                floor
        );

        exits.put("south", "cellar");
        chestItems.add("pocket_derringer");
        floor.add("iron_crowbar");

        assertEquals(Map.of("north", "whitechapel_lane"), room.exits());
        assertEquals(List.of("brass_watch"), room.containers().get("oak_desk"));
        assertEquals(List.of("tallow_candle"), room.floorItemIds());
        assertThrows(UnsupportedOperationException.class, () -> room.exits().put("east", "alley"));
        assertThrows(UnsupportedOperationException.class, () -> room.containers().get("oak_desk").add("hack"));
        assertThrows(UnsupportedOperationException.class, () -> room.floorItemIds().add("hack"));
    }

    @Test
    void playerCompanionAndGmResultRoundTripThroughJackson() throws Exception {
        PlayerState player = new PlayerState(100, 14, List.of("brass_watch", "lucifer_matches"), 2, -1, 0);
        CompanionState companion = new CompanionState("Inspector Thorne", "Scotland Yard Detective", "guarded", List.of("bobbies_truncheon"));
        GmTurnResult turn = new GmTurnResult(
                "Fog curls around the iron railings.",
                "Best keep your lantern shuttered.",
                List.of("smell of coal smoke", "distant hansom wheels"),
                List.of("examine oak_desk", "go north"),
                ""
        );

        PlayerState decodedPlayer = objectMapper.readValue(objectMapper.writeValueAsString(player), PlayerState.class);
        CompanionState decodedCompanion = objectMapper.readValue(objectMapper.writeValueAsString(companion), CompanionState.class);
        GmTurnResult decodedTurn = objectMapper.readValue(objectMapper.writeValueAsString(turn), GmTurnResult.class);

        assertEquals(player, decodedPlayer);
        assertEquals(companion, decodedCompanion);
        assertEquals(turn, decodedTurn);
    }

    @Test
    void customStatsZeroMetersAndItemBonusesRoundTripThroughJackson() throws Exception {
        CharacterStats custom = new CharacterStats(15, 13, 14, 11, 9);
        PlayerState player = new PlayerState(
                80, 120, 75, 0, 0, custom, 22,
                List.of("victorian_skeleton_key", "talisker_whisky"), 3, 4, 0
        );
        Item item = new Item(
                "custom_tonic", "Apothecary Tonic", List.of("medical", "consumable"), 2,
                "Bitter restorative.", Map.of("medicine", 2), Map.of("health", 15, "intoxication", -10)
        );

        PlayerState decodedPlayer = objectMapper.readValue(objectMapper.writeValueAsString(player), PlayerState.class);
        Item decodedItem = objectMapper.readValue(objectMapper.writeValueAsString(item), Item.class);

        assertEquals(player, decodedPlayer);
        assertEquals(0, decodedPlayer.gentleman());
        assertEquals(0, decodedPlayer.composure());
        assertEquals(item, decodedItem);
        assertEquals(2, decodedItem.bonusFor("medicine"));
        assertEquals(15, decodedItem.meterEffects().get("health"));
    }
}
