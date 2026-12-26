package com.oldbook.photo;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Reads how a phone was held from a JPEG's Exif block. Returns 1 (upright) when unknown. */
final class ExifOrientation {

	private static final int APP1 = 0xFFE1;
	private static final int START_OF_SCAN = 0xFFDA;
	private static final int ORIENTATION = 0x0112;

	private ExifOrientation() {
	}

	static int read(byte[] file) {
		try {
			ByteBuffer data = ByteBuffer.wrap(file);
			if ((data.getShort() & 0xFFFF) != 0xFFD8) {
				return 1;
			}
			while (true) {
				int marker = data.getShort() & 0xFFFF;
				int length = data.getShort() & 0xFFFF;
				int next = data.position() + length - 2;
				if (marker == START_OF_SCAN || marker < 0xFF00 || length < 2) {
					return 1;
				}
				if (marker == APP1 && data.getInt(data.position()) == 0x45786966) { // "Exif"
					return orientation(data.slice(data.position() + 6, length - 8));
				}
				data.position(next);
			}
		}
		catch (BufferUnderflowException | IndexOutOfBoundsException | IllegalArgumentException ex) {
			return 1;
		}
	}

	private static int orientation(ByteBuffer tiff) {
		tiff.order(tiff.getShort(0) == 0x4949 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
		int directory = tiff.getInt(4);
		int entries = tiff.getShort(directory) & 0xFFFF;
		for (int i = 0; i < entries; i++) {
			int entry = directory + 2 + i * 12;
			if ((tiff.getShort(entry) & 0xFFFF) == ORIENTATION) {
				return tiff.getShort(entry + 8);
			}
		}
		return 1;
	}
}
