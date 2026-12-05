package com.appliedenhancements.config;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.util.Annotations;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Keeps optional addon bridges safe while allowing runtime AELIS activation. */
public final class PlannerMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {}

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".Ae2UtilityFuzzyLookupMixin")
                || mixinClassName.endsWith(".CraftingProviderStateAccessor")) {
            return Thread.currentThread().getContextClassLoader()
                    .getResource("com/lhy/ae2utility/integration/ae2/NbtTearLogicAccess.class") != null;
        }
        // Check the game loader's class resources without loading any addon classes.
        if (targetClassName.startsWith("com.neuvillette.ae2ct.")
                || targetClassName.startsWith("net.pedroksl.advanced_ae.")
                || targetClassName.startsWith("cn.dancingsnow.neoecoae.")
                || targetClassName.startsWith("com.sorrowmist.useless.")
                || targetClassName.startsWith("de.mari_023.ae2wtlib.")
                || targetClassName.startsWith("dev.emi.emi.")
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
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
        if (!mixin.endsWith(".Ae2UtilityFuzzyLookupMixin")) return;
        // Callback names vary between mod lists, and calls to them only exist after mixin
        // injection. Match their owner and guard the optional scans without changing AE2's result.
        for (var method : node.methods) {
            var merged = Annotations.getVisible(method, MixinMerged.class);
            if (merged == null || !"com.lhy.ae2utility.mixin.MixinNetworkCraftingProviders".equals(
                    Annotations.getValue(merged, "mixin"))) continue;
            if (!method.name.endsWith("$ae2utility$fuzzyGetCraftingFor")
                    && !method.name.endsWith("$ae2utility$getFuzzyCraftable")) continue;
            var gate = new InsnList();
            var proceed = new LabelNode();
            gate.add(new VarInsnNode(Opcodes.ALOAD, 0));
            gate.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.name,
                    "appliedenhancements$mayMatchTearCard", "()Z", false));
            gate.add(new JumpInsnNode(Opcodes.IFNE, proceed));
            gate.add(new InsnNode(Opcodes.RETURN));
            gate.add(proceed);
            gate.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(gate);
        }
    }
}
