package com.skylyrics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Time-stamped lyric lines for one song. */
public final class Lyrics {
	public record Line(long timeMs, String text) { }

	private static final Pattern TIMESTAMP = Pattern.compile("\\[(\\d+):(\\d{1,2})(?:[.:](\\d{1,3}))?]");

	private final List<Line> lines;
	private final boolean synced;
	private final boolean instrumental;

	private Lyrics(List<Line> lines, boolean synced, boolean instrumental) {
		this.lines = lines;
		this.synced = synced;
		this.instrumental = instrumental;
	}

	public static Lyrics instrumental() {
		return new Lyrics(List.of(), true, true);
	}

	/** Parses LRC text like "[01:23.45] some words". Lines can carry several timestamps. */
	public static Lyrics fromLrc(String lrc) {
		List<Line> out = new ArrayList<>();
		for (String raw : lrc.split("\\r?\\n")) {
			Matcher m = TIMESTAMP.matcher(raw);
			List<Long> times = new ArrayList<>();
			int end = 0;
			while (m.find() && m.start() == end) {
				long min = Long.parseLong(m.group(1));
				long sec = Long.parseLong(m.group(2));
				long frac = 0;
				if (m.group(3) != null) {
					String f = m.group(3);
					frac = Long.parseLong(f) * (f.length() == 1 ? 100 : f.length() == 2 ? 10 : 1);
				}
				times.add(min * 60_000 + sec * 1000 + frac);
				end = m.end();
			}
			if (times.isEmpty()) {
				continue;
			}
			String text = raw.substring(end).trim();
			for (long t : times) {
				out.add(new Line(t, text));
			}
		}
		out.sort(Comparator.comparingLong(Line::timeMs));
		return new Lyrics(List.copyOf(out), true, false);
	}

	/**
	 * Unsynced lyrics: we don't know when each line is sung, so spread them evenly across the song.
	 * Not perfect, but better than nothing.
	 */
	public static Lyrics fromPlain(String plain, long durationMs) {
		List<String> texts = new ArrayList<>();
		for (String raw : plain.split("\\r?\\n")) {
			String t = raw.trim();
			if (!t.isEmpty()) {
				texts.add(t);
			}
		}
		long dur = durationMs > 0 ? durationMs : 180_000;
		long start = Math.min(10_000, dur / 10);
		long step = texts.isEmpty() ? 0 : (dur - start) / texts.size();
		List<Line> out = new ArrayList<>();
		for (int i = 0; i < texts.size(); i++) {
			out.add(new Line(start + i * step, texts.get(i)));
		}
		return new Lyrics(List.copyOf(out), false, false);
	}

	public boolean isSynced() {
		return synced;
	}

	public boolean isInstrumental() {
		return instrumental;
	}

	public boolean isEmpty() {
		return lines.isEmpty();
	}

	public int size() {
		return lines.size();
	}

	public Line get(int i) {
		return i >= 0 && i < lines.size() ? lines.get(i) : null;
	}

	/** Index of the line being sung at {@code ms}, or -1 before the first line. */
	public int indexAt(long ms) {
		int lo = 0, hi = lines.size() - 1, ans = -1;
		while (lo <= hi) {
			int mid = (lo + hi) >>> 1;
			if (lines.get(mid).timeMs() <= ms) {
				ans = mid;
				lo = mid + 1;
			} else {
				hi = mid - 1;
			}
		}
		return ans;
	}
}
