package com.studiobing.retake.state;

import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.inventory.SlotGroup;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.AbstractCommandBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookSignScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.world.level.block.entity.SignText;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * What's on an open screen: buttons, text boxes, the recipe book, the lines of a sign. Each remembers something of its own, like
 * what was typed. Only their own fields and lists get copied, never what those point at, because that also leads to the
 * game's font and its language.
 */
final class ScreenParts {
    static final ScreenParts NONE = new ScreenParts();

    /** All of them, once each. */
    final Set<Object> all = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Runnable> first = new ArrayList<>(), back = new ArrayList<>();
    /** What gets worked out again once all of those are back. */
    private final List<Runnable> last = new ArrayList<>();

    static ScreenParts of(Screen screen) {
        ScreenParts s = new ScreenParts();
        for (List<?> list : List.of(screen.renderables, screen.children, screen.narratables, screen.updatables)) {
            s.list(list);
            for (Object part : list) s.add(part);
        }
        if (screen instanceof AbstractContainerScreen<?> container) {
            // The ones a stack is being spread over.
            s.list(container.quickCraftSlots);
            s.list(container.slotGroups);
            container.slotGroups.forEach(s::add);
        }
        switch (screen) {
            case ChatScreen chat -> s.add(chat.commandSuggestions);
            case AbstractCommandBlockEditScreen block -> s.add(block.commandSuggestions);
            case AdvancementsScreen advancements -> s.add(advancements.selectedTab);
            // Which tab is lit up.
            case CreativeModeInventoryScreen creative -> s.add(creative.tabManager);
            case BookEditScreen book -> s.list(book.pages);
            case BookSignScreen book -> s.list(book.pages);
            case SmithingScreen smithing -> {
                s.add(smithing.templateIcon);
                s.add(smithing.baseIcon);
                s.add(smithing.additionalIcon);
                // What the armor stand wears.
                s.last.add(smithing::subInit);
            }
            case AbstractSignEditScreen sign -> {
                s.array(sign.messages);
                s.add(sign.text);
                s.array(sign.signLines);
                for (Object line : sign.signLines) s.add(line);
            }
            default -> {
            }
        }
        return s;
    }

    /** What other mods put on a screen stays theirs. Some of them list every item there is. */
    private void add(@Nullable Object part) {
        if (part == null || !part.getClass().getName().startsWith("net.minecraft.") || !all.add(part)) return;
        // How long the pointer has been on it.
        if (part instanceof AbstractWidget one) add(one.tooltip);
        switch (part) {
            case MultiLineEditBox box -> add(box.textField);
            case MultilineTextField text -> list(text.displayLines);
            case SignText.Mutable text -> {
                array(text.messages);
                array(text.filteredMessages);
            }
            case CommandSuggestions hints -> {
                list(hints.commandUsage);
                add(hints.suggestions);
            }
            case RecipeBookComponent<?> book -> {
                add(book.searchBox);
                add(book.filterButton);
                add(book.recipeBookPage);
                add(book.overlay);
                add(book.tabManager);
                add(book.tabBar);
                list(book.children);
                book.children.forEach(this::add);
                ghosts(book.ghostSlots.ingredients);
                have(book.stackedContents.raw.amounts);
                // Which of them are red.
                if (book.book != null) last.add(book::selectMatchingRecipes);
            }
            case SlotGroup slots -> slots.slots.forEach(this::add);
            case TabNavigationBar tabs -> tabs.tabButtons.forEach(this::add);
            case RecipeBookPage page -> {
                add(page.recipeGridWidget);
                list(page.children);
                page.children.forEach(this::add);
                add(page.forwardButton);
                add(page.backButton);
                page.buttons.forEach(this::add);
            }
            case ScrollableLayout.Container area -> {
                // Everything in it is moved when it's scrolled, and there's no asking it by how much.
                double scrolled = area.scrollAmount();
                first.add(() -> area.setScrollAmount(scrolled));
                list(area.children);
                area.children.forEach(this::add);
            }
            case AbstractSelectionList<?> rows -> {
                list(rows.children);
                last.add(rows::repositionEntries);
            }
            case OverlayRecipeComponent others -> {
                list(others.recipeButtons);
                for (Object other : others.recipeButtons) add(other);
            }
            default -> {
            }
        }
    }

    private <T> void list(Collection<T> now) {
        List<T> then = new ArrayList<>(now);
        back.add(() -> {
            now.clear();
            now.addAll(then);
        });
    }

    private void array(Object[] now) {
        Object[] then = now.clone();
        back.add(() -> System.arraycopy(then, 0, now, 0, now.length));
    }

    /** The see-through items of a recipe you clicked. */
    private <K, V> void ghosts(Reference2ObjectMap<K, V> now) {
        Reference2ObjectMap<K, V> then = new Reference2ObjectArrayMap<>(now);
        back.add(() -> {
            now.clear();
            now.putAll(then);
        });
    }

    /** What the recipe book knows you have. It only counts again when that changes. */
    private <K> void have(Reference2IntMap<K> now) {
        Reference2IntMap<K> then = new Reference2IntOpenHashMap<>(now);
        back.add(() -> {
            now.clear();
            now.putAll(then);
        });
    }

    /** Before any of their own values are back. */
    void scrollBack() {
        first.forEach(Runnable::run);
    }

    /** Everything goes back on the screen, in the same order. */
    void putBack() {
        back.forEach(Runnable::run);
        last.forEach(Runnable::run);
    }
}
