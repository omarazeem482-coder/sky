package com.skylyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Looks lyrics up on LRCLIB (https://lrclib.net), a free, open lyrics database with
 * time-synced lyrics. No account or API key is needed.
 */
public final class LyricsFetcher {
	private static final String API = "https://lrclib.net/api";
	private static final String USER_AGENT = "SkyLyrics Minecraft mod 1.0 (https://lrclib.net)";

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(8))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	/** Small cache so replaying or skipping back to a song doesn't fetch again. */
	private final Map<String, Optional<Lyrics>> cache = new LinkedHashMap<>(32, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Optional<Lyrics>> eldest) {
			return size() > 50;
		}
	};

	public void clearCache() {
		synchronized (cache) {
			cache.clear();
		}
	}

	/** Finds lyrics for a song in the background. Completes with empty if none were found. */
	public CompletableFuture<Optional<Lyrics>> fetch(NowPlaying song) {
		String key = song.trackKey();
		synchronized (cache) {
			Optional<Lyrics> hit = cache.get(key);
			if (hit != null) {
				return CompletableFuture.completedFuture(hit);
			}
		}
		return CompletableFuture.supplyAsync(() -> {
			Optional<Lyrics> result = lookup(song);
			synchronized (cache) {
				cache.put(key, result);
			}
			return result;
		});
	}

	private Optional<Lyrics> lookup(NowPlaying song) {
		String title = song.title();
		String artist = song.artist();
		long durationSec = song.durationMs() / 1000;

		// 1) Exact match on title + artist + album + duration (the best results).
		StringBuilder exact = new StringBuilder(API + "/get?track_name=").append(enc(title))
				.append("&artist_name=").append(enc(artist));
		if (!song.album().isBlank()) exact.append("&album_name=").append(enc(song.album()));
		if (durationSec > 0) exact.append("&duration=").append(durationSec);
		Optional<Lyrics> found = getJson(exact.toString())
				.filter(JsonElement::isJsonObject)
				.flatMap(e -> toLyrics(e.getAsJsonObject(), song.durationMs()));
		if (found.isPresent()) return found;

		// 2) Search with a cleaned-up title ("Song (Remastered 2011)" -> "Song").
		String clean = cleanTitle(title);
		found = search("track_name=" + enc(clean) + "&artist_name=" + enc(artist), song);
		if (found.isPresent()) return found;

		// 3) Videos in a browser often look like title "Artist - Song (Official Video)" and the
		//    "artist" is the channel name, so do a free-text search on the title too.
		String query = clean.contains(" - ") ? clean : clean + " " + artist;
		return search("q=" + enc(query), song);
	}

	private Optional<Lyrics> search(String params, NowPlaying song) {
		Optional<JsonElement> json = getJson(API + "/search?" + params);
		if (json.isEmpty() || !json.get().isJsonArray()) {
			return Optional.empty();
		}
		JsonArray arr = json.get().getAsJsonArray();
		JsonObject best = null;
		long bestScore = Long.MAX_VALUE;
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			JsonObject o = el.getAsJsonObject();
			boolean hasSynced = str(o, "syncedLyrics") != null;
			boolean hasPlain = str(o, "plainLyrics") != null;
			if (!hasSynced && !hasPlain && !bool(o, "instrumental")) continue;
			// Prefer synced lyrics, then the closest song length.
			long durDiff = song.durationMs() > 0 && o.has("duration") && !o.get("duration").isJsonNull()
					? Math.abs(Math.round(o.get("duration").getAsDouble() * 1000) - song.durationMs())
					: 5_000;
			long score = (hasSynced ? 0 : 1_000_000) + durDiff;
			if (score < bestScore) {
				bestScore = score;
				best = o;
			}
		}
		return best == null ? Optional.empty() : toLyrics(best, song.durationMs());
	}

	private static Optional<Lyrics> toLyrics(JsonObject o, long durationMs) {
		String synced = str(o, "syncedLyrics");
		if (synced != null) {
			Lyrics l = Lyrics.fromLrc(synced);
			if (!l.isEmpty()) return Optional.of(l);
		}
		if (bool(o, "instrumental")) {
			return Optional.of(Lyrics.instrumental());
		}
		String plain = str(o, "plainLyrics");
		if (plain != null) {
			Lyrics l = Lyrics.fromPlain(plain, durationMs);
			if (!l.isEmpty()) return Optional.of(l);
		}
		return Optional.empty();
	}

	private Optional<JsonElement> getJson(String url) {
		try {
			HttpRequest req = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(10))
					.header("User-Agent", USER_AGENT)
					.header("Accept", "application/json")
					.GET().build();
			HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (resp.statusCode() != 200) {
				return Optional.empty();
			}
			return Optional.of(JsonParser.parseString(resp.body()));
		} catch (Exception e) {
			SkyLyricsClient.LOG.debug("Lyrics request failed: {}", url, e);
			return Optional.empty();
		}
	}

	static String cleanTitle(String title) {
		String t = title;
		// Drop bracketed extras: (Official Video), [Lyrics], (feat. X), (Remastered 2011), ...
		t = t.replaceAll("(?i)\\s*[(\\[][^)\\]]*(official|video|audio|lyric|visuali[sz]er|remaster|feat\\.?|ft\\.|live|version|edit|mv|hd|4k)[^)\\]]*[)\\]]", "");
		// Drop " - Remastered 2011" / " - Radio Edit" style suffixes.
		t = t.replaceAll("(?i)\\s+-\\s+(\\d{4}\\s+)?(remaster(ed)?|radio edit|single version|mono|stereo|live)\\b.*$", "");
		t = t.replaceAll("(?i)\\s+(feat\\.?|ft\\.)\\s+.*$", "");
		return t.trim().isEmpty() ? title : t.trim();
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull()) return null;
		String s = e.getAsString();
		return s.isBlank() ? null : s;
	}

	private static boolean bool(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e != null && !e.isJsonNull() && e.getAsBoolean();
	}
}
