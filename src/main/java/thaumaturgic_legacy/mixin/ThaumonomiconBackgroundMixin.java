package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.client.screen.research.ThaumonomiconBrowserScreen;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Single-image rendering for bridge-generated Thaumonomicon category
 * backgrounds, following TC4's GuiResearchBrowser: a fixed-area crop
 * window (112x98 of a 256-normalized texture, about 16.75% of the area)
 * pans across the image as the research map scrolls. The window aspect
 * follows the destination rectangle so the picture is not distorted
 * (Thaumaturge's destination is roughly the whole window, unlike TC4's
 * fixed 224x196 pane), while the visible area ratio stays TC4's. Pan is
 * normalized by the category's guiBounds travel: at one end of the map
 * travel the window touches one texture edge, at the other end the
 * opposite edge; a category that fits on screen (travel &lt;= 0) keeps
 * the window centered. Source coordinates are 256-normalized and do not
 * depend on the PNG's actual dimensions, matching TC4 (non-square addon
 * backgrounds scale proportionally, as in TC4).
 *
 * <p>Both blitLegacyBackground call sites are treated the same way: the
 * main background (textureSpace 1024, offset = pan/2) and the overlay
 * background (textureSpace 512, offset = pan/1.5) get the same window
 * and pan fraction, so the overlay stays registered with the main image.
 * Native thaumaturge: textures pass through untouched.
 */
@Mixin(ThaumonomiconBrowserScreen.class)
public abstract class ThaumonomiconBackgroundMixin {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    /** TC4 crop window area ratio: 112*98 / 256^2. */
    private static final float WINDOW_AREA_RATIO = (112.0F * 98.0F) / (256.0F * 256.0F);
    private static boolean loggedActive;

    // Captured from the screen instance before each background render,
    // because blitLegacyBackground itself is static and receives neither
    // the guiBounds travel nor the zoom.
    private static int capturedBoundsLeft;
    private static int capturedBoundsRight;
    private static int capturedBoundsTop;
    private static int capturedBoundsBottom;
    private static float capturedZoom;

    @Shadow
    private int guiBoundsLeft;

    @Shadow
    private int guiBoundsRight;

    @Shadow
    private int guiBoundsTop;

    @Shadow
    private int guiBoundsBottom;

    @Shadow
    private float screenZoom;

    @Inject(method = "renderBackgroundLayers", at = @At("HEAD"))
    private void thaumaturgicLegacy$capturePanTravel(GuiGraphics graphics, int mouseX, int mouseY, CallbackInfo ci) {
        capturedBoundsLeft = guiBoundsLeft;
        capturedBoundsRight = guiBoundsRight;
        capturedBoundsTop = guiBoundsTop;
        capturedBoundsBottom = guiBoundsBottom;
        capturedZoom = screenZoom;
    }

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
        if (w <= 0 || h <= 0) {
            ci.cancel();
            return;
        }

        // Window in 256-normalized source space: fixed area ratio, aspect
        // matched to the destination rectangle (no distortion).
        float destAspect = (float) w / (float) h;
        float windowW = 256.0F * (float) Math.sqrt(WINDOW_AREA_RATIO * destAspect);
        float windowH = 256.0F * (float) Math.sqrt(WINDOW_AREA_RATIO / destAspect);
        if (windowW > 256.0F) {
            windowW = 256.0F;
            windowH = WINDOW_AREA_RATIO * 256.0F;
        } else if (windowH > 256.0F) {
            windowH = 256.0F;
            windowW = WINDOW_AREA_RATIO * 256.0F;
        }

        // Recover the raw pan from the call-site divisor (main: pan/2 with
        // textureSpace 1024, overlay: pan/1.5 with textureSpace 512), then
        // normalize by the guiBounds travel with the zoom divided back out.
        float panX = offsetU * (size == 512 ? 1.5F : 2.0F);
        float panY = offsetV * (size == 512 ? 1.5F : 2.0F);
        float fractionX = panFraction(panX, capturedBoundsLeft, capturedBoundsRight);
        float fractionY = panFraction(panY, capturedBoundsTop, capturedBoundsBottom);

        // Integration adjustment (2026-12-16): clamp u0/v0 so rounding of
        // the window size cannot push the UV rectangle past the texture
        // edge (fraction clamping alone leaves ~0.5/256 overshoot at
        // extreme aspects). This answers the patch's to-record clamp
        // question: yes, needed.
        float u0 = clamp(fractionX * (256.0F - windowW), 0.0F,
                256.0F - Math.max(1, Math.round(windowW)));
        float v0 = clamp(fractionY * (256.0F - windowH), 0.0F,
                256.0F - Math.max(1, Math.round(windowH)));

        RenderSystem.enableBlend();
        graphics.blit(
                texture,
                x,
                y,
                w,
                h,
                u0,
                v0,
                Math.max(1, Math.round(windowW)),
                Math.max(1, Math.round(windowH)),
                256,
                256);
        ci.cancel();
    }

    /**
     * Pan position as a fraction of the guiBounds travel. Pan is clamped
     * by the screen to [boundMin*zoom, boundMax*zoom-1]; dividing the zoom
     * back out maps it onto [boundMin, boundMax]. Travel of zero or less
     * (category fits on screen) or an uncaptured zoom centers the window.
     */
    private static float panFraction(float pan, int boundMin, int boundMax) {
        int travel = boundMax - boundMin;
        if (travel <= 0 || capturedZoom <= 0.0F) {
            return 0.5F;
        }
        return clamp((pan / capturedZoom - boundMin) / travel, 0.0F, 1.0F);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
