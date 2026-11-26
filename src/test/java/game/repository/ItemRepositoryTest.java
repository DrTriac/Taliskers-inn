package game.repository;

import game.model.Item;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemRepositoryTest {

    @Test
    void loadsAtLeastTenVictorianItemsOnStartup() {
        ItemRepository repository = new ItemRepository();

        assertTrue(repository.count() >= 10, "Expected at least 10 items in data/items.json");
        assertTrue(repository.existsById("laudanum_tincture"));
        assertTrue(repository.existsById("pocket_derringer"));
        assertTrue(repository.existsById("tallow_candle"));
        assertTrue(repository.existsById("lucifer_matches"));
        assertTrue(repository.existsById("iron_crowbar"));
        assertTrue(repository.existsById("brass_watch"));
    }

    @Test
    void findsItemByIdOrEmptyWhenMissing() {
        ItemRepository repository = new ItemRepository();

        Optional<Item> derringer = repository.findById("pocket_derringer");
        assertTrue(derringer.isPresent());
        assertEquals("Pocket Derringer", derringer.get().name());
        assertTrue(derringer.get().tags().contains("firearm"));

        assertTrue(repository.findById("steam_powered_laser").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> repository.getById("steam_powered_laser"));
    }

    @Test
    void findsItemsBySingleAndMultipleTagsCaseInsensitively() {
        ItemRepository repository = new ItemRepository();

        List<Item> lightSources = repository.findByTag("LIGHT_SOURCE");
        assertEquals(2, lightSources.size());
        assertTrue(lightSources.stream().anyMatch(i -> i.id().equals("tallow_candle")));
        assertTrue(lightSources.stream().anyMatch(i -> i.id().equals("bulls_eye_lantern")));

        List<Item> medicalOrValuable = repository.findByAnyTag(List.of("medical", "valuable"));
        assertEquals(4, medicalOrValuable.size());

        List<Item> concealableWeapons = repository.findByAllTags(List.of("weapon", "concealable"));
        assertEquals(1, concealableWeapons.size());
        assertEquals("pocket_derringer", concealableWeapons.getFirst().id());

        assertFalse(repository.findByTag("nonexistent_tag").stream().findAny().isPresent());
    }
}
