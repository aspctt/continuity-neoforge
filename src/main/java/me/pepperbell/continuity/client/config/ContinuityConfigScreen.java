package me.pepperbell.continuity.client.config;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.Minecraft;
//? if <26.1 {
import net.minecraft.client.gui.GuiGraphics;
//?} else
//import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public class ContinuityConfigScreen extends Screen {
	// Opaque white. The alpha has to be spelled out, because text without any is skipped from 1.21.6 on.
	private static final int TITLE_COLOR = 0xFFFFFFFF;

	private final Screen parent;
	private final ContinuityConfig config;

	private List<Value<?>> values;

	public ContinuityConfigScreen(Screen parent) {
		this(parent, ContinuityConfig.INSTANCE);
	}

	public ContinuityConfigScreen(Screen parent, ContinuityConfig config) {
		super(Component.translatable(getTranslationKey("title")));
		this.parent = parent;
		this.config = config;
	}

	@Override
	protected void init() {
		Value<Boolean> connectedTextures = Value.of(config.connectedTextures, Value.Flag.RELOAD_WORLD_RENDERER);
		Value<Boolean> emissiveTextures = Value.of(config.emissiveTextures, Value.Flag.RELOAD_WORLD_RENDERER);
		//? if <26.1 {
		Value<Boolean> customBlockLayers = Value.of(config.customBlockLayers, Value.Flag.RELOAD_WORLD_RENDERER);

		values = List.of(connectedTextures, emissiveTextures, customBlockLayers);
		//?} else {
		/*values = List.of(connectedTextures, emissiveTextures);
		*///?}

		addRenderableWidget(startBooleanValueButton(connectedTextures)
				.bounds(width / 2 - 100 - 110, height / 2 - 10 - 12, 200, 20)
				.build());
		addRenderableWidget(startBooleanValueButton(emissiveTextures)
				.bounds(width / 2 - 100 + 110, height / 2 - 10 - 12, 200, 20)
				.build());
		//? if <26.1 {
		addRenderableWidget(startBooleanValueButton(customBlockLayers)
				.bounds(width / 2 - 100 - 110, height / 2 - 10 + 12, 200, 20)
				.build());
		//?}

		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE,
				button -> {
					saveValues();
					onClose();
				})
				.bounds(width / 2 - 75 - 79, height - 40, 150, 20)
				.build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
				.bounds(width / 2 - 75 + 79, height - 40, 150, 20)
				.build());
	}

	//? if <26.1 {
	@Override
	public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
		super.render(guiGraphics, mouseX, mouseY, partialTick);
		guiGraphics.drawCenteredString(font, title, width / 2, 30, TITLE_COLOR);
	}
	//?} elif <26.4 {
	/*@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(font, title, width / 2, 30, TITLE_COLOR);
	}
	*///?} else {
	/*// 26.4 keeps the mouse position and the partial tick on the graphics instead of passing them along.
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		graphics.centeredText(font, title, width / 2, 30, TITLE_COLOR);
	}
	*///?}

	@Override
	public void onClose() {
		//? if <26.2 {
		minecraft.setScreen(parent);
		//?} else
		//minecraft.setScreenAndShow(parent);
	}

	private void saveValues() {
		EnumSet<Value.Flag> flags = EnumSet.noneOf(Value.Flag.class);

		for (Value<?> value : values) {
			if (value.isChanged()) {
				value.saveToOption();
				flags.addAll(value.getFlags());
			}
		}

		config.save();

		for (Value.Flag flag : flags) {
			flag.onSave();
		}
	}

	static String getTranslationKey(String optionKey) {
		return "options.continuity." + optionKey;
	}

	static String getTooltipKey(String translationKey) {
		return translationKey + ".tooltip";
	}

	private Button.Builder startBooleanValueButton(Value<Boolean> value) {
		String translationKey = getTranslationKey(value.getOption().getKey());
		Component text = Component.translatable(translationKey);
		Component tooltipText = Component.translatable(getTooltipKey(translationKey));

		return Button.builder(CommonComponents.optionNameValue(text, CommonComponents.optionStatus(value.get())),
				button -> {
					boolean newValue = !value.get();
					value.set(newValue);
					Component valueText = CommonComponents.optionStatus(newValue);
					if (value.isChanged()) {
						valueText = valueText.copy().withStyle(style -> style.withBold(true));
					}
					button.setMessage(CommonComponents.optionNameValue(text, valueText));
				})
				.tooltip(Tooltip.create(tooltipText));
	}

	private static class Value<T> {
		private final Option<T> option;
		private final Set<Flag> flags;
		private final T originalValue;
		private T value;

		public Value(Option<T> option, Set<Flag> flags) {
			this.option = option;
			this.flags = flags;
			originalValue = this.option.get();
			value = originalValue;
		}

		public static <T> Value<T> of(Option<T> option, Flag... flags) {
			EnumSet<Flag> flagSet = EnumSet.noneOf(Flag.class);
			Collections.addAll(flagSet, flags);
			return new Value<>(option, flagSet);
		}

		public Option<T> getOption() {
			return option;
		}

		public Set<Flag> getFlags() {
			return flags;
		}

		public T get() {
			return value;
		}

		public void set(T value) {
			this.value = value;
		}

		public boolean isChanged() {
			return !value.equals(originalValue);
		}

		public void saveToOption() {
			option.set(value);
		}

		public enum Flag {
			RELOAD_WORLD_RENDERER {
				@Override
				public void onSave() {
					//? if <26.2 {
					Minecraft.getInstance().levelRenderer.allChanged();
					//?} else {
					/*// 26.2 moved the record of which sections need building out of the renderer. Asking only the renderer
					// throws the terrain away with every section still marked as built, so the world stays empty.
					Minecraft.getInstance().levelExtractor.allChanged();
					*///?}
				}
			};

			public abstract void onSave();
		}
	}
}
