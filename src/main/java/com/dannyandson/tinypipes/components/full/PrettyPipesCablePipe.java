package com.dannyandson.tinypipes.components.full;

import com.dannyandson.tinypipes.TinyPipes;
import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.blocks.PipeConnectionState;
import com.dannyandson.tinypipes.setup.PrettyPipesIntegration;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Rotation;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * A Pretty Pipes cable in the center slot: carries Pretty Pipes items through the block between real PP
 * pipes and other PP cables. Sides connect automatically and can be disabled with the wrench or GUI. Holds
 * <b>no PP types</b>; all PP calls live in {@link PrettyPipesIntegration}, loaded only
 * when {@link TinyPipes#PP_LOADED}.
 */
public class PrettyPipesCablePipe extends AbstractCenterCablePipe {

    /** Tint for the frame geometry, matching Pretty Pipes' pipe gray. */
    public static final int CABLE_COLOR = 0xFF605E5A;

    /** Frame bounds (block-local 0..1); the same size as the RS cable so the cluster stays clickable. */
    public static final float CORE_MIN = 0.45f, CORE_MAX = 0.55f;

    /** Thickness of a frame bar. */
    public static final float BAR = 0.025f;

    /** Center frame cube when the cable is alone in its block: same size as other pipes' center cube. */
    public static final float CUBE_MIN = 0.4f, CUBE_MAX = 0.6f, CUBE_BAR = 0.0375f;

    /** In a bundle, unconnected sides show a stub from this depth (from the face) to the center cube. */
    public static final float STUB_DEPTH = 0.265625f;

    /** Connector plate drawn where the cable meets a real PP pipe: outer bounds match a PP pipe arm. */
    public static final float PLATE_MIN = 0.3125f, PLATE_MAX = 0.6875f, PLATE_BAR = 0.0625f, PLATE_DEPTH = 0.0625f;

    /** Items in transit are drawn at this fraction of their Pretty Pipes size so they fit inside the frame. */
    public static final float ITEM_SCALE = 0.4f;

    /** Update-tag key carrying items in transit to the client on chunk load. */
    public static final String ITEMS_SYNC_KEY = "ppItems";

    /** PP {@code IPipeConnectable} adapter, kept opaque so this class references no PP types. */
    @Nullable
    private Object ppConnectable = null;

    /**
     * Sides disabled by the player toward another Tiny Pipes PP cable (set on both cables together).
     * If toward a real PP pipe, the disabled state lives in that pipe's block state instead.
     */
    private final Set<Direction> blocked = EnumSet.noneOf(Direction.class);

    /** Connected sides whose neighbor is a real PP pipe (not another cable); the renderer draws a plate there. */
    private final Set<Direction> pipeSides = EnumSet.noneOf(Direction.class);

    @Override
    public float coreMin() {
        return CORE_MIN;
    }

    @Override
    public float coreMax() {
        return CORE_MAX;
    }

    @Override
    public float stubDepth() {
        return STUB_DEPTH;
    }


    @Override
    protected String connectionsNbtKey() {
        return "ppConnections";
    }

    @Override
    public int getColor() {
        return CABLE_COLOR;
    }

    /** Opaque accessor used by PrettyPipesIntegration. */
    @Nullable
    public Object getPpConnectable() {
        return ppConnectable;
    }

    /** Opaque setter used by PrettyPipesIntegration. */
    public void setPpConnectable(@Nullable Object connectable) {
        this.ppConnectable = connectable;
    }

    public boolean isBlocked(Direction direction) {
        return blocked.contains(direction);
    }

    /** Set or clear a player-disabled side. Returns true if it changed. */
    public boolean setBlocked(Direction direction, boolean value) {
        return value ? blocked.add(direction) : blocked.remove(direction);
    }

    public boolean facesPipe(Direction direction) {
        return pipeSides.contains(direction);
    }

    /** Set or clear a side that connects to a real PP pipe. Returns true if it changed. */
    public boolean setFacesPipe(Direction direction, boolean value) {
        return value ? pipeSides.add(direction) : pipeSides.remove(direction);
    }

    // Two states only: a connected side toggles to disabled, anything else toggles to enabled.
    @Override
    public PipeConnectionState getNextToggleState(Direction direction) {
        return isConnected(direction) ? PipeConnectionState.DISABLED : PipeConnectionState.ENABLED;
    }

    @Override
    public PipeConnectionState getPrevToggleState(Direction direction) {
        return getNextToggleState(direction);
    }

    // Wrench and GUI both end here; the server applies the change and the client waits for the sync.
    @Override
    public void setConnectionState(PipeBlockEntity pipeBlockEntity, Direction direction, PipeConnectionState state) {
        if (TinyPipes.PP_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            PrettyPipesIntegration.setSideEnabled(pipeBlockEntity, this, direction, state != PipeConnectionState.DISABLED);
        }
    }

    @Override
    public void appendOverlayInfo(List<Component> lines, PipeBlockEntity pipeBlockEntity, Direction side) {
        lines.add(Component.translatable("tinypipes.overlay.state", directionLabel(side),
                Component.translatable(isConnected(side) ? "tinypipes.overlay.state.connected" : "tinypipes.overlay.state.disabled")));
        if (TinyPipes.PP_LOADED && pipeBlockEntity.getLevel() != null)
            lines.add(Component.translatable("tinypipes.overlay.items_in_transit", PrettyPipesIntegration.countItemsInTransit(pipeBlockEntity)));
    }

    @Override
    public boolean onPlace(PipeBlockEntity pipeBlockEntity, ItemStack itemStack) {
        // Join the PP network and let neighboring PP pipes and cables connect to us.
        if (TinyPipes.PP_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            PrettyPipesIntegration.onPlace(pipeBlockEntity, this);
        }
        return super.onPlace(pipeBlockEntity, itemStack);
    }

    @Override
    public void onRemove(PipeBlockEntity pipeBlockEntity) {
        // Already out of the pipe map, so the capability is gone; leave the PP network and drop items in transit.
        if (TinyPipes.PP_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            PrettyPipesIntegration.onRemoved(pipeBlockEntity.getLevel(), pipeBlockEntity.getBlockPos(), pipeBlockEntity.getBlockState());
        }
    }

    @Override
    public void onLoad(PipeBlockEntity pipeBlockEntity) {
        // The PP network and items in transit are saved by PP, so nothing to rejoin. Do NOT scan neighbors
        // here (hangs world load); the settle window re-checks connections once chunks are FULL.
        if (pipeBlockEntity.getLevel() != null && !pipeBlockEntity.getLevel().isClientSide)
            beginLoadSettle();
    }

    // onUnload is deliberately a no-op: it also fires on chunk unload, which must not leave the PP network.

    @Override
    public boolean neighborChanged(PipeBlockEntity pipeBlockEntity, @Nullable Direction updateDirection) {
        boolean change = super.neighborChanged(pipeBlockEntity, updateDirection);
        if (TinyPipes.PP_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            PrettyPipesIntegration.refreshConnections(pipeBlockEntity, this, false);
        }
        return change;
    }

    @Override
    public boolean tick(PipeBlockEntity pipeBlockEntity) {
        boolean change = super.tick(pipeBlockEntity);
        if (TinyPipes.PP_LOADED) {
            if (tickLoadSettle())
                PrettyPipesIntegration.refreshConnections(pipeBlockEntity, this, false);
            PrettyPipesIntegration.tickItems(pipeBlockEntity);
        }
        return change;
    }

    @Override
    public void clientTick(PipeBlockEntity pipeBlockEntity) {
        // Items in transit are simulated on both sides; without this they freeze or jump on the client.
        if (TinyPipes.PP_LOADED)
            PrettyPipesIntegration.tickItems(pipeBlockEntity);
    }

    @Override
    public void rotate(Rotation rotation) {
        super.rotate(rotation);
        if (rotation == Rotation.NONE) return;
        rotateSet(blocked, rotation);
        rotateSet(pipeSides, rotation);
    }

    private static void rotateSet(Set<Direction> set, Rotation rotation) {
        if (set.isEmpty()) return;
        Set<Direction> rotated = EnumSet.noneOf(Direction.class);
        for (Direction direction : set)
            rotated.add(rotation.rotate(direction));
        set.clear();
        set.addAll(rotated);
    }

    @Override
    public CompoundTag writeNBT() {
        CompoundTag nbt = super.writeNBT();
        if (!blocked.isEmpty()) {
            CompoundTag tag = new CompoundTag();
            for (Direction direction : blocked)
                tag.putBoolean(direction.name(), true);
            nbt.put("ppBlocked", tag);
        }
        if (!pipeSides.isEmpty()) {
            CompoundTag tag = new CompoundTag();
            for (Direction direction : pipeSides)
                tag.putBoolean(direction.name(), true);
            nbt.put("ppPipeSides", tag);
        }
        return nbt;
    }

    @Override
    public void readNBT(CompoundTag compoundTag) {
        super.readNBT(compoundTag);
        readSet(compoundTag, "ppBlocked", blocked);
        readSet(compoundTag, "ppPipeSides", pipeSides);
    }

    private static void readSet(CompoundTag compoundTag, String key, Set<Direction> set) {
        set.clear();
        if (!compoundTag.contains(key)) return;
        for (String name : compoundTag.getCompound(key).getAllKeys()) {
            try {
                set.add(Direction.valueOf(name));
            } catch (IllegalArgumentException ignored) {
                // unknown direction key; skip
            }
        }
    }
}
