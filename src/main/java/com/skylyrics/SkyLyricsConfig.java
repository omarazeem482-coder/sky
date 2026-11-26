package com.skylyrics;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Settings, saved to config/skylyrics.properties. Change them in game with /lyrics. */
public final class SkyLyricsConfig {
	public boolean enabled = true;
	/** How far in front of you the lyrics hang, in blocks. */
	public float distance = 48f;
	/** How high above your eyes, in blocks. */
	public float height = 28f;
	/** Text size multiplier. */
	public float size = 1.0f;
	/** Shift lyrics earlier (+) or later (-) in milliseconds, if they're out of sync. */
	public int offsetMs = 0;
	/** true: the lyrics slowly drift to stay in front of you. false: they stay put in one direction. */
	public boolean follow = true;
	/** Dark box behind the words for readability. */
	public boolean background = true;
	/** Show the song title above the lyrics. */
	public boolean showTitle = true;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("skylyrics.properties");
	}

	public static SkyLyricsConfig load() {
		SkyLyricsConfig c = new SkyLyricsConfig();
		Path f = file();
		if (Files.exists(f)) {
			Properties p = new Properties();
			try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
				p.load(r);
				c.enabled = bool(p, "enabled", c.enabled);
				c.distance = flt(p, "distance", c.distance);
				c.height = flt(p, "height", c.height);
				c.size = flt(p, "size", c.size);
				c.offsetMs = (int) flt(p, "offsetMs", c.offsetMs);
				c.follow = bool(p, "follow", c.follow);
				c.background = bool(p, "background", c.background);
				c.showTitle = bool(p, "showTitle", c.showTitle);
			} catch (IOException | RuntimeException e) {
				SkyLyricsClient.LOG.warn("Couldn't read {}, using defaults", f, e);
			}
		}
		return c;
	}

	public void save() {
		Properties p = new Properties();
		p.setProperty("enabled", String.valueOf(enabled));
		p.setProperty("distance", String.valueOf(distance));
		p.setProperty("height", String.valueOf(height));
		p.setProperty("size", String.valueOf(size));
		p.setProperty("offsetMs", String.valueOf(offsetMs));
		p.setProperty("follow", String.valueOf(follow));
		p.setProperty("background", String.valueOf(background));
		p.setProperty("showTitle", String.valueOf(showTitle));
		try {
			Files.createDirectories(file().getParent());
			try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
				p.store(w, "Sky Lyrics settings (you can also change these in game with /lyrics)");
			}
		} catch (IOException e) {
			SkyLyricsClient.LOG.warn("Couldn't save Sky Lyrics settings", e);
		}
	}

	private static boolean bool(Properties p, String k, boolean def) {
		String v = p.getProperty(k);
		return v == null ? def : Boolean.parseBoolean(v.trim());
	}

	private static float flt(Properties p, String k, float def) {
		try {
			String v = p.getProperty(k);
			return v == null ? def : Float.parseFloat(v.trim());
		} catch (NumberFormatException e) {
			return def;
		}
	}
}
