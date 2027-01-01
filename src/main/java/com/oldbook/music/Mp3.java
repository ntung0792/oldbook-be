package com.oldbook.music;

/** Recognizes MP3 files by their content. An MP3 is a row of short frames, and each starts with its own description. */
final class Mp3 {

	/** In thousands of bits per second, for MPEG 1 and for the versions 2 and 2.5. */
	private static final int[][] BIT_RATES = {
			{ 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320 },
			{ 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160 } };
	private static final int[] SAMPLE_RATES = { 44100, 48000, 32000 };

	private record Frame(int length, int samples, int sampleRate) {
	}

	private Mp3() {
	}

	/** How long the music plays, at least 1. Returns 0 when the file is not an MP3. */
	static int seconds(byte[] file) {
		int start = endOfTag(file);
		long sound = 0;
		double seconds = 0;
		int at = start;
		while (at < file.length) {
			Frame frame = frameAt(file, at);
			// Other data can look like one frame by accident, so another one must follow, or the end of the file.
			if (frame != null && (at + frame.length >= file.length || frameAt(file, at + frame.length) != null)) {
				sound += frame.length;
				seconds += (double) frame.samples / frame.sampleRate;
				at += frame.length;
			}
			else {
				at++;
			}
		}
		// Some programs add texts at the end, but most of the file must be sound.
		return sound * 2 > file.length - start ? Math.max(1, (int) Math.round(seconds)) : 0;
	}

	/** Most files start with a tag: the name, the artist and often a picture. */
	private static int endOfTag(byte[] file) {
		if (file.length < 10 || file[0] != 'I' || file[1] != 'D' || file[2] != '3') {
			return 0;
		}
		// The size uses only seven bits of each byte.
		int size = (file[6] & 0x7F) << 21 | (file[7] & 0x7F) << 14 | (file[8] & 0x7F) << 7 | file[9] & 0x7F;
		return Math.min(file.length, 10 + size);
	}

	private static Frame frameAt(byte[] file, int at) {
		if (at + 4 > file.length || (file[at] & 0xFF) != 0xFF || (file[at + 1] & 0xE0) != 0xE0) {
			return null;
		}
		int version = file[at + 1] >> 3 & 3;
		int layer = file[at + 1] >> 1 & 3;
		int bitRate = file[at + 2] >> 4 & 15;
		int sampleRate = file[at + 2] >> 2 & 3;
		// Version 1 does not exist, and layer 1 stands for the "3" in MP3. The others are values without a meaning.
		if (version == 1 || layer != 1 || bitRate == 0 || bitRate == 15 || sampleRate == 3) {
			return null;
		}
		boolean mpeg1 = version == 3;
		int samples = mpeg1 ? 1152 : 576;
		int rate = SAMPLE_RATES[sampleRate] / (mpeg1 ? 1 : version == 2 ? 2 : 4);
		int padding = file[at + 2] >> 1 & 1;
		int length = samples / 8 * BIT_RATES[mpeg1 ? 0 : 1][bitRate - 1] * 1000 / rate + padding;
		return new Frame(length, samples, rate);
	}
}
