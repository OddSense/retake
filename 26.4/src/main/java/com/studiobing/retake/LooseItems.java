package com.studiobing.retake;

import com.mojang.serialization.DynamicOps;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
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
        Path dir = server.getWorldPath(LevelResource.PLAYER_DATA_DIR), file = dir.resolve(who + ".dat");
        try {
            CompoundTag all = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            // One from an older version of the game still gets changed when it's read, and these are already new.
            if (NbtUtils.getDataVersion(all, 0) != SharedConstants.getCurrentVersion().dataVersion().version()) throw new IOException("It's from another version of the game");
            int left = put(all, items, server.registryAccess().createSerializationContext(NbtOps.INSTANCE));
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
    static int put(CompoundTag player, List<ItemStack> items, DynamicOps<Tag> ops) {
        LinkedList<ItemStack> left = new LinkedList<>(items);
        put(player, "Inventory", SLOTS, left, ops);
        put(player, "EnderItems", ENDER_SLOTS, left, ops);
        return left.size();
    }

    private static void put(CompoundTag player, String where, int slots, LinkedList<ItemStack> left, DynamicOps<Tag> ops) {
        ListTag list = player.getListOrEmpty(where);
        Set<Integer> taken = new HashSet<>();
        for (int i = 0; i < list.size(); i++) taken.add(list.getCompoundOrEmpty(i).getByteOr("Slot", (byte) 0) & 0xFF);
        for (int slot = 0; slot < slots && !left.isEmpty(); slot++) {
            if (taken.contains(slot)) continue;
            ItemStackWithSlot.CODEC.encodeStart(ops, new ItemStackWithSlot(slot, left.poll()))
                    .resultOrPartial(e -> Retake.LOG.error("Couldn't write an item: {}", e)).ifPresent(list::add);
        }
        player.put(where, list);
    }

    private LooseItems() {
    }
}
