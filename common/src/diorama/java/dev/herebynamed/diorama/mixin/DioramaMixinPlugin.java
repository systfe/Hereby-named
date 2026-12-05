package dev.herebynamed.diorama.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Loader-agnostic Mixin plugin gating Diorama mixins on Fabric, Forge, and NeoForge
 * without importing loader-specific API classes directly.
 */
public final class DioramaMixinPlugin implements IMixinConfigPlugin {
    public static boolean shouldApply(boolean dioramaLoaded) {
        return dioramaLoaded;
    }

    public static boolean shouldApplyMixin(boolean dioramaLoaded, String mixinClassName) {
        return dioramaLoaded && mixinClassName != null && mixinClassName.startsWith("dev.herebynamed.diorama.mixin.");
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return shouldApplyMixin(isDioramaLoaded(), mixinClassName);
    }

    private static boolean isDioramaLoaded() {
        try {
            Class<?> fabricLoader = Class.forName("net.fabricmc.loader.api.FabricLoader");
            Object instance = fabricLoader.getMethod("getInstance").invoke(null);
            return (boolean) fabricLoader.getMethod("isModLoaded", String.class).invoke(instance, "diorama");
        } catch (Throwable ignored) {}
        for (String modListClass : List.of(
                "net.neoforged.fml.loading.LoadingModList",
                "net.minecraftforge.fml.loading.LoadingModList")) {
            try {
                Class<?> listCls = Class.forName(modListClass);
                Object list = listCls.getMethod("get").invoke(null);
                if (list != null) {
                    return listCls.getMethod("getModFileById", String.class).invoke(list, "diorama") != null;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
