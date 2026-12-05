package game.world;

/**
 * Central configuration for all world generation rules.
 * <p>
 * These rules keep the generated world <b>scalable</b>, <b>lightweight</b>, and
 * <b>historically plausible</b> (fictional-but-believable Victorian London, 1888).
 * <p>
 * The agent must never bypass these rules. The LLM proposes; the validator enforces.
 */
public final class GenerationRules {

    /** Hard cap on total world nodes (keeps the JSONL store lightweight). */
    public static final int MAX_TOTAL_NODES = 10_000;

    /** Maximum nodes the agent may generate in a single request. */
    public static final int MAX_NODES_PER_REQUEST = 50;

    /** Maximum description length in characters (keeps nodes lightweight). */
    public static final int MAX_DESCRIPTION_CHARS = 300;

    /** Maximum name length in characters. */
    public static final int MAX_NAME_CHARS = 60;

    /** Coordinate grid bounds (prevents runaway coordinate drift). */
    public static final int COORD_MIN = -1000;
    public static final int COORD_MAX = 1000;

    /** Maximum search radius when looking for nearby places (/ask, /whereami). */
    public static final int NEARBY_RADIUS = 5;

    /** Whether fictional-but-plausible names are allowed (always true for this fork). */
    public static final boolean ALLOW_FICTIONAL_NAMES = true;

    /** Whether anachronistic terms are strictly prohibited. */
    public static final boolean STRICT_ERA_LOCK = true;

    private GenerationRules() { /* constants only */ }
}
