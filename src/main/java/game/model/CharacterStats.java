package game.model;

import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Immutable D&D-style 1-20 core attribute block (fixed after character creation; no leveling).
 */
public record CharacterStats(
        int strength,
        int dexterity,
        int constitution,
        int wisdom,
        int intelligence
) {
    public static final int MIN_SCORE = 1;
    public static final int MAX_SCORE = 20;
    public static final int AVERAGE_SCORE = 10;

    public static final CharacterStats DEFAULT_AVERAGE = new CharacterStats(10, 10, 10, 10, 10);

    /**
     * Core D&amp;D-style attributes (Charisma is intentionally omitted in favor of the
     * dynamic Gentleman percentage meter on {@link PlayerState}).
     */
    public enum Stat {
        STRENGTH("Strength", "STR"),
        DEXTERITY("Dexterity", "DEX"),
        CONSTITUTION("Constitution", "CON"),
        WISDOM("Wisdom", "WIS"),
        INTELLIGENCE("Intelligence", "INT");

        private final String displayName;
        private final String abbreviation;

        Stat(String displayName, String abbreviation) {
            this.displayName = displayName;
            this.abbreviation = abbreviation;
        }

        public String displayName() {
            return displayName;
        }

        public String abbreviation() {
            return abbreviation;
        }

        /**
         * Maps a D&amp;D attribute name or common Victorian skill name to its governing {@link Stat}.
         */
        public static Optional<Stat> resolve(String rawAttributeOrSkill) {
            if (rawAttributeOrSkill == null || rawAttributeOrSkill.isBlank()) {
                return Optional.empty();
            }
            String key = rawAttributeOrSkill.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
            return switch (key) {
                case "strength", "str", "grit", "brawn", "athletics", "brawling", "forcing", "prying",
                        "lifting", "melee", "intimidation_physical" -> Optional.of(STRENGTH);
                case "dexterity", "dex", "finesse", "agility", "stealth", "sneak", "sneaking",
                        "lockpicking", "sleight_of_hand", "pickpocket", "dodge", "acrobatics",
                        "firearms", "shooting" -> Optional.of(DEXTERITY);
                case "constitution", "con", "endurance", "stamina", "fortitude", "tolerance",
                        "resilience", "vitality" -> Optional.of(CONSTITUTION);
                case "wisdom", "wis", "observation", "perception", "insight", "navigation",
                        "streetwise", "survival", "tracking", "sense_motive", "instinct" -> Optional.of(WISDOM);
                case "intelligence", "int", "reason", "investigation", "deduction", "medicine",
                        "forensics", "lore", "history", "mechanics", "alchemy", "reading" -> Optional.of(INTELLIGENCE);
                default -> Optional.empty();
            };
        }
    }

    public CharacterStats {
        validateScore("strength", strength);
        validateScore("dexterity", dexterity);
        validateScore("constitution", constitution);
        validateScore("wisdom", wisdom);
        validateScore("intelligence", intelligence);
    }

    private static void validateScore(String name, int value) {
        if (value < MIN_SCORE || value > MAX_SCORE) {
            throw new IllegalArgumentException(
                    "Stat '" + name + "' must be between " + MIN_SCORE + " and " + MAX_SCORE + ": " + value);
        }
    }

    /**
     * Standard D&amp;D d20 modifier: {@code floor((score - 10) / 2)}.
     */
    public static int modifier(int score) {
        return Math.floorDiv(score - 10, 2);
    }

    public int score(Stat stat) {
        return switch (stat) {
            case STRENGTH -> strength;
            case DEXTERITY -> dexterity;
            case CONSTITUTION -> constitution;
            case WISDOM -> wisdom;
            case INTELLIGENCE -> intelligence;
        };
    }

    public int modifier(Stat stat) {
        return modifier(score(stat));
    }

    /**
     * Resolves the score for an attribute or mapped skill name.
     */
    public OptionalInt scoreFor(String attributeOrSkill) {
        return Stat.resolve(attributeOrSkill)
                .map(stat -> OptionalInt.of(score(stat)))
                .orElseGet(OptionalInt::empty);
    }

    /**
     * Resolves the d20 modifier for an attribute or mapped skill name.
     */
    public OptionalInt modifierFor(String attributeOrSkill) {
        return Stat.resolve(attributeOrSkill)
                .map(stat -> OptionalInt.of(modifier(stat)))
                .orElseGet(OptionalInt::empty);
    }

    /**
     * Derives maximum Health from Constitution ({@code 100 + (CON - 10) * 5}, minimum 20).
     */
    public int maxHealth() {
        return Math.max(20, 100 + (constitution - 10) * 5);
    }

    /** Formats all five D&amp;D scores and modifiers on one compact line for prompts and {@code /stats}. */
    public String formatCompact() {
        return String.format(
                Locale.ROOT,
                "STR %d (%s), DEX %d (%s), CON %d (%s), WIS %d (%s), INT %d (%s)",
                strength, formatMod(modifier(Stat.STRENGTH)),
                dexterity, formatMod(modifier(Stat.DEXTERITY)),
                constitution, formatMod(modifier(Stat.CONSTITUTION)),
                wisdom, formatMod(modifier(Stat.WISDOM)),
                intelligence, formatMod(modifier(Stat.INTELLIGENCE))
        );
    }

    /** Formats a signed modifier string (e.g. {@code +2}, {@code +0}, {@code -1}). */
    public static String formatMod(int mod) {
        return mod >= 0 ? "+" + mod : Integer.toString(mod);
    }
}
