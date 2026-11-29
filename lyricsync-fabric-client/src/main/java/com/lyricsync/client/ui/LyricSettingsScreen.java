package com.lyricsync.client.ui;

import com.lyricsync.client.LyricSyncClientMod;
import com.lyricsync.client.config.LyricRenderSettings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

public class LyricSettingsScreen extends Screen {
	private static final int[] COLOR_OPTIONS = {
		0xFFFFFF, 0xFFD54F, 0x80DEEA, 0xF48FB1, 0xA5D6A7, 0xCE93D8
	};
	private static final String[] COLOR_NAMES = {
		"White", "Gold", "Cyan", "Pink", "Green", "Purple"
	};
	private static final String[] PARTICLE_TYPES = {
		"END_ROD", "ENCHANT", "PORTAL", "SOUL_FIRE_FLAME", "WAX_ON"
	};

	private final Screen parent;
	private final LyricRenderSettings settings = LyricRenderSettings.INSTANCE;

	public LyricSettingsScreen(Screen parent) {
		super(Component.literal("LyricSync Settings"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int left = this.width / 2 - 155;
		int right = this.width / 2 + 5;
		int y = this.height / 6;

		addRenderableWidget(CycleButton.onOffBuilder(settings.lyricsEnabled)
			.create(left, y, 305, 20, Component.literal("Lyrics Display (Master)"), (b, v) -> {
				settings.lyricsEnabled = v;
				if (!v) {
					LyricSyncClientMod.discardQueuedAndVisibleLyrics();
				}
			}));
		y += 24;

		addRenderableWidget(CycleButton.onOffBuilder(settings.boldText)
			.create(left, y, 150, 20, Component.literal("Bold Text"), (b, v) -> settings.boldText = v));
		addRenderableWidget(CycleButton.onOffBuilder(settings.randomColor)
			.create(right, y, 150, 20, Component.literal("Random Color"), (b, v) -> settings.randomColor = v));
		y += 24;

		addRenderableWidget(CycleButton.onOffBuilder(settings.textShadow)
			.create(left, y, 150, 20, Component.literal("Text Shadow"), (b, v) -> settings.textShadow = v));
		addRenderableWidget(CycleButton.onOffBuilder(settings.followPlayerView)
			.create(right, y, 150, 20, Component.literal("Follow Facing"), (b, v) -> settings.followPlayerView = v));
		y += 24;
		addRenderableWidget(CycleButton.onOffBuilder(settings.flashyText)
			.create(left, y, 305, 20, Component.literal("Glow Ink Flash Style"), (b, v) -> settings.flashyText = v));
		y += 24;
		addRenderableWidget(CycleButton.onOffBuilder(settings.transparentBackground)
			.create(left, y, 305, 20, Component.literal("Transparent Background"), (b, v) -> settings.transparentBackground = v));
		y += 24;
		addRenderableWidget(CycleButton.onOffBuilder(settings.fixedModeFacePlayer)
			.create(left, y, 305, 20, Component.literal("Fixed Mode: Rotate To Face Player"), (b, v) -> settings.fixedModeFacePlayer = v));
		y += 24;

		int initialColorIndex = findColorIndex(settings.fixedColorRgb);
		addRenderableWidget(CycleButton.<Integer>builder(i -> Component.literal(COLOR_NAMES[i]))
			.withValues(List.of(0, 1, 2, 3, 4, 5))
			.withInitialValue(initialColorIndex)
			.create(left, y, 305, 20, Component.literal("Fixed Color"), (b, i) -> settings.fixedColorRgb = COLOR_OPTIONS[i]));
		y += 28;

		addRenderableWidget(new FloatSlider(left, y, 305, 20, "Min Distance", 1.0, 10.0, settings.minDistance, value -> {
			settings.minDistance = value.floatValue();
			if (settings.maxDistance < settings.minDistance) {
				settings.maxDistance = settings.minDistance;
			}
		}));
		y += 24;
		addRenderableWidget(new FloatSlider(left, y, 305, 20, "Max Distance", 1.0, 12.0, settings.maxDistance, value -> {
			settings.maxDistance = value.floatValue();
			if (settings.minDistance > settings.maxDistance) {
				settings.minDistance = settings.maxDistance;
			}
		}));
		y += 24;
		addRenderableWidget(new FloatSlider(left, y, 305, 20, "Text Y Offset", -1.0, 2.0, settings.yOffset, value ->
			settings.yOffset = value.floatValue()
		));
		y += 24;
		addRenderableWidget(new FloatSlider(left, y, 305, 20, "Particle Y Offset", -2.0, 1.0, settings.particleYOffset, value ->
			settings.particleYOffset = value.floatValue()
		));
		y += 24;
		addRenderableWidget(new IntSlider(left, y, 305, 20, "Particle Count", 0, 12, settings.particleCount, value ->
			settings.particleCount = value.intValue()
		));
		y += 24;
		int particleIndex = findParticleTypeIndex(settings.particleType);
		addRenderableWidget(CycleButton.<Integer>builder(i -> Component.literal(PARTICLE_TYPES[i]))
			.withValues(List.of(0, 1, 2, 3, 4))
			.withInitialValue(particleIndex)
			.create(left, y, 305, 20, Component.literal("Particle Type"), (b, i) -> settings.particleType = PARTICLE_TYPES[i]));

		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
			.bounds(this.width / 2 - 60, this.height - 28, 120, 20)
			.build());
		addRenderableWidget(Button.builder(Component.literal("Restore Defaults"), b -> {
			settings.resetDefaults();
			settings.save();
			if (this.minecraft != null) {
				this.minecraft.setScreen(new LyricSettingsScreen(parent));
			}
		}).bounds(this.width / 2 - 160, this.height - 28, 95, 20).build());
	}

	@Override
	public void onClose() {
		settings.save();
		if (this.minecraft != null) {
			this.minecraft.setScreen(parent);
		}
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		graphics.fill(0, 0, this.width, this.height, 0xA0101010);
		graphics.drawCenteredString(this.font, this.title, this.width / 2, 20, 0xFFFFFF);
		super.render(graphics, mouseX, mouseY, partialTick);
	}

	private int findColorIndex(int rgb) {
		for (int i = 0; i < COLOR_OPTIONS.length; i++) {
			if (COLOR_OPTIONS[i] == rgb) {
				return i;
			}
		}
		return 0;
	}

	private int findParticleTypeIndex(String value) {
		for (int i = 0; i < PARTICLE_TYPES.length; i++) {
			if (PARTICLE_TYPES[i].equalsIgnoreCase(value)) {
				return i;
			}
		}
		return 0;
	}

	@FunctionalInterface
	private interface FloatSetter {
		void set(Double value);
	}

	private static class FloatSlider extends AbstractSliderButton {
		private final String label;
		private final double min;
		private final double max;
		private final FloatSetter setter;

		protected FloatSlider(int x, int y, int width, int height, String label, double min, double max, double current, FloatSetter setter) {
			super(x, y, width, height, Component.literal(""), (current - min) / (max - min));
			this.label = label;
			this.min = min;
			this.max = max;
			this.setter = setter;
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			double actual = min + value * (max - min);
			this.setMessage(Component.literal(label + ": " + String.format("%.2f", actual)));
		}

		@Override
		protected void applyValue() {
			double actual = min + value * (max - min);
			setter.set(actual);
		}
	}

	private static class IntSlider extends AbstractSliderButton {
		private final String label;
		private final int min;
		private final int max;
		private final FloatSetter setter;

		protected IntSlider(int x, int y, int width, int height, String label, int min, int max, int current, FloatSetter setter) {
			super(x, y, width, height, Component.literal(""), (current - min) / (double) (max - min));
			this.label = label;
			this.min = min;
			this.max = max;
			this.setter = setter;
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			int actual = min + (int) Math.round(value * (max - min));
			this.setMessage(Component.literal(label + ": " + actual));
		}

		@Override
		protected void applyValue() {
			int actual = min + (int) Math.round(value * (max - min));
			setter.set((double) actual);
		}
	}
}
