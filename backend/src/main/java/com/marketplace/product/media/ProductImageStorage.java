package com.marketplace.product.media;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import net.coobird.thumbnailator.Thumbnails;

/** Resizes uploaded product photos and stores JPEGs under generated file names. */
@Component
public class ProductImageStorage {
    private final Path directory;

    /** Resolves the configured local directory once for all image operations. */
    public ProductImageStorage(@Value("${marketplace.images.directory:./uploads/products}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    /** Validates image format and dimensions, then writes a resized JPEG under a new key. */
    public UUID save(MultipartFile file) {
        if (file.isEmpty()) throw invalidImage();
        BufferedImage source;
        try (var bytes = file.getInputStream(); var input = ImageIO.createImageInputStream(bytes)) {
            if (input == null) throw invalidImage();
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalidImage();
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("jpeg") && !format.equalsIgnoreCase("png")) throw invalidImage();
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 25_000_000) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image is too large to decode.");
                }
                source = reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw invalidImage();
        }

        UUID key = UUID.randomUUID();
        try {
            Files.createDirectories(directory);
            double scale = Math.min(1.0, 1200.0 / Math.max(source.getWidth(), source.getHeight()));
            Thumbnails.of(source).scale(scale).imageType(BufferedImage.TYPE_INT_RGB)
                    .outputQuality(0.82).outputFormat("jpg").toFile(path(key).toFile());
            return key;
        } catch (IOException exception) {
            discard(key);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the product image.", exception);
        }
    }

    /** Returns the stored JPEG or reports a missing file. */
    public Resource read(UUID key) {
        if (key == null || !Files.isRegularFile(path(key))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found.");
        }
        return new FileSystemResource(path(key));
    }

    /** Removes a superseded or rolled-back image without masking the original operation. */
    public void discard(UUID key) {
        if (key == null) return;
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException exception) {
            org.slf4j.LoggerFactory.getLogger(ProductImageStorage.class).warn("Could not remove image {}", key, exception);
        }
    }

    /** Resolves only a generated UUID file name inside the configured directory. */
    private Path path(UUID key) {
        return directory.resolve(key + ".jpg");
    }

    /** Provides one consistent response for corrupt and unsupported uploads. */
    private static ResponseStatusException invalidImage() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid JPEG or PNG image.");
    }
}
