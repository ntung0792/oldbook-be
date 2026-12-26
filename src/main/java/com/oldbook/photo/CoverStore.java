package com.oldbook.photo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import com.oldbook.common.ApiException;
import com.oldbook.common.FieldMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Keeps one JPEG per cover on disk. Every upload is decoded and written again, which drops location
 * data and anything hidden in the file.
 */
@Component
public class CoverStore {

	private static final Logger log = LoggerFactory.getLogger(CoverStore.class);
	private static final int LONGEST_SIDE = 900;
	private static final long MOST_PIXELS = 60_000_000;
	private static final Set<String> FORMATS = Set.of("jpeg", "png");

	private final Path folder;

	CoverStore(@Value("${photos.dir}") Path folder) throws IOException {
		this.folder = folder.toAbsolutePath().normalize();
		Files.createDirectories(this.folder);
		ImageIO.setUseCache(false);
	}

	/** Returns the new file name. One image at a time, to keep memory use small. */
	public synchronized String store(byte[] upload) throws IOException {
		BufferedImage image = turn(shrink(decode(upload)), ExifOrientation.read(upload));
		String name = UUID.randomUUID().toString().replace("-", "") + ".jpg";
		Path file = folder.resolve(name);
		try {
			write(image, file);
		}
		catch (IOException | RuntimeException ex) {
			delete(name);
			throw ex;
		}
		return name;
	}

	/** A file that cannot be removed is logged; the book change still stands. */
	public void delete(String name) {
		try {
			Files.deleteIfExists(folder.resolve(name));
		}
		catch (IOException ex) {
			log.warn("Cover file {} could not be removed", name, ex);
		}
	}

	private static BufferedImage decode(byte[] upload) {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
			Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
			if (!readers.hasNext()) {
				throw refused("Chỉ nhận ảnh JPEG hoặc PNG.");
			}
			ImageReader reader = readers.next();
			try {
				if (!FORMATS.contains(reader.getFormatName().toLowerCase())) {
					throw refused("Chỉ nhận ảnh JPEG hoặc PNG.");
				}
				reader.setInput(input, true, true);
				int width = reader.getWidth(0);
				int height = reader.getHeight(0);
				if ((long) width * height > MOST_PIXELS) {
					throw refused("Ảnh có kích thước quá lớn.");
				}
				ImageReadParam param = reader.getDefaultReadParam();
				int step = Math.max(1, Math.max(width, height) / (LONGEST_SIDE * 2));
				param.setSourceSubsampling(step, step, 0, 0);
				return reader.read(0, param);
			}
			finally {
				reader.dispose();
			}
		}
		catch (IOException | IllegalArgumentException | IndexOutOfBoundsException ex) {
			throw refused("Không đọc được ảnh này. Vui lòng thử ảnh khác.");
		}
	}

	private static BufferedImage shrink(BufferedImage source) {
		double scale = Math.min(1, (double) LONGEST_SIDE / Math.max(source.getWidth(), source.getHeight()));
		int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
		BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = target.createGraphics();
		graphics.setColor(Color.WHITE);
		graphics.fillRect(0, 0, width, height);
		graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		graphics.drawImage(source, 0, 0, width, height, null);
		graphics.dispose();
		return target;
	}

	private static BufferedImage turn(BufferedImage source, int orientation) {
		int w = source.getWidth();
		int h = source.getHeight();
		AffineTransform transform = switch (orientation) {
			case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
			case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
			case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
			case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
			case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
			case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
			case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
			default -> null;
		};
		if (transform == null) {
			return source;
		}
		boolean swapped = orientation >= 5;
		BufferedImage target = new BufferedImage(swapped ? h : w, swapped ? w : h, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = target.createGraphics();
		graphics.drawImage(source, transform, null);
		graphics.dispose();
		return target;
	}

	private static void write(BufferedImage image, Path file) throws IOException {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		try (OutputStream stream = Files.newOutputStream(file);
				ImageOutputStream output = ImageIO.createImageOutputStream(stream)) {
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(0.85f);
			writer.setOutput(output);
			writer.write(null, new IIOImage(image, null, null), param);
		}
		finally {
			writer.dispose();
		}
	}

	private static ApiException refused(String message) {
		return ApiException.invalid(List.of(new FieldMessage("file", message)));
	}
}
