package me.leoko.advancedban.bukkit.integration.chatsyncer;

import me.leoko.advancedban.utils.Punishment;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AdvancedBanMuteGateTest {

    @Test
    void agentWithoutAuthoritySnapshotFailsClosedWithoutLookingUpStorage() {
        FakeRuntime runtime = new FakeRuntime(true, false);
        MuteGate.Decision decision = new AdvancedBanMuteGate(runtime).evaluate(UUID.randomUUID());

        assertFalse(decision.isAllowed());
        assertTrue(decision.getReason().contains("temporarily locked"));
        assertFalse(runtime.lookupCalled);
    }

    @Test
    void readyAgentUsesPlayerIdAndAllowsWhenRuntimeMuteIsAbsent() {
        UUID playerId = UUID.randomUUID();
        FakeRuntime runtime = new FakeRuntime(true, true);
        MuteGate.Decision decision = new AdvancedBanMuteGate(runtime).evaluate(playerId);

        assertTrue(decision.isAllowed());
        assertTrue(runtime.lookupCalled);
        assertEquals(playerId, runtime.lastUuid);
    }

    @Test
    void agentWithoutSnapshotAllowsWhenFailClosedIsExplicitlyDisabled() {
        FakeRuntime runtime = new FakeRuntime(true, false, false);
        MuteGate.Decision decision = new AdvancedBanMuteGate(runtime).evaluate(UUID.randomUUID());

        assertTrue(decision.isAllowed());
        assertTrue(runtime.lookupCalled);
    }

    @Test
    void nullIdentityIsAllowedWithoutConsultingRuntimeState() {
        FakeRuntime runtime = new FakeRuntime(true, false);
        assertTrue(new AdvancedBanMuteGate(runtime).evaluate(null).isAllowed());
        assertFalse(runtime.lookupCalled);
    }

    @Test
    void runtimeFailureCannotBecomeAnAgentMuteBypass() {
        AdvancedBanMuteGate.RuntimeAccess failing = new AdvancedBanMuteGate.RuntimeAccess() {
            @Override
            public boolean isAgent() {
                throw new IllegalStateException("fixture failure");
            }

            @Override
            public boolean isAgentSnapshotReady() {
                return false;
            }

            @Override
            public Punishment getRuntimeMute(UUID playerId) {
                throw new IllegalStateException("fixture failure");
            }
        };

        assertFalse(new AdvancedBanMuteGate(failing).evaluate(UUID.randomUUID()).isAllowed());
    }

    private static final class FakeRuntime implements AdvancedBanMuteGate.RuntimeAccess {
        private final boolean agent;
        private final boolean snapshotReady;
        private final boolean failClosed;
        private boolean lookupCalled;
        private UUID lastUuid;

        private FakeRuntime(boolean agent, boolean snapshotReady) {
            this(agent, snapshotReady, true);
        }

        private FakeRuntime(boolean agent, boolean snapshotReady, boolean failClosed) {
            this.agent = agent;
            this.snapshotReady = snapshotReady;
            this.failClosed = failClosed;
        }

        @Override
        public boolean isAgent() {
            return agent;
        }

        @Override
        public boolean isAgentSnapshotReady() {
            return snapshotReady;
        }

        @Override
        public boolean isFailClosed() {
            return failClosed;
        }

        @Override
        public Punishment getRuntimeMute(UUID playerId) {
            lookupCalled = true;
            lastUuid = playerId;
            return null;
        }
    }
}
