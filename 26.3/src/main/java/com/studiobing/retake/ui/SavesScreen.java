package com.studiobing.retake.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.Cinematic;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.Remote;
import com.studiobing.retake.Retake;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.Settings;
import com.studiobing.retake.SlowMotion;
import org.jspecify.annotations.Nullable;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Every save, newest first, as a grid or a list, with a picture of the moment it was made. Click one for its Rewind button, or
 * right-click it to rewind right away.
 */
public final class SavesScreen extends Screen {
    private static final int TOP = 28;
    private static final int RENAME_H = KeyCaps.CAP_H;

    private static final int DELETE_SIZE = 13;
    private static final int DELETE_INSET = 3;
    private static final Identifier DELETE = Identifier.fromNamespaceAndPath(Retake.ID, "delete");
    private static final Identifier DELETE_HOVERED = Identifier.fromNamespaceAndPath(Retake.ID, "delete_hovered");

    /** The rewind symbol's own size, before it's drawn bigger. */
    private static final int REWIND_W = 8;
    private static final int REWIND_H = 7;
    /** Clicks this close around the symbol count too. */
    private static final int REWIND_REACH = 4;
    /** Two arrows pointing left. */
    private static final Identifier REWIND = Identifier.fromNamespaceAndPath(Retake.ID, "rewind");

    private static final int STAR_SIZE = 16;
    /** It has some room around it in its picture. This way what's seen of it is as far from the edges as the trash can is. */
    private static final int STAR_X = 2;
    private static final int STAR_Y = 1;
    private static final Identifier STAR = Identifier.fromNamespaceAndPath(Retake.ID, "star");
    private static final Identifier STAR_OFF = Identifier.fromNamespaceAndPath(Retake.ID, "star_off");
    private static final Identifier STAR_OFF_HOVERED = Identifier.fromNamespaceAndPath(Retake.ID, "star_off_hovered");
    private static final Identifier GRID_VIEW = Identifier.fromNamespaceAndPath(Retake.ID, "grid_view");
    private static final Identifier LIST_VIEW = Identifier.fromNamespaceAndPath(Retake.ID, "list_view");
    private static final int VIEW_BUTTON = 20;
    private static final int SECONDS_W = 120;
    private static final int SLOW_W = 150;
    private static final int CINEMATIC_W = 100;
    private static final int QUICK_PLACE_W = 100;
    private static final int TRANSFER_W = 110;
    private static final int BUTTON_GAP = 4;
    private static final int MIN_DONE = 60;
    /** One row of buttons with the gap to the next. */
    private static final int ROW = 24;

    private static final Component RENAME = Component.translatable("retake.saves.rename");
    private static final int MAX_NAME = 40;
    /** Like "Dec, 17, 2026, 1:32:05 PM". */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM, d, yyyy, h:mm:ss a", Locale.US);

    /**
     * Where the parts of one save go, measured from its top left corner. {@code outlined} is how tall the part with the
     * border is: just the picture in the grid, the whole row in the list.
     */
    private record Layout(boolean list, int w, int h, int gap, int outlined, int pictureW, int pictureH, int rewindPixel,
                          int textX, int nameY, int dateY, int renameRight, int renameY, int deleteX, int deleteY) {
        static Layout grid() {
            return new Layout(false, 160, 115, 10, 90, 160, 90, 3, 0, 95, 107, 160, 92, 160 - DELETE_SIZE - DELETE_INSET, DELETE_INSET);
        }

        static Layout list(int screenWidth) {
            int w = Math.min(360, screenWidth - 20);
            int deleteX = w - DELETE_SIZE - 6;
            return new Layout(true, w, 45, 5, 45, 80, 45, 2, 87, 4, 16, deleteX - 5, 16, deleteX, 16);
        }

        int rewindX() {
            return (pictureW - REWIND_W * rewindPixel) / 2;
        }

        int rewindY() {
            return (pictureH - REWIND_H * rewindPixel) / 2;
        }
    }

