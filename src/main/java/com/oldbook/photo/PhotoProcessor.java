package com.oldbook.photo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.MetadataException;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.oldbook.common.ApiException;
import net.coobird.thumbnailator.Thumbnails;
import net.coobird.thumbnailator.util.exif.ExifFilterUtils;
import net.coobird.thumbnailator.util.exif.Orientation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Turns an uploaded file into two clean JPEG images. Only the pixels are kept, so no location or other details. */
@Component
class PhotoProcessor {

	record Result(byte[] small, byte[] large) {
	}

	private static final Set<String> FORMATS = Set.of("jpeg", "png", "webp");
	private static final long MAX_PIXELS = 60_000_000;
	private static final int SMALL_WIDTH = 480;
	private static final int LARGE_WIDTH = 1600;

	/** One photo at a time, because a large photo needs a lot of memory. */
	synchronized Result process(byte[] file) {
		try {
			Orientation orientation = orientation(file);
			boolean sideways = orientation.ordinal() >= Orientation.LEFT_TOP.ordinal();
			// Made smaller before it is turned, because turning needs a second copy.
			BufferedImage large = resize(read(file, sideways), LARGE_WIDTH, sideways);
			large = ExifFilterUtils.getFilterForOrientation(orientation).apply(large);
			return new Result(toJpeg(resize(large, SMALL_WIDTH, false)), toJpeg(large));
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static BufferedImage read(byte[] file, boolean sideways) throws IOException {
		try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(file))) {
			ImageReader reader = findReader(input);
			try {
				reader.setInput(input, true, true);
				return decode(reader, sideways);
			}
			finally {
				reader.dispose();
			}
		}
	}

	private static ImageReader findReader(ImageInputStream input) throws IOException {
		Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
		while (readers.hasNext()) {
			ImageReader reader = readers.next();
			if (FORMATS.contains(reader.getFormatName().toLowerCase(Locale.ROOT))) {
				return reader;
			}
		}
		throw refuse("PHOTO_INVALID");
	}

	private static BufferedImage decode(ImageReader reader, boolean sideways) {
		boolean[] incomplete = { false };
		reader.addIIOReadWarningListener((source, warning) -> {
			// Java fills the missing part of a cut-off JPEG with grey and only warns about it.
			String text = warning.toLowerCase(Locale.ROOT);
			incomplete[0] |= text.contains("premature") || text.contains("truncated");
		});
		BufferedImage image;
		try {
			int width = reader.getWidth(0);
			int height = reader.getHeight(0);
			if ((long) width * height > MAX_PIXELS) {
				throw refuse("PHOTO_TOO_MANY_PIXELS");
			}
			// Skips pixels of very large photos while reading, which saves memory. At least 1.5 times the final
			// width is left, so the result stays sharp.
			ImageReadParam param = reader.getDefaultReadParam();
			int step = Math.max(1, (int) (1 / (1.5 * scale(width, height, LARGE_WIDTH, sideways))));
			param.setSourceSubsampling(step, step, 0, 0);
			image = reader.read(0, param);
		}
		catch (IOException | RuntimeException e) {
			if (e instanceof ApiException refused) {
				throw refused;
			}
			// Damaged files make the readers fail in many ways.
			throw refuse("PHOTO_INVALID");
		}
		if (incomplete[0]) {
			throw refuse("PHOTO_INVALID");
		}
		return image;
	}

	/** Cameras often save a photo sideways, together with a note about how to turn it. */
	private static Orientation orientation(byte[] file) {
		try {
			var details = ImageMetadataReader.readMetadata(new ByteArrayInputStream(file))
					.getFirstDirectoryOfType(ExifIFD0Directory.class);
			if (details != null && details.containsTag(ExifIFD0Directory.TAG_ORIENTATION)) {
				int value = details.getInt(ExifIFD0Directory.TAG_ORIENTATION);
				return value >= 1 && value <= 8 ? Orientation.typeOf(value) : Orientation.TOP_LEFT;
			}
		}
		catch (ImageProcessingException | MetadataException | IOException e) {
			// The photo can still be fine without this note.
		}
		return Orientation.TOP_LEFT;
	}

	/** Never enlarges. Very tall photos are also limited in height, to twice the width. */
	private static double scale(int width, int height, int maxWidth, boolean sideways) {
		int finalWidth = sideways ? height : width;
		int finalHeight = sideways ? width : height;
		return Math.min(1, Math.min((double) maxWidth / finalWidth, 2.0 * maxWidth / finalHeight));
	}

	private static BufferedImage resize(BufferedImage image, int maxWidth, boolean sideways) throws IOException {
		double scale = scale(image.getWidth(), image.getHeight(), maxWidth, sideways);
		int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
		BufferedImage resized = Thumbnails.of(image).forceSize(width, height).asBufferedImage();

		// JPEG has no transparency, so transparent parts become white. Drawing also converts to standard colours.
		BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = result.createGraphics();
		graphics.drawImage(resized, 0, 0, Color.WHITE, null);
		graphics.dispose();
		return result;
	}

	private static byte[] toJpeg(BufferedImage image) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		Thumbnails.of(image).scale(1).outputQuality(0.85).outputFormat("jpg").toOutputStream(output);
		return output.toByteArray();
	}

	private static ApiException refuse(String code) {
		return new ApiException(HttpStatus.BAD_REQUEST, code);
	}
}
