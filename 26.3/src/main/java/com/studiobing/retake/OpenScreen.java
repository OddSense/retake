package com.studiobing.retake;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.studiobing.retake.state.Access;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.achievement.StatsScreen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HasCustomInventoryScreen;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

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

    private static final Map<AbstractContainerMenu, Where> OPENED = new WeakHashMap<>();
    private static @Nullable Where using;

    public static void using(BlockHitResult hit) {
        Where w = new Where();
        w.x = hit.getBlockPos().getX();
        w.y = hit.getBlockPos().getY();
        w.z = hit.getBlockPos().getZ();
        w.hitX = hit.getLocation().x;
        w.hitY = hit.getLocation().y;
        w.hitZ = hit.getLocation().z;
        w.side = hit.getDirection().name();
        w.inside = hit.isInside();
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
        w.entity = entity.getStringUUID();
        return w;
    }

    public static void opened(AbstractContainerMenu handler, @Nullable Object by) {
        Where w = by instanceof Entity e ? of(e) : using;
        if (w != null) OPENED.put(handler, w);
    }

    // ================================================================ saving

    /** Server thread, at the save. */
    static OpenScreen onServer(ServerPlayer player) {
        OpenScreen s = new OpenScreen();
        AbstractContainerMenu handler = player.containerMenu;
        RegistryAccess registries = player.level().registryAccess();
        if (handler != player.inventoryMenu) {
            s.where = OPENED.get(handler);
            s.container = name(handler);
        }
        for (Slot slot : handler.slots) {
            if (slot.hasItem() && onlyInScreen(handler, slot, s.where)) s.items.put(slot.index, write(slot.getItem(), registries));
        }
        if (!handler.getCarried().isEmpty()) s.held = write(handler.getCarried(), registries);
        return s;
    }

    /** Whether the game would hand this item back when the screen closes, because no chest or player really holds it. */
    private static boolean onlyInScreen(AbstractContainerMenu handler, Slot slot, @Nullable Where where) {
        Container in = slot.container;
        if (in instanceof TransientCraftingContainer) return true;
        if (in instanceof MerchantContainer) return slot.getContainerSlot() < 2; // the third is what you'd get
        return in instanceof SimpleContainer && where != null && where.entity == null && !(handler instanceof ChestMenu);
    }

    /** Render thread, at the save. Null if there's nothing to bring back. */
    static @Nullable OpenScreen onClient(Minecraft client, @Nullable OpenScreen s) {
        Screen screen = client.gui.screen();
        if (screen == null || s == null) return null;
        if (screen instanceof CreativeModeInventoryScreen creative) {
            s.kind = CREATIVE;
            s.tab = Access.creativeTab();
            s.scroll = Access.creativeScroll(creative);
            s.text = Access.creativeSearch(creative);
            // In creative, only your game knows what's on the cursor.
            ItemStack held = creative.getMenu().getCarried();
            s.held = held.isEmpty() ? null : write(held, client.level.registryAccess());
        } else if (screen instanceof InventoryScreen) {
            s.kind = INVENTORY;
        } else if (screen instanceof MenuAccess<?>) {
            s.kind = CONTAINER;
        } else if (screen instanceof BookViewScreen book) {
            s.kind = BOOK;
            s.page = Access.bookPage(book);
        } else if (screen instanceof ChatScreen chat) {
            s.kind = CHAT;
            s.text = Access.chatText(chat);
        } else if (screen instanceof AdvancementsScreen) {
            s.kind = ADVANCEMENTS;
        } else if (screen instanceof StatsScreen) {
            s.kind = STATISTICS;
        } else if (screen instanceof OptionsScreen || screen instanceof OptionsSubScreen) {
            s.kind = OPTIONS;
        } else if (screen instanceof PauseScreen) {
            s.kind = MENU;
        }
        s.cursorX = Access.cursorX(client.mouseHandler) / Math.max(1, client.getWindow().getScreenWidth());
        s.cursorY = Access.cursorY(client.mouseHandler) / Math.max(1, client.getWindow().getScreenHeight());
        return s;
    }

    private static @Nullable JsonElement write(ItemStack stack, RegistryAccess registries) {
        return ItemStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), stack)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't write {}: {}", stack, e)).orElse(null);
    }

    private static ItemStack read(@Nullable JsonElement json, RegistryAccess registries) {
        if (json == null) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), json)
                .resultOrPartial(e -> Retake.LOG.error("Couldn't read {}: {}", json, e)).orElse(ItemStack.EMPTY);
    }

    private static @Nullable String name(AbstractContainerMenu handler) {
        return Access.containerType(handler) == null ? null : String.valueOf(BuiltInRegistries.MENU.getKey(Access.containerType(handler)));
    }

    // ================================================================ opening it again

    boolean isContainer() {
        return CONTAINER.equals(kind);
    }

    /** Server thread: opens the container and puts the loose items back in it, or in your inventory if it can't be opened. */
    void reopen(ServerPlayer player) {
        RegistryAccess registries = player.level().registryAccess();
        if (isContainer() && where != null) {
            try {
                open(player);
            } catch (RuntimeException e) {
                Retake.LOG.error("Couldn't open {} again", container, e);
            }
            using = null;
        }
        AbstractContainerMenu handler = player.containerMenu;
        boolean there = isContainer() ? handler != player.inventoryMenu && java.util.Objects.equals(container, name(handler)) : INVENTORY.equals(kind);
        items.forEach((slot, json) -> {
            ItemStack stack = read(json, registries);
            if (there && slot >= 0 && slot < handler.slots.size() && !handler.getSlot(slot).hasItem()) handler.getSlot(slot).setByPlayer(stack);
            else player.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
        });
        if (!CREATIVE.equals(kind)) {
            ItemStack stack = read(held, registries);
            if (there) handler.setCarried(stack);
            else if (!stack.isEmpty()) player.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
        }
        handler.sendAllDataToRemote();
    }

    private void open(ServerPlayer player) {
        ServerLevel world = player.level();
        using = where;
        if (where.entity != null) {
            Entity entity = world.getEntity(UUID.fromString(where.entity));
            if (entity instanceof AbstractVillager) player.interactOn(entity, InteractionHand.MAIN_HAND, entity.position());
            else if (entity instanceof HasCustomInventoryScreen mount) mount.openCustomInventoryScreen(player);
            else if (entity instanceof MenuProvider factory) player.openMenu(factory);
            return;
        }
        BlockPos pos = where.pos();
        BlockState state = world.getBlockState(pos);
        MenuProvider factory = state.getMenuProvider(world, pos);
        if (factory != null) player.openMenu(factory);
        else state.useWithoutItem(world, player, new BlockHitResult(new Vec3(where.hitX, where.hitY, where.hitZ), Direction.valueOf(where.side), pos, where.inside));
    }

    /** Render thread: opens the screens the server has no part in. */
    void reopen(Minecraft client) {
        if (kind == null) return;
        switch (kind) {
            case INVENTORY -> client.gui.setScreen(new InventoryScreen(client.player));
            case CREATIVE -> {
                Access.setCreativeTab(tab == null ? null : Identifier.tryParse(tab));
                client.gui.setScreen(new CreativeModeInventoryScreen(client.player, client.player.connection.enabledFeatures(),
                        client.options.operatorItemsTab().get()));
                if (client.gui.screen() instanceof CreativeModeInventoryScreen creative) {
                    Access.setCreative(creative, text, scroll);
                    creative.getMenu().setCarried(read(held, client.level.registryAccess()));
                }
            }
            case MENU -> client.gui.setScreen(new PauseScreen(true));
            case OPTIONS -> client.gui.setScreen(new OptionsScreen(new PauseScreen(true), client.options));
            case ADVANCEMENTS -> client.gui.setScreen(new AdvancementsScreen(client.player.connection.getAdvancements()));
            case STATISTICS -> client.gui.setScreen(new StatsScreen(null, client.player.getStats()));
            case CHAT -> client.gui.setScreen(new ChatScreen(text == null ? "" : text, false));
            case BOOK -> {
                ItemStack book = client.player.getMainHandItem().has(DataComponents.WRITTEN_BOOK_CONTENT)
                        ? client.player.getMainHandItem() : client.player.getOffhandItem();
                BookViewScreen.BookAccess contents = BookViewScreen.BookAccess.fromItem(book);
                if (contents == null) return;
                BookViewScreen screen = new BookViewScreen(contents);
                client.gui.setScreen(screen);
                screen.setPage(page);
            }
            default -> {
            }
        }
    }

    /** Render thread, once a container is on screen: its lid was already up and had made its sound. */
    void settle(Minecraft client) {
        if (!isContainer()) return;
        client.getSoundManager().stop();
        if (where != null && where.entity == null) Access.raiseLid(client.level, where.pos());
    }
}
