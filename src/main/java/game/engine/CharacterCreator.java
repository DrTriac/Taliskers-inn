package game.engine;

import game.model.CharacterArchetype;
import game.model.CharacterStats;
import game.model.PlayerState;

import java.io.PrintWriter;
import java.util.Optional;
import java.util.function.Function;

/**
 * Interactive character creation flow configuring the player's fixed D&D 1-20 attributes
 * before entering 1888 London. Game-level starting settings use balanced averages.
 */
public final class CharacterCreator {

    public static final int CUSTOM_POINT_BUDGET = 60;
    public static final int CUSTOM_MIN_STAT = 6;
    public static final int CUSTOM_MAX_STAT = 18;

    private CharacterCreator() {
    }

    /**
     * Prompts the user via {@code promptFn} to pick a Victorian preset or allocate custom D&D 1-20 stats.
     * Pressing Enter on the main choice defaults to Average Londoner (all 10s).
     */
    public static PlayerState runCreation(Function<String, String> promptFn, PrintWriter out) {
        out.println("=== CHARACTER CREATION (1888 LONDON) ===");
        out.println("Attributes use a D&D 1-20 scale (fixed for the adventure; no leveling).");
        out.println("Starting meters default to averages: 50% Gentleman, 0% Intoxication, 100% Composure, 12s.");
        out.println();

        CharacterArchetype[] archetypes = CharacterArchetype.values();
        for (int i = 0; i < archetypes.length; i++) {
            CharacterArchetype a = archetypes[i];
            out.printf("  [%d] %s — %s (%s)%n", i + 1, a.title(), a.summary(), a.stats().formatCompact());
        }
        int customOption = archetypes.length + 1;
        out.printf("  [%d] Custom Point-Buy — Allocate %d points across STR, DEX, CON, WIS, INT (%d-%d each)%n",
                customOption, CUSTOM_POINT_BUDGET, CUSTOM_MIN_STAT, CUSTOM_MAX_STAT);
        out.println();
        out.flush();

        while (true) {
            String raw = promptFn.apply("Choose background [1-" + customOption + ", Enter=1]: ");
            if (raw == null || raw.isBlank()) {
                CharacterStats stats = CharacterArchetype.AVERAGE_LONDONER.stats();
                out.println("Selected: " + CharacterArchetype.AVERAGE_LONDONER.title() + " (" + stats.formatCompact() + ")");
                out.println();
                return GameEngine.defaultPlayer(stats);
            }

            String trimmed = raw.trim();
            if (trimmed.equals(Integer.toString(customOption)) || trimmed.equalsIgnoreCase("custom")) {
                CharacterStats customStats = promptCustomStats(promptFn, out);
                out.println("Created custom investigator: " + customStats.formatCompact());
                out.println();
                return GameEngine.defaultPlayer(customStats);
            }

            Optional<CharacterArchetype> chosen = CharacterArchetype.fromChoice(trimmed);
            if (chosen.isPresent()) {
                CharacterStats stats = chosen.get().stats();
                out.println("Selected: " + chosen.get().title() + " (" + stats.formatCompact() + ")");
                out.println();
                return GameEngine.defaultPlayer(stats);
            }

            out.println("Invalid selection '" + trimmed + "'. Enter 1-" + customOption + ".");
            out.flush();
        }
    }

    private static CharacterStats promptCustomStats(Function<String, String> promptFn, PrintWriter out) {
        while (true) {
            int remaining = CUSTOM_POINT_BUDGET;
            out.printf("Distribute %d points across 5 stats (%d-%d per stat).%n",
                    CUSTOM_POINT_BUDGET, CUSTOM_MIN_STAT, CUSTOM_MAX_STAT);
            out.flush();

            // Allocate the first four attributes interactively; the final stat receives the remainder
            int str = readBoundedStat(promptFn, out, "Strength", 4, remaining);
            remaining -= str;
            int dex = readBoundedStat(promptFn, out, "Dexterity", 3, remaining);
            remaining -= dex;
            int con = readBoundedStat(promptFn, out, "Constitution", 2, remaining);
            remaining -= con;
            int wis = readBoundedStat(promptFn, out, "Wisdom", 1, remaining);
            remaining -= wis;

            if (remaining >= CUSTOM_MIN_STAT && remaining <= CUSTOM_MAX_STAT) {
                out.printf("  Intelligence automatically receives remaining %d points.%n", remaining);
                return new CharacterStats(str, dex, con, wis, remaining);
            }

            out.printf("Remaining points for Intelligence (%d) must be between %d and %d. Let's try again.%n",
                    remaining, CUSTOM_MIN_STAT, CUSTOM_MAX_STAT);
            out.flush();
        }
    }

    /**
     * Prompts for one stat while ensuring enough budget remains (or isn't exceeded)
     * for all subsequent stats to stay within {@code [CUSTOM_MIN_STAT, CUSTOM_MAX_STAT]}.
     */
    private static int readBoundedStat(
            Function<String, String> promptFn,
            PrintWriter out,
            String statName,
            int statsAfterThis,
            int remainingPool
    ) {
        int minAllowed = Math.max(CUSTOM_MIN_STAT, remainingPool - statsAfterThis * CUSTOM_MAX_STAT);
        int maxAllowed = Math.min(CUSTOM_MAX_STAT, remainingPool - statsAfterThis * CUSTOM_MIN_STAT);
        int suggested = Math.max(minAllowed, Math.min(maxAllowed, remainingPool / (statsAfterThis + 1)));

        while (true) {
            String raw = promptFn.apply(String.format(
                    "  %s (%d-%d, pool left %d, Enter=%d): ",
                    statName, minAllowed, maxAllowed, remainingPool, suggested
            ));
            if (raw == null || raw.isBlank()) {
                return suggested;
            }
            try {
                int val = Integer.parseInt(raw.trim());
                if (val >= minAllowed && val <= maxAllowed) {
                    return val;
                }
                out.printf("  Please enter a number between %d and %d.%n", minAllowed, maxAllowed);
            } catch (NumberFormatException e) {
                out.println("  Please enter a valid whole number.");
            }
            out.flush();
        }
    }
}