    private final @Nullable Screen parent;
    private Layout layout = Layout.grid();
    private @Nullable Button viewButton;
    /** How many rows of settings there are above Done, if they don't all fit next to it. */
    private int rowsAbove;
    /** Whether there's anyone to hand all this to. */
    private boolean friends;
    private List<Save> saves = new ArrayList<>();
    /** The save that was clicked, which shows the Rewind button. */
    private @Nullable Save selected;
    private int scroll;
    /** The save being renamed, and the text field standing in for its name. */
    private @Nullable Save renaming;
    private @Nullable EditBox nameField;

    public SavesScreen(@Nullable Screen parent) {
        super(Component.translatable("retake.saves.title"));
        this.parent = parent;
    }

    @Override
    public void added() {
        MenuHold.start(Minecraft.getInstance());
        super.added();
    }

    @Override
    protected void init() {
        finishRename(true);
        saves = new ArrayList<>(Saves.list());
        java.util.Collections.reverse(saves);
        if (!saves.contains(selected)) selected = null;
        List<AbstractWidget> settings = List.of(
                new NumberSlider(0, 0, SECONDS_W, 20, "retake.saves.rewind_seconds", Settings.SHORTEST_REWIND, Settings.LONGEST_REWIND,
                        Settings.rewindSeconds(), Settings::setRewindSeconds),
                new NumberSlider(0, 0, SLOW_W, 20, "retake.saves.slow_motion", SlowMotion.SLOWEST, SlowMotion.FASTEST,
                        Settings.slowTickRate(), Settings::setSlowTickRate),
                CycleButton.builder(Cinematic::title, Settings.cinematic()).withValues(Cinematic.values())
                        .create(0, 0, CINEMATIC_W, 20, Component.translatable("retake.saves.cinematic"), (button, what) -> {
                            Settings.setCinematic(what);
                            CinematicCursor.prepare(minecraft);
                        }),
                CycleButton.onOffBuilder(Settings.quickPlace())
                        .create(0, 0, QUICK_PLACE_W, 20, Component.translatable("retake.saves.quick_place"), (button, on) -> Settings.setQuickPlace(on)));
        int doneRoom = width - 20 - VIEW_BUTTON - BUTTON_GAP, settingsWidth = rowWidth(settings);
        List<List<AbstractWidget>> rows = doneRoom - settingsWidth - BUTTON_GAP < MIN_DONE ? evenRows(settings, width - 20) : List.of();
        rowsAbove = rows.size();
        // Done is only as wide as usual if the window has room for it.
        int doneWidth = Math.min(200, rows.isEmpty() ? doneRoom - settingsWidth - BUTTON_GAP : doneRoom);
        int doneX = (width - doneWidth - BUTTON_GAP - VIEW_BUTTON - (rows.isEmpty() ? settingsWidth + BUTTON_GAP : 0)) / 2;
        if (rows.isEmpty()) doneX = place(settings, doneX, height - 28);
        for (int i = 0; i < rowsAbove; i++) place(rows.get(i), (width - rowWidth(rows.get(i))) / 2, height - 28 - (rowsAbove - i) * ROW);
        settings.forEach(this::addRenderableWidget);
        viewButton = addRenderableWidget(Button.builder(Component.empty(), b -> switchView())
                .bounds(doneX + doneWidth + BUTTON_GAP, height - 28, VIEW_BUTTON, VIEW_BUTTON).build());
        useLayout();
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(doneX, height - 28, doneWidth, 20).build());
        friends = !RetakeClient.others().isEmpty();
        if (friends) addRenderableWidget(Button.builder(Component.translatable("retake.moderator.title"), b -> minecraft.gui.setScreen(new ModeratorScreen(this)))
                .bounds(width - TRANSFER_W - 4, 4, TRANSFER_W, 20).build());
    }

    /** No more rows than it takes, but not one that's full and one with a single button either. */
    private static List<List<AbstractWidget>> evenRows(List<AbstractWidget> all, int room) {
        List<List<AbstractWidget>> rows = rows(all, room);
        for (int less = room - 1; less > 0; less--) {
            List<List<AbstractWidget>> narrower = rows(all, less);
            if (narrower.size() > rows.size()) break;
            rows = narrower;
        }
        return rows;
    }

    /** As many as fit next to each other, and the rest below. */
    private static List<List<AbstractWidget>> rows(List<AbstractWidget> all, int room) {
        List<List<AbstractWidget>> rows = new ArrayList<>();
        for (AbstractWidget one : all) {
            if (rows.isEmpty() || rowWidth(rows.getLast()) + BUTTON_GAP + one.getWidth() > room) rows.add(new ArrayList<>());
            rows.getLast().add(one);
        }
        return rows;
    }

    private static int rowWidth(List<AbstractWidget> row) {
        int width = -BUTTON_GAP;
        for (AbstractWidget one : row) width += BUTTON_GAP + one.getWidth();
        return width;
    }

    /** Returns where the next thing after them goes. */
    private static int place(List<AbstractWidget> row, int x, int y) {
        for (AbstractWidget one : row) {
            one.setPosition(x, y);
            x += one.getWidth() + BUTTON_GAP;
        }
        return x;
    }

    /** A save made right before this opened is only finished now, and can push out an old one. */
    @Override
    public void tick() {
        super.tick();
        List<Save> now = new ArrayList<>(Saves.list());
        java.util.Collections.reverse(now);
        if (!now.equals(saves) || friends == RetakeClient.others().isEmpty()) rebuildWidgets();
    }

    private void switchView() {
        Settings.setListView(!Settings.listView());
        useLayout();
    }

    private void useLayout() {
        layout = Settings.listView() ? Layout.list(width) : Layout.grid();
        viewButton.setTooltip(Tooltip.create(Component.translatable(layout.list ? "retake.saves.grid_view" : "retake.saves.list_view")));
        // Keep the clicked save in sight, since everything moved.
        int at = saves.indexOf(selected);
        if (at >= 0) {
            int y = at / columns() * (layout.h + layout.gap);
            scroll = Math.min(y, Math.max(scroll, y + layout.h - (bottom() - 32)));
        }
        clampScroll();
    }

    private void clampScroll() {
        int rows = (saves.size() + columns() - 1) / columns();
        int max = Math.max(0, rows * (layout.h + layout.gap) - (bottom() - 32));
        scroll = Math.max(0, Math.min(max, scroll));
    }

    private int bottom() {
        return height - 36 - rowsAbove * ROW;
    }

    private void load(Save save) {
        if (!save.canRewind()) return;
        onClose();
        RetakeClient.rewindTo(minecraft, save);
    }

    private void askDelete(Save save) {
        minecraft.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) Saves.delete(save);
            minecraft.gui.setScreen(this);
        }, Component.translatable("retake.saves.delete_confirm", save.title()), Component.empty(),
                Component.translatable("retake.saves.delete"), CommonComponents.GUI_CANCEL));
    }

    private int columns() {
        return layout.list ? 1 : Math.max(1, (width - 20 + layout.gap) / (layout.w + layout.gap));
    }

    private int cardX(int index) {
        int cols = columns();
        return (width - (cols * (layout.w + layout.gap) - layout.gap)) / 2 + index % cols * (layout.w + layout.gap);
    }

    private int cardY(int index) {
        return 32 - scroll + index / columns() * (layout.h + layout.gap);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor context, int mouseX, int mouseY, float deltaTicks) {
        super.extractBackground(context, mouseX, mouseY, deltaTicks);
        context.fill(0, 0, width, height, 0x80000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float deltaTicks) {
        super.extractRenderState(context, mouseX, mouseY, deltaTicks);
        context.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        // Shows the view a click switches to.
        context.blitSprite(RenderPipelines.GUI_TEXTURED, layout.list ? GRID_VIEW : LIST_VIEW, viewButton.getX() + 5, viewButton.getY() + 5, 11, 11);
        if (saves.isEmpty()) {
            context.centeredText(font, Component.translatable("retake.saves.none"), width / 2, height / 2 - 10, 0xFFA0A0A0);
            return;
        }
        int bottom = bottom();
        context.enableScissor(0, TOP, width, bottom);
        for (int i = 0; i < saves.size(); i++) {
            int x = cardX(i), y = cardY(i);
            if (y > bottom || y + layout.h < TOP) continue;
            drawSave(context, saves.get(i), x, y, mouseX, mouseY, deltaTicks);
        }
        context.disableScissor();
    }

    private void drawSave(GuiGraphicsExtractor context, Save s, int x, int y, int mouseX, int mouseY, float deltaTicks) {
        Layout l = layout;
        boolean inView = mouseY >= TOP && mouseY < bottom();
        box(context, x - 1, y - 1, l.w + 2, l.outlined + 2, 0xFFFFFFFF, l.list ? 0x80000000 : 0xFF202020);
        if (s.thumbnailId != null) {
            context.blit(RenderPipelines.GUI_TEXTURED, s.thumbnailId, x, y, 0, 0, l.pictureW, l.pictureH,
                    s.thumbWidth, s.thumbHeight, s.thumbWidth, s.thumbHeight);
        } else {
            Remote.wantPicture(s);
        }
        // Darker behind the rewind symbol, or it can't be seen on snow.
        if (showsRewind(s)) context.fill(x, y, x + l.pictureW, y + l.pictureH, 0x50000000);
        int renameLeft = l.renameRight - renameWidth();
        // The list's picture is too small for the held keys, so they go under the date.
        if (l.list) KeyCaps.drawOnCard(context, font, s, x + l.textX - 3, y, renameLeft - l.textX, l.h);
        else KeyCaps.drawOnCard(context, font, s, x, y, l.pictureW, l.pictureH);
        context.blitSprite(RenderPipelines.GUI_TEXTURED, inView && overDelete(mouseX, mouseY, x, y) ? DELETE_HOVERED : DELETE,
                x + l.deleteX, y + l.deleteY, DELETE_SIZE, DELETE_SIZE);
        if (s.canRewind()) {
            context.blitSprite(RenderPipelines.GUI_TEXTURED, s == Saves.current() ? STAR : inView && overStar(mouseX, mouseY, x, y) ? STAR_OFF_HOVERED : STAR_OFF,
                    x + STAR_X, y + STAR_Y, STAR_SIZE, STAR_SIZE);
        }
        if (showsRewind(s)) {
            context.blitSprite(RenderPipelines.GUI_TEXTURED, REWIND, x + l.rewindX(), y + l.rewindY(),
                    REWIND_W * l.rewindPixel, REWIND_H * l.rewindPixel, inView && overRewind(mouseX, mouseY, x, y) ? 0xFFFFFFFF : 0xCCFFFFFF);
        }
        if (s == renaming && nameField != null) {
            nameField.setWidth(l.renameRight - l.textX);
            nameField.setPosition(x + l.textX, y + l.nameY);
            nameField.extractRenderState(context, mouseX, mouseY, deltaTicks);
        } else {
            String name = s.title();
            int room = renameLeft - l.textX - 4;
            if (font.width(name) > room) name = font.plainSubstrByWidth(name, room - font.width("...")) + "...";
            context.text(font, name, x + l.textX, y + l.nameY, s == Saves.current() ? 0xFFFFE060 : 0xFFFFFFFF);
            KeyCaps.drawKey(context, font, RENAME, x + renameLeft, y + l.renameY, inView && overRename(mouseX, mouseY, x, y));
        }
        context.text(font, DATE.format(s.madeAt), x + l.textX, y + l.dateY, 0xFF808080);
    }

    /** A one pixel outline around a fill that can be see-through. */
    private static void box(GuiGraphicsExtractor context, int x, int y, int w, int h, int outline, int fill) {
        context.fill(x, y, x + w, y + 1, outline);
        context.fill(x, y + h - 1, x + w, y + h, outline);
        context.fill(x, y + 1, x + 1, y + h - 1, outline);
        context.fill(x + w - 1, y + 1, x + w, y + h - 1, outline);
        context.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
    }

    private int renameWidth() {
        return KeyCaps.capWidth(font, RENAME);
    }

    private boolean overRename(double mouseX, double mouseY, int x, int y) {
        int left = x + layout.renameRight - renameWidth(), top = y + layout.renameY;
        return mouseX >= left && mouseX < x + layout.renameRight && mouseY >= top && mouseY < top + RENAME_H;
    }

    private boolean showsRewind(Save save) {
        return save == selected && save.canRewind();
    }

    private boolean overRewind(double mouseX, double mouseY, int x, int y) {
        int left = x + layout.rewindX(), top = y + layout.rewindY();
        return mouseX >= left - REWIND_REACH && mouseX < left + REWIND_W * layout.rewindPixel + REWIND_REACH
                && mouseY >= top - REWIND_REACH && mouseY < top + REWIND_H * layout.rewindPixel + REWIND_REACH;
    }

    private static boolean overStar(double mouseX, double mouseY, int x, int y) {
        int left = x + STAR_X, top = y + STAR_Y;
        return mouseX >= left && mouseX < left + STAR_SIZE && mouseY >= top && mouseY < top + STAR_SIZE;
    }

    private boolean overDelete(double mouseX, double mouseY, int x, int y) {
        int left = x + layout.deleteX, top = y + layout.deleteY;
        return mouseX >= left && mouseX < left + DELETE_SIZE && mouseY >= top && mouseY < top + DELETE_SIZE;
    }

    /** Turns the name into a text field with the whole name selected, so typing replaces it. */
    private void startRename(Save save) {
        renaming = save;
        nameField = new EditBox(font, 0, 0, layout.renameRight - layout.textX, 10, RENAME);
        nameField.setBordered(false);
        nameField.setMaxLength(MAX_NAME);
        nameField.setValue(save.title());
        nameField.setCursorPosition(nameField.getValue().length());
        nameField.setHighlightPos(0);
        addWidget(nameField);
        setFocused(nameField);
    }

    private void finishRename(boolean keep) {
        if (renaming == null || nameField == null) return;
        Save save = renaming;
        EditBox field = nameField;
        renaming = null;
        nameField = null;
        setFocused(null);
        removeWidget(field);
        if (keep) Saves.rename(save, field.getValue());
    }

    @Override
    public boolean keyPressed(KeyEvent input) {
        if (renaming != null) {
            if (input.key() == InputConstants.KEY_RETURN || input.key() == InputConstants.KEY_NUMPADENTER) {
                finishRename(true);
                return true;
            }
            if (input.key() == InputConstants.KEY_ESCAPE) {
                finishRename(false);
                return true;
            }
        }
        return super.keyPressed(input);
    }

    @Override
    public void removed() {
        finishRename(true);
        super.removed();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (nameField != null && !nameField.isMouseOver(click.x(), click.y())) finishRename(true);
        if (super.mouseClicked(click, doubled)) return true;
        if (click.y() < TOP || click.y() >= bottom()) return false;
        for (int i = 0; i < saves.size(); i++) {
            Save s = saves.get(i);
            int x = cardX(i), y = cardY(i);
            if (click.x() < x || click.x() >= x + layout.w || click.y() < y || click.y() >= y + layout.h) continue;
            if (click.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                load(s);
            } else if (click.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                if (overDelete(click.x(), click.y(), x, y)) askDelete(s);
                else if (s.canRewind() && overStar(click.x(), click.y(), x, y)) Saves.star(s);
                else if (overRename(click.x(), click.y(), x, y)) startRename(s);
                else if (showsRewind(s) && (doubled || overRewind(click.x(), click.y(), x, y))) load(s);
                else selected = s;
            }
            return true;
        }
        selected = null;
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        scroll -= (int) (verticalAmount * 20);
        clampScroll();
        return true;
    }

    @Override
    public void onClose() {
        // In a friend's world everything has to go on at the same time, so the host closes it.
        if (Remote.menuIsUp()) Remote.closeMenu();
        else minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
