package com.lyricsync.client;

import com.lyricsync.client.config.LyricRenderSettings;
import com.lyricsync.client.mixin.BlockDisplayEntityAccessor;
import com.lyricsync.client.mixin.TextDisplayEntityAccessor;
import com.lyricsync.client.model.LyricUpdateMessage;
import com.lyricsync.client.net.LyricWebSocketClient;
import com.lyricsync.client.queue.LyricEventQueue;
import com.lyricsync.client.ui.LyricSettingsScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class LyricSyncClientMod implements ClientModInitializer {
	public static final String MOD_ID = "lyricsync";
	private static LyricSyncClientMod modInstance;
	private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static final String WS_URL = "ws://localhost:8765";
	private static final String SIDECAR_HOST = "127.0.0.1";
	private static final int SIDECAR_PORT = 8765;
	private static final int MAX_MESSAGES_PER_TICK = 20;
	private static final int POSITION_SAMPLE_ATTEMPTS = 16;
	private static final long FADE_IN_MS = 250L;
	private static final long FADE_OUT_MS = 500L;
	private static final long EARLY_FADE_OUT_ON_NEXT_MS = 400L;
	private static final int AMBIENT_PARTICLE_INTERVAL_TICKS = 6;
	private static final int EXIT_PARTICLE_BURST = 2;
	private static final int LIGHT_BLOCK_LEVEL = 9;

	private LyricWebSocketClient wsClient;
	private ActiveLyricDisplay activeDisplay;
	private final List<FadingLyricDisplay> fadingDisplays = new ArrayList<>();
	private long tickCounter;
	private long lyricStartAtMs;
	private long lyricEndAtMs;
	private KeyMapping openSettingsKey;
	private final LyricRenderSettings settings = LyricRenderSettings.INSTANCE;
	private Process sidecarProcess;

	@Override
	public void onInitializeClient() {
		modInstance = this;
		LOGGER.info("[LyricSync] Initializing client.");
		settings.load();
		ensureSidecarRunning();
		wsClient = new LyricWebSocketClient(URI.create(WS_URL), LOGGER);
		wsClient.startClient();
		openSettingsKey = KeyBindingHelper.registerKeyBinding(
			new KeyMapping(
				"key.lyricsync.open_settings",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_O,
				"key.categories.misc"
			)
		);
		registerClientCommands();

		ClientTickEvents.END_CLIENT_TICK.register(client -> consumeQueueOnMainThread());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (wsClient != null) {
				wsClient.stopClient();
			}
			stopSidecar();
			destroyActiveDisplay();
		});
	}

	private void consumeQueueOnMainThread() {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || client.player == null) {
			clearAllDisplays();
			return;
		}
		while (openSettingsKey.consumeClick()) {
			client.setScreen(new LyricSettingsScreen(client.screen));
		}

		if (!settings.lyricsEnabled) {
			LyricEventQueue.drainAll();
			clearAllDisplays();
			return;
		}

		int consumed = 0;
		while (consumed < MAX_MESSAGES_PER_TICK) {
			LyricUpdateMessage message = LyricEventQueue.poll();
			if (message == null) {
				break;
			}
			consumed++;
			showLyricText(client, message);
		}

		tickCounter++;
		updateDisplayPerTick(client);
		updateFadingDisplays(client);
	}

	/** Clears queued lines and removes any visible lyric entities (used by master switch off). */
	public static void discardQueuedAndVisibleLyrics() {
		LyricEventQueue.drainAll();
		if (modInstance != null) {
			modInstance.clearAllDisplays();
		}
	}

	private void showLyricText(Minecraft client, LyricUpdateMessage message) {
		long now = System.currentTimeMillis();
		if (activeDisplay != null) {
			beginFadeOut(activeDisplay, now, EARLY_FADE_OUT_ON_NEXT_MS);
			activeDisplay = null;
		}

		Display.TextDisplay textDisplay = new Display.TextDisplay(EntityType.TEXT_DISPLAY, client.level);

		applyTextDisplayStyle(textDisplay, message.text());
		textDisplay.setNoGravity(true);

		Vec3 position = calculateDisplayPosition(client);
		textDisplay.setPos(position.x, position.y, position.z);
		rotateDisplayToFacePlayer(textDisplay, client, position);
		client.level.addFreshEntity(textDisplay);
		Display.BlockDisplay lightDisplay = createLightDisplay(client, position);

		activeDisplay = new ActiveLyricDisplay(textDisplay, lightDisplay, position);
		lyricStartAtMs = now;
		lyricEndAtMs = lyricStartAtMs + Math.max(message.duration(), 600);
		setDisplayOpacity(textDisplay, 0);

		LOGGER.info(
			"[LyricSync] Render lyric text='{}' duration={}ms translated={}",
			message.text(),
			message.duration(),
			message.isTranslated()
		);
	}

	private void updateDisplayPerTick(Minecraft client) {
		if (activeDisplay == null || !activeDisplay.entity().isAlive() || client.player == null) {
			return;
		}

		long now = System.currentTimeMillis();
		if (now >= lyricEndAtMs) {
			beginFadeOut(activeDisplay, now, FADE_OUT_MS);
			activeDisplay = null;
			return;
		}

		Vec3 position = activeDisplay.fixedPosition();
		activeDisplay.entity().setPos(position.x, position.y, position.z);
		if (settings.followPlayerView || settings.fixedModeFacePlayer) {
			rotateDisplayToFacePlayer(activeDisplay.entity(), client, position);
		}
		if (activeDisplay.lightEntity() != null && activeDisplay.lightEntity().isAlive()) {
			activeDisplay.lightEntity().setPos(position.x, position.y, position.z);
		}

		long elapsed = now - lyricStartAtMs;
		long remaining = lyricEndAtMs - now;
		int alpha;
		if (elapsed < FADE_IN_MS) {
			alpha = (int) Math.min(255, (elapsed * 255f) / FADE_IN_MS);
		} else if (remaining < FADE_OUT_MS) {
			alpha = (int) Math.max(0, (remaining * 255f) / FADE_OUT_MS);
		} else {
			alpha = 255;
		}
		if (settings.flashyText && alpha >= 240) {
			float pulse = (float) ((Math.sin(now / 110.0) + 1.0) * 0.5);
			alpha = 188 + Math.round(pulse * 67f);
		}
		setDisplayOpacity(activeDisplay.entity(), alpha);
		updateGlowLightLevel(activeDisplay.lightEntity(), alpha);

		if (tickCounter % AMBIENT_PARTICLE_INTERVAL_TICKS == 0) {
			spawnAmbientParticles(client, position);
		}
	}

	private Vec3 calculateDisplayPosition(Minecraft client) {
		Vec3 eyePos = client.player.getEyePosition();
		Vec3 lookVec = client.player.getViewVector(1.0f).normalize();
		ThreadLocalRandom random = ThreadLocalRandom.current();
		float minDistance = Math.min(settings.minDistance, settings.maxDistance);
		float maxDistance = Math.max(settings.minDistance, settings.maxDistance);

		double distanceRange = maxDistance - minDistance;
		for (int i = 0; i < POSITION_SAMPLE_ATTEMPTS; i++) {
			double distance = distanceRange <= 1.0e-6
				? minDistance
				: random.nextDouble(minDistance, maxDistance);
			Vec3 jitter = new Vec3(
				random.nextDouble(-0.28, 0.28),
				random.nextDouble(-0.18, 0.22),
				random.nextDouble(-0.28, 0.28)
			);
			Vec3 direction = lookVec.add(jitter).normalize();
			Vec3 candidate = eyePos.add(direction.scale(distance)).add(0.0, settings.yOffset, 0.0);
			if (isVisibleAndClear(client, eyePos, candidate)) {
				return candidate;
			}
		}

		return eyePos.add(lookVec.scale(Mth.clamp(minDistance + 0.5f, 1.0f, maxDistance))).add(0.0, settings.yOffset, 0.0);
	}

	private void rotateDisplayToFacePlayer(Display.TextDisplay display, Minecraft client, Vec3 position) {
		Vec3 toPlayer = client.player.getEyePosition().subtract(position);
		double horizontal = Math.sqrt(toPlayer.x * toPlayer.x + toPlayer.z * toPlayer.z);
		float yaw = (float) (Math.toDegrees(Math.atan2(toPlayer.z, toPlayer.x)) - 90.0);
		float pitch = (float) (-Math.toDegrees(Math.atan2(toPlayer.y, horizontal)));
		display.setYRot(yaw);
		display.setXRot(pitch);
	}

	private boolean isVisibleAndClear(Minecraft client, Vec3 eyePos, Vec3 candidate) {
		ClipContext context = new ClipContext(
			eyePos,
			candidate,
			ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE,
			client.player
		);
		HitResult hit = client.level.clip(context);
		if (hit.getType() != HitResult.Type.MISS) {
			return false;
		}

		BlockPos blockPos = BlockPos.containing(candidate);
		return client.level.getBlockState(blockPos).canBeReplaced();
	}

	private void setDisplayOpacity(Display.TextDisplay display, int alpha) {
		int clamped = Math.max(0, Math.min(255, alpha));
		((TextDisplayEntityAccessor) display).lyricsync$setTextOpacity((byte) clamped);
	}

	private void beginFadeOut(ActiveLyricDisplay display, long now, long fadeOutMs) {
		if (display == null || display.entity() == null || !display.entity().isAlive()) {
			return;
		}
		fadingDisplays.add(new FadingLyricDisplay(display.entity(), display.lightEntity(), now, fadeOutMs));
	}

	private void updateFadingDisplays(Minecraft client) {
		if (fadingDisplays.isEmpty()) {
			return;
		}
		long now = System.currentTimeMillis();
		Iterator<FadingLyricDisplay> iterator = fadingDisplays.iterator();
		while (iterator.hasNext()) {
			FadingLyricDisplay fading = iterator.next();
			Display.TextDisplay entity = fading.entity();
			if (!entity.isAlive()) {
				if (fading.lightEntity() != null && fading.lightEntity().isAlive()) {
					fading.lightEntity().discard();
				}
				iterator.remove();
				continue;
			}

			long elapsed = now - fading.fadeStartAtMs();
			if (elapsed >= fading.fadeDurationMs()) {
				entity.discard();
				if (fading.lightEntity() != null && fading.lightEntity().isAlive()) {
					fading.lightEntity().discard();
				}
				iterator.remove();
				continue;
			}

			int alpha = (int) Math.max(0, 255 - (elapsed * 255f / fading.fadeDurationMs()));
			setDisplayOpacity(entity, alpha);
			entity.setPos(entity.getX(), entity.getY() + 0.0035, entity.getZ());
			updateGlowLightLevel(fading.lightEntity(), alpha);
			Vec3 particleCenter = new Vec3(entity.getX(), entity.getY(), entity.getZ());
			int burstCount = Math.max(0, settings.particleCount) * EXIT_PARTICLE_BURST;
			for (int i = 0; i < burstCount; i++) {
				spawnSoftParticle(client, particleCenter, 0.006);
			}
		}
	}

	private void spawnAmbientParticles(Minecraft client, Vec3 center) {
		int count = Math.max(0, settings.particleCount);
		for (int i = 0; i < count; i++) {
			spawnSoftParticle(client, center, 0.0015);
		}
	}

	private void spawnSoftParticle(Minecraft client, Vec3 center, double velocityScale) {
		ThreadLocalRandom random = ThreadLocalRandom.current();
		double px = center.x + random.nextDouble(-0.35, 0.35);
		double py = center.y + settings.particleYOffset + random.nextDouble(-0.12, 0.15);
		double pz = center.z + random.nextDouble(-0.35, 0.35);
		double vx = random.nextDouble(-velocityScale, velocityScale);
		double vy = random.nextDouble(0.0005, velocityScale * 1.4);
		double vz = random.nextDouble(-velocityScale, velocityScale);
		client.level.addParticle(resolveParticleType(), px, py, pz, vx, vy, vz);
	}

	private void clearAllDisplays() {
		if (activeDisplay != null && activeDisplay.entity() != null) {
			activeDisplay.entity().discard();
			if (activeDisplay.lightEntity() != null && activeDisplay.lightEntity().isAlive()) {
				activeDisplay.lightEntity().discard();
			}
			activeDisplay = null;
		}
		for (FadingLyricDisplay fading : fadingDisplays) {
			if (fading.entity() != null && fading.entity().isAlive()) {
				fading.entity().discard();
			}
			if (fading.lightEntity() != null && fading.lightEntity().isAlive()) {
				fading.lightEntity().discard();
			}
		}
		fadingDisplays.clear();
	}

	private void destroyActiveDisplay() {
		if (activeDisplay != null) {
			activeDisplay.entity().discard();
			if (activeDisplay.lightEntity() != null && activeDisplay.lightEntity().isAlive()) {
				activeDisplay.lightEntity().discard();
			}
			activeDisplay = null;
		}
	}

	private void applyTextDisplayStyle(Display.TextDisplay textDisplay, String text) {
		ThreadLocalRandom random = ThreadLocalRandom.current();
		int color = settings.randomColor
			? (0x404040 | random.nextInt(0xBFBFBF))
			: settings.fixedColorRgb;
		Component rendered = Component.literal(text).withStyle(style -> style
			.withBold(settings.boldText)
			.withItalic(settings.flashyText)
			.withColor(TextColor.fromRgb(color))
		);

		TextDisplayEntityAccessor accessor = (TextDisplayEntityAccessor) textDisplay;
		accessor.lyricsync$setText(rendered);
		accessor.lyricsync$setBackground(settings.transparentBackground ? 0x00000000 : 0x7F000000);
		accessor.lyricsync$setTextOpacity((byte) 0);
		byte flags = 0x02; // see-through
		if (settings.textShadow) {
			flags |= 0x01;
		}
		accessor.lyricsync$setFlags(flags);
	}

	private Display.BlockDisplay createLightDisplay(Minecraft client, Vec3 position) {
		Display.BlockDisplay lightDisplay = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, client.level);
		lightDisplay.setNoGravity(true);
		lightDisplay.setPos(position.x, position.y, position.z);
		updateGlowLightLevel(lightDisplay, 255);
		client.level.addFreshEntity(lightDisplay);
		return lightDisplay;
	}

	private void updateGlowLightLevel(Display.BlockDisplay lightDisplay, int alpha) {
		if (lightDisplay == null || !lightDisplay.isAlive()) {
			return;
		}
		int luminance = Math.max(0, Math.min(15, Math.round((alpha / 255f) * LIGHT_BLOCK_LEVEL)));
		BlockState state = Blocks.LIGHT.defaultBlockState().setValue(BlockStateProperties.LEVEL, luminance);
		((BlockDisplayEntityAccessor) lightDisplay).lyricsync$setBlockState(state);
	}

	private ParticleOptions resolveParticleType() {
		return switch (settings.particleType) {
			case "ENCHANT" -> ParticleTypes.ENCHANT;
			case "PORTAL" -> ParticleTypes.PORTAL;
			case "SOUL_FIRE_FLAME" -> ParticleTypes.SOUL_FIRE_FLAME;
			case "WAX_ON" -> ParticleTypes.WAX_ON;
			default -> ParticleTypes.END_ROD;
		};
	}

	private void ensureSidecarRunning() {
		if (isServerAvailable()) {
			LOGGER.info("[LyricSync] Sidecar already running on {}:{}.", SIDECAR_HOST, SIDECAR_PORT);
			return;
		}

		String cmdOverride = System.getProperty("lyricsync.sidecar.command", "").trim();
		SidecarLaunch launch = cmdOverride.isEmpty()
			? resolveDefaultSidecarLaunch()
			: new SidecarLaunch(Arrays.asList(cmdOverride.split("\\s+")), Paths.get(System.getProperty("user.dir")));
		if (launch == null) {
			LOGGER.warn("[LyricSync] No runnable sidecar found. Checked exe and python fallback paths.");
			return;
		}

		File logFile = launch.workDir().resolve("lyricsync-sidecar.log").toFile();
		try {
			ProcessBuilder builder = new ProcessBuilder(launch.command());
			builder.directory(launch.workDir().toFile());
			builder.redirectErrorStream(true);
			builder.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile));
			sidecarProcess = builder.start();
			LOGGER.info("[LyricSync] Started sidecar: '{}' (cwd={})", String.join(" ", launch.command()), launch.workDir());
		} catch (IOException ex) {
			LOGGER.warn("[LyricSync] Failed to start sidecar process.", ex);
		}
	}

	private SidecarLaunch resolveDefaultSidecarLaunch() {
		Path userDir = Paths.get(System.getProperty("user.dir"));
		List<Path> exeCandidates = List.of(
			userDir.resolve("lyricsync-sidecar.exe"),
			userDir.resolve("lyricsync-sidecar").resolve("lyricsync-sidecar.exe"),
			userDir.resolve("mods").resolve("lyricsync-sidecar.exe")
		);
		for (Path exe : exeCandidates) {
			if (exe.toFile().exists()) {
				return new SidecarLaunch(List.of(exe.toAbsolutePath().toString()), exe.getParent());
			}
		}

		String dirOverride = System.getProperty("lyricsync.sidecar.dir", "").trim();
		Path sidecarDir = dirOverride.isEmpty()
			? userDir.resolve("lyricsync-python-middleware")
			: Paths.get(dirOverride);
		if (sidecarDir.toFile().exists() && sidecarDir.resolve("server.py").toFile().exists()) {
			return new SidecarLaunch(List.of("python", "server.py"), sidecarDir);
		}
		return null;
	}

	private boolean isServerAvailable() {
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(SIDECAR_HOST, SIDECAR_PORT), 250);
			return true;
		} catch (IOException ignored) {
			return false;
		}
	}

	private void stopSidecar() {
		if (sidecarProcess != null && sidecarProcess.isAlive()) {
			sidecarProcess.destroy();
			sidecarProcess = null;
		}
	}

	private void registerClientCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
			dispatcher.register(
				literal("lyricsync")
					.then(literal("on").executes(context -> {
						Minecraft client = Minecraft.getInstance();
						client.execute(() -> {
							settings.lyricsEnabled = true;
							settings.save();
							if (client.player != null) {
								client.player.displayClientMessage(Component.literal("[LyricSync] Lyrics display on"), false);
							}
						});
						return 1;
					}))
					.then(literal("off").executes(context -> {
						Minecraft client = Minecraft.getInstance();
						client.execute(() -> {
							settings.lyricsEnabled = false;
							settings.save();
							discardQueuedAndVisibleLyrics();
							if (client.player != null) {
								client.player.displayClientMessage(Component.literal("[LyricSync] Lyrics display off"), false);
							}
						});
						return 1;
					}))
					.executes(context -> {
						Minecraft client = Minecraft.getInstance();
						client.execute(() -> client.setScreen(new LyricSettingsScreen(client.screen)));
						return 1;
					})
			)
		);
	}

	private record ActiveLyricDisplay(
		Display.TextDisplay entity,
		Display.BlockDisplay lightEntity,
		Vec3 fixedPosition
	) {
	}

	private record FadingLyricDisplay(
		Display.TextDisplay entity,
		Display.BlockDisplay lightEntity,
		long fadeStartAtMs,
		long fadeDurationMs
	) {
	}

	private record SidecarLaunch(List<String> command, Path workDir) {
	}
}
