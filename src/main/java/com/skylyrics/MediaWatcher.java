package com.skylyrics;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Watches the operating system's "now playing" info on a background thread.
 *
 * <ul>
 *   <li><b>Windows</b>: the system media controls (the same thing the volume flyout shows), so it
 *       works with Spotify, Apple Music, YouTube/Spotify in Chrome/Edge/Firefox, VLC, etc.</li>
 *   <li><b>macOS</b>: Spotify and Apple Music via AppleScript.</li>
 *   <li><b>Linux</b>: any MPRIS player via {@code playerctl}.</li>
 * </ul>
 */
public final class MediaWatcher {
	private static final String SEP = "\t";

	private volatile NowPlaying current;
	private volatile String problem;
	private volatile boolean running;
	private Thread thread;
	private Process windowsHelper;

	public NowPlaying current() {
		return current;
	}

	/** A human-readable reason detection isn't working, or null. */
	public String problem() {
		return problem;
	}

	public synchronized void start() {
		if (running) {
			return;
		}
		running = true;
		thread = new Thread(this::run, "SkyLyrics media watcher");
		thread.setDaemon(true);
		thread.start();
	}

	public synchronized void stop() {
		running = false;
		if (windowsHelper != null) {
			windowsHelper.destroyForcibly();
		}
		if (thread != null) {
			thread.interrupt();
		}
	}

