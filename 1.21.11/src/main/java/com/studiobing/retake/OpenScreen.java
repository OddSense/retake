package com.studiobing.retake;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.studiobing.retake.state.WorldAccess;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.RideableInventory;
import net.minecraft.entity.passive.MerchantEntity;
import net.minecraft.inventory.CraftingInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.NamedScreenHandlerFactory;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.stat.Stat;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.village.MerchantInventory;
import net.minecraft.village.TradeOffer;
import net.minecraft.world.chunk.WorldChunk;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The screen that was open at a save, written down so it can be opened again after the world was closed. The game's own
 * files know nothing about screens, nor about what's on the cursor, in a crafting grid or in an anvil. Without this
 * those items would be gone.
 *
 * <p>These fields are what's in the save's notes. The server fills in the container, your game fills in the rest.
 */
public final class OpenScreen {
    private static final String LOOM = "minecraft:loom";
    private static final int LOOM_RESULT = 3;
    static final String CONTAINER = "container", INVENTORY = "inventory", CREATIVE = "creative", MENU = "menu",
            OPTIONS = "options", ADVANCEMENTS = "advancements", STATISTICS = "statistics", CHAT = "chat", BOOK = "book", WRITING = "writing", SIGN = "sign", SIGN_BACK = "sign_back";

    @Nullable String kind;
    @Nullable String container;
    @Nullable Where where;
    /** Items the world's files don't have, by slot. */
    Map<Integer, JsonElement> items = new HashMap<>();
    @Nullable JsonElement held;

    @Nullable String text;
    @Nullable String tab;
    float scroll;
    /** The page of a book, or the line of a sign. */
    int page;
    /** What was written so far on those. */
    @Nullable List<String> lines;
    /** As a share of the window, which may have another size by then. */
    double cursorX, cursorY;

    /** What was used to open a container: a block, or an entity like a villager. */
    static final class Where {
        @Nullable String entity;
        int x, y, z;
        double hitX, hitY, hitZ;
        @Nullable String side;
        boolean inside;

        BlockPos pos() {
            return new BlockPos(x, y, z);
        }
    }

    // ================================================================ how each container was opened (server thread)

    private static final Map<ScreenHandler, Where> OPENED = new WeakHashMap<>();
    private static @Nullable Where using;

    public static void using(BlockHitResult hit) {
        Where w = new Where();
        w.x = hit.getBlockPos().getX();
        w.y = hit.getBlockPos().getY();
        w.z = hit.getBlockPos().getZ();
        w.hitX = hit.getPos().x;
        w.hitY = hit.getPos().y;
        w.hitZ = hit.getPos().z;
        w.side = hit.getSide().name();
        w.inside = hit.isInsideBlock();
        using = w;
    }

    public static void using(Entity entity) {
        using = of(entity);
    }

    public static void doneUsing() {
        using = null;
    }

    private static Where of(Entity entity) {
        Where w = new Where();
        w.entity = entity.getUuidAsString();
        return w;
    }

    public static void opened(ScreenHandler handler, @Nullable Object by) {
        Where w = by instanceof Entity e ? of(e) : using;
        if (w != null) OPENED.put(handler, w);
    }

    // ================================================================ saving

    /** Server thread, at the save. */
    static OpenScreen onServer(ServerPlayerEntity player) {
        OpenScreen s = new OpenScreen();
        ScreenHandler handler = player.currentScreenHandler;
        DynamicRegistryManager registries = player.getEntityWorld().getRegistryManager();
        if (handler != player.playerScreenHandler) {
            s.where = OPENED.get(handler);
            s.container = name(handler);
        } else {
            s.where = sign(player);
        }
        for (Slot slot : handler.slots) {
            if (slot.hasStack() && onlyInScreen(handler, slot, s.where)) s.items.put(slot.id, write(slot.getStack(), registries));
        }
        if (!handler.getCursorStack().isEmpty()) s.held = write(handler.getCursorStack(), registries);
        return s;
    }

