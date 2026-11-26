package com.skylyrics;

/**
 * A snapshot of what the computer's media player reported.
 *
 * @param playing    true when music is actively playing (not paused)
 * @param title      track title
 * @param artist     track artist
 * @param album      album name (may be empty)
 * @param positionMs playback position when the snapshot was taken
 * @param durationMs track length (0 if unknown)
 * @param takenAtNanos {@link System#nanoTime()} when the snapshot was taken
 */
public record NowPlaying(boolean playing, String title, String artist, String album,
						 long positionMs, long durationMs, long takenAtNanos) {

	/** Same song? (Title + artist, case-insensitive.) */
	public String trackKey() {
		return (title + "\u0000" + artist).toLowerCase();
	}

	/** Current position, moving forward smoothly between polls while playing. */
	public long estimatedPositionMs() {
		if (!playing) {
			return positionMs;
		}
		long elapsed = (System.nanoTime() - takenAtNanos) / 1_000_000L;
		long pos = positionMs + elapsed;
		return durationMs > 0 ? Math.min(pos, durationMs) : pos;
	}
}
