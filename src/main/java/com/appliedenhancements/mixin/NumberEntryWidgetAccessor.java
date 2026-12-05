package com.appliedenhancements.mixin;

import appeng.client.gui.NumberEntryType;
import appeng.client.gui.widgets.ConfirmableTextField;
import appeng.client.gui.widgets.NumberEntryWidget;
import com.appliedenhancements.CraftingOrderMode;
import com.appliedenhancements.ae2.LongNumberEntryWidgetBridge;
import com.appliedenhancements.ae2.ExactLongValueParser;
import java.text.DecimalFormat;
import java.util.OptionalLong;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Accessor mixin for NumberEntryWidget to allow setting text field max length.
 */
@Mixin(value = NumberEntryWidget.class, remap = false)
public abstract class NumberEntryWidgetAccessor implements LongNumberEntryWidgetBridge {
    @org.spongepowered.asm.mixin.Unique private CraftingOrderMode appliedenhancements$inputMode = CraftingOrderMode.DISABLED;
    @org.spongepowered.asm.mixin.Unique private long appliedenhancements$previousMax;
    @org.spongepowered.asm.mixin.Unique private int appliedenhancements$previousTextLimit;
    @Shadow @Final private int normalTextColor;
    @Shadow @Final private int errorTextColor;
    @Shadow private appeng.client.gui.widgets.ValidationIcon validationIcon;

    @Override public void appliedenhancements$setInputMode(CraftingOrderMode mode) {
        if (mode == appliedenhancements$inputMode) return;
        if (!appliedenhancements$inputMode.isEnabled()) {
            appliedenhancements$previousMax = maxValue;
            appliedenhancements$previousTextLimit = ((EditBoxAccessor) textField).appliedenhancements$getMaxLength();
        }
        appliedenhancements$inputMode = mode;
        textField.setMaxLength(mode.isEnabled() ? 1_048_576 : appliedenhancements$previousTextLimit);
        ((NumberEntryWidget) (Object) this).setMaxValue(mode.isEnabled() ? Long.MAX_VALUE : appliedenhancements$previousMax);
    }
    @Override public void appliedenhancements$setExactValue(java.math.BigInteger value) {
        textField.setValue(new java.math.BigDecimal(value).divide(java.math.BigDecimal.valueOf(type.amountPerUnit())).toPlainString());
    }
    @Override public java.util.Optional<java.math.BigInteger> appliedenhancements$getExactValue() {
        return com.appliedenhancements.ae2.ExactAmountParser.parse(textField.getValue(), decimalFormat, type.amountPerUnit())
                .filter(value -> value.compareTo(java.math.BigInteger.valueOf(minValue)) >= 0)
                .filter(value -> maxValue == Long.MAX_VALUE && appliedenhancements$inputMode.supportsBigInteger()
                        || value.compareTo(java.math.BigInteger.valueOf(maxValue)) <= 0);
    }
    @org.spongepowered.asm.mixin.injection.Inject(method = "getLongValue", at = @org.spongepowered.asm.mixin.injection.At("HEAD"), cancellable = true)
    private void appliedenhancements$projectValidExact(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<OptionalLong> ci) {
        if (!appliedenhancements$inputMode.isEnabled()) return;
        var value = appliedenhancements$getExactValue();
        ci.setReturnValue(value.isPresent() ? OptionalLong.of(value.get().min(java.math.BigInteger.valueOf(Long.MAX_VALUE)).longValueExact()) : OptionalLong.empty());
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "addQty", at = @org.spongepowered.asm.mixin.injection.At("HEAD"), cancellable = true)
    private void appliedenhancements$addExact(long delta, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (!appliedenhancements$inputMode.isEnabled()) return;
        var current = appliedenhancements$getExactValue().orElse(java.math.BigInteger.ZERO);
        var unit = java.math.BigInteger.valueOf(type.amountPerUnit());
        var value = current.add(java.math.BigInteger.valueOf(delta).multiply(unit));

        // Match AE2's native NumberEntryWidget: the field starts at one
        // internal unit, while the +/- buttons represent a new quantity. A
        // step larger than one therefore replaces that initial unit instead
        // of producing 1 + step (for example 1001 for +1000).
        if (current.equals(unit) && delta > 1) {
            value = value.subtract(unit);
        }

        value = value.max(java.math.BigInteger.valueOf(minValue));
        if (maxValue != Long.MAX_VALUE || !appliedenhancements$inputMode.supportsBigInteger())
            value = value.min(java.math.BigInteger.valueOf(maxValue));
        appliedenhancements$setExactValue(value);
        ci.cancel();
    }
    @org.spongepowered.asm.mixin.injection.Inject(method = "validate", at = @org.spongepowered.asm.mixin.injection.At("HEAD"), cancellable = true)
    private void appliedenhancements$validateExact(org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (!appliedenhancements$inputMode.isEnabled()) return;
        boolean valid = appliedenhancements$getExactValue().isPresent();
        java.util.List<net.minecraft.network.chat.Component> tooltip = valid ? java.util.List.of()
                : java.util.List.of(net.minecraft.network.chat.Component.translatable("gui.appliedenhancements.invalid_exact_amount"));
        textField.setTextColor(valid ? normalTextColor : errorTextColor);
        textField.setTooltipMessage(tooltip);
        if (validationIcon != null) { validationIcon.setValid(valid); validationIcon.setTooltip(tooltip); }
        ci.cancel();
    }
    @Shadow
    @Final
    private ConfirmableTextField textField;

    @Shadow
    @Final
    private DecimalFormat decimalFormat;

    @Shadow
    private NumberEntryType type;

    @Shadow
    private long minValue;

    @Shadow
    private long maxValue;

    @Override
    public void appliedenhancements$setInputMaxLength(int maxLength) {
        textField.setMaxLength(maxLength);
    }

    @Override
    public OptionalLong appliedenhancements$getExactLongValue() {
        return ExactLongValueParser.parse(
                textField.getValue(),
                decimalFormat,
                type.amountPerUnit(),
                minValue,
                maxValue);
    }
}
