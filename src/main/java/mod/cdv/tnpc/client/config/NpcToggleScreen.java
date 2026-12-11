package mod.cdv.tnpc.client.config;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.fml.loading.FMLPaths;
import org.jetbrains.annotations.Nullable;

final class NpcToggleScreen extends Screen {
    private static final int ROW_START = 57;
    private static final int ROW_HEIGHT = 23;
    private static final int FOOTER = 74;

    private enum View { OPTIONS, SCOPES, SECTIONS }

    private final Screen parent;
    @Nullable private ToggleConfigFiles files;
    @Nullable private String faction;
    @Nullable private Component status;
    private ToggleConfigFiles.Section section = ToggleConfigFiles.Section.BEHAVIOR;
    private View view = View.OPTIONS;
    private int page;
    private boolean loadingAttempted;
    private Button saveButton;
    private Button backButton;

    NpcToggleScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (!loadingAttempted) {
            loadingAttempted = true;
            if (worldOpen()) {
                status = label("menu_only").withStyle(ChatFormatting.YELLOW);
            } else {
                try {
                    files = new ToggleConfigFiles(FMLPaths.CONFIGDIR.get());
                } catch (IOException | RuntimeException error) {
                    LogUtils.getLogger().error("Could not read NPC settings", error);
                    status = label("read_failed").withStyle(ChatFormatting.RED);
                }
            }
        }
        rebuild();
    }

    private boolean worldOpen() {
        return minecraft.getConnection() != null || minecraft.getSingleplayerServer() != null;
    }

    private void rebuild() {
        clearWidgets();
        int rowWidth = Math.min(410, width - 24);
        int left = (width - rowWidth) / 2;
        if (files == null) {
            button(label("back"), left, height - 30, rowWidth, this::onClose);
            return;
        }

        switch (view) {
            case OPTIONS -> {
                int half = (rowWidth - 6) / 2;
                button(faction == null ? label("scope.global") : label("scope.faction", faction),
                    left, 30, half, () -> show(View.SCOPES));
                button(sectionLabel(section), left + half + 6, 30, rowWidth - half - 6, () -> show(View.SECTIONS));
                var toggles = section.toggles.stream().filter(t -> faction == null || t.loadoutPath() != null).toList();
                int y = ROW_START;
                for (var toggle : page(toggles)) {
                    addRenderableWidget(Button.builder(optionLabel(toggle), row -> {
                        files.cycle(toggle, faction);
                        status = null;
                        row.setMessage(optionLabel(toggle));
                        saveButton.active = files.hasEdits();
                        backButton.setMessage(backLabel());
                    }).bounds(left, y, rowWidth, 20).build());
                    y += ROW_HEIGHT;
                }
                arrows(left, rowWidth, toggles.size());
                backButton = button(backLabel(), left, height - 30, half, this::onClose);
                saveButton = button(label("save"), left + half + 6, height - 30, rowWidth - half - 6, this::save);
                saveButton.active = files.hasEdits();
            }
            case SCOPES -> {
                var scopes = new ArrayList<>(files.factions());
                scopes.addFirst(null);
                int y = ROW_START;
                for (String scope : page(scopes)) {
                    button(scope == null ? label("scope.global") : label("scope.faction", scope),
                        left, y, rowWidth, () -> {
                            faction = scope;
                            if (!sections().contains(section)) section = ToggleConfigFiles.Section.BEHAVIOR;
                            show(View.OPTIONS);
                        });
                    y += ROW_HEIGHT;
                }
                arrows(left, rowWidth, scopes.size());
                button(label("back"), left, height - 30, rowWidth, () -> show(View.OPTIONS));
            }
            case SECTIONS -> {
                var sections = sections();
                int y = ROW_START;
                for (var candidate : page(sections)) {
                    button(sectionLabel(candidate), left, y, rowWidth, () -> {
                        section = candidate;
                        show(View.OPTIONS);
                    });
                    y += ROW_HEIGHT;
                }
                arrows(left, rowWidth, sections.size());
                button(label("back"), left, height - 30, rowWidth, () -> show(View.OPTIONS));
            }
        }
    }

    private List<ToggleConfigFiles.Section> sections() {
        return Arrays.stream(ToggleConfigFiles.Section.values())
            .filter(candidate -> faction == null || candidate.toggles.stream().anyMatch(t -> t.loadoutPath() != null))
            .toList();
    }

    private int rows() { return Math.max(1, (height - ROW_START - FOOTER) / ROW_HEIGHT); }

    private <T> List<T> page(List<T> items) {
        page = Math.min(page, Math.max(0, (items.size() - 1) / rows()));
        int start = Math.min(items.size(), page * rows());
        return items.subList(start, Math.min(items.size(), start + rows()));
    }

    private void arrows(int left, int rowWidth, int count) {
        int pages = Math.max(1, (count + rows() - 1) / rows());
        int y = height - 69;
        button(label("previous"), left, y, 52, () -> changePage(-1)).active = page > 0;
        button(label("page", page + 1, pages), left + 58, y, rowWidth - 116, () -> {}).active = false;
        button(label("next"), left + rowWidth - 52, y, 52, () -> changePage(1)).active = page + 1 < pages;
    }

    private void changePage(int delta) {
        page += delta;
        rebuild();
    }

    private void show(View next) {
        view = next;
        page = 0;
        rebuild();
    }

    private Component optionLabel(ToggleConfigFiles.Toggle toggle) {
        var state = faction == null ? files.global(toggle) : files.faction(toggle, faction);
        Component value = label("value." + state.name().toLowerCase(Locale.ROOT));
        if (state == ToggleConfigFiles.Choice.INHERIT)
            value = label("value.inherited", label("value." + files.global(toggle).name().toLowerCase(Locale.ROOT)));
        return label("option_value", Component.translatable(toggle.labelKey()), value);
    }

    private Button button(Component message, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(message, ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private Component backLabel() {
        return label(files.hasEdits() ? "discard" : "back");
    }

    private static Component sectionLabel(ToggleConfigFiles.Section section) {
        return label("section." + section.id);
    }

    private void save() {
        if (files == null || worldOpen()) return;
        try {
            files.save();
            status = label("saved").withStyle(ChatFormatting.GREEN);
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not save NPC settings", error);
            status = label("save_failed").withStyle(ChatFormatting.RED);
        }
        rebuild();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        Component heading = switch (view) {
            case OPTIONS -> title;
            case SCOPES -> label("pick_scope");
            case SECTIONS -> label("pick_section");
        };
        graphics.drawCenteredString(font, heading, width / 2, 15, 0xffffff);
        if (status != null) {
            if (files == null) {
                graphics.drawWordWrap(font, status, 18, 45, width - 36, 0xffffff);
            } else {
                graphics.drawCenteredString(font, status, width / 2, height - 44, 0xffffff);
            }
        }
    }

    private static MutableComponent label(String key, Object... arguments) {
        return Component.translatable("tacznpcs.config." + key, arguments);
    }
}
