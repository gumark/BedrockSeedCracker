package me.miran.bedrockcracker;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChatLifecycleTest {
    @Test
    void disconnectBeforeQueuedChatRunsDoesNotCrashClient() throws Exception {
        try (ClientFixture fixture = new ClientFixture()) {
            fixture.connectPlayer();
            BedrockCracker.sendChatMessage("cracking progress");
            assertEquals(1, fixture.client.pending.size());
            fixture.client.player = null;
            assertDoesNotThrow(fixture.client.pending.remove()::run);
        }
    }

    @Test
    void queuedChatFromPreviousConnectionIsDropped() throws Exception {
        try (ClientFixture fixture = new ClientFixture()) {
            fixture.connectPlayer();
            BedrockCracker.sendChatMessage("previous world's seed");
            fixture.connectPlayer();
            assertDoesNotThrow(fixture.client.pending.remove()::run);
        }
    }
}
