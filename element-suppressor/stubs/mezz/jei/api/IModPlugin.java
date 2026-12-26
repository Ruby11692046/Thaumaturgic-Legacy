package mezz.jei.api;
import mezz.jei.api.registration.IRuntimeRegistration;
import net.minecraft.resources.ResourceLocation;
public interface IModPlugin {
    ResourceLocation getPluginUid();
    default void registerRuntime(IRuntimeRegistration registration) {}
}
