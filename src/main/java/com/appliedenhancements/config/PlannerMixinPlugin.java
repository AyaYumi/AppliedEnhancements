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
        return PlannerIntegration.enabled();
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public List<String> getMixins() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
