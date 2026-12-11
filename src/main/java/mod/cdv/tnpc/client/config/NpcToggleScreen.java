package mod.cdv.tnpc.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.fml.loading.FMLPaths;
import org.jetbrains.annotations.Nullable;

final class NpcToggleScreen extends Screen {
    private static final int ROW_START = 57;
    private static final int ROW_HEIGHT = 23;
    private static final int FOOTER = 74;

    private enum View { OPTIONS, SCOPES, SECTIONS, EDIT }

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
    private ToggleConfigFiles.Option editing;
    private String input = "";
    private boolean inputTouched;
    @Nullable private Component inputError;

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
                button(sectionLabel(section), left + half + 6, 30, rowWidth - half - 6, () -> show(View.SECTIONS))
                    .setTooltip(sectionTooltip(section));
                var options = section.options.stream().filter(option -> faction == null || option.loadoutPath() != null).toList();
                int y = ROW_START;
                for (var option : page(options)) {
                    var caption = optionLabel(option);
                    addRenderableWidget(Button.builder(caption, row -> {
                        if (!option.isBoolean()) {
                            openEditor(option);
                            return;
                        }
                        files.cycle(option, faction);
                        status = null;
                        var updated = optionLabel(option);
                        row.setMessage(updated);
                        row.setTooltip(optionTooltip(option, updated));
                        saveButton.active = files.hasEdits();
                        saveButton.setTooltip(null);
                        backButton.setMessage(backLabel());
                    }).bounds(left, y, rowWidth, 20).tooltip(optionTooltip(option, caption)).build());
                    y += ROW_HEIGHT;
                }
                arrows(left, rowWidth, options.size());
                button(label("reset"), left, height - 69 - ROW_HEIGHT, rowWidth, this::confirmReset);
                backButton = button(backLabel(), left, height - 30, half, this::onClose);
                saveButton = button(label("save"), left + half + 6, height - 30, rowWidth - half - 6, this::save);
                saveButton.active = files.hasEdits();
                if (status != null) saveButton.setTooltip(Tooltip.create(status));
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
            case EDIT -> rebuildEditor(left, rowWidth);
            case SECTIONS -> {
                var sections = sections();
                int y = ROW_START;
                for (var candidate : page(sections)) {
                    button(sectionLabel(candidate), left, y, rowWidth, () -> {
                        section = candidate;
                        show(View.OPTIONS);
                    }).setTooltip(sectionTooltip(candidate));
                    y += ROW_HEIGHT;
                }
                arrows(left, rowWidth, sections.size());
                button(label("back"), left, height - 30, rowWidth, () -> show(View.OPTIONS));
            }
        }
    }

    private List<ToggleConfigFiles.Section> sections() {
        return Arrays.stream(ToggleConfigFiles.Section.values())
            .filter(candidate -> faction == null || candidate.options.stream().anyMatch(t -> t.loadoutPath() != null))
            .toList();
    }

    private int rows() {
        int footer = view == View.OPTIONS ? FOOTER + ROW_HEIGHT : FOOTER;
        return Math.max(1, (height - ROW_START - footer) / ROW_HEIGHT);
    }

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

    private void openEditor(ToggleConfigFiles.Option option) {
        editing = option;
        var selected = files.selection(option, faction);
        var effective = selected.inherited() ? files.inherited(option, faction) : selected;
        input = effective.value() == null ? "" : inputValue(effective.value());
        inputTouched = effective.value() != null;
        inputError = null;
        status = null;
        view = View.EDIT;
        rebuild();
    }

    private void rebuildEditor(int left, int rowWidth) {
        int half = (rowWidth - 6) / 2;
        var selected = files.selection(editing, faction);
        if (faction == null) {
            button(label("back"), left, height - 30, rowWidth, this::closeEditor);
        } else {
            button(label("back"), left, height - 30, half, this::closeEditor);
            button(label("inherit_action"), left + half + 6, height - 30, rowWidth - half - 6,
                () -> acceptValue(null)).active = !selected.inherited();
        }

        List<String> choices = editing.choices();
        if (!choices.isEmpty()) {
            int y = ROW_START;
            for (String choice : choices) {
                var value = new JsonPrimitive(choice);
                var choiceButton = button(choiceLabel(choice), left, y, rowWidth, () -> acceptValue(value));
                choiceButton.active = !value.equals(selected.value());
                choiceButton.setTooltip(Tooltip.create(label("choice." + choice + ".description")));
                y += ROW_HEIGHT;
            }
            return;
        }

        String unit = editing.isNumber() ? ConfigOptionRules.unit(editing.globalPath()) : null;
        int inputWidth = unit == null ? rowWidth : rowWidth - font.width(label("unit." + unit)) - 9;
        var box = new EditBox(font, left, ROW_START, inputWidth, 20, optionName(editing));
        box.setMaxLength(Math.max(2048, input.length()));
        box.setValue(input);
        box.setTooltip(optionTooltip(editing, optionName(editing)));
        if (!inputTouched) box.setHint(label("enter_value"));
        addRenderableWidget(box);
        var apply = button(label("apply_value"), left, ROW_START + 26, rowWidth, () -> {
            try {
                acceptValue(files.parse(editing, input));
            } catch (ConfigOptionRules.InvalidValue error) {
                inputError = errorLabel(error);
            }
        });
        box.setResponder(value -> {
            input = value;
            inputTouched = true;
            validateInput(apply);
        });
        validateInput(apply);
        setInitialFocus(box);
    }

    private void validateInput(Button apply) {
        inputError = null;
        apply.active = inputTouched;
        if (!inputTouched) return;
        try {
            files.parse(editing, input);
        } catch (ConfigOptionRules.InvalidValue error) {
            inputError = errorLabel(error);
            apply.active = false;
        }
    }

    private void acceptValue(@Nullable JsonPrimitive value) {
        files.set(editing, faction, value);
        closeEditor();
    }

    private void closeEditor() {
        editing = null;
        inputError = null;
        view = View.OPTIONS;
        rebuild();
    }

    private Component optionName(ToggleConfigFiles.Option option) {
        return Component.translatableWithFallback(option.labelKey(), option.key());
    }

    private Component optionLabel(ToggleConfigFiles.Option option) {
        return label("option_value", optionName(option), selectedLabel(option));
    }

    private static Tooltip optionTooltip(ToggleConfigFiles.Option option, Component caption) {
        String key = option.labelKey() + ".description";
        if (!Language.getInstance().has(key)) return Tooltip.create(caption, null);
        var description = Component.translatable(key);
        return Tooltip.create(caption.copy().append("\n\n").append(description), description);
    }

    private Component selectedLabel(ToggleConfigFiles.Option option) {
        var selection = files.selection(option, faction);
        if (selection.mixed()) return label("value.mixed");
        if (selection.inherited()) {
            var inherited = files.inherited(option, faction);
            return label("value.inherited", inherited.mixed() ? label("value.mixed") : valueLabel(option, inherited.value()));
        }
        return valueLabel(option, selection.value());
    }

    private static Component valueLabel(ToggleConfigFiles.Option option, JsonElement value) {
        if (option.isBoolean()) return label(ToggleConfigFiles.isOn(value) ? "value.on" : "value.off");
        String text = inputValue(value);
        if (option.choices().contains(text)) return choiceLabel(text);
        if (text.isEmpty()) return label("value.empty");
        String unit = option.isNumber() ? ConfigOptionRules.unit(option.globalPath()) : null;
        return unit == null ? Component.literal(text) : label("value.with_unit", text, label("unit." + unit));
    }

    private static String inputValue(JsonElement value) {
        return value.isJsonPrimitive() ? value.getAsString() : value.toString();
    }

    private static Component choiceLabel(String choice) {
        return label("choice." + choice);
    }

    private static Component errorLabel(ConfigOptionRules.InvalidValue error) {
        if (error.key.equals("order") || error.key.equals("order_strict")) {
            String section = (String) error.arguments[0];
            String lower = (String) error.arguments[2];
            String upper = (String) error.arguments[3];
            return label("error." + error.key, label("section." + section), error.arguments[1],
                Component.translatableWithFallback("tacznpcs.config.option." + section + "." + lower, lower),
                Component.translatableWithFallback("tacznpcs.config.option." + section + "." + upper, upper))
                .withStyle(ChatFormatting.RED);
        }
        return label("error." + error.key, error.arguments).withStyle(ChatFormatting.RED);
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

    private static Tooltip sectionTooltip(ToggleConfigFiles.Section section) {
        return Tooltip.create(label("section." + section.id + ".description"));
    }

    private void confirmReset() {
        if (files == null || worldOpen()) return;
        var selectedSection = section;
        var selectedFaction = faction;
        var title = label("reset_title", sectionLabel(selectedSection));
        var message = selectedFaction == null ? label("reset_global") : label("reset_faction", selectedFaction);
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && !worldOpen()) {
                boolean pending = files.reset(selectedSection, selectedFaction);
                status = label(pending ? "reset_pending" : "reset_at_defaults").withStyle(ChatFormatting.YELLOW);
            }
            minecraft.setScreen(this);
        }, title, message, label("reset_confirm"), CommonComponents.GUI_CANCEL));
    }

    private void save() {
        if (files == null || worldOpen()) return;
        try {
            files.save();
            status = label("saved").withStyle(ChatFormatting.GREEN);
        } catch (ConfigOptionRules.InvalidValue error) {
            status = errorLabel(error);
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not save NPC settings", error);
            status = label("save_failed").withStyle(ChatFormatting.RED);
        }
        rebuild();
    }

    @Override
    public void onClose() {
        if (view == View.EDIT) closeEditor();
        else minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        Component heading = switch (view) {
            case OPTIONS -> title;
            case SCOPES -> label("pick_scope");
            case SECTIONS -> label("pick_section");
            case EDIT -> optionName(editing);
        };
        graphics.drawCenteredString(font, heading, width / 2, 15, 0xffffff);
        if (view == View.EDIT) {
            graphics.drawCenteredString(font, label("current_value", selectedLabel(editing)), width / 2, 33, 0xffffff);
            if (editing.isNumber()) {
                String unit = ConfigOptionRules.unit(editing.globalPath());
                if (unit != null) {
                    int right = (width + Math.min(410, width - 24)) / 2;
                    var caption = label("unit." + unit);
                    graphics.drawString(font, caption, right - font.width(caption), ROW_START + 6, 0xffffff);
                }
            }
            if (inputError != null) graphics.drawWordWrap(font, inputError, 16, ROW_START + 52, width - 32, 0xffffff);
        }
        if (status != null) {
            if (files == null) {
                graphics.drawWordWrap(font, status, 18, 45, width - 36, 0xffffff);
            } else {
                var lines = font.split(status, width - 24);
                for (int i = 0; i < Math.min(lines.size(), 2); i++) {
                    graphics.drawCenteredString(font, lines.get(i), width / 2, height - 48 + i * 9, 0xffffff);
                }
            }
        }
    }

    private static MutableComponent label(String key, Object... arguments) {
        return Component.translatable("tacznpcs.config." + key, arguments);
    }
}
