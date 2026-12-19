package dev.minephone;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CallWalkTest {
    @Test void oppositeDirectionsCancelInsteadOfDoubling() {
        var state = new CallWalk(true, true, true, true, false, false);
        assertEquals(0f, state.forward(1f));
        assertEquals(0f, state.strafe(1f));
    }

    @Test void impulsesFollowVanillaAndRespectSlowdown() {
        var state = new CallWalk(true, false, false, true, true, false);
        assertEquals(1f, state.forward(1f));
        assertEquals(-1f, state.strafe(1f));
        assertEquals(.3f, state.forward(.3f));
        assertEquals(-.3f, state.strafe(.3f));
        assertTrue(state.jump());
        assertFalse(state.sneak());
    }

    @Test void noStuckMovementWithNoKeysHeld() {
        var state = new CallWalk(false, false, false, false, false, false);
        assertEquals(0f, state.forward(1f));
        assertEquals(0f, state.strafe(1f));
        assertFalse(state.jump());
        assertFalse(state.sneak());
    }
}
