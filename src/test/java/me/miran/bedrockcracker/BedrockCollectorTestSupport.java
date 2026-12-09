package me.miran.bedrockcracker;

import me.miran.bedrockcracker.util.BedrockCollector;
import net.minecraft.core.BlockPos;

import java.lang.reflect.Field;
import java.util.Set;

public final class BedrockCollectorTestSupport {
    private BedrockCollectorTestSupport() {
    }

    @SuppressWarnings("unchecked")
    public static Set<BlockPos> bedrockSet(String fieldName) throws ReflectiveOperationException {
        Field field = BedrockCollector.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Set<BlockPos>) field.get(null);
    }
}
