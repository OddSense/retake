package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.InBedChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.achievement.StatsScreen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookSignScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.WritableBookContent;
import org.jspecify.annotations.Nullable;

import static com.studiobing.retake.OpenScreen.ADVANCEMENTS;
import static com.studiobing.retake.OpenScreen.BOOK;
import static com.studiobing.retake.OpenScreen.CHAT;
import static com.studiobing.retake.OpenScreen.CONTAINER;
import static com.studiobing.retake.OpenScreen.CREATIVE;
import static com.studiobing.retake.OpenScreen.INVENTORY;
import static com.studiobing.retake.OpenScreen.MENU;
import static com.studiobing.retake.OpenScreen.OPTIONS;
import static com.studiobing.retake.OpenScreen.SIGN;
import static com.studiobing.retake.OpenScreen.SIGN_BACK;
import static com.studiobing.retake.OpenScreen.STATISTICS;
import static com.studiobing.retake.OpenScreen.WRITING;

/** Your game's half of an {@link OpenScreen}: which screen is up, and opening it again. A server has no screens. */
final class SeenScreen {
    /** Render thread, at the save. Null if there's nothing to bring back. */
    static @Nullable OpenScreen onClient(Minecraft client, @Nullable OpenScreen s) {
        Screen screen = client.gui.screen();
        // Whoever slept has woken up when the world is opened again.
        if (screen == null || s == null || screen instanceof InBedChatScreen) return null;
        if (screen instanceof CreativeModeInventoryScreen creative) {
            s.kind = CREATIVE;
            s.tab = Access.creativeTab();
            s.scroll = Access.creativeScroll(creative);
            s.text = Access.creativeSearch(creative);
            // In creative, only your game knows what's on the cursor.
            ItemStack held = creative.getMenu().getCarried();
            s.held = held.isEmpty() ? null : OpenScreen.write(held, client.level.registryAccess());
        } else if (screen instanceof InventoryScreen) {
            s.kind = INVENTORY;
        } else if (screen instanceof MenuAccess<?>) {
            s.kind = CONTAINER;
        } else if (screen instanceof BookViewScreen book) {
            s.kind = BOOK;
            s.page = Access.bookPage(book);
        } else if (screen instanceof AbstractSignEditScreen sign) {
            s.kind = Access.signFront(sign) ? SIGN : SIGN_BACK;
            s.lines = Access.signLines(sign);
            s.page = Access.signRow(sign);
        } else if (screen instanceof BookEditScreen book) {
            s.kind = WRITING;
            s.lines = Access.bookPages(book);
            s.page = Access.openPage(book);
        } else if (screen instanceof BookSignScreen book) {
            s.kind = WRITING;
            s.lines = Access.bookPages(book);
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

    /** Render thread: opens the screens the server has no part in. */
    static void reopen(OpenScreen s, Minecraft client) {
        if (s.kind == null) return;
        switch (s.kind) {
            case INVENTORY -> client.gui.setScreen(new InventoryScreen(client.player));
            case CREATIVE -> {
                Access.setCreativeTab(s.tab == null ? null : Identifier.tryParse(s.tab));
                client.gui.setScreen(new CreativeModeInventoryScreen(client.player, client.player.connection.enabledFeatures(),
                        client.options.operatorItemsTab().get()));
                if (client.gui.screen() instanceof CreativeModeInventoryScreen creative) {
                    Access.setCreative(creative, s.text, s.scroll);
                    creative.getMenu().setCarried(OpenScreen.read(s.held, client.level.registryAccess()));
                }
            }
            case MENU -> client.gui.setScreen(new PauseScreen(true));
            case OPTIONS -> client.gui.setScreen(new OptionsScreen(new PauseScreen(true), client.options));
            case ADVANCEMENTS -> client.gui.setScreen(new AdvancementsScreen(client.player.connection.getAdvancements()));
            case STATISTICS -> client.gui.setScreen(new StatsScreen(new PauseScreen(true), client.player.getStats()));
            case CHAT -> client.gui.setScreen(new ChatScreen(s.text == null ? "" : s.text, false));
            case BOOK -> {
                ItemStack book = client.player.getMainHandItem().has(DataComponents.WRITTEN_BOOK_CONTENT)
                        ? client.player.getMainHandItem() : client.player.getOffhandItem();
                BookViewScreen.BookAccess contents = BookViewScreen.BookAccess.fromItem(book);
                if (contents == null) return;
                BookViewScreen screen = new BookViewScreen(contents);
                client.gui.setScreen(screen);
                screen.setPage(s.page);
            }
            case WRITING -> {
                for (InteractionHand hand : InteractionHand.values()) {
                    ItemStack book = client.player.getItemInHand(hand);
                    WritableBookContent content = book.get(DataComponents.WRITABLE_BOOK_CONTENT);
                    if (content == null) continue;
                    BookEditScreen screen = new BookEditScreen(client.player, book, hand, content);
                    client.gui.setScreen(screen);
                    if (s.lines != null && !s.lines.isEmpty()) Access.writeBook(screen, s.lines, s.page);
                    return;
                }
            }
            default -> {
            }
        }
    }

    /** Render thread, once a container is on screen: its lid was already up and had made its sound. */
    static void settle(OpenScreen s, Minecraft client) {
        if (s.isSign() && s.lines != null && client.gui.screen() instanceof AbstractSignEditScreen sign) Access.writeSign(sign, s.lines, s.page);
        if (!s.isContainer()) return;
        client.getSoundManager().stop();
        if (s.where != null && s.where.entity == null) Access.raiseLid(client.level, s.where.pos());
    }

    private SeenScreen() {
    }
}
