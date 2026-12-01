package com.appliedenhancements.config;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** One switch for all targets, including accessors, optional addon bridges and packet codecs. */
public final class PlannerMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {
        // Capture the startup switch before mixin selection and the COMMON config load.
        PlannerIntegration.enabled();
    }

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!PlannerIntegration.enabled()) return false;
        // Missing @Pseudo targets still emit a warning during Mixin's class lookup.
        // Check the game loader's class resources without loading any addon classes.
        if (targetClassName.startsWith("com.neuvillette.ae2ct.")
                || targetClassName.startsWith("net.pedroksl.advanced_ae.")
                || targetClassName.startsWith("cn.dancingsnow.neoecoae.")
                || targetClassName.startsWith("com.sorrowmist.useless.")
                || targetClassName.startsWith("de.mari_023.ae2wtlib.")
                || targetClassName.startsWith("com.mrcrayfish.configured.")
                || targetClassName.startsWith("com.glodblock.github.extendedae.")) {
            return Thread.currentThread().getContextClassLoader()
                    .getResource(targetClassName.replace('.', '/') + ".class") != null;
        }
        return true;
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public List<String> getMixins() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