	private void run() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		while (running) {
			try {
				if (os.contains("win")) {
					runWindowsHelper();          // blocks while the helper lives
					sleep(5000);                 // helper died: wait, then restart it
				} else if (os.contains("mac")) {
					accept(pollMac());
					sleep(1000);
				} else {
					accept(pollLinux());
					sleep(1000);
				}
			} catch (InterruptedException e) {
				return;
			} catch (Exception e) {
				problem = e.getMessage();
				SkyLyricsClient.LOG.debug("Media poll failed", e);
				try {
					sleep(3000);
				} catch (InterruptedException ie) {
					return;
				}
			}
		}
	}

	private static void sleep(long ms) throws InterruptedException {
		Thread.sleep(ms);
	}

	/** Parses one "STATUS\ttitle\tartist\talbum\tposMs\tdurMs" line (or "NONE"). */
	private void accept(String line) {
		if (line == null) {
			return;
		}
		String[] p = line.split(SEP, -1);
		if (p.length < 6 || p[1].isBlank()) {
			current = null;
			return;
		}
		boolean playing = p[0].trim().equalsIgnoreCase("playing");
		long pos = parseLong(p[4]);
		long dur = parseLong(p[5]);
		NowPlaying fresh = new NowPlaying(playing, p[1].trim(), p[2].trim(), p[3].trim(), pos, dur, System.nanoTime());

		// Keep the old timing anchor if the new report agrees with it; polls arrive with a bit of
		// jitter and re-anchoring every second would make the lyrics twitch.
		NowPlaying old = current;
		if (old != null && old.playing() == playing && old.trackKey().equals(fresh.trackKey())
				&& Math.abs(old.estimatedPositionMs() - pos) < 700) {
			return;
		}
		current = fresh;
		problem = null;
	}

	private static long parseLong(String s) {
		try {
			return Math.max(0, Math.round(Double.parseDouble(s.trim().replace(',', '.'))));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	// ---------------------------------------------------------------- Windows

	private static final String WINDOWS_SCRIPT = """
			$ErrorActionPreference = 'SilentlyContinue'
			[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
			Add-Type -AssemblyName System.Runtime.WindowsRuntime
			$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
			function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); $null = $task.Wait(-1); $task.Result }
			$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
			$mgr = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
			function Clean($s) { if ($null -eq $s) { '' } else { [string]$s -replace "[`t`r`n]", ' ' } }
			while ($true) {
			  $line = 'NONE'
			  try {
			    $s = $mgr.GetCurrentSession()
			    if ($s) {
			      $p = Await ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
			      $tl = $s.GetTimelineProperties()
			      $pb = $s.GetPlaybackInfo()
			      $playing = [string]$pb.PlaybackStatus -eq 'Playing'
			      $dur = ($tl.EndTime - $tl.StartTime).TotalMilliseconds
			      $pos = $tl.Position.TotalMilliseconds
			      if ($playing) {
			        $d = ([DateTimeOffset]::Now - $tl.LastUpdatedTime).TotalMilliseconds
			        if ($d -gt 0 -and $d -lt [Math]::Max($dur, 600000)) { $pos += $d }
			      }
			      if ($dur -gt 0 -and $pos -gt $dur) { $pos = $dur }
			      $state = if ($playing) { 'PLAYING' } else { 'PAUSED' }
			      $line = @($state, (Clean $p.Title), (Clean $p.Artist), (Clean $p.AlbumTitle), [long]$pos, [long]$dur) -join "`t"
			    }
			  } catch { $line = 'NONE' }
			  [Console]::Out.WriteLine($line)
			  [Console]::Out.Flush()
			  Start-Sleep -Milliseconds 1000
			}
			""";

	private void runWindowsHelper() throws IOException, InterruptedException {
		String encoded = Base64.getEncoder().encodeToString(WINDOWS_SCRIPT.getBytes(StandardCharsets.UTF_16LE));
		ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
				"-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-EncodedCommand", encoded);
		pb.redirectErrorStream(true);
		Process proc = pb.start();
		synchronized (this) {
			windowsHelper = proc;
		}
		try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while (running && (line = r.readLine()) != null) {
				line = line.replace("\r", "");
				if (line.trim().equals("NONE")) {
					current = null;
				} else if (line.contains(SEP)) {
					accept(line);
				}
			}
		} finally {
			proc.destroyForcibly();
		}
		if (running) {
			problem = "Windows media helper stopped (exit " + proc.waitFor() + "), restarting";
		}
	}

	// ---------------------------------------------------------------- macOS

	private static final String MAC_SPOTIFY = """
			if application "Spotify" is running then
				tell application "Spotify"
					if player state is stopped then return "NONE"
					set t to current track
					return (player state as string) & tab & (name of t) & tab & (artist of t) & tab & (album of t) & tab & ((player position * 1000) as integer) & tab & (duration of t)
				end tell
			end if
			return "NONE"
			""";

	private static final String MAC_MUSIC = """
			if application "Music" is running then
				tell application "Music"
					if player state is stopped then return "NONE"
					set t to current track
					return (player state as string) & tab & (name of t) & tab & (artist of t) & tab & (album of t) & tab & ((player position * 1000) as integer) & tab & ((duration of t * 1000) as integer)
				end tell
			end if
			return "NONE"
			""";

	private String pollMac() throws IOException, InterruptedException {
		String spotify = runCommand(List.of("osascript", "-e", MAC_SPOTIFY));
		if (spotify != null && spotify.toLowerCase(Locale.ROOT).startsWith("playing")) {
			return spotify;
		}
		String music = runCommand(List.of("osascript", "-e", MAC_MUSIC));
		if (music != null && music.toLowerCase(Locale.ROOT).startsWith("playing")) {
			return music;
		}
		// Nothing playing: report a paused player if there is one, so lyrics freeze instead of vanish.
		if (spotify != null && spotify.contains(SEP)) return spotify;
		if (music != null && music.contains(SEP)) return music;
		return "NONE";
	}

	// ---------------------------------------------------------------- Linux

	private boolean warnedNoPlayerctl;

	private String pollLinux() throws InterruptedException {
		String fmt = String.join(SEP, "{{status}}", "{{xesam:title}}", "{{xesam:artist}}",
				"{{xesam:album}}", "{{position}}", "{{mpris:length}}");
		try {
			String out = runCommand(List.of("playerctl", "metadata", "--format", fmt));
			if (out == null) {
				return "NONE";
			}
			// playerctl reports microseconds; convert to milliseconds.
			String[] p = out.split(SEP, -1);
			if (p.length >= 6) {
				p[4] = String.valueOf(parseLong(p[4]) / 1000);
				p[5] = String.valueOf(parseLong(p[5]) / 1000);
			}
			return String.join(SEP, p);
		} catch (IOException e) {
			if (!warnedNoPlayerctl) {
				warnedNoPlayerctl = true;
				SkyLyricsClient.LOG.warn("SkyLyrics needs 'playerctl' on Linux (e.g. sudo apt install playerctl)");
			}
			problem = "Install playerctl to detect music on Linux";
			return null;
		}
	}

	// ---------------------------------------------------------------- helpers

	/** Runs a short command and returns its first line of output, or null on failure. */
	private static String runCommand(List<String> cmd) throws IOException, InterruptedException {
		Process p = new ProcessBuilder(new ArrayList<>(cmd)).redirectErrorStream(false).start();
		String line;
		try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
			line = r.readLine();
		}
		if (!p.waitFor(3, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			return null;
		}
		return p.exitValue() == 0 && line != null ? line.replace("\r", "") : null;
	}
}
