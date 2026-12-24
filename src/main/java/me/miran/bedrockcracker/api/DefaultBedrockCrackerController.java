package me.miran.bedrockcracker.api;

import me.miran.bedrockcracker.BedrockCracker;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;

/**
 * Default controller that reports cracked world seeds in chat.
 */
public class DefaultBedrockCrackerController implements BedrockCrackerController {


    @Override
    public void seedCrackedEvent(long worldSeed) {
        BedrockCracker.sendChatMessage(Component.literal("World seed: ").append(ComponentUtils.copyOnClickText(worldSeed+"")));
    }

    @Override
    public int getPriority() {
        return Integer.MIN_VALUE;
    }
}
