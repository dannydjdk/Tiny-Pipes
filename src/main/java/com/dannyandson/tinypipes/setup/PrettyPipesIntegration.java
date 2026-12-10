package com.dannyandson.tinypipes.setup;

import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.components.full.AbstractCenterCablePipe;
import com.dannyandson.tinypipes.components.full.PrettyPipesCablePipe;
import com.mojang.blaze3d.vertex.PoseStack;
import de.ellpeck.prettypipes.Utility;
import de.ellpeck.prettypipes.network.PipeItem;
import de.ellpeck.prettypipes.network.PipeNetwork;
import de.ellpeck.prettypipes.pipe.ConnectionType;
import de.ellpeck.prettypipes.pipe.IPipeConnectable;
import de.ellpeck.prettypipes.pipe.IPipeItem;
import de.ellpeck.prettypipes.pipe.PipeBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * All Pretty Pipes API interaction contained here so it is only class-loaded when PP (with the API) is present;
 * calls are guarded by {@code TinyPipes.PP_LOADED}.
 * The cable is a transit-only segment: PP finds it through {@code pipeConnectableCapability}, which we answer
 * for the shared pipe BE only while a PP cable is present, on every side and on both client and server.
 */
public final class PrettyPipesIntegration {

    private PrettyPipesIntegration() {
    }

    /** Registers the PP connectable capability for the shared pipe BE; added to the mod bus only when PP is loaded. */
    public static void registerCapabilities(final RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(
                de.ellpeck.prettypipes.Registry.pipeConnectableCapability,
                Registration.PIPE_BLOCK_ENTITY.get(),
                (pipeBlockEntity, side) -> {
                    if (pipeBlockEntity.getPipe(AbstractCenterCablePipe.SLOT) instanceof PrettyPipesCablePipe cable)
                        return getConnectable(cable);
                    return null;
                }
        );
    }

    // One adapter per cable, created lazily; PP looks the capability up constantly while routing.
    private static CableConnectable getConnectable(PrettyPipesCablePipe cable) {
        if (cable.getPpConnectable() instanceof CableConnectable existing)
            return existing;
        CableConnectable connectable = new CableConnectable(cable);
        cable.setPpConnectable(connectable);
        return connectable;
    }

    /** The cable as PP sees it: carries items through each connected side and is never an endpoint. */
    private static final class CableConnectable implements IPipeConnectable {

        private final PrettyPipesCablePipe cable;

        private CableConnectable(PrettyPipesCablePipe cable) {
            this.cable = cable;
        }

        // Answer whether we're willing to connect, not whether we already do; otherwise a PP pipe and this
        // cable would each wait for the other. The side facing the asking pipe is direction's opposite.
        @Override
        public ConnectionType getConnectionType(BlockPos pipePos, Direction direction) {
            return cable.isBlocked(direction.getOpposite()) ? ConnectionType.BLOCKED : ConnectionType.CONNECTED;
        }

        @Override
        public boolean isConnected(Direction direction) {
            return cable.isConnected(direction);
        }
    }

    /** Cable added to a block: expose the capability, join the network, and let neighbors connect. */
    public static void onPlace(final PipeBlockEntity be, final PrettyPipesCablePipe cable) {
        Level level = be.getLevel();
        if (level == null || level.isClientSide) return;
        level.invalidateCapabilities(be.getBlockPos());
        refreshConnections(be, cable, true);
        // PP pipes recompute their connections in neighborChanged, so a plain neighbor update is enough.
        level.updateNeighborsAt(be.getBlockPos(), be.getBlockState().getBlock());
    }

    /**
     * Cable gone from {@code pos}: leave the network and drop items in transit. Call only after the block
     * stops providing the capability (cable out of the pipe map, or block entity removed).
     */
    public static void onRemoved(final Level level, final BlockPos pos) {
        if (level.isClientSide) return;
        level.invalidateCapabilities(pos);
        PipeNetwork.get(level).onPipeConnectableRemoved(pos);
    }

