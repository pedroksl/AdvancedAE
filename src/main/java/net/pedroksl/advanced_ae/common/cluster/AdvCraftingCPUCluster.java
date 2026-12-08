package net.pedroksl.advanced_ae.common.cluster;

import java.util.*;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.pedroksl.advanced_ae.common.entities.AdvCraftingBlockEntity;

import appeng.api.config.CpuSelectionMode;
import appeng.api.config.Settings;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.*;
import appeng.api.networking.events.GridCraftingCpuChange;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.GenericStack;
import appeng.api.util.IConfigManager;
import appeng.blockentity.crafting.CraftingMonitorBlockEntity;
import appeng.crafting.CraftingPlan;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.cluster.IAECluster;
import appeng.me.cluster.MBCalculator;
import appeng.me.helpers.MachineSource;

public class AdvCraftingCPUCluster implements IAECluster {

    private final BlockPos boundsMin;
    private final BlockPos boundsMax;

    private final HashMap<UUID, AdvCraftingCPU> activeCpus = new HashMap<>();
    // Copy of activeCpus.values() for the hot paths (every ME insert, every crafting tick), rebuilt only when the
    // map changes. Iterating it is safe even if a CPU is removed while we iterate.
    private static final AdvCraftingCPU[] NO_CPUS = new AdvCraftingCPU[0];
    private AdvCraftingCPU[] cpuSnapshot = NO_CPUS;
    private AdvCraftingCPU remainingStorageCpu;
    private final List<AdvCraftingBlockEntity> blockEntities = new ArrayList<>();
    private final List<CraftingMonitorBlockEntity> status = new ArrayList<>();
    private final IConfigManager configManager;
    private Component myName = null;
    private boolean isDestroyed = false;
    private long storage = 0;
    private long storageMultiplier = 0;
    private long remainingStorage = 0;
    private MachineSource machineSrc = null;
    private int accelerator = 0;
    private int acceleratorMultiplier = 0;

    public AdvCraftingCPUCluster(BlockPos boundsMin, BlockPos boundsMax) {
        this.boundsMin = boundsMin.immutable();
        this.boundsMax = boundsMax.immutable();

        this.configManager = IConfigManager.builder(this::markDirty)
                .registerSetting(Settings.CPU_SELECTION_MODE, CpuSelectionMode.ANY)
                .build();
    }

    @Override
    public boolean isDestroyed() {
        return this.isDestroyed;
    }

    @Override
    public BlockPos getBoundsMin() {
        return this.boundsMin;
    }

    @Override
    public BlockPos getBoundsMax() {
        return this.boundsMax;
    }

    @Override
    public void updateStatus(boolean b) {
        for (AdvCraftingBlockEntity r : this.blockEntities) {
            r.updateSubType(true);
        }
    }

    @Override
    public void destroy() {
        if (this.isDestroyed) {
            return;
        }
        this.isDestroyed = true;

        boolean ownsModification = !MBCalculator.isModificationInProgress();
        if (ownsModification) {
            MBCalculator.setModificationInProgress(this);
        }
        try {
            updateGridForChangedCpu(null);
        } finally {
            if (ownsModification) {
                MBCalculator.setModificationInProgress(null);
            }
        }
    }

    private void updateGridForChangedCpu(AdvCraftingCPUCluster cluster) {
        var posted = false;
        for (AdvCraftingBlockEntity r : this.blockEntities) {
            final IGridNode n = r.getActionableNode();
            if (n != null && !posted) {
                n.getGrid().postEvent(new GridCraftingCpuChange(n));
                posted = true;
            }

            r.updateStatus(cluster);
        }
    }

    @Override
    public Iterator<AdvCraftingBlockEntity> getBlockEntities() {
        return this.blockEntities.iterator();
    }

    public int numBlockEntities() {
        return this.blockEntities.size();
    }

    public List<ListCraftingInventory> getInventories() {
        List<ListCraftingInventory> list = new ArrayList<>();
        for (var cpu : this.activeCpus.values()) {
            list.add(cpu.getInventory());
        }
        return list;
    }

    void addBlockEntity(AdvCraftingBlockEntity te) {
        if (this.machineSrc == null || te.isCoreBlock()) {
            this.machineSrc = new MachineSource(te);
        }

        te.setCoreBlock(false);
        te.saveChanges();
        this.blockEntities.addFirst(te);

        //		if (te instanceof CraftingMonitorBlockEntity) {
        //			this.status.add((CraftingMonitorBlockEntity) te);
        //		}
        if (te.getStorageBytes() > 0) {
            this.storage += te.getStorageBytes();
            recalculateRemainingStorage();
        }
        if (te.getStorageMultiplier() > 0) {
            this.storageMultiplier += te.getStorageMultiplier();
            recalculateRemainingStorage();
        }
        if (te.getAcceleratorThreads() > 0) {
            if (te.getAcceleratorThreads() <= 16) {
                this.accelerator += te.getAcceleratorThreads();
            } else {
                throw new IllegalArgumentException("Co-processor threads may not exceed 16 per single unit block.");
            }
        }
        if (te.getAccelerationMultiplier() > 0) {
            this.acceleratorMultiplier += te.getAccelerationMultiplier();
        }
    }

