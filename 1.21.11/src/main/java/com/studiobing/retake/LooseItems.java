package com.studiobing.retake;

import com.mojang.serialization.DynamicOps;
import net.minecraft.SharedConstants;
import net.minecraft.inventory.StackWithSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What somebody had on the cursor or in a crafting grid is in no file of the world. Whoever is there when an old save is opened
 * gets it back there (see {@link OpenScreen}). For everyone else it goes into their player file, or it would be gone.
 */
final class LooseItems {
    private static final int SLOTS = 36, ENDER_SLOTS = 27;

    /** Server thread, for someone whose file nobody is about to write. */
    static void store(MinecraftServer server, UUID who, List<ItemStack> items) {
        if (items.isEmpty()) return;
        Path dir = server.getSavePath(WorldSavePath.PLAYERDATA), file = dir.resolve(who + ".dat");
        try {
            NbtCompound all = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
            // One from an older version of the game still gets changed when it's read, and these are already new.
            if (NbtHelper.getDataVersion(all, 0) != SharedConstants.getGameVersion().dataVersion().id()) throw new IOException("It's from another version of the game");
            int left = put(all, items, server.getRegistryManager().getOps(NbtOps.INSTANCE));
            if (left > 0) Retake.LOG.warn("{} has no room for {} more stacks", who, left);
            // Never into the file itself: a copy of the world may share it.
            Path part = Files.createTempFile(dir, who + "-", ".dat");
            NbtIo.writeCompressed(all, part);
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            Retake.LOG.warn("Couldn't give {} back what was in an open screen", who, e);
        }
    }

    /** Into the inventory, and if that's full into the ender chest. Returns how many are left. */
    static int put(NbtCompound player, List<ItemStack> items, DynamicOps<NbtElement> ops) {
        LinkedList<ItemStack> left = new LinkedList<>(items);
        put(player, "Inventory", SLOTS, left, ops);
        put(player, "EnderItems", ENDER_SLOTS, left, ops);
        return left.size();
    }

    private static void put(NbtCompound player, String where, int slots, LinkedList<ItemStack> left, DynamicOps<NbtElement> ops) {
        NbtList list = player.getListOrEmpty(where);
        Set<Integer> taken = new HashSet<>();
        for (int i = 0; i < list.size(); i++) taken.add(list.getCompoundOrEmpty(i).getByte("Slot", (byte) 0) & 0xFF);
        for (int slot = 0; slot < slots && !left.isEmpty(); slot++) {
            if (taken.contains(slot)) continue;
            StackWithSlot.CODEC.encodeStart(ops, new StackWithSlot(slot, left.poll()))
                    .resultOrPartial(e -> Retake.LOG.error("Couldn't write an item: {}", e)).ifPresent(list::add);
        }
        player.put(where, list);
    }

    private LooseItems() {
    }
}
