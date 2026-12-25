package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.client.screen.research.ThaumonomiconBrowserScreen;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Single-image rendering for bridge-generated Thaumonomicon category
 * backgrounds. Legacy TC4/TC6 category backgrounds are single images: TC4's
 * GuiResearchBrowser draws one image and pans a window across it with
 * scroll (UV always within [0,1], never tiled). Thaumaturge's
 * blitLegacyBackground instead tiles every 256 GUI pixels, which suits its
 * native nebula patterns but loops single-emblem legacy backgrounds.
 *
 * <p>For textures in the bridge namespaces this mixin replaces the tiling
 * blit with a single image at TC4's absolute display size. TC4's
 * GuiResearchBrowser shows a 224x196 GUI px window onto the image with the
 * whole image spanning 512 GUI px (112x98 UV window in 256 UV space at
 * glScalef(2)), panning u in [0,144] / v in [0,158] with scroll, so an
 * emblem is seen cropped, never whole. A cover-fit to Thaumaturge's
 * near-fullscreen canvas instead stretched the image to ~932 GUI px wide
 * (1080p, GUI scale 2), about 1.8x TC4 — the reported "too big" background.
 *
 * <p>Here the image is drawn 512 GUI px wide (aspect preserved), centered
 * on the canvas, and shifted by the TC4 pan amplitude (288 GUI px
 * horizontally, 316 vertically, centered) driven by the scroll offsets.
 * Native thaumaturge: textures pass through untouched.
 *
 * <p>Margin underlay: Thaumaturge has no separate native layer beneath
 * the category background. renderBackgroundLayers calls
 * blitLegacyBackground once with the category's background texture
 * (size 1024) and then the optional overlay (size 512); for native
 * categories that single call tiles the native nebula texture over the
 * whole canvas. Cancelling it for a legacy texture and drawing only
 * the 512 GUI px image therefore leaves the canvas margin undrawn and
 * the world shows through (verified in client E2, 2026-12-22). So for
 * the main background layer (size 1024) this mixin first tiles
 * Thaumaturge's native background texture over the full canvas with
 * exactly blitLegacyBackground's own tiling math, then draws the 512
 * GUI px legacy image over it. The texture is the same native
 * background the bridge already substitutes when a legacy tab has no
 * readable background (Converter/Converter6 fallback
 * gui_research_back_3_smooth); no darkened cover or other invented
 * fill is added. The overlay layer (size 512) is not underlaid: the
 * main layer beneath it already covers the canvas.
 */
@Mixin(ThaumonomiconBrowserScreen.class)
public abstract class ThaumonomiconBackgroundMixin {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    /** Thaumaturge native background tiled under the legacy image (see class doc). */
    private static final ResourceLocation NATIVE_BACKGROUND = ResourceLocation.fromNamespaceAndPath(
            "thaumaturge", "textures/gui/gui_research_back_3_smooth.png");
    private static final Map<ResourceLocation, int[]> DIMENSIONS = new ConcurrentHashMap<>();
    private static boolean loggedActive;

    @Inject(method = "blitLegacyBackground", at = @At("HEAD"), cancellable = true)
    private static void thaumaturgicLegacy$singleImageBackground(
            GuiGraphics graphics,
            ResourceLocation texture,
            int x,
            int y,
            int w,
            int h,
            float offsetU,
            float offsetV,
            int size,
            CallbackInfo ci) {
        String namespace = texture.getNamespace();
        if (!namespace.equals("thaumaturgic_legacy") && !namespace.equals("thaumaturgic_legacy6")) {
            return;
        }
        if (!loggedActive) {
            loggedActive = true;
            LOG.info("Thaumaturgic Legacy single-image category background rendering active (mixin applied)");
        }
        int[] dims = dimensions(texture, size);
        int texW = dims[0];
        int texH = dims[1];

        // The caller passes canvas geometry pre-multiplied by screenZoom
        // under a 1/screenZoom pose scale, and the canvas is
        // (guiScaledWidth - 28) GUI px wide, so recover the zoom to express
        // TC4's 512 GUI px in blit coordinates.
        int guiWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        float zoom = guiWidth > 28 ? (float) w / (float) (guiWidth - 28) : 1.0F;
        zoom = clamp(zoom, 0.5F, 4.0F);

        int displayW = Math.round(512.0F * zoom);
        int displayH = Math.round(displayW * (float) texH / (float) texW);

        // TC4 pan: u in [0,144] / v in [0,158] of 256 UV space moves the
        // window 288 / 316 GUI px across the 512 GUI px image. Centered,
        // the image shifts by half that amplitude either way. offsetU/V
        // are half the clamped scroll position; /600 is the same scroll
        // normalization the previous parallax used, clamped to [-1,1].
        float panX = -clamp(offsetU / 600.0F, -1.0F, 1.0F) * 144.0F * zoom;
        float panY = -clamp(offsetV / 600.0F, -1.0F, 1.0F) * 158.0F * zoom;

        int drawX = x + Math.round((w - displayW) / 2.0F + panX);
        int drawY = y + Math.round((h - displayH) / 2.0F + panY);

        RenderSystem.enableBlend();
        if (size == 1024) {
            tileNativeBackground(graphics, x, y, w, h, offsetU, offsetV);
        }
        graphics.blit(texture, drawX, drawY, displayW, displayH, 0.0F, 0.0F, texW, texH, texW, texH);
        ci.cancel();
    }

    /**
     * Tiles the native background over the whole canvas replicating
     * Thaumaturge's blitLegacyBackground math for size 1024 verbatim:
     * texture-space scale 256/1024, offsets wrapped into [0,256) and
     * divided by that scale, blit region ceil(w/scale) x ceil(h/scale)
     * of a 1024x1024 texture space.
     */
    private static void tileNativeBackground(
            GuiGraphics graphics, int x, int y, int w, int h, float offsetU, float offsetV) {
        float scale = 256.0F / 1024.0F;
        float u = positiveModulo(offsetU, 256.0F) / scale;
        float v = positiveModulo(offsetV, 256.0F) / scale;
        int regionW = (int) Math.ceil(w / scale);
        int regionH = (int) Math.ceil(h / scale);
        graphics.blit(NATIVE_BACKGROUND, x, y, w, h, u, v, regionW, regionH, 1024, 1024);
    }

    private static float positiveModulo(float value, float divisor) {
        float result = value % divisor;
        return result < 0.0F ? result + divisor : result;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    /** Actual PNG dimensions of a generated background, cached; square fallback. */
    private static int[] dimensions(ResourceLocation texture, int size) {
        return DIMENSIONS.computeIfAbsent(texture, id -> {
            try {
                var resource = Minecraft.getInstance().getResourceManager().getResource(id);
                if (resource.isPresent()) {
                    try (InputStream in = resource.get().open()) {
                        byte[] header = in.readNBytes(24);
                        if (header.length == 24) {
                            int width = ((header[16] & 0xFF) << 24) | ((header[17] & 0xFF) << 16)
                                    | ((header[18] & 0xFF) << 8) | (header[19] & 0xFF);
                            int height = ((header[20] & 0xFF) << 24) | ((header[21] & 0xFF) << 16)
                                    | ((header[22] & 0xFF) << 8) | (header[23] & 0xFF);
                            if (width > 0 && height > 0) return new int[] {width, height};
                        }
                    }
                }
            } catch (Exception e) {
                LOG.warn("Could not read background dimensions for {}; assuming {}x{}", id, size, size, e);
            }
            return new int[] {size, size};
        });
    }
}
