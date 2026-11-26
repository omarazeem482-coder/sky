package com.skylyrics;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws the lyrics as huge floating text up in the sky, always facing you.
 *
 * <p>The text is placed relative to the camera (like the sun and moon), so it never gets
 * closer or further as you walk - it just hangs up there. With "follow" on it slowly drifts
 * around to stay in front of you when you turn.
 */
public final class SkyRenderer {
	private static final int FULL_BRIGHT = 15728880;
	/** Widest a single line may be, in font pixels, before it gets squeezed. */
	private static final float MAX_LINE_WIDTH = 320f;

	private static float anchorYaw = Float.NaN;
	private static long lastFrameNanos;
	private static int lastIndex = Integer.MIN_VALUE;
	private static String lastSongKey;
	private static long lineChangedNanos;

	/**
	 * Text widths, measured during the client tick. Measuring text can make Minecraft load new
	 * letter images, which is not allowed in the middle of drawing the world (it crashes), so
	 * the renderer only ever reads from this cache.
	 */
	private static final Map<String, Integer> WIDTHS = new ConcurrentHashMap<>();
	/** Text the renderer wanted but that hasn't been measured yet. */
	private static final Set<String> TO_MEASURE = ConcurrentHashMap.newKeySet();
	private static Lyrics measuredLyrics;

	private SkyRenderer() {
	}

	/** Called every client tick, outside of rendering: measures (and so pre-loads) all text. */
	static void tick(Minecraft mc) {
		Font font = mc.font;
		if (font == null) {
			return;
		}
		if (WIDTHS.size() > 3000) {
			WIDTHS.clear();
			measuredLyrics = null;
		}
		Lyrics lyrics = SkyLyricsClient.lyrics();
		if (lyrics != null && lyrics != measuredLyrics) {
			measuredLyrics = lyrics;
			for (int i = 0; i < lyrics.size(); i++) {
				measure(font, textOf(lyrics.get(i)));
			}
		}
		for (String s : new ArrayList<>(TO_MEASURE)) {
			measure(font, s);
			TO_MEASURE.remove(s);
		}
	}

	private static void measure(Font font, String text) {
		WIDTHS.computeIfAbsent(text, font::width);
	}

	static void render(LevelRenderContext context) {
		SkyLyricsConfig cfg = SkyLyricsClient.config;
		if (cfg == null || !cfg.enabled) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return;
		}
		NowPlaying np = SkyLyricsClient.nowPlaying();
		if (np == null) {
			return;
		}
		PoseStack poseStack = context.poseStack();
		SubmitNodeCollector collector = context.submitNodeCollector();
		if (poseStack == null || collector == null) {
			return;
		}
		Camera camera = mc.gameRenderer.mainCamera();
		Font font = mc.font;
		long now = System.nanoTime();

