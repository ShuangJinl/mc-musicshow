package com.lyricsync.smtc;

import com.sun.jna.Library;
import com.sun.jna.Native;

public interface SmtcBridge extends Library {
	int lyricsync_smtc_dump(byte[] out, int outCap);

	static SmtcBridge load(String libraryPath) {
		System.setProperty("jna.library.path", libraryPath);
		return Native.load("smtc_bridge", SmtcBridge.class);
	}
}
