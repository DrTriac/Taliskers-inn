package game.world;

import game.model.PlayerState;

/**
 * Input DTO for {@link WorldAgent}. Describes what the player wants to generate or travel toward.
 */
public record GenerationRequest(
        PlayerState player,
        String destinationName,     // null = explore nearby / no specific destination
        Layer targetLayer,          // generate up to this layer (default CITY)
        int maxNodes,               // hard cap per request (default 20, absolute max 100)
        boolean allowFictionalNames // fictional-but-plausible Victorian names
) {
    public GenerationRequest {
        targetLayer = targetLayer == null ? Layer.CITY : targetLayer;
        maxNodes = Math.max(1, Math.min(maxNodes, 100));
    }
}
