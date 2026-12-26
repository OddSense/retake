package com.studiobing.retake.state;

import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.minecraft.client.gui.EditBox;
import net.minecraft.client.gui.screen.ChatInputSuggestor;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.advancement.AdvancementsScreen;
import net.minecraft.client.gui.screen.ingame.AbstractCommandBlockScreen;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import net.minecraft.client.gui.screen.ingame.BookSigningScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.SmithingScreen;
import net.minecraft.client.gui.screen.recipebook.RecipeAlternativesWidget;
import net.minecraft.client.gui.screen.recipebook.RecipeBookResults;
import net.minecraft.client.gui.screen.recipebook.RecipeBookWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.EntryListWidget;
import net.minecraft.client.gui.widget.ScrollableLayoutWidget;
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
        for (List<?> list : List.of(screen.drawables, screen.children, screen.selectables)) {
            s.list(list);
            for (Object part : list) s.add(part);
        }
        // The ones a stack is being spread over.
        if (screen instanceof HandledScreen<?> container) s.list(container.cursorDragSlots);
        switch (screen) {
            case ChatScreen chat -> s.add(chat.chatInputSuggestor);
            case AbstractCommandBlockScreen block -> s.add(block.commandSuggestor);
            case AdvancementsScreen advancements -> s.add(advancements.selectedTab);
            case BookEditScreen book -> s.list(book.pages);
            case BookSigningScreen book -> s.list(book.pages);
            case SmithingScreen smithing -> {
                s.add(smithing.templateSlotIcon);
                s.add(smithing.baseSlotIcon);
                s.add(smithing.additionsSlotIcon);
                // What the armor stand wears.
                s.last.add(smithing::setup);
            }
            case AbstractSignEditScreen sign -> {
                s.array(sign.messages);
                s.add(sign.selectionManager);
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
        if (part instanceof ClickableWidget one) add(one.tooltip);
        switch (part) {
            case EditBoxWidget box -> add(box.editBox);
            case EditBox text -> list(text.lines);
            case ChatInputSuggestor hints -> {
                list(hints.messages);
                add(hints.window);
            }
            case RecipeBookWidget<?> book -> {
                add(book.searchField);
                add(book.toggleCraftableButton);
                add(book.recipesArea);
                list(book.tabButtons);
                book.tabButtons.forEach(this::add);
                ghosts(book.ghostRecipe.items);
                have(book.recipeFinder.recipeMatcher.available);
                // Which of them are red.
                if (book.recipeBook != null) last.add(book::populateAllRecipes);
            }
            case RecipeBookResults page -> {
                add(page.alternatesWidget);
                add(page.nextPageButton);
                add(page.prevPageButton);
                page.resultButtons.forEach(this::add);
            }
            case ScrollableLayoutWidget.Container area -> {
                // Everything in it is moved when it's scrolled, and there's no asking it by how much.
                double scrolled = area.getScrollY();
                first.add(() -> area.setScrollY(scrolled));
                list(area.children);
                area.children.forEach(this::add);
            }
            case EntryListWidget<?> rows -> {
                list(rows.children);
                last.add(rows::recalculateAllChildrenPositions);
            }
            case RecipeAlternativesWidget others -> {
                list(others.alternativeButtons);
                for (Object other : others.alternativeButtons) add(other);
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
