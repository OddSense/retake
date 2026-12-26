package com.studiobing.retake.state;

import com.mojang.datafixers.util.Pair;
import com.studiobing.retake.Save;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityEquipmentUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.SetCursorItemS2CPacket;
import net.minecraft.network.packet.s2c.play.SetPlayerInventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.SetTradeOffersS2CPacket;

import java.util.ArrayList;
import java.util.List;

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
                for (Packet<?> one : all.getPackets()) look(one, out);
            }
            case ScreenHandlerSlotUpdateS2CPacket one -> out.add(one.getStack());
            case InventoryS2CPacket all -> {
                out.addAll(all.contents());
                out.add(all.cursorStack());
            }
            case SetCursorItemS2CPacket one -> out.add(one.contents());
            case SetPlayerInventoryS2CPacket one -> out.add(one.contents());
            case SetTradeOffersS2CPacket all -> out.add(all.getOffers());
            case EntityEquipmentUpdateS2CPacket all -> {
                for (Pair<EquipmentSlot, ItemStack> worn : all.getEquipmentList()) out.add(worn.getSecond());
            }
            case EntityTrackerUpdateS2CPacket all -> {
                for (DataTracker.SerializedEntry<?> entry : all.trackedValues()) out.add(entry.value());
            }
            default -> { }
        }
    }

    private Carried() {
    }
}
