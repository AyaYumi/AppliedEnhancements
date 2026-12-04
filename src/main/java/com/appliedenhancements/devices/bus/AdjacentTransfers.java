package com.appliedenhancements.devices.bus;

import java.util.function.Predicate;
import appeng.api.AECapabilities;
import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.behaviors.StackExportStrategy;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.parts.automation.StackWorldBehaviors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

final class AdjacentTransfers {
    private final ServerLevel level;
    private final BlockPos target;
    private final Direction face;
    private final IActionSource source;
    private final BusTransferBuffer pending;
    private @Nullable BlockCapabilityCache<GenericInternalInventory, Direction> genericCache;
    private @Nullable BlockCapabilityCache<IItemHandler, Direction> itemCache;
    private @Nullable BlockCapabilityCache<IFluidHandler, Direction> fluidCache;
    private @Nullable StackExportStrategy exportStrategy;

    AdjacentTransfers(ServerLevel level, BlockPos owner, Direction side, IActionSource source, BusTransferBuffer pending) {
        this.level = level;
        this.target = owner.relative(side);
        this.face = side.getOpposite();
        this.source = source;
        this.pending = pending;
    }

    private <T> BlockCapabilityCache<T, Direction> cache(BlockCapability<T, Direction> capability) {
        return BlockCapabilityCache.create(capability, level, target, face);
    }

    boolean pull(MEStorage network, long limit, int transfers, Predicate<AEKeyType> enabledKeyTypes, Predicate<AEKey> filter) {
        if (genericCache == null) {
            genericCache = cache(AECapabilities.GENERIC_INTERNAL_INV);
        }
        var generic = genericCache.getCapability();
        long remaining = limit;

        if (generic != null && generic.canExtract()) {
            for (int slot = 0, slots = generic.size(); slot < slots && remaining > 0 && transfers > 0; slot++) {
                var what = generic.getKey(slot);
                if (what != null && enabledKeyTypes.test(what.getType()) && filter.test(what)) {
                    long moved = importGeneric(generic, slot, what, remaining, network);
                    if (pending.hasStack()) return remaining < limit || moved > 0;
                    if (moved > 0) {
                        remaining -= moved;
                        transfers--;
                    }
                }
            }
        }

        if (remaining > 0 && transfers > 0 && enabledKeyTypes.test(AEKeyType.items())
                && (generic == null || !generic.isSupportedType(AEKeyType.items()))) {
            if (itemCache == null) {
                itemCache = cache(Capabilities.ItemHandler.BLOCK);
            }
            var items = itemCache.getCapability();
            if (items != null) {
                for (int slot = 0, slots = items.getSlots(); slot < slots && remaining > 0 && transfers > 0; slot++) {
                    var what = AEItemKey.of(items.getStackInSlot(slot));
                    if (what != null && filter.test(what)) {
                        long moved = importItem(items, slot, what, (int) Math.min(remaining, Integer.MAX_VALUE), network);
                        if (pending.hasStack()) return remaining < limit || moved > 0;
                        if (moved > 0) {
                            remaining -= moved;
                            transfers--;
                        }
                    }
                }
            }
        }

        if (remaining > 0 && transfers > 0 && enabledKeyTypes.test(AEKeyType.fluids())
                && (generic == null || !generic.isSupportedType(AEKeyType.fluids()))) {
            if (fluidCache == null) {
                fluidCache = cache(Capabilities.FluidHandler.BLOCK);
            }
            var fluids = fluidCache.getCapability();
            if (fluids != null) {
                for (int tank = 0, tanks = fluids.getTanks(); tank < tanks && remaining > 0 && transfers > 0; tank++) {
                    var what = AEFluidKey.of(fluids.getFluidInTank(tank));
                    if (what != null && filter.test(what)) {
                        long moved = importFluid(fluids, what, (int) Math.min(remaining, Integer.MAX_VALUE), network);
                        if (pending.hasStack()) return remaining < limit || moved > 0;
                        if (moved > 0) {
                            remaining -= moved;
                            transfers--;
                        }
                    }
                }
            }
        }
        return remaining < limit;
    }

