package com.oldbook.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import org.junit.jupiter.api.Test;

class Mp3Test {

	/** Silence: 128,000 bits and 44,100 samples per second. 383 frames of 417 bytes last ten seconds. */
	static byte[] silence(int frames) {
		byte[] file = new byte[frames * 417];
		for (int at = 0; at < file.length; at += 417) {
			file[at] = (byte) 0xFF;
			file[at + 1] = (byte) 0xFB;
			file[at + 2] = (byte) 0x90;
		}
		return file;
	}

	@Test
	void countsTheSeconds() {
		assertThat(Mp3.seconds(silence(383))).isEqualTo(10);
		assertThat(Mp3.seconds(silence(2))).isEqualTo(1);
	}

	@Test
	void knowsTheOlderVersions() {
		// MPEG 2 with 64,000 bits and 22,050 samples per second. Each frame has 208 bytes and 576 samples.
		byte[] file = new byte[383 * 208];
		for (int at = 0; at < file.length; at += 208) {
			file[at] = (byte) 0xFF;
			file[at + 1] = (byte) 0xF3;
			file[at + 2] = (byte) 0x80;
		}
		assertThat(Mp3.seconds(file)).isEqualTo(10);
	}

	@Test
	void skipsTheTagsAroundTheMusic() {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		// A tag with a picture of 300 * 128 bytes, which is larger than the music.
		file.writeBytes(new byte[] { 'I', 'D', '3', 4, 0, 0, 0, 2, 44, 0 });
		file.writeBytes(new byte[300 * 128]);
		file.writeBytes(silence(77));
		file.writeBytes("TAG".getBytes(StandardCharsets.US_ASCII));
		file.writeBytes(new byte[125]);
		assertThat(Mp3.seconds(file.toByteArray())).isEqualTo(2);
	}

	@Test
	void refusesEverythingElse() {
		byte[] anything = new byte[1_000_000];
		new Random(1).nextBytes(anything);
		assertThat(Mp3.seconds(anything)).isZero();
		assertThat(Mp3.seconds(new byte[0])).isZero();
		assertThat(Mp3.seconds("ID3 <script>alert(1)</script>".getBytes(StandardCharsets.UTF_8))).isZero();
		assertThat(Mp3.seconds(new byte[] { (byte) 0xFF, (byte) 0xFB })).isZero();
	}

	@Test
	void refusesAFileWithOnlyALittleSound() {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.writeBytes(silence(5));
		file.writeBytes(new byte[10_000]);
		assertThat(Mp3.seconds(file.toByteArray())).isZero();
	}
}