    public void recalculateRemainingStorage() {
        var totalStorage = this.storage;
        if (this.storageMultiplier > 0) totalStorage *= this.storageMultiplier;

        long usedStorage = 0;
        for (var cpu : this.activeCpus.values()) {
            usedStorage += cpu.getAvailableStorage();
        }

        this.remainingStorage = totalStorage - usedStorage;
    }

    public void markDirty() {
        this.getCore().saveChanges();
    }

    public void updateOutput(GenericStack finalOutput) {
        var send = finalOutput;

        if (finalOutput != null && finalOutput.amount() <= 0) {
            send = null;
        }

        for (var t : this.status) {
            t.setJob(send);
        }
    }

    public IActionSource getSrc() {
        return Objects.requireNonNull(this.machineSrc);
    }

    private AdvCraftingBlockEntity getCore() {
        if (this.machineSrc == null) {
            return null;
        }
        return (AdvCraftingBlockEntity) this.machineSrc.machine().get();
    }

    @Nullable
    public IGrid getGrid() {
        IGridNode node = getNode();
        return node != null ? node.getGrid() : null;
    }

    public void cancelJobs() {
        for (var id : activeCpus.keySet()) {
            killCpu(id, false);
        }
    }

    public void cancelJob(UUID uniqueId) {
        var cpu = activeCpus.get(uniqueId);
        if (cpu != null) {
            killCpu(uniqueId);
        }
    }

    public ICraftingSubmitResult submitJob(
            IGrid grid, ICraftingPlan plan, IActionSource src, ICraftingRequester requestingMachine) {
        // Check that the node is active.
        if (!isActive()) return CraftingSubmitResult.CPU_OFFLINE;
        // Check bytes.
        if (getAvailableStorage() < plan.bytes()) return CraftingSubmitResult.CPU_TOO_SMALL;

        var uniqueId = UUID.randomUUID();
        var newCpu = new AdvCraftingCPU(this, uniqueId, plan.bytes());

        var submitResult = newCpu.craftingLogic.trySubmitJob(grid, plan, src, requestingMachine);
        if (submitResult.successful()) {
            this.activeCpus.put(uniqueId, newCpu);
            onCpusChanged();
            recalculateRemainingStorage();
            // No grid event here: the only listener is AE2's CraftingService, which then rebuilds every cluster
            // and walks every block of this multiblock. Requester links are added by trySubmitJob, and the mixin
            // notices the new CPU through its change tracking.
        }
        return submitResult;
    }

    private void killCpu(UUID id, boolean updateGrid) {
        var cpu = this.activeCpus.get(id);
        if (cpu == null) {
            return;
        }
        cpu.craftingLogic.cancel();
        cpu.craftingLogic.markForDeletion();
        recalculateRemainingStorage();
    }

    private void killCpu(UUID uniqueId) {
        killCpu(uniqueId, true);
    }

    protected void deactivate(UUID uniqueId) {
        if (this.activeCpus.remove(uniqueId) != null) {
            onCpusChanged();
        }
        recalculateRemainingStorage();
    }

    private void onCpusChanged() {
        this.cpuSnapshot = this.activeCpus.values().toArray(NO_CPUS);
    }

    /**
     * All CPUs of this cluster, including finished ones still emptying their inventory. Do not modify.
     */
    public AdvCraftingCPU[] getCpuSnapshot() {
        return this.cpuSnapshot;
    }

    private static boolean isListed(AdvCraftingCPU cpu) {
        return cpu.craftingLogic.hasJob() || cpu.craftingLogic.isMarkedForDeletion();
    }

    /**
     * Marks CPUs whose job finished for removal. Called once per tick by the crafting service, instead of as a
     * side effect of every getActiveCPUs() call (which ran on every item inserted into the network).
     */
    public void reapFinishedCpus() {
        for (var cpu : this.cpuSnapshot) {
            if (!isListed(cpu) && cpu.uniqueId != null) {
                killCpu(cpu.uniqueId);
            }
        }
    }

    public List<AdvCraftingCPU> getActiveCPUs() {
        var list = new ArrayList<AdvCraftingCPU>(this.cpuSnapshot.length);
        for (var cpu : this.cpuSnapshot) {
            if (isListed(cpu)) {
                list.add(cpu);
            }
        }
        return list;
    }

    public AdvCraftingCPU getRemainingCapacityCPU() {
        if (this.remainingStorageCpu == null
                || this.remainingStorageCpu.getAvailableStorage() != this.remainingStorage) {
            this.remainingStorageCpu = new AdvCraftingCPU(this, this.remainingStorage);
        }
        return this.remainingStorageCpu;
    }

