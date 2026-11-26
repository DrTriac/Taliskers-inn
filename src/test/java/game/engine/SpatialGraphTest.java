package game.engine;

import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialGraphTest {

    @Test
    void seedsLondonDocksStartingRoomWithLockerItemsFromRepository() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);

        Optional<RoomNode> start = graph.getRoom(0, 0, 0);
        assertTrue(start.isPresent());
        RoomNode room = start.get();
        assertEquals("London Docks", room.district());
        assertEquals("0:0:0", SpatialGraph.coordinateKey(room.x(), room.y(), room.z()));
        assertTrue(room.containers().containsKey("rusted_locker"));

        List<String> lockerItems = room.containers().get("rusted_locker");
        assertEquals(2, lockerItems.size());
        lockerItems.forEach(itemId -> assertTrue(itemRepository.existsById(itemId)));
    }

    @Test
    void supportsDirectionalNavigationAcrossSixAxes() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);

        RoomNode alley = new RoomNode("wapping_alley", 0, 1, 0, "London Docks", "Wapping Alley",
                "Slick cobblestones.", Map.of(), Map.of(), List.of());
        RoomNode catwalk = new RoomNode("warehouse_loft", 0, 0, 1, "London Docks", "Timber Loft",
                "Creaking beams overhead.", Map.of(), Map.of(), List.of());
        RoomNode cellar = new RoomNode("smuggler_cellar", 0, 0, -1, "London Docks", "Flooded Cellar",
                "Brackish water laps the steps.", Map.of(), Map.of(), List.of());
        RoomNode pier = new RoomNode("wapping_pier", 1, 0, 0, "London Docks", "Rotting Pier",
                "Moored barges knock against the pilings.", Map.of(), Map.of(), List.of());

        graph.addRoom(alley);
        graph.addRoom(catwalk);
        graph.addRoom(cellar);
        graph.addRoom(pier);

        assertEquals("wapping_alley", graph.north(0, 0, 0).orElseThrow().id());
        assertEquals("london_docks_warehouse", graph.south(0, 1, 0).orElseThrow().id());
        assertEquals("wapping_pier", graph.east(0, 0, 0).orElseThrow().id());
        assertEquals("london_docks_warehouse", graph.west(1, 0, 0).orElseThrow().id());
        assertEquals("warehouse_loft", graph.up(0, 0, 0).orElseThrow().id());
        assertEquals("smuggler_cellar", graph.down(0, 0, 0).orElseThrow().id());

        PlayerState player = new PlayerState(100, 12, List.of("brass_watch"), 0, 0, 0);
        PlayerState moved = graph.movePlayer(player, "north").orElseThrow();
        assertEquals(0, moved.x());
        assertEquals(1, moved.y());
        assertEquals(0, moved.z());
        assertTrue(graph.move(0, 0, 0, "west").isEmpty());
    }
}
