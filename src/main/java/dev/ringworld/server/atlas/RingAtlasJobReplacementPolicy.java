package dev.ringworld.server.atlas;

import dev.ringworld.world.atlas.pregen.AtlasPregenerationState;

import java.util.Objects;

/**
 * Pure ownership rule for replacing the one world-owned atlas job.
 */
public final class RingAtlasJobReplacementPolicy {
    public static final String OUTSTANDING_REQUEST_MESSAGE = "the previous atlas generation is still releasing its chunk ticket; retry shortly";

    public enum Decision {
        REUSE, REPLACE, BLOCK_OUTSTANDING_REQUEST
    }

    public static Decision decide(AtlasPregenerationState state, boolean replaceIdleForHeadless, boolean ownsOutstandingRequest) {
        Objects.requireNonNull(state, "state");
        if (replaceIdleForHeadless && state != AtlasPregenerationState.IDLE) {
            throw new IllegalArgumentException("only an idle job can use the headless replacement path");
        }
        boolean replacementCandidate = state.isTerminal() || replaceIdleForHeadless;
        if (!replacementCandidate) return Decision.REUSE;
        return ownsOutstandingRequest ? Decision.BLOCK_OUTSTANDING_REQUEST : Decision.REPLACE;
    }
}