    /**
     * Recompute which sides connect, sync on change, and notify the PP network when connections changed
     * (or always, with {@code forceNotify}). Unloaded neighbors keep their previous state. Server-side only.
     */
    public static void refreshConnections(final PipeBlockEntity be, final PrettyPipesCablePipe cable, boolean forceNotify) {
        Level level = be.getLevel();
        if (level == null || level.isClientSide) return;
        BlockPos pos = be.getBlockPos();
        Map<Direction, Boolean> result = new EnumMap<>(Direction.class);
        Set<Direction> newlyConnected = EnumSet.noneOf(Direction.class);
        boolean sideStateChanged = false;
        for (Direction direction : Direction.values()) {
            BlockPos neighborPos = pos.relative(direction);
            // Never look into unloaded chunks: that force-loads them and can hang world load.
            if (!level.isLoaded(neighborPos)) {
                result.put(direction, cable.isConnected(direction));
                continue;
            }
            boolean facesPipe = false;
            IPipeConnectable neighbor = level.getCapability(
                    de.ellpeck.prettypipes.Registry.pipeConnectableCapability, neighborPos, direction.getOpposite());
            boolean connected;
            if (neighbor instanceof CableConnectable other) {
                // Another PP cable: decide from willingness on both ends, since neither connects first.
                connected = !cable.isBlocked(direction) && !other.cable.isBlocked(direction.getOpposite());
                if (connected && !cable.isConnected(direction))
                    newlyConnected.add(direction);
            } else {
                // Gone, a PP pipe (its own state holds any block), or an endpoint (never connects back).
                // Our disabled flag only applies between cables, so forget it here.
                if (cable.setBlocked(direction, false)) sideStateChanged = true;
                connected = neighbor != null && neighbor.isConnected(direction.getOpposite());
                if (connected && !cable.isConnected(direction)) newlyConnected.add(direction);
                facesPipe = connected;
            }
            // Render-only: which connected sides meet a real PP pipe and get a connector plate.
            if (cable.setFacesPipe(direction, facesPipe)) sideStateChanged = true;
            result.put(direction, connected);
        }
        boolean changed = cable.setConnections(result);
        if (changed || sideStateChanged) {
            be.markRenderDirty();
            be.sync();
        }
        if (changed || forceNotify) {
            PipeNetwork network = PipeNetwork.get(level);
            network.onPipeConnectableStateChanged(pos);
            // A neighbor that connected to us before we connected back was made a node; let it re-check.
            for (Direction direction : newlyConnected) {
                BlockPos neighborPos = pos.relative(direction);
                network.onPipeConnectableStateChanged(neighborPos);
            }
        }
    }

    /**
     * Wrench or GUI: enable or disable one side. Mirrors PP's wrench by changing both ends — the neighbor
     * cable's flag or the PP pipe's block state — so either end can undo it. Server-side only.
     */
    public static void setSideEnabled(final PipeBlockEntity be, final PrettyPipesCablePipe cable, Direction direction, boolean enable) {
        Level level = be.getLevel();
        if (level == null || level.isClientSide) return;
        BlockPos neighborPos = be.getBlockPos().relative(direction);
        if (!level.isLoaded(neighborPos)) return;
        IPipeConnectable neighbor = level.getCapability(
                de.ellpeck.prettypipes.Registry.pipeConnectableCapability, neighborPos, direction.getOpposite());
        if (neighbor instanceof CableConnectable other) {
            cable.setBlocked(direction, !enable);
            other.cable.setBlocked(direction.getOpposite(), !enable);
            refreshConnections(be, cable, false);
            // Flags may change without any connection change (e.g. re-enabling one end), so save them anyway.
            be.sync();
            if (level.getBlockEntity(neighborPos) instanceof PipeBlockEntity neighborBE) {
                refreshConnections(neighborBE, other.cable, false);
                neighborBE.sync();
            }
            return;
        }
        BlockState neighborState = level.getBlockState(neighborPos);
        if (neighborState.getBlock() instanceof PipeBlock) {
            var property = PipeBlock.DIRECTIONS.get(direction.getOpposite());
            ConnectionType current = neighborState.getValue(property);
            ConnectionType target = enable ? ConnectionType.CONNECTED : ConnectionType.BLOCKED;
            if (enable ? current == ConnectionType.BLOCKED : current == ConnectionType.CONNECTED) {
                // Same as PP's WrenchItem does to the far pipe; the block update re-runs our refreshConnections.
                neighborState = neighborState.setValue(property, target);
                level.setBlockAndUpdate(neighborPos, neighborState);
                PipeBlock.onStateChanged(level, neighborPos, neighborState);
                return;
            }
        }
        refreshConnections(be, cable, false);
    }

    /** Moves items in transit through the cable; call once per tick on both sides. */
    public static void tickItems(final PipeBlockEntity be) {
        Level level = be.getLevel();
        if (level != null)
            PipeNetwork.get(level).tickItemsInPipe(be.getBlockPos());
    }

