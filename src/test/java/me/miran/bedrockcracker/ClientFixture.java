package me.miran.bedrockcracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Queue;

/** Exercises client scheduling without launching Minecraft or constructing its renderer. */
public final class ClientFixture implements AutoCloseable {
    private final Field instanceField;
    private final Object previousInstance;
    public final QueuedClient client;

    public ClientFixture() throws Exception {
        instanceField = Minecraft.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        previousInstance = instanceField.get(null);
        client = allocate(QueuedClient.class);
        client.pending = new ArrayDeque<>();
        instanceField.set(null, client);
    }

    public void connectPlayer() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        client.player = allocate(LocalPlayer.class);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    @Override
    public void close() throws Exception {
        instanceField.set(null, previousInstance);
    }

    public static class QueuedClient extends Minecraft {
        public Queue<Runnable> pending;

        private QueuedClient() {
            super(null);
        }

        @Override
        public void execute(Runnable task) {
            pending.add(task);
        }
    }
}
