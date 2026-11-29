package com.lyricsync.client.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Display.TextDisplay.class)
public interface TextDisplayEntityAccessor {
	@Invoker("setText")
	void lyricsync$setText(Component text);

	@Invoker("setBackgroundColor")
	void lyricsync$setBackground(int background);

	@Invoker("setTextOpacity")
	void lyricsync$setTextOpacity(byte opacity);

	@Invoker("setFlags")
	void lyricsync$setFlags(byte flags);
}