    public static int countItemsInTransit(final PipeBlockEntity be) {
        return PipeNetwork.get(Objects.requireNonNull(be.getLevel())).getItemsInPipe(be.getBlockPos()).size();
    }

    /** Adds the items in transit to the chunk-load update tag (not to regular block updates). Server-side. */
    public static void writeItemsInTransit(final PipeBlockEntity be, final CompoundTag nbt, final HolderLookup.Provider registries) {
        Level level = be.getLevel();
        if (level == null) return;
        List<IPipeItem> items = PipeNetwork.get(level).getItemsInPipe(be.getBlockPos());
        nbt.put(PrettyPipesCablePipe.ITEMS_SYNC_KEY, Utility.serializeAll(items, i -> i.serializeNBT(registries)));
    }

    /** Replaces the client's items in transit from a chunk-load update tag. Client-side. */
    public static void readItemsInTransit(final PipeBlockEntity be, final CompoundTag nbt, final HolderLookup.Provider registries) {
        Level level = be.getLevel();
        if (level == null) return;
        List<IPipeItem> items = PipeNetwork.get(level).getItemsInPipe(be.getBlockPos());
        items.clear();
        for (IPipeItem item : Utility.deserializeAll(nbt.getList(PrettyPipesCablePipe.ITEMS_SYNC_KEY, Tag.TAG_COMPOUND), d -> IPipeItem.load(registries, d))) {
            // load returns null for unknown item types
            if (item != null)
                items.add(item);
        }
    }

    private static final Random RANDOM = new Random();

    /**
     * Draws the items in transit; call from the block entity renderer with its pose stack. Client-side.
     * Plain PP items are drawn here, scaled down to fit inside the cable frame; other item types (add-ons)
     * fall back to their own renderer at full size.
     */
    public static void renderItems(final PipeBlockEntity be, float partialTick, PoseStack poseStack, MultiBufferSource buffer, int light, int overlay) {
        Level level = be.getLevel();
        if (level == null) return;
        BlockPos pos = be.getBlockPos();
        List<IPipeItem> items = PipeNetwork.get(level).getItemsInPipe(pos);
        if (items.isEmpty()) return;
        poseStack.pushPose();
        poseStack.translate(-pos.getX(), -pos.getY(), -pos.getZ());
        for (IPipeItem item : items) {
            poseStack.pushPose();
            if (item.getClass() == PipeItem.class)
                renderScaledItem((PipeItem) item, level, poseStack, partialTick, light, overlay, buffer);
            else
                item.render(level, pos, poseStack, RANDOM, partialTick, light, overlay, buffer);
            poseStack.popPose();
        }
        poseStack.popPose();
    }

    // Mirrors PipeItem's own item rendering with an extra scale factor.
    private static void renderScaledItem(PipeItem item, Level level, PoseStack poseStack, float partialTick, int light, int overlay, MultiBufferSource buffer) {
        ItemStack stack = item.getContent();
        poseStack.translate(
                Mth.lerp(partialTick, item.lastX, item.x),
                Mth.lerp(partialTick, item.lastY, item.y),
                Mth.lerp(partialTick, item.lastZ, item.z));
        float scale = (stack.getItem() instanceof BlockItem ? 0.7F : 0.45F) * PrettyPipesCablePipe.ITEM_SCALE;
        poseStack.scale(scale, scale, scale);
        poseStack.translate(0, stack.getItem() instanceof BlockItem ? -0.2F : -0.1F, 0);

        RANDOM.setSeed(Item.getId(stack.getItem()) + stack.getDamageValue());
        int count = stack.getCount();
        int amount = count > 48 ? 5 : count > 32 ? 4 : count > 16 ? 3 : count > 1 ? 2 : 1;
        for (int i = 0; i < amount; i++) {
            poseStack.pushPose();
            if (amount > 1) {
                poseStack.translate(
                        (RANDOM.nextFloat() * 2.0F - 1.0F) * 0.25F * 0.5F,
                        (RANDOM.nextFloat() * 2.0F - 1.0F) * 0.25F * 0.5F,
                        (RANDOM.nextFloat() * 2.0F - 1.0F) * 0.25F * 0.5F);
            }
            Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.GROUND, light, overlay, poseStack, buffer, level, 0);
            poseStack.popPose();
        }
    }
}
