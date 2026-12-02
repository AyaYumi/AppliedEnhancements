package com.appliedenhancements.config;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Keeps optional addon bridges safe while allowing runtime AELIS activation. */
public final class PlannerMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {}

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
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
