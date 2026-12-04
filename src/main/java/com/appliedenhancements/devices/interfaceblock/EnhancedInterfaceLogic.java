package com.appliedenhancements.devices.interfaceblock;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.google.common.collect.ImmutableSet;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageHelper;
import appeng.core.definitions.AEItems;
import appeng.core.settings.TickRates;
import com.appliedenhancements.devices.TransferTicker;
import com.appliedenhancements.devices.bus.InterfaceAutomation;
import appeng.helpers.InterfaceLogic;
import appeng.me.storage.DelegatingMEInventory;
import appeng.util.ConfigInventory;

public final class EnhancedInterfaceLogic extends InterfaceLogic {
    private final LongInterfaceInventory config;
    private final LongInterfaceInventory storage;
    private final MEStorage localInventory;
    final InterfaceAutomation automation;
    private long stockDue;
    private boolean usesLocalInventory;
    private @Nullable StockJob[] jobs;

    EnhancedInterfaceLogic(IManagedGridNode node, EnhancedInterfaceBlockEntity host, Item machine) {
        // The parent owns the AE settings, upgrades and interface request source, but not the stock slots or ticker.
        super(node, host, machine, 0);
        this.config = new LongInterfaceInventory(ConfigInventory.Mode.CONFIG_STACKS, null, this::configChanged);
        this.storage = new LongInterfaceInventory(ConfigInventory.Mode.STORAGE, this::allowInStorage,
                this::inventoryChanged);
        this.storage.setDescription(machine.getDescription());
        this.localInventory = new DelegatingMEInventory(storage) {
            @Override
            public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
                return getRequestInterfacePriority(source).isPresent() && isSameGrid(source)
                        ? 0 : super.insert(what, amount, mode, source);
            }

            @Override
            public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
                var priority = getRequestInterfacePriority(source);
                return priority.isPresent() && priority.getAsInt() <= getPriority() && isSameGrid(source)
                        ? 0 : super.extract(what, amount, mode, source);
            }
        };
        automation = new InterfaceAutomation(host, interfaceRequestSource, config.size());
        node.addService(IGridTickable.class, new StockTicker());
    }

    @Override
    public ConfigInventory getConfig() {
        // InterfaceLogic calls the inventory getters before the subclass constructor can initialize its slots.
        return config == null ? super.getConfig() : config;
    }

    @Override
    public ConfigInventory getStorage() {
        return storage == null ? super.getStorage() : storage;
    }

    @Override
    public @Nullable MEStorage getInventory() {
        if (usesLocalInventory) {
            return localInventory;
        }
        var grid = mainNode.getGrid();
        return grid == null ? null : grid.getStorageService().getInventory();
    }

    @Override
    public void gridChanged() {
        notifyNeighbors();
    }

    private void configChanged() {
        automation.clearChangedOutputs();
        inventoryChanged();
    }

    private void inventoryChanged() {
        stockDue = 0;
        host.saveChanges();
        boolean exposeLocal = !config.isEmpty() || !storage.isEmpty();
        if (exposeLocal != usesLocalInventory) {
            usesLocalInventory = exposeLocal;
            notifyNeighbors();
        }
        if (mainNode.isActive()) {
            mainNode.ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
        }
    }

    private boolean allowInStorage(int slot, AEKey what) {
        var request = config.getKey(slot);
        return request == null || matches(request, what, fuzzyMode());
    }

    private @Nullable FuzzyMode fuzzyMode() {
        return getUpgrades().isInstalled(AEItems.FUZZY_CARD) ? getConfigManager().getSetting(Settings.FUZZY_MODE) : null;
    }

    private static boolean matches(AEKey configured, AEKey actual, @Nullable FuzzyMode fuzzy) {
        return configured.equals(actual) || fuzzy != null && configured.fuzzyEquals(actual, fuzzy);
    }

    private class StockTicker implements TransferTicker {
        private int stockRate = Math.max(1, TickRates.Interface.getMin());
        private int next = stockRate;

        @Override
        public int nextInterval() { return next; }

        @Override
        public TickingRequest getTickingRequest(IGridNode node) {
            return new TickingRequest(1, Integer.MAX_VALUE, !usesLocalInventory && jobs == null && !automation.hasWork(), next);
        }

        @Override
        public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
            if (!mainNode.isActive()) {
                next = 1;
                return TickRateModulation.SLEEP;
            }

            long now = node.getLevel().getGameTime();
            boolean stockNeeded = usesLocalInventory || jobs != null;
            if (stockNeeded && now >= stockDue) {
                var result = stock(node);
                int min = TickRates.Interface.getMin();
                int max = TickRates.Interface.getMax();
                stockRate = switch (result) {
                    case URGENT -> min;
                    case SLOWER -> Math.min(max, stockRate + 2);
                    default -> max;
                };
                stockDue = now + stockRate;
            }
            int transferDelay = automation.tick(node.getLevel(), node.getGrid(), storage, (slot, what) -> {
                var key = config.getKey(slot);
                return key != null && matches(key, what, fuzzyMode());
            });
            if (!usesLocalInventory && !automation.hasWork()) {
                next = 1;
                return TickRateModulation.SLEEP;
            }
            long stockDelay = usesLocalInventory ? Math.max(1, stockDue - now) : Integer.MAX_VALUE;
            next = (int) Math.min(stockDelay, transferDelay);
            return TickRateModulation.SAME;
        }

        private TickRateModulation stock(IGridNode node) {
            long limit = LongInterfaceInventory.slotLimit();
            var grid = node.getGrid();
            var network = grid.getStorageService().getInventory();
            var fuzzy = fuzzyMode();
            boolean craftingCard = getUpgrades().isInstalled(AEItems.CRAFTING_CARD);
            boolean needsWork = false;
            boolean progressed = false;
            for (int slot = 0; slot < storage.size(); slot++) {
                var request = config.getStack(slot);
                var stored = storage.getStack(slot);
                long target = request == null ? 0 : Math.min(limit, request.amount());
                long current = GenericStack.getStackSizeOrZero(stored);
                boolean correctKey = stored == null || request != null && matches(request.what(), stored.what(), fuzzy);
                var desired = request == null ? null : correctKey && stored != null ? stored.what() : request.what();
                var job = jobs == null ? null : jobs[slot];
                if (job != null && (!craftingCard || !job.target.what().equals(desired)
                        || target < job.target.amount() || job.isFinished() || correctKey && current >= target)) {
                    cancelJob(slot);
                    job = null;
                }

                if (stored != null && (!correctKey || current > target)) {
                    needsWork = true;
                    long surplus = correctKey ? current - target : current;
                    long inserted = StorageHelper.poweredInsert(grid.getEnergyService(), network, stored.what(),
                            surplus, interfaceRequestSource);
                    if (inserted != 0) {
                        storage.extract(slot, stored.what(), inserted, Actionable.MODULATE);
                        progressed = true;
                    }
                } else if (desired != null && current < target) {
                    needsWork = true;
                    long missing = target - current;
                    if (job != null) {
                        progressed = submitCrafting(slot, job, grid) || progressed;
                    } else if (restock(grid, network, slot, desired, missing, limit, stored == null ? fuzzy : null)) {
                        progressed = true;
                    } else if (craftingCard) {
                        beginCrafting(slot, grid, desired, target, missing);
                    }
                }
            }

            // Stay at the longest interval while stocked so a live config reload can change the target.
            if (!usesLocalInventory) {
                return TickRateModulation.SLEEP;
            }
            return progressed ? TickRateModulation.URGENT : needsWork ? TickRateModulation.SLOWER : TickRateModulation.IDLE;
        }
    }

    private boolean restock(IGrid grid, MEStorage network, int slot, AEKey what, long missing, long limit,
            @Nullable FuzzyMode fuzzy) {
        if (pullIntoSlot(grid, network, slot, what, missing, limit)) {
            return true;
        }
        if (fuzzy != null) {
            for (var similar : grid.getStorageService().getCachedInventory().findFuzzy(what, fuzzy)) {
                var key = similar.getKey();
                if (!what.equals(key) && pullIntoSlot(grid, network, slot, key, missing, limit)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean pullIntoSlot(IGrid grid, MEStorage network, int slot, AEKey what, long amount, long limit) {
        long fits = storage.insert(slot, what, amount, Actionable.SIMULATE, limit);
        if (fits == 0) {
            return false;
        }
        long pulled = StorageHelper.poweredExtraction(grid.getEnergyService(), network, what, fits, interfaceRequestSource);
        if (pulled == 0) {
            return false;
        }
        if (storage.insert(slot, what, pulled, Actionable.MODULATE, limit) != pulled) {
            throw new IllegalStateException("Enhanced interface stock changed during a restock transfer");
        }
        return true;
    }

    private void beginCrafting(int slot, IGrid grid, AEKey what, long target, long missing) {
        var level = host.getBlockEntity().getLevel();
        if (level != null) {
            var calculation = grid.getCraftingService().beginCraftingCalculation(level, () -> actionSource, what,
                    missing, CalculationStrategy.CRAFT_LESS);
            setJob(slot, new StockJob(new GenericStack(what, target), calculation, null));
        }
    }

    private boolean submitCrafting(int slot, StockJob job, IGrid grid) {
        if (job.calculation == null || !job.calculation.isDone()) {
            return false;
        }
        try {
            var result = grid.getCraftingService().submitJob(job.calculation.get(), this, null, false, actionSource);
            if (result.successful()) {
                job.link = result.link();
                job.calculation = null;
                host.saveChanges();
                return true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | CancellationException ignored) {
            // A failed calculation leaves the slot available for network stocking on the next tick.
        }
        jobs[slot] = null;
        return false;
    }

    private void setJob(int slot, StockJob job) {
        if (jobs == null) {
            jobs = new StockJob[storage.size()];
        }
        jobs[slot] = job;
    }

    private void cancelJob(int slot) {
        var job = jobs[slot];
        jobs[slot] = null;
        if (job != null) {
            if (job.calculation != null) {
                job.calculation.cancel(true);
            }
            if (job.link != null) {
                job.link.cancel();
                host.saveChanges();
            }
        }
    }

    private int findJob(ICraftingLink link) {
        if (jobs != null) {
            for (int slot = 0; slot < jobs.length; slot++) {
                if (jobs[slot] != null && jobs[slot].link == link) {
                    return slot;
                }
            }
        }
        return -1;
    }

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        if (jobs == null) {
            return ImmutableSet.of();
        }
        var links = ImmutableSet.<ICraftingLink>builder();
        for (var job : jobs) {
            if (job != null && job.link != null && !job.isFinished()) {
                links.add(job.link);
            }
        }
        return links.build();
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        int slot = findJob(link);
        if (slot < 0 || amount <= 0 || !getUpgrades().isInstalled(AEItems.CRAFTING_CARD)) {
            return 0;
        }
        var request = config.getStack(slot);
        if (request == null || !matches(request.what(), what, fuzzyMode())) {
            return 0;
        }
        long remaining = Math.min(request.amount(), LongInterfaceInventory.slotLimit()) - storage.getAmount(slot);
        return remaining <= 0 ? 0 : storage.insert(slot, what, Math.min(amount, remaining), mode);
    }

    @Override
    public void jobStateChange(ICraftingLink link) {
        int slot = findJob(link);
        if (slot >= 0) {
            jobs[slot] = null;
            host.saveChanges();
        }
    }

    @Override
    public void writeToNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeToNBT(tag, registries);
        writeInventories(tag, registries);
        if (jobs != null) {
            var serialized = new CompoundTag();
            for (int slot = 0; slot < jobs.length; slot++) {
                var job = jobs[slot];
                if (job != null && job.link != null && !job.isFinished()) {
                    var jobTag = new CompoundTag();
                    job.link.writeToNBT(jobTag);
                    jobTag.put("target", GenericStack.writeTag(registries, job.target));
                    serialized.put(Integer.toString(slot), jobTag);
                }
            }
            if (!serialized.isEmpty()) {
                tag.put("stockingJobs", serialized);
            }
        }
    }

    @Override
    public void readFromNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.readFromNBT(tag, registries);
        readInventories(tag, registries);
        if (tag.get("stockingJobs") instanceof CompoundTag serialized) {
            for (int slot = 0; slot < storage.size(); slot++) {
                if (serialized.get(Integer.toString(slot)) instanceof CompoundTag jobTag) {
                    var target = GenericStack.readTag(registries, jobTag.getCompound("target"));
                    if (target != null) {
                        setJob(slot, new StockJob(target, null, StorageHelper.loadCraftingLink(jobTag, this)));
                    }
                }
            }
        }
    }

    void writeInventories(CompoundTag tag, HolderLookup.Provider registries) {
        automation.write(tag, registries);
        config.writeToChildTag(tag, "config", registries);
        storage.writeToChildTag(tag, "storage", registries);
    }

    void readInventories(CompoundTag tag, HolderLookup.Provider registries) {
        config.readFromChildTag(tag, "config", registries);
        storage.readFromChildTag(tag, "storage", registries);
        automation.read(tag, registries);
    }

    @Override
    public void clearContent() {
        super.clearContent();
        storage.clear();
        if (jobs != null) {
            for (int slot = 0; slot < jobs.length; slot++) {
                cancelJob(slot);
            }
            jobs = null;
        }
    }

    private static final class StockJob {
        final GenericStack target;
        @Nullable Future<ICraftingPlan> calculation;
        @Nullable ICraftingLink link;

        StockJob(GenericStack target, @Nullable Future<ICraftingPlan> calculation, @Nullable ICraftingLink link) {
            this.target = target;
            this.calculation = calculation;
            this.link = link;
        }

        boolean isFinished() {
            return link != null && (link.isDone() || link.isCanceled());
        }
    }
}
