package game.repository;

import game.model.CharacterStats;
import game.model.NpcProfile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Fixed stat blocks for companions and recurring Victorian London NPCs.
 */
public class NpcRegistry {

    public static final CharacterStats ARTHUR_STATS = new CharacterStats(14, 11, 14, 15, 11);
    public static final int ARTHUR_GENTLEMAN = 45;

    private final Map<String, NpcProfile> profilesById = new LinkedHashMap<>();

    public NpcRegistry() {
        register(new NpcProfile(
                "arthur",
                "Arthur",
                "Former Bow Street Runner",
                ARTHUR_STATS,
                ARTHUR_STATS.maxHealth(),
                ARTHUR_GENTLEMAN
        ));
        register(new NpcProfile(
                "inspector_thorne",
                "Inspector Thorne",
                "Scotland Yard Detective",
                new CharacterStats(12, 12, 12, 16, 15),
                110,
                65
        ));
        register(new NpcProfile(
                "barkeep_talisker",
                "Barkeep Talisker",
                "Proprietor of Talisker's Inn",
                new CharacterStats(13, 10, 15, 13, 11),
                125,
                40
        ));
        register(new NpcProfile(
                "dock_watchman",
                "Dock Watchman",
                "Wapping Basin Night Watch",
                new CharacterStats(13, 10, 13, 12, 9),
                115,
                35
        ));
        register(new NpcProfile(
                "street_urchin",
                "Street Urchin",
                "East End Mudlark",
                new CharacterStats(7, 16, 10, 13, 10),
                100,
                20
        ));
        register(new NpcProfile(
                "society_gentleman",
                "Mayfair Gentleman",
                "West End Clubman",
                new CharacterStats(9, 10, 10, 12, 14),
                100,
                90
        ));
    }

    private void register(NpcProfile profile) {
        profilesById.put(normalize(profile.id()), profile);
    }

    /** Returns all registered fixed-stat NPC profiles in insertion order. */
    public List<NpcProfile> findAll() {
        return List.copyOf(profilesById.values());
    }

    /**
     * Looks up a fixed NPC profile by ID, exact display name, or partial name match
     * (e.g. {@code "Thorne"} matches {@code "Inspector Thorne"}).
     */
    public Optional<NpcProfile> findByActorName(String actor) {
        if (actor == null || actor.isBlank()) {
            return Optional.empty();
        }
        String query = normalize(actor);
        NpcProfile exact = profilesById.get(query);
        if (exact != null) {
            return Optional.of(exact);
        }
        for (NpcProfile profile : profilesById.values()) {
            String nameNorm = normalize(profile.name());
            if (nameNorm.equals(query) || nameNorm.contains(query) || query.contains(nameNorm)) {
                return Optional.of(profile);
            }
        }
        return Optional.empty();
    }

    private static String normalize(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