    @Nullable
    public CraftingJobStatus getJobStatus(UUID uniqueId) {
        var cpu = activeCpus.get(uniqueId);
        if (cpu != null) {
            return cpu.getJobStatus();
        }
        return null;
    }

    public long getAvailableStorage() {
        return this.remainingStorage;
    }

    public int getCoProcessors() {
        var coprocessors = this.accelerator;
        if (this.acceleratorMultiplier > 0) coprocessors *= this.acceleratorMultiplier;
        return coprocessors;
    }

    public Component getName() {
        return this.myName;
    }

    @Nullable
    public IGridNode getNode() {
        AdvCraftingBlockEntity core = getCore();
        return core != null ? core.getActionableNode() : null;
    }

    public boolean isActive() {
        IGridNode node = getNode();
        return node != null && node.isActive();
    }

    public void writeToNBT(CompoundTag data, HolderLookup.Provider registries) {
        ListTag listCpus = new ListTag();
        for (var cpu : activeCpus.entrySet()) {
            if (cpu != null) {
                StringTag keyTag = StringTag.valueOf(cpu.getKey().toString());
                LongTag bytesTag = LongTag.valueOf(cpu.getValue().getAvailableStorage());
                CompoundTag cpuTag = new CompoundTag();
                cpu.getValue().writeToNBT(cpuTag, registries);
                CompoundTag pair = new CompoundTag();
                pair.put("key", keyTag);
                pair.put("bytes", bytesTag);
                pair.put("cpu", cpuTag);
                listCpus.add(pair);
            }
        }
        data.put("cpuList", listCpus);
        this.configManager.writeToNBT(data, registries);
    }

    void done() {
        final AdvCraftingBlockEntity core = this.getCore();

        core.setCoreBlock(true);

        if (core.getPreviousState() != null) {
            this.readFromNBT(core.getPreviousState(), core.getLevel().registryAccess());
            core.setPreviousState(null);
        }

        this.updateName();
    }

    public void readFromNBT(CompoundTag data, HolderLookup.Provider registries) {
        ListTag cpuList = (ListTag) data.get("cpuList");
        if (cpuList != null) {
            for (var x = 0; x < cpuList.size(); x++) {
                CompoundTag pair = cpuList.getCompound(x);

                // fix old cpus
                UUID id;
                long bytes;
                Tag keyTag = pair.get("key");
                if (keyTag != null && keyTag.getType() instanceof CompoundTag planTag) {
                    var plan = readCraftingPlanFromNBT(planTag, registries);
                    id = UUID.randomUUID();
                    bytes = plan.bytes();
                } else {
                    try {
                        id = UUID.fromString(pair.getString("key"));
                    } catch (IllegalArgumentException e) {
                        id = UUID.randomUUID();
                    }
                    bytes = pair.getLong("bytes");
                }

                var cpu = new AdvCraftingCPU(this, id, bytes);
                this.activeCpus.put(id, cpu);
                cpu.readFromNBT(pair.getCompound("cpu"), registries);
            }
        }
        onCpusChanged();
        this.configManager.readFromNBT(data, registries);
        recalculateRemainingStorage();
    }

    private CraftingPlan readCraftingPlanFromNBT(CompoundTag tag, HolderLookup.Provider registries) {
        GenericStack output = GenericStack.readTag(registries, tag.getCompound("output"));
        long bytes = tag.getLong("bytes");
        boolean simulation = tag.getBoolean("simulation");
        boolean multiplePaths = tag.getBoolean("multiplePaths");
        return new CraftingPlan(output, bytes, simulation, multiplePaths, null, null, null, null);
    }

    public void updateName() {
        this.myName = null;
        for (AdvCraftingBlockEntity te : this.blockEntities) {

            if (te.hasCustomName()) {
                if (this.myName != null) {
                    this.myName.copy().append(" ").append(te.getCustomName());
                } else {
                    this.myName = te.getCustomName().copy();
                }
            }
        }
    }

    public Level getLevel() {
        return this.getCore().getLevel();
    }

    public void breakCluster() {
        final AdvCraftingBlockEntity t = this.getCore();

        if (t != null) {
            t.breakCluster();
        }
    }

    public CpuSelectionMode getSelectionMode() {
        return this.configManager.getSetting(Settings.CPU_SELECTION_MODE);
    }

    public IConfigManager getConfigManager() {
        return configManager;
    }

    /**
     * Checks if this CPU cluster can be automatically selected for a crafting request by the given action source.
     */
    public boolean canBeAutoSelectedFor(IActionSource source) {
        return switch (getSelectionMode()) {
            case ANY -> true;
            case PLAYER_ONLY -> source.player().isPresent();
            case MACHINE_ONLY -> source.player().isEmpty();
        };
    }

    /**
     * Checks if this CPU cluster is preferred for crafting requests by the given action source.
     */
    public boolean isPreferredFor(IActionSource source) {
        return switch (getSelectionMode()) {
            case ANY -> false;
            case PLAYER_ONLY -> source.player().isPresent();
            case MACHINE_ONLY -> source.player().isEmpty();
        };
    }
}
