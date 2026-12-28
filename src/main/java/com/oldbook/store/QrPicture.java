package com.oldbook.store;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.oldbook.common.ApiException;

/** The QR code of the bank account. The website cuts it out of the owner's picture and sends it as a small PNG. */
final class QrPicture {

	private static final String START = "data:image/png;base64,";
	private static final int MAX_WIDTH = 1000;

	private QrPicture() {
	}

	/** Refuses everything that is not a complete PNG picture of a reasonable size. */
	static void check(String picture) {
		if (!picture.startsWith(START)) {
			throw invalid();
		}
		ImageReader reader = ImageIO.getImageReadersByFormatName("png").next();
		try {
			byte[] file = Base64.getDecoder().decode(picture.substring(START.length()));
			reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(file)));
			// The size comes first, because a small file can contain a picture that needs a lot of memory.
			if (reader.getWidth(0) > MAX_WIDTH || reader.getHeight(0) > MAX_WIDTH) {
				throw invalid();
			}
			reader.read(0);
		}
		catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
			throw invalid();
		}
		finally {
			reader.dispose();
		}
	}

	private static ApiException invalid() {
		return ApiException.invalid("bank.qrCode", "INVALID");
	}
}
