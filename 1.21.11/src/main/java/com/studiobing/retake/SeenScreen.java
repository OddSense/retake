package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.SleepingChatScreen;
import net.minecraft.client.gui.screen.StatsScreen;
import net.minecraft.client.gui.screen.advancement.AdvancementsScreen;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import net.minecraft.client.gui.screen.ingame.BookScreen;
import net.minecraft.client.gui.screen.ingame.BookSigningScreen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.ScreenHandlerProvider;
import net.minecraft.client.gui.screen.option.GameOptionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.WritableBookContentComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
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
    static @Nullable OpenScreen onClient(MinecraftClient client, @Nullable OpenScreen s) {
        Screen screen = client.currentScreen;
        // Whoever slept has woken up when the world is opened again.
        if (screen == null || s == null || screen instanceof SleepingChatScreen) return null;
        if (screen instanceof CreativeInventoryScreen creative) {
            s.kind = CREATIVE;
            s.tab = Access.creativeTab();
            s.scroll = Access.creativeScroll(creative);
            s.text = Access.creativeSearch(creative);
            // In creative, only your game knows what's on the cursor.
            ItemStack held = creative.getScreenHandler().getCursorStack();
            s.held = held.isEmpty() ? null : OpenScreen.write(held, client.world.getRegistryManager());
        } else if (screen instanceof InventoryScreen) {
            s.kind = INVENTORY;
        } else if (screen instanceof ScreenHandlerProvider<?>) {
            s.kind = CONTAINER;
        } else if (screen instanceof BookScreen book) {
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
        } else if (screen instanceof BookSigningScreen book) {
            s.kind = WRITING;
            s.lines = Access.bookPages(book);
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

    /** Render thread: opens the screens the server has no part in. */
    static void reopen(OpenScreen s, MinecraftClient client) {
        if (s.kind == null) return;
        switch (s.kind) {
            case INVENTORY -> client.setScreen(new InventoryScreen(client.player));
            case CREATIVE -> {
                Access.setCreativeTab(s.tab == null ? null : Identifier.tryParse(s.tab));
                client.setScreen(new CreativeInventoryScreen(client.player, client.player.networkHandler.getEnabledFeatures(),
                        client.options.getOperatorItemsTab().getValue()));
                if (client.currentScreen instanceof CreativeInventoryScreen creative) {
                    Access.setCreative(creative, s.text, s.scroll);
                    creative.getScreenHandler().setCursorStack(OpenScreen.read(s.held, client.world.getRegistryManager()));
                }
            }
            case MENU -> client.setScreen(new GameMenuScreen(true));
            case OPTIONS -> client.setScreen(new OptionsScreen(new GameMenuScreen(true), client.options));
            case ADVANCEMENTS -> client.setScreen(new AdvancementsScreen(client.player.networkHandler.getAdvancementHandler()));
            case STATISTICS -> client.setScreen(new StatsScreen(new GameMenuScreen(true), client.player.getStatHandler()));
            case CHAT -> client.setScreen(new ChatScreen(s.text == null ? "" : s.text, false));
            case BOOK -> {
                ItemStack book = client.player.getMainHandStack().contains(DataComponentTypes.WRITTEN_BOOK_CONTENT)
                        ? client.player.getMainHandStack() : client.player.getOffHandStack();
                BookScreen.Contents contents = BookScreen.Contents.create(book);
                if (contents == null) return;
                BookScreen screen = new BookScreen(contents);
                client.setScreen(screen);
                screen.setPage(s.page);
            }
            case WRITING -> {
                for (Hand hand : Hand.values()) {
                    ItemStack book = client.player.getStackInHand(hand);
                    WritableBookContentComponent content = book.get(DataComponentTypes.WRITABLE_BOOK_CONTENT);
                    if (content == null) continue;
                    BookEditScreen screen = new BookEditScreen(client.player, book, hand, content);
                    client.setScreen(screen);
                    if (s.lines != null && !s.lines.isEmpty()) Access.writeBook(screen, s.lines, s.page);
                    return;
                }
            }
            default -> {
            }
        }
    }

    /** Render thread, once a container is on screen: its lid was already up and had made its sound. */
    static void settle(OpenScreen s, MinecraftClient client) {
        if (s.isSign() && s.lines != null && client.currentScreen instanceof AbstractSignEditScreen sign) Access.writeSign(sign, s.lines, s.page);
        if (!s.isContainer()) return;
        client.getSoundManager().stopAll();
        if (s.where != null && s.where.entity == null) Access.raiseLid(client.world, s.where.pos());
    }

    private SeenScreen() {
    }
}
