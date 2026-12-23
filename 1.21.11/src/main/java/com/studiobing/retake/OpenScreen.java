package com.studiobing.retake;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.StatsScreen;
import net.minecraft.client.gui.screen.advancement.AdvancementsScreen;
import net.minecraft.client.gui.screen.ingame.BookScreen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.ScreenHandlerProvider;
import net.minecraft.client.gui.screen.option.GameOptionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.block.BlockState;
import net.minecraft.component.DataComponentTypes;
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
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.village.MerchantInventory;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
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
    private static final String CONTAINER = "container", INVENTORY = "inventory", CREATIVE = "creative", MENU = "menu",
            OPTIONS = "options", ADVANCEMENTS = "advancements", STATISTICS = "statistics", CHAT = "chat", BOOK = "book";

    @Nullable String kind;
    @Nullable String container;
    @Nullable Where where;
    /** Items the world's files don't have, by slot. */
    Map<Integer, JsonElement> items = new HashMap<>();
    @Nullable JsonElement held;

    @Nullable String text;
    @Nullable String tab;
    float scroll;
    int page;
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
        }
        for (Slot slot : handler.slots) {
            if (slot.hasStack() && onlyInScreen(handler, slot, s.where)) s.items.put(slot.id, write(slot.getStack(), registries));
        }
        if (!handler.getCursorStack().isEmpty()) s.held = write(handler.getCursorStack(), registries);
        return s;
    }

    /** Whether the game would hand this item back when the screen closes, because no chest or player really holds it. */
    private static boolean onlyInScreen(ScreenHandler handler, Slot slot, @Nullable Where where) {
        Inventory in = slot.inventory;
        if (in instanceof CraftingInventory) return true;
        if (in instanceof MerchantInventory) return slot.getIndex() < 2; // the third is what you'd get
        return in instanceof SimpleInventory && where != null && where.entity == null && !(handler instanceof GenericContainerScreenHandler);
    }

    /** Render thread, at the save. Null if there's nothing to bring back. */
    static @Nullable OpenScreen onClient(MinecraftClient client, @Nullable OpenScreen s) {
        Screen screen = client.currentScreen;
        if (screen == null || s == null) return null;
        if (screen instanceof CreativeInventoryScreen creative) {
            s.kind = CREATIVE;
            s.tab = Access.creativeTab();
            s.scroll = Access.creativeScroll(creative);
            s.text = Access.creativeSearch(creative);
            // In creative, only your game knows what's on the cursor.
            ItemStack held = creative.getScreenHandler().getCursorStack();
            s.held = held.isEmpty() ? null : write(held, client.world.getRegistryManager());
        } else if (screen instanceof InventoryScreen) {
            s.kind = INVENTORY;
        } else if (screen instanceof ScreenHandlerProvider<?>) {
            s.kind = CONTAINER;
        } else if (screen instanceof BookScreen book) {
            s.kind = BOOK;
            s.page = Access.bookPage(book);
        } else if (screen instanceof ChatScreen chat) {
            s.kind = CHAT;
            s.text = Access.chatText(chat);
        } else if (screen instanceof AdvancementsScreen) {
            s.kind = ADVANCEMENTS;
        } else if (screen instanceof StatsScreen) {
            s.kind = STATISTICS;
        } else if (screen instanceof OptionsScreen || screen instanceof GameOptionsScreen) {
            s.kind = OPTIONS;
        } else if (screen instanceof GameMenuScreen) {
            s.kind = MENU;
        }
        s.cursorX = Access.cursorX(client.mouse) / Math.max(1, client.getWindow().getWidth());
        s.cursorY = Access.cursorY(client.mouse) / Math.max(1, client.getWindow().getHeight());
        return s;
    }

    private static @Nullable JsonElement write(ItemStack stack, DynamicRegistryManager registries) {
        return ItemStack.CODEC.encodeStart(registries.getOps(JsonOps.INSTANCE), stack)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't write {}: {}", stack, e)).orElse(null);
    }

    private static ItemStack read(@Nullable JsonElement json, DynamicRegistryManager registries) {
        if (json == null) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(registries.getOps(JsonOps.INSTANCE), json)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't read {}: {}", json, e)).orElse(ItemStack.EMPTY);
    }

    private static @Nullable String name(ScreenHandler handler) {
        return Access.containerType(handler) == null ? null : String.valueOf(Registries.SCREEN_HANDLER.getId(Access.containerType(handler)));
    }

    // ================================================================ opening it again

    boolean isContainer() {
        return CONTAINER.equals(kind);
    }

    /** Server thread: opens the container and puts the loose items back in it, or in your inventory if it can't be opened. */
    void reopen(ServerPlayerEntity player) {
        DynamicRegistryManager registries = player.getEntityWorld().getRegistryManager();
        if (isContainer() && where != null) {
            try {
                open(player);
            } catch (RuntimeException e) {
                Retake.LOG.error("Couldn't open {} again", container, e);
            }
            using = null;
        }
        ScreenHandler handler = player.currentScreenHandler;
        boolean there = isContainer() ? handler != player.playerScreenHandler && java.util.Objects.equals(container, name(handler)) : INVENTORY.equals(kind);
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
            if (entity instanceof MerchantEntity) player.interact(entity, Hand.MAIN_HAND);
            else if (entity instanceof RideableInventory mount) mount.openInventory(player);
            else if (entity instanceof NamedScreenHandlerFactory factory) player.openHandledScreen(factory);
            return;
        }
        BlockPos pos = where.pos();
        BlockState state = world.getBlockState(pos);
        NamedScreenHandlerFactory factory = state.createScreenHandlerFactory(world, pos);
        if (factory != null) player.openHandledScreen(factory);
        else state.onUse(world, player, new BlockHitResult(new Vec3d(where.hitX, where.hitY, where.hitZ), Direction.valueOf(where.side), pos, where.inside));
    }

    /** Render thread: opens the screens the server has no part in. */
    void reopen(MinecraftClient client) {
        if (kind == null) return;
        switch (kind) {
            case INVENTORY -> client.setScreen(new InventoryScreen(client.player));
            case CREATIVE -> {
                Access.setCreativeTab(tab == null ? null : Identifier.tryParse(tab));
                client.setScreen(new CreativeInventoryScreen(client.player, client.player.networkHandler.getEnabledFeatures(),
                        client.options.getOperatorItemsTab().getValue()));
                if (client.currentScreen instanceof CreativeInventoryScreen creative) {
                    Access.setCreative(creative, text, scroll);
                    creative.getScreenHandler().setCursorStack(read(held, client.world.getRegistryManager()));
                }
            }
            case MENU -> client.setScreen(new GameMenuScreen(true));
            case OPTIONS -> client.setScreen(new OptionsScreen(new GameMenuScreen(true), client.options));
            case ADVANCEMENTS -> client.setScreen(new AdvancementsScreen(client.player.networkHandler.getAdvancementHandler()));
            case STATISTICS -> client.setScreen(new StatsScreen(null, client.player.getStatHandler()));
            case CHAT -> client.setScreen(new ChatScreen(text == null ? "" : text, false));
            case BOOK -> {
                ItemStack book = client.player.getMainHandStack().contains(DataComponentTypes.WRITTEN_BOOK_CONTENT)
                        ? client.player.getMainHandStack() : client.player.getOffHandStack();
                BookScreen.Contents contents = BookScreen.Contents.create(book);
                if (contents == null) return;
                BookScreen screen = new BookScreen(contents);
                client.setScreen(screen);
                screen.setPage(page);
            }
            default -> {
            }
        }
    }

    /** Render thread, once a container is on screen: its lid was already up and had made its sound. */
    void settle(MinecraftClient client) {
        if (!isContainer()) return;
        client.getSoundManager().stopAll();
        if (where != null && where.entity == null) Access.raiseLid(client.world, where.pos());
    }
}
