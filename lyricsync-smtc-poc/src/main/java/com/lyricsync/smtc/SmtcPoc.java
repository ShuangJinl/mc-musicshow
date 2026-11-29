package com.lyricsync.smtc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Standalone Windows SMTC probe: load the C++/WinRT bridge via JNA and print
 * now-playing sessions (title, artist, position, playing, app id).
 */
public final class SmtcPoc {
	private SmtcPoc() {
	}

	public static void main(String[] args) throws Exception {
		if (!System.getProperty("os.name", "").toLowerCase().contains("win")) {
			System.err.println("This probe only runs on Windows.");
			System.exit(2);
		}

		Path nativeDir = Path.of(args.length > 0 ? args[0] : "native/out").toAbsolutePath().normalize();
		System.out.println("Loading smtc_bridge.dll from: " + nativeDir);

		SmtcBridge bridge = SmtcBridge.load(nativeDir.toString());
		byte[] buffer = new byte[16 * 1024];
		int sessionCount = bridge.lyricsync_smtc_dump(buffer, buffer.length);
		int end = 0;
		while (end < buffer.length && buffer[end] != 0) {
			end++;
		}
		String dump = new String(buffer, 0, end, StandardCharsets.UTF_8);

		System.out.println("sessionCount=" + sessionCount);
		System.out.println("kind\ttitle\tartist\tpositionMs\tplaying\taumid");
		System.out.print(dump);

		Path dumpFile = Path.of("smtc-last-dump.txt");
		Files.writeString(dumpFile, dump, StandardCharsets.UTF_8);
		System.out.println("Wrote UTF-8 dump: " + dumpFile.toAbsolutePath());

		if (sessionCount < 0) {
			System.err.println("SMTC call failed. Full Java migration is blocked until this native bridge works.");
			System.exit(1);
		}
		if (sessionCount == 0 || dump.startsWith("NO_SESSION")) {
			System.out.println();
			System.out.println("No SMTC session. Play something in NetEase Cloud Music (or any SMTC player) and run again.");
			System.exit(3);
		}
		System.out.println();
		System.out.println("OK: Java read at least one now-playing session. Single-JAR migration is feasible on this PC.");
	}
}