    /** The sign somebody is writing on. Nobody else can until they're done. */
    private static @Nullable Where sign(ServerPlayerEntity player) {
        ChunkPos at = player.getChunkPos();
        for (int x = at.x - 1; x <= at.x + 1; x++) {
            for (int z = at.z - 1; z <= at.z + 1; z++) {
                WorldChunk chunk = player.getEntityWorld().getChunkManager().getWorldChunk(x, z);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof SignBlockEntity sign) || !player.getUuid().equals(sign.getEditor())) continue;
                    Where w = new Where();
                    w.x = be.getPos().getX();
                    w.y = be.getPos().getY();
                    w.z = be.getPos().getZ();
                    return w;
                }
            }
        }
        return null;
    }

    /**
     * Server thread, when the world's files are written, which is a moment after the save. Whoever closed their screen in
     * between has everything back that was on the cursor, so it must not be in here too. And what's only in a screen that wasn't
     * open at the save goes to the inventory, because the files have it nowhere.
     */
    static @Nullable OpenScreen recount(@Nullable OpenScreen then, ServerPlayerEntity player) {
        OpenScreen now = onServer(player), s = then;
        if (s == null) {
            if (now.items.isEmpty() && now.held == null) return null;
            s = new OpenScreen();
        }
        // On a slow computer the game may not have said yet what kind of screen it was.
        boolean same = s.isContainer() || s.kind == null && s.container != null ? Objects.equals(s.container, now.container) && same(s.where, now.where) : now.container == null && (s.kind == null || INVENTORY.equals(s.kind));
        if (same) {
            s.items = now.items;
        } else {
            s.items = new HashMap<>();
            for (JsonElement item : now.items.values()) s.items.put(-1 - s.items.size(), item);
        }
        if (!CREATIVE.equals(s.kind)) s.held = now.held;
        return s;
    }

    /** Everything in here that's in no file. */
    List<ItemStack> loose(DynamicRegistryManager registries) {
        forgetBanner();
        List<ItemStack> all = new ArrayList<>();
        for (JsonElement item : items.values()) all.add(read(item, registries));
        if (!CREATIVE.equals(kind)) all.add(read(held, registries));
        all.removeIf(ItemStack::isEmpty);
        return all;
    }

    /** Saves from before 0.49.0 have the banner a loom would make in them. */
    private void forgetBanner() {
        if (LOOM.equals(container)) items.remove(LOOM_RESULT);
    }

    /** They've got it back some other way. */
    void forgetLoose() {
        items = new HashMap<>();
        if (!CREATIVE.equals(kind)) held = null;
    }

    private static boolean same(@Nullable Where a, @Nullable Where b) {
        return a == b || a != null && b != null && Objects.equals(a.entity, b.entity) && a.x == b.x && a.y == b.y && a.z == b.z;
    }

    /** Set while a screen is opened again. Nothing in the world may hear that, least of all a sculk sensor. */
    private static volatile boolean opening;

    public static boolean opening() {
        return opening;
    }

    /** Whether the game would hand this item back when the screen closes, because no chest or player really holds it. */
    private static boolean onlyInScreen(ScreenHandler handler, Slot slot, @Nullable Where where) {
        Inventory in = slot.inventory;
        if (in instanceof CraftingInventory) return true;
        if (in instanceof MerchantInventory) return slot.getIndex() < 2; // the third is what you'd get
        // The banner a loom would make is in one like that, too, but nobody can put anything there.
        return in instanceof SimpleInventory && where != null && where.entity == null && !(handler instanceof GenericContainerScreenHandler) && slot.canInsert(slot.getStack());
    }

    static @Nullable JsonElement write(ItemStack stack, DynamicRegistryManager registries) {
        return ItemStack.CODEC.encodeStart(registries.getOps(JsonOps.INSTANCE), stack)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't write {}: {}", stack, e)).orElse(null);
    }

    static ItemStack read(@Nullable JsonElement json, DynamicRegistryManager registries) {
        if (json == null) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(registries.getOps(JsonOps.INSTANCE), json)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't read {}: {}", json, e)).orElse(ItemStack.EMPTY);
    }

    private static @Nullable String name(ScreenHandler handler) {
        return WorldAccess.containerType(handler) == null ? null : String.valueOf(Registries.SCREEN_HANDLER.getId(WorldAccess.containerType(handler)));
    }

    // ================================================================ opening it again

    boolean isContainer() {
        return CONTAINER.equals(kind);
    }

    boolean isSign() {
        return SIGN.equals(kind) || SIGN_BACK.equals(kind);
    }

    /** Whether it's the world that opens this one, and your game only shows it. */
    boolean fromWorld() {
        return isContainer() || isSign();
    }

    /** Server thread: opens the container and puts the loose items back in it, or in your inventory if it can't be opened. */
    void reopen(ServerPlayerEntity player) {
        DynamicRegistryManager registries = player.getEntityWorld().getRegistryManager();
        if (fromWorld() && where != null) {
            opening = true;
            try {
                open(player);
            } catch (RuntimeException e) {
                Retake.LOG.error("Couldn't open {} again", container, e);
            }
            opening = false;
            using = null;
        }
        forgetBanner();
        ScreenHandler handler = player.currentScreenHandler;
        boolean there = isContainer() ? handler != player.playerScreenHandler && Objects.equals(container, name(handler)) : INVENTORY.equals(kind);
        items.forEach((slot, json) -> {
            ItemStack stack = read(json, registries);
            if (there && slot >= 0 && slot < handler.slots.size() && !handler.getSlot(slot).hasStack()) handler.getSlot(slot).setStack(stack);
            else player.getInventory().offerOrDrop(stack);
        });
        if (!CREATIVE.equals(kind)) {
            ItemStack stack = read(held, registries);
            if (there) handler.setCursorStack(stack);
            else if (!stack.isEmpty()) player.getInventory().offerOrDrop(stack);
        }
        handler.syncState();
    }

    private void open(ServerPlayerEntity player) {
        ServerWorld world = player.getEntityWorld();
        using = where;
        if (where.entity != null) {
            Entity entity = world.getEntity(UUID.fromString(where.entity));
            if (entity instanceof MerchantEntity merchant) talk(player, merchant);
            else if (entity instanceof RideableInventory mount) mount.openInventory(player);
            else if (entity instanceof NamedScreenHandlerFactory factory) player.openHandledScreen(factory);
            return;
        }
        BlockPos pos = where.pos();
        BlockState state = world.getBlockState(pos);
        if (isSign()) {
            if (state.getBlock() instanceof AbstractSignBlock block && world.getBlockEntity(pos) instanceof SignBlockEntity sign) block.openEditScreen(player, sign, SIGN.equals(kind));
            return;
        }
        NamedScreenHandlerFactory factory = state.createScreenHandlerFactory(world, pos);
        if (factory != null) player.openHandledScreen(factory);
        else state.onUse(world, player, new BlockHitResult(new Vec3d(where.hitX, where.hitY, where.hitZ), Direction.valueOf(where.side), pos, where.inside));
    }

    /** The prices in the file already have what a villager thinks of you in them, and it would be taken off once more. */
    private static void talk(ServerPlayerEntity player, MerchantEntity merchant) {
        Stat<?> talks = Stats.CUSTOM.getOrCreateStat(Stats.TALKED_TO_VILLAGER);
        int before = player.getStatHandler().getStat(talks);
        for (TradeOffer offer : merchant.getOffers()) offer.clearSpecialPrice();
        player.interact(merchant, Hand.MAIN_HAND);
        player.getStatHandler().setStat(player, talks, before);
    }
}
