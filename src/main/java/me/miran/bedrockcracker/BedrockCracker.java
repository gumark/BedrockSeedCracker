package me.miran.bedrockcracker;

import me.miran.bedrockcracker.api.BedrockCrackerController;
import me.miran.bedrockcracker.api.settings.BedrockCrackerSettings;
import me.miran.bedrockcracker.api.DefaultBedrockCrackerController;
import me.miran.bedrockcracker.api.settings.CrackStartType;
import me.miran.bedrockcracker.command.CrackSeedCommand;
import me.miran.bedrockcracker.cracker.nether.NetherCracker;
import me.miran.bedrockcracker.cracker.OverworldCracker;
import me.miran.bedrockcracker.util.BedrockCollector;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

public class BedrockCracker implements ModInitializer {


    private static final String CHAT_PREFIX = "§8[§5§oBedrock Seedcracker§8]§r ";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final List<BedrockCrackerController> controllers = new ArrayList<>();

    private static final BedrockCrackerSettings settings = new BedrockCrackerSettings();
    private static final AtomicBoolean cracking = new AtomicBoolean();
    private static volatile CompletableFuture<StructureSearch> earlyStructureSearch;

    private record StructureSearch(List<Long> structureSeeds, long startTime, long generation) {
    }


    @Override
    public void onInitialize() {
        loadControllersAndExecuteSetup();

        if (settings.crackStartType == CrackStartType.COMMAND) {
            ClientCommandRegistrationCallback.EVENT.register(new CrackSeedCommand());
        }

        ClientTickEvents.END_CLIENT_TICK.register(new ClientTickEndListener());
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> BedrockCollector.collectBedrock(chunk));
    }

    public static CrackStartType getCrackStartType() {
        return settings.crackStartType;
    }

    public static boolean gpuAllowed() {
        return settings.allowGpuUse;
    }

    private void loadControllersAndExecuteSetup() {
        controllers.addAll(FabricLoader.getInstance().getEntrypoints("bedrockcracker", BedrockCrackerController.class));
        controllers.add(new DefaultBedrockCrackerController());

        controllers.sort(Comparator.comparingInt(BedrockCrackerController::getPriority));

        for (BedrockCrackerController controller : controllers) {
            controller.setup(settings);
        }
    }



    public static void sendChatMessage(String message) {
        sendChatMessage(Component.nullToEmpty(message));
    }

    public static void sendChatMessage(Component message) {
        Minecraft client = Minecraft.getInstance();
        var player = client.player;
        if (player == null) return;

        if (!settings.logProgress) return;

        String timestamp = "§8[" + LocalTime.now().format(TIME_FORMAT) + "]§r ";

        client.execute(() -> {
            if (client.player != player) return;
            player.sendSystemMessage(Component.literal(CHAT_PREFIX + timestamp).append(message));
        });
    }

    public static void crackWorldSeed() {
        if (!cracking.compareAndSet(false, true)) return;
        try {
            crackWorldSeedInternal();
        } finally {
            cracking.set(false);
        }
    }

    public static void startEarlyNetherCrack(long generation) {
        synchronized (BedrockCracker.class) {
            if (earlyStructureSearch != null) return;

            long startTime = System.currentTimeMillis();
            sendChatMessage("§5Roof samples reached 20; starting early Nether crack...");
            earlyStructureSearch = CompletableFuture.supplyAsync(() -> {
                try {
                    return new StructureSearch(NetherCracker.crackStructureSeedCandidates(), startTime, generation);
                } catch (Throwable failure) {
                    throw new CompletionException(failure);
                }
            }).whenComplete((result, failure) -> {
                if (failure != null) {
                    sendChatMessage("§cEarly Nether crack failed; it will be retried on manual start.");
                } else {
                    sendChatMessage("§5Early Nether crack finished in "
                            + (System.currentTimeMillis() - result.startTime) / 1000 + "s");
                }
            });
        }
    }

    public static void resetEarlyNetherCrack() {
        synchronized (BedrockCracker.class) {
            earlyStructureSearch = null;
        }
    }

    private static void crackWorldSeedInternal() {
        long generation = BedrockCollector.getGeneration();
        if (!BedrockCollector.isCollected()) {
            sendChatMessage("§cYou dont have enough bedrock info!");
            sendChatMessage("§6Make sure you visited both the overworld and the nether");
            return;
        }

        sendChatMessage("§7Started cracking...");

        long startTime = System.currentTimeMillis();

        List<Long> structureSeeds;
        try {
            CompletableFuture<StructureSearch> earlySearch = earlyStructureSearch;
            if (earlySearch == null) {
                structureSeeds = NetherCracker.crack();
            } else {
                sendChatMessage("§7Waiting for the early Nether search...");
                StructureSearch search = earlySearch.join();
                if (search.generation != generation || BedrockCollector.getGeneration() != generation) return;
                structureSeeds = NetherCracker.verifyStructureSeeds(search.structureSeeds);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            sendChatMessage("§cEncountered an error whilst trying to crack the seed!");

            resetEarlyNetherCrack();
            if (NetherCracker.fallback()) {
                sendChatMessage("§6Tried to fallback to another cracker, retrying...");
                crackWorldSeedInternal();
            }
            return;
        }
        if (BedrockCollector.getGeneration() != generation) return;
        sendChatMessage("§7Structure seed search finished in "+((System.currentTimeMillis() - startTime)/1000) + " seconds");
        finishCracking(structureSeeds, startTime);
    }

    public static void finishCracking(List<Long> structureSeeds, long startTime) {
        if (structureSeeds.isEmpty()) {
            sendChatMessage("§4SOMETHING WE WRONG :( no structure seed was found");
            return;
        } else if (structureSeeds.size() == 1) {
            sendChatMessage("§2Structure seed found: §a"+structureSeeds.get(0));
        } else if (structureSeeds.size() < 5) {
            sendChatMessage("§6Found " + structureSeeds.size() + " structure seeds... " + structureSeeds);
        } else {
            sendChatMessage("§cFound multiple structure seeds (" + structureSeeds.size() + ") " +
                    "guessing the world seed might take a bit longer");
        }

        sendChatMessage("§7Brute forcing world seed... §8(" + structureSeeds.size() + " structure seed(s) to check)");

        List<Long> worldSeeds = new ArrayList<>();
        for (int i = 0; i < structureSeeds.size(); i++) {
            sendChatMessage("§7Brute forcing world seed §8(" + (i + 1) + "/" + structureSeeds.size() + ")...");
            OverworldCracker.addOverworldSeedToList(structureSeeds.get(i), worldSeeds);
        }
        sendChatMessage("§7World seed search finished in " + ((System.currentTimeMillis() - startTime)/1000) + " seconds");

        if (worldSeeds.isEmpty()) {
            sendChatMessage("§cSOMETHING WE WRONG :( no world seed was found");
        } else if (worldSeeds.size() == 1) {
            sendChatMessage("§2World seed cracked in " + ((System.currentTimeMillis() - startTime)/1000) + " seconds!");

            for (BedrockCrackerController controller : controllers) {
                controller.seedCrackedEvent(worldSeeds.get(0));
            }

        } else {
            sendChatMessage("§4Found multiple (" + worldSeeds.size() + ") world seeds :(");

            if (worldSeeds.size() < 15) {
                sendChatMessage(worldSeeds.toString());
            }
        }
    }
}
