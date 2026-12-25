package thaumaturgic_legacy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Original-image category backgrounds. Legacy TC4/TC6 category backgrounds
 * are single images: TC4's GuiResearchBrowser draws one image and pans a
 * window across it with scroll (UV always within [0,1], never tiled).
 * Thaumaturge's browser instead tiles backgrounds every 256 GUI pixels,
 * which suits its native nebula patterns but loops single-emblem legacy
 * images. The bridge therefore emits each legacy background unchanged
 * (jpg-to-png conversion only, original dimensions preserved) and renders
 * bridge-generated categories as a single cover image through a client
 * mixin (see thaumaturgic_legacy.mixin.ThaumonomiconBackgroundMixin).
 */
final class CategoryBackgrounds {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    record Generated(String id, int width, int height, int sourceWidth, int sourceHeight) {}

    /** Every background generated this run, for selftest originality checks. */
    static final List<Generated> GENERATED = new ArrayList<>();

    private CategoryBackgrounds() {}

    /** Reads one asset entry from a jar (case-insensitive), or null. */
    static BufferedImage readJarImage(Path jar, String assetPath) {
        if (jar == null || assetPath == null || !Files.isRegularFile(jar)) return null;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equalsIgnoreCase(assetPath)) {
                    return ImageIO.read(zip);
                }
            }
        } catch (Exception e) {
            LOG.warn("Could not read texture {} from {}", assetPath, jar, e);
        }
        return null;
    }

    /** Reads one asset entry's bytes from a jar (case-insensitive), or null. */
    static byte[] readJarBytes(Path jar, String assetPath) {
        if (jar == null || assetPath == null || !Files.isRegularFile(jar)) return null;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equalsIgnoreCase(assetPath)) {
                    return zip.readAllBytes();
                }
            }
        } catch (Exception e) {
            LOG.warn("Could not read {} from {}", assetPath, jar, e);
        }
        return null;
    }

    /** Reads one asset entry as UTF-8 text from a jar (case-insensitive), or null. */
    static String readJarText(Path jar, String assetPath) {
        byte[] bytes = readJarBytes(jar, assetPath);
        return bytes == null ? null : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Finds the first jar in {@code jars} containing {@code assetPath} (case-insensitive). */
    static Path findJarWith(List<Path> jars, String assetPath) {
        for (Path jar : jars) {
            if (jar == null || !Files.isRegularFile(jar)) continue;
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().equalsIgnoreCase(assetPath)) return jar;
                }
            } catch (Exception e) {
                LOG.debug("Could not scan jar {} for {}", jar, assetPath, e);
            }
        }
        return null;
    }

    /** Asset path for a texture id like {@code ns:textures/gui/x.png}. */
    static String assetPath(String textureId) {
        if (textureId == null) return null;
        int colon = textureId.indexOf(':');
        if (colon <= 0) return null;
        return "assets/" + textureId.substring(0, colon).toLowerCase(Locale.ROOT) + "/"
                + textureId.substring(colon + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * PNG bytes for the original background image, dimensions unchanged
     * (jpg sources become PNG; no resizing, mirroring or softening).
     * Registers the conversion for selftest checks.
     */
    static byte[] originalPng(String generatedId, BufferedImage source) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(source, "png", out)) {
                LOG.warn("Could not encode original background {}", generatedId);
                return null;
            }
            GENERATED.add(new Generated(generatedId, source.getWidth(), source.getHeight(),
                    source.getWidth(), source.getHeight()));
            return out.toByteArray();
        } catch (Exception e) {
            LOG.warn("Could not encode original background {}", generatedId, e);
            return null;
        }
    }
}