    long eject(GenericInternalInventory stock, int slot, AEKey key, long amount) {
        if (genericCache == null) genericCache = cache(AECapabilities.GENERIC_INTERNAL_INV);
        var generic = genericCache.getCapability();
        boolean nativeSlot = generic != null && generic.isSupportedType(key);
        if (!nativeSlot && exportStrategy == null) {
            exportStrategy = StackWorldBehaviors.createExportFacade(level, target, face);
        }
        long offered = nativeSlot ? amount : Math.min(Integer.MAX_VALUE, amount);
        long accepts = nativeSlot ? BusTransfer.insert(generic, key, offered, Actionable.SIMULATE)
                : BusTransfer.bounded(exportStrategy.push(key, offered, Actionable.SIMULATE), offered);
        if (accepts <= 0) return 0;
        pending.extract(key, accepts, () -> stock.extract(slot, key, accepts, Actionable.MODULATE),
                taken -> taken > 0 ? new GenericStack(key, taken) : null);
        long moved = nativeSlot ? BusTransfer.deliver(generic, pending, key, accepts, -1)
                : pending.deliver(accepts, count -> exportStrategy.push(key, count, Actionable.MODULATE));
        pending.deliver(pending.available(), count -> stock.insert(slot, key, count, Actionable.MODULATE));
        return moved;
    }

    private long importGeneric(GenericInternalInventory adjacent, int slot, AEKey what, long limit, MEStorage network) {
        long request = Math.min(limit, adjacent.getAmount(slot));
        if (request <= 0) {
            return 0;
        }
        long available = BusTransfer.bounded(adjacent.extract(slot, what, request, Actionable.SIMULATE), request);
        long accepted = BusTransfer.insert(network, what, available, Actionable.SIMULATE, source);
        if (accepted == 0) {
            return 0;
        }

        var extracted = pending.extract(what, accepted,
                () -> adjacent.extract(slot, what, accepted, Actionable.MODULATE),
                amount -> amount > 0 ? new GenericStack(what, amount) : null);
        if (extracted == null) return 0;
        long inserted = insertIntoNetwork(network, what, accepted);
        if (pending.available() > 0) BusTransfer.deliver(adjacent, pending, what, pending.available(), slot);
        return inserted;
    }

    private long importItem(IItemHandler adjacent, int slot, AEItemKey what, int limit, MEStorage network) {
        // Use one bounded extraction per slot, even when the handler only returns one stack per request.
        var simulated = adjacent.extractItem(slot, limit, true);
        if (!what.matches(simulated)) {
            return 0;
        }
        long accepted = BusTransfer.insert(network, what, Math.min(limit, simulated.getCount()), Actionable.SIMULATE,
                source);
        if (accepted == 0) {
            return 0;
        }

        var taken = pending.extract(what, accepted, () -> adjacent.extractItem(slot, (int) accepted, false),
                stack -> stack.isEmpty() ? null : new GenericStack(AEItemKey.of(stack), stack.getCount()));
        if (taken == null || taken.isEmpty()) return 0;
        var actual = AEItemKey.of(taken);
        long inserted = what.equals(actual) ? insertIntoNetwork(network, what, accepted) : 0;
        if (pending.available() > 0) {
            returnItems(adjacent, slot, actual);
            for (int other = 0, slots = adjacent.getSlots(); other < slots && pending.available() > 0; other++) {
                if (other != slot) returnItems(adjacent, other, actual);
            }
        }
        if (!what.equals(actual)) pending.quarantineUnexpectedKey();
        return inserted;
    }

    private long importFluid(IFluidHandler adjacent, AEFluidKey what, int limit, MEStorage network) {
        var simulated = adjacent.drain(what.toStack(limit), IFluidHandler.FluidAction.SIMULATE);
        if (simulated.isEmpty() || !what.matches(simulated)) {
            return 0;
        }
        long accepted = BusTransfer.insert(network, what, Math.min(limit, simulated.getAmount()), Actionable.SIMULATE,
                source);
        if (accepted == 0) {
            return 0;
        }

        var taken = pending.extract(what, accepted,
                () -> adjacent.drain(what.toStack((int) accepted), IFluidHandler.FluidAction.EXECUTE),
                stack -> stack.isEmpty() ? null : new GenericStack(AEFluidKey.of(stack), stack.getAmount()));
        if (taken == null || taken.isEmpty()) return 0;
        var actual = AEFluidKey.of(taken);
        long inserted = what.equals(actual) ? insertIntoNetwork(network, what, accepted) : 0;
        pending.deliver(Integer.MAX_VALUE,
                amount -> adjacent.fill(taken.copyWithAmount((int) amount), IFluidHandler.FluidAction.EXECUTE));
        if (!what.equals(actual)) pending.quarantineUnexpectedKey();
        return inserted;
    }

    private long insertIntoNetwork(MEStorage network, AEKey what, long limit) {
        return pending.deliver(limit, count -> network.insert(what, count, Actionable.MODULATE, source));
    }

    private void returnItems(IItemHandler adjacent, int slot, AEItemKey what) {
        pending.deliver(Integer.MAX_VALUE, count -> count
                - adjacent.insertItem(slot, what.toStack((int) count), false).getCount());
    }
}
