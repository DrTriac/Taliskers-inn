package game.world;

/**
 * Vertical layering of the world model.
 * <p>
 * ROOM (inside) &rarr; STREET &rarr; DISTRICT &rarr; CITY (London)
 * <p>
 * When a player occupies a ROOM, the agent loads up to CITY, i.e. n+3 layers.
 */
public enum Layer {
    ROOM(0, "room"),
    STREET(1, "street"),
    DISTRICT(2, "district"),
    CITY(3, "city");

    private final int level;
    private final String label;

    Layer(int level, String label) {
        this.level = level;
        this.label = label;
    }

    public int level() { return level; }
    public String label() { return label; }

    /**
     * The layer that contains this one (null for CITY).
     */
    public Layer parent() {
        return switch (this) {
            case STREET -> DISTRICT;
            case DISTRICT -> CITY;
            default -> null;
        };
    }

    /**
     * The layer contained by this one (null for ROOM).
     */
    public Layer child() {
        return switch (this) {
            case CITY -> DISTRICT;
            case DISTRICT -> STREET;
            case STREET -> ROOM;
            default -> null;
        };
    }

    /**
     * Number of layers between this layer and CITY.
     * ROOM returns 3, STREET returns 2, DISTRICT returns 1, CITY returns 0.
     */
    public int layersToCity() {
        return CITY.level() - this.level();
    }
}