		// --- Where in the sky? -------------------------------------------------------------
		float dt = lastFrameNanos == 0 ? 0f : Math.min(0.25f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		float playerYaw = mc.player.getYRot();
		if (Float.isNaN(anchorYaw)) {
			anchorYaw = playerYaw;
		}
		if (cfg.follow) {
			float diff = wrapDegrees(playerYaw - anchorYaw);
			anchorYaw += diff * (1f - (float) Math.exp(-dt * 1.2f)); // smooth, lazy follow
		}
		double yawRad = Math.toRadians(anchorYaw);
		double dx = -Math.sin(yawRad) * cfg.distance;
		double dz = Math.cos(yawRad) * cfg.distance;
		double dy = cfg.height;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		// Scale with distance so the words look the same size however far away they are.
		float scale = (float) (0.006 * dist * cfg.size);

		// --- What to show? ----------------------------------------------------------------
		Lyrics lyrics = SkyLyricsClient.lyrics();
		SkyLyricsClient.Status status = SkyLyricsClient.status();
		long pos = np.estimatedPositionMs() + cfg.offsetMs;

		String title = np.title() + (np.artist().isBlank() ? "" : "  -  " + np.artist());
		String prev = null, cur, next = null;
		boolean dimCurrent = !np.playing();

		switch (status) {
			case SEARCHING -> { cur = "♪ looking up lyrics... ♪"; dimCurrent = true; }
			case NOT_FOUND -> { cur = "no lyrics found for this song"; dimCurrent = true; }
			case NOTHING_PLAYING -> { return; }
			default -> {
				if (lyrics == null || lyrics.isInstrumental() || lyrics.isEmpty()) {
					cur = "♪  instrumental  ♪";
				} else {
					int i = lyrics.indexAt(pos);
					if (i != lastIndex || !np.trackKey().equals(lastSongKey)) {
						lastIndex = i;
						lastSongKey = np.trackKey();
						lineChangedNanos = now;
					}
					cur = i < 0 ? "♪  ♪  ♪" : textOf(lyrics.get(i));
					prev = i > 0 ? textOf(lyrics.get(i - 1)) : null;
					Lyrics.Line n = lyrics.get(i + 1);
					next = n == null ? null : textOf(n);
					if (!lyrics.isSynced()) {
						title += "  (timing is a guess)";
					}
				}
			}
		}
		if (!np.playing()) {
			title += "  [paused]";
		}

		// Fade the new line in over a quarter second.
		float fade = Math.min(1f, (now - lineChangedNanos) / 250_000_000f);

		// --- Draw ------------------------------------------------------------------------
		poseStack.pushPose();
		poseStack.translate(dx, dy, dz);
		poseStack.rotate(camera.rotation());     // face the camera
		poseStack.scale(scale, -scale, scale);    // font pixels -> blocks, y pointing down

		if (cfg.showTitle) {
			drawLine(poseStack, collector, font, title, -34f, 0.6f, 0x9FE7FF, 0.85f, false, cfg.background);
		}
		if (prev != null) {
			drawLine(poseStack, collector, font, prev, -17f, 0.8f, 0xFFFFFF, 0.4f, false, cfg.background);
		}
		drawLine(poseStack, collector, font, cur, 0f, 1.5f, dimCurrent ? 0xC8C8C8 : 0xFFF6C8,
				(dimCurrent ? 0.7f : 1f) * (0.35f + 0.65f * fade), true, cfg.background);
		if (next != null) {
			drawLine(poseStack, collector, font, next, 19f, 0.8f, 0xFFFFFF, 0.55f, false, cfg.background);
		}

		poseStack.popPose();
	}

	private static String textOf(Lyrics.Line line) {
		return line == null || line.text().isBlank() ? "♪" : line.text();
	}

	/** One centred line of text. {@code y} is in unscaled font pixels; {@code k} is its own size. */
	private static void drawLine(PoseStack poseStack, SubmitNodeCollector collector, Font font, String text,
								 float y, float k, int rgb, float alpha, boolean shadow, boolean background) {
		Integer measured = WIDTHS.get(text);
		if (measured == null) {
			TO_MEASURE.add(text); // measured next tick, drawn from then on
			return;
		}
		int width = measured;
		if (width <= 0) {
			return;
		}
		if (width * k > MAX_LINE_WIDTH) {
			k = MAX_LINE_WIDTH / width; // squeeze very long lines so they fit
		}
		int a = Math.max(8, Math.min(255, Math.round(alpha * 255f)));
		int color = (a << 24) | (rgb & 0xFFFFFF);
		int bg = background ? (Math.round(a * 0.35f) << 24) : 0;

		poseStack.pushPose();
		poseStack.translate(0f, y, 0f);
		poseStack.scale(k, k, k);
		collector.submitText(
				poseStack,
				-width / 2f,
				-font.lineHeight / 2f,
				Component.literal(text).getVisualOrderText(),
				shadow,
				Font.DisplayMode.NORMAL,
				FULL_BRIGHT,
				color,
				bg,
				0
		);
		poseStack.popPose();
	}

	private static float wrapDegrees(float deg) {
		float d = deg % 360f;
		if (d >= 180f) d -= 360f;
		if (d < -180f) d += 360f;
		return d;
	}
}
