package game.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Immutable snapshot of the player's deterministic attributes, dynamic meters,
 * inventory, and world coordinates.
 */
public record PlayerState(
        int health,
        int maxHealth,
        int intoxication,
        int composure,
        int gentleman,
        CharacterStats stats,
        int shillings,
        List<String> inventory,
        int x,
        int y,
        int z
) {
    public static final int DEFAULT_INTOXICATION = 0;
    public static final int DEFAULT_COMPOSURE = 100;
    public static final int DEFAULT_GENTLEMAN = 50;

    public PlayerState {
        stats = stats == null ? CharacterStats.DEFAULT_AVERAGE : stats;
        maxHealth = maxHealth <= 0 ? stats.maxHealth() : maxHealth;
        if (health < 0 || health > maxHealth) {
            throw new IllegalArgumentException(
                    "Player health must be between 0 and " + maxHealth + ": " + health);
        }
        validateMeter("intoxication", intoxication);
        validateMeter("composure", composure);
        validateMeter("gentleman", gentleman);
        if (shillings < 0) {
            throw new IllegalArgumentException("Player shillings must not be negative: " + shillings);
        }
        inventory = inventory == null ? List.of() : List.copyOf(inventory);
    }

    /**
     * Backwards-compatible constructor defaulting stats to averages (10s) and meters to starting baselines.
     */
    public PlayerState(int health, int shillings, List<String> inventory, int x, int y, int z) {
        this(
                health,
                Math.max(CharacterStats.DEFAULT_AVERAGE.maxHealth(), health),
                DEFAULT_INTOXICATION,
                DEFAULT_COMPOSURE,
                DEFAULT_GENTLEMAN,
                CharacterStats.DEFAULT_AVERAGE,
                shillings,
                inventory,
                x, y, z
        );
    }

    /**
     * Creates a starting player with chosen D&D 1-20 attributes and baseline meters
     * (full health from CON, 0% intoxication, 100% composure, 50% gentleman).
     */
    public static PlayerState withStartingStats(
            CharacterStats stats,
            int shillings,
            List<String> inventory,
            int x,
            int y,
            int z
    ) {
        CharacterStats safeStats = stats == null ? CharacterStats.DEFAULT_AVERAGE : stats;
        int maxHp = safeStats.maxHealth();
        return new PlayerState(
                maxHp,
                maxHp,
                DEFAULT_INTOXICATION,
                DEFAULT_COMPOSURE,
                DEFAULT_GENTLEMAN,
                safeStats,
                shillings,
                inventory,
                x, y, z
        );
    }

    /**
     * Jackson deserializer using boxed {@link Integer} fields so legacy saves missing newer
     * meter fields default cleanly while explicit {@code 0} values are preserved.
     */
    @JsonCreator
    static PlayerState fromJson(
            @JsonProperty("health") int health,
            @JsonProperty("maxHealth") Integer maxHealth,
            @JsonProperty("intoxication") Integer intoxication,
            @JsonProperty("composure") Integer composure,
            @JsonProperty("gentleman") Integer gentleman,
            @JsonProperty("stats") CharacterStats stats,
            @JsonProperty("shillings") int shillings,
            @JsonProperty("inventory") List<String> inventory,
            @JsonProperty("x") int x,
            @JsonProperty("y") int y,
            @JsonProperty("z") int z
    ) {
        CharacterStats resolvedStats = stats == null ? CharacterStats.DEFAULT_AVERAGE : stats;
        int resolvedMaxHp = maxHealth != null ? maxHealth : Math.max(resolvedStats.maxHealth(), health);
        int resolvedIntox = intoxication != null ? intoxication : DEFAULT_INTOXICATION;
        int resolvedComposure = composure != null ? composure : DEFAULT_COMPOSURE;
        int resolvedGentleman = gentleman != null ? gentleman : DEFAULT_GENTLEMAN;
        return new PlayerState(
                health,
                resolvedMaxHp,
                resolvedIntox,
                resolvedComposure,
                resolvedGentleman,
                resolvedStats,
                shillings,
                inventory,
                x, y, z
        );
    }

    private static void validateMeter(String name, int value) {
        if (value < 0 || value > 100) {
            throw new IllegalArgumentException("Player " + name + " must be between 0 and 100: " + value);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /** Returns a copy of this player moved to new world coordinates. */
    public PlayerState withCoordinates(int newX, int newY, int newZ) {
        return new PlayerState(
                health, maxHealth, intoxication, composure, gentleman, stats,
                shillings, inventory, newX, newY, newZ
        );
    }

    /** Returns a copy of this player with an updated inventory list. */
    public PlayerState withInventory(List<String> newInventory) {
        return new PlayerState(
                health, maxHealth, intoxication, composure, gentleman, stats,
                shillings, newInventory, x, y, z
        );
    }

    /**
     * Adjusts dynamic meters atomically and clamps within valid bounds.
     * Rising intoxication automatically erodes the Gentleman stat unless an explicit gentlemanDelta is supplied.
     */
    public PlayerState withMetersAdjusted(
            int healthDelta,
            int intoxicationDelta,
            int composureDelta,
            int gentlemanDelta
    ) {
        int nextHealth = clamp(health + healthDelta, 0, maxHealth);
        int nextIntox = clamp(intoxication + intoxicationDelta, 0, 100);
        int nextComposure = clamp(composure + composureDelta, 0, 100);
        int effectiveGentlemanDelta = gentlemanDelta;
        if (intoxicationDelta > 0 && gentlemanDelta == 0) {
            effectiveGentlemanDelta = -(intoxicationDelta / 2);
        }
        int nextGentleman = clamp(gentleman + effectiveGentlemanDelta, 0, 100);
        return new PlayerState(
                nextHealth, maxHealth, nextIntox, nextComposure, nextGentleman, stats,
                shillings, inventory, x, y, z
        );
    }

    /**
     * d20 modifier derived from the Gentleman percentage (-5 at 0% to +5 at 100%, 0 at 50%).
     */
    public int gentlemanModifier() {
        return Math.floorDiv(gentleman - 50, 10);
    }

    /**
     * Penalty applied to Dexterity, Wisdom, and Intelligence checks due to intoxication.
     */
    public int intoxicationPenalty() {
        if (intoxication < 20) {
            return 0;
        }
        if (intoxication < 50) {
            return -1;
        }
        if (intoxication < 80) {
            return -2;
        }
        return -3;
    }

    /** Human-readable sobriety tier for UI and prompt output. */
    public String intoxicationStateLabel() {
        if (intoxication < 20) {
            return "Sober";
        }
        if (intoxication < 50) {
            return "Tipsy";
        }
        if (intoxication < 80) {
            return "Drunk";
        }
        return "Heavily Intoxicated";
    }

    /** Returns the social-polish tier label corresponding to the player's Gentleman percentage. */
    public String gentlemanTierLabel() {
        if (gentleman >= 91) {
            return "Elite & Royal Court Etiquette";
        }
        if (gentleman >= 80) {
            return "High Society Etiquette";
        }
        if (gentleman >= 60) {
            return "Polished Victorian Politeness";
        }
        if (gentleman >= 40) {
            return "Mild Victorian Polish";
        }
        if (gentleman >= 20) {
            return "Unvarnished & Rough";
        }
        return "Unfiltered & Disheveled";
    }

    /**
     * Formats prompt instructions telling the Game Master how heavily to filter and adapt
     * what the player typed based on their current Gentleman percentage.
     */
    public String gentlemanFilterGuidance() {
        if (gentleman >= 91) {
            return gentleman + "% (" + gentlemanTierLabel()
                    + "): Adapt the player's typed speech, actions, and movement to the very upper echelons of 1888 society—aristocratic, courtly, and impeccably composed etiquette suited to peers, Mayfair salons, and royalty.";
        }
        if (gentleman >= 80) {
            return gentleman + "% (" + gentlemanTierLabel()
                    + "): Adapt the player's typed speech, actions, and movement into refined, period-specific 1888 high-society Victorian etiquette and polished bearing.";
        }
        if (gentleman >= 60) {
            return gentleman + "% (" + gentlemanTierLabel()
                    + "): Adapt the player's typed phrasing and bearing toward courteous 1888 Victorian social etiquette.";
        }
        if (gentleman >= 40) {
            return gentleman + "% (" + gentlemanTierLabel()
                    + "): Only slightly adjust what the player typed to match ordinary 1888 Victorian politeness; preserve their intent and directness.";
        }
        if (gentleman >= 20) {
            return gentleman + "% (" + gentlemanTierLabel()
                    + "): Use very little filter; let blunt speech stand and portray actions and movement as unpolished and rough.";
        }
        return gentleman + "% (" + gentlemanTierLabel()
                + "): No etiquette filter; portray speech, actions, and movement as crude, unvarnished, clumsy, or slurred.";
    }
}
