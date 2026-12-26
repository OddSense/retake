package com.studiobing.retake.state;

import com.mojang.datafixers.util.Pair;
import com.studiobing.retake.Save;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * What's inside the messages your game hadn't read yet at a save, and reads again after every rewind to it. The item in one of
 * them doesn't get copied, it is the one that ends up in your hand or on the ground. So it's used up from there, and the next
 * time it would come out of the message with one less.
 */
public final class Carried {
    /** Render thread, before the first of them is read. */
    public static Object[] in(List<Save.Pending> messages) {
        List<Object> out = new ArrayList<>();
        for (Save.Pending message : messages) look(message.packet(), out);
        return out.toArray();
    }

    private static void look(Packet<?> packet, List<Object> out) {
        switch (packet) {
            case BundlePacket<?> all -> {
                for (Packet<?> one : all.subPackets()) look(one, out);
            }
            case ClientboundContainerSetSlotPacket one -> out.add(one.getItem());
            case ClientboundContainerSetContentPacket all -> {
                out.addAll(all.items());
                out.add(all.carriedItem());
            }
            case ClientboundSetCursorItemPacket one -> out.add(one.contents());
            case ClientboundSetPlayerInventoryPacket one -> out.add(one.contents());
            case ClientboundMerchantOffersPacket all -> out.add(all.getOffers());
            case ClientboundSetEquipmentPacket all -> {
                for (Pair<EquipmentSlot, ItemStack> worn : all.getSlots()) out.add(worn.getSecond());
            }
            case ClientboundSetEntityDataPacket all -> {
                for (SynchedEntityData.DataValue<?> entry : all.packedItems()) out.add(entry.value());
            }
            default -> { }
        }
    }

    private Carried() {
    }
}
