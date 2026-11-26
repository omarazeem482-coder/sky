package com.skylyrics;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.function.Consumer;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class SkyLyricsClient implements ClientModInitializer {
	public static final String MOD_ID = "skylyrics";
	public static final Logger LOG = LoggerFactory.getLogger("SkyLyrics");

	public enum Status { NOTHING_PLAYING, SEARCHING, FOUND, NOT_FOUND }

	public static SkyLyricsConfig config;
	private static final MediaWatcher WATCHER = new MediaWatcher();
	private static final LyricsFetcher FETCHER = new LyricsFetcher();

	private static volatile String currentKey;
	private static volatile Lyrics lyrics;
	private static volatile Status status = Status.NOTHING_PLAYING;

	@Override
	public void onInitializeClient() {
		config = SkyLyricsConfig.load();
		WATCHER.start();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			tick();
			SkyRenderer.tick(client);
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> WATCHER.stop());
		LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(SkyRenderer::render);
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
				literal("lyrics")
						.executes(SkyLyricsClient::showStatus)
						.then(literal("on").executes(c -> set(c, cfg -> cfg.enabled = true, "Sky lyrics on")))
						.then(literal("off").executes(c -> set(c, cfg -> cfg.enabled = false, "Sky lyrics off")))
						.then(literal("toggle").executes(c -> set(c, cfg -> cfg.enabled = !cfg.enabled,
								"Sky lyrics " + (!config.enabled ? "on" : "off"))))
						.then(literal("offset").then(argument("ms", IntegerArgumentType.integer(-10000, 10000))
								.executes(c -> {
									int ms = IntegerArgumentType.getInteger(c, "ms");
									return set(c, cfg -> cfg.offsetMs = ms, "Lyrics offset: " + ms + " ms (+ = earlier)");
								})))
						.then(literal("height").then(argument("blocks", FloatArgumentType.floatArg(-20, 120))
								.executes(c -> {
									float v = FloatArgumentType.getFloat(c, "blocks");
									return set(c, cfg -> cfg.height = v, "Lyrics height: " + v + " blocks");
								})))
						.then(literal("distance").then(argument("blocks", FloatArgumentType.floatArg(4, 150))
								.executes(c -> {
									float v = FloatArgumentType.getFloat(c, "blocks");
									return set(c, cfg -> cfg.distance = v, "Lyrics distance: " + v + " blocks");
								})))
						.then(literal("size").then(argument("scale", FloatArgumentType.floatArg(0.1f, 10f))
								.executes(c -> {
									float v = FloatArgumentType.getFloat(c, "scale");
									return set(c, cfg -> cfg.size = v, "Lyrics size: " + v + "x");
								})))
						.then(literal("follow").then(argument("value", BoolArgumentType.bool())
								.executes(c -> {
									boolean v = BoolArgumentType.getBool(c, "value");
									return set(c, cfg -> cfg.follow = v, v ? "Lyrics will follow where you look"
											: "Lyrics will stay in one spot in the sky");
								})))
						.then(literal("background").then(argument("value", BoolArgumentType.bool())
								.executes(c -> {
									boolean v = BoolArgumentType.getBool(c, "value");
									return set(c, cfg -> cfg.background = v, "Lyrics background " + (v ? "on" : "off"));
								})))
						.then(literal("title").then(argument("value", BoolArgumentType.bool())
								.executes(c -> {
									boolean v = BoolArgumentType.getBool(c, "value");
									return set(c, cfg -> cfg.showTitle = v, "Song title " + (v ? "shown" : "hidden"));
								})))
						.then(literal("reload").executes(c -> {
							FETCHER.clearCache();
							currentKey = null;
							c.getSource().sendFeedback(Component.literal("Looking the lyrics up again..."));
							return 1;
						}))
		));
		LOG.info("Sky Lyrics ready - play some music!");
	}

	private static int set(CommandContext<FabricClientCommandSource> c, Consumer<SkyLyricsConfig> change, String msg) {
		change.accept(config);
		config.save();
		c.getSource().sendFeedback(Component.literal("§b♪ §f" + msg));
		return 1;
	}

	private static int showStatus(CommandContext<FabricClientCommandSource> c) {
		NowPlaying np = WATCHER.current();
		String song = np == null ? "nothing detected" : np.title() + " - " + np.artist() + (np.playing() ? "" : " (paused)");
		String lyr = switch (status) {
			case NOTHING_PLAYING -> "-";
			case SEARCHING -> "searching...";
			case NOT_FOUND -> "not found";
			case FOUND -> lyrics != null && lyrics.isInstrumental() ? "instrumental"
					: lyrics != null && lyrics.isSynced() ? "synced" : "unsynced (timing is a guess)";
		};
		var src = c.getSource();
		src.sendFeedback(Component.literal("§b♪ Sky Lyrics §7(" + (config.enabled ? "§aon" : "§coff") + "§7)"));
		src.sendFeedback(Component.literal("§7Now playing: §f" + song));
		src.sendFeedback(Component.literal("§7Lyrics: §f" + lyr));
		if (WATCHER.problem() != null) {
			src.sendFeedback(Component.literal("§eNote: " + WATCHER.problem()));
		}
		src.sendFeedback(Component.literal("§7Commands: /lyrics on|off|toggle|offset|height|distance|size|follow|background|title|reload"));
		return 1;
	}

	private static void tick() {
		NowPlaying np = WATCHER.current();
		if (np == null) {
			currentKey = null;
			lyrics = null;
			status = Status.NOTHING_PLAYING;
			return;
		}
		String key = np.trackKey();
		if (key.equals(currentKey)) {
			return;
		}
		// New song: look up its lyrics in the background.
		currentKey = key;
		lyrics = null;
		status = Status.SEARCHING;
		FETCHER.fetch(np).thenAccept((Optional<Lyrics> result) -> {
			if (!key.equals(currentKey)) {
				return; // song changed while we were searching
			}
			lyrics = result.orElse(null);
			status = result.isPresent() ? Status.FOUND : Status.NOT_FOUND;
		});
	}

	// Read by the renderer.
	static NowPlaying nowPlaying() { return WATCHER.current(); }
	static Lyrics lyrics() { return lyrics; }
	static Status status() { return status; }
}
