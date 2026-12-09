package com.dannyandson.tinypipes.components.full;

import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.blocks.PipeConnectionState;
import com.dannyandson.tinypipes.components.RenderHelper;
import com.dannyandson.tinypipes.setup.ClientSetup;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

/**
 * Base for another mod's network cable living in the shared center slot {@link #SLOT} of a
 * {@link PipeBlockEntity} (not a 2x2 quadrant); at most one center cable per block. Holds the per-side
 * connection map (computed server-side by the owning integration, persisted and synced), the cable's
 * shape and the post-load settle window. Subclasses supply the core size and their mod's lifecycle.
 */
public abstract class AbstractCenterCablePipe extends AbstractFullPipe {

    /** Sentinel slot id, distinct from the four quadrant slots (0-3). */
    public static final int SLOT = 4;

    /** Face-to-surface depth of the bundle center cube. */
    public static final float BUNDLE_CUBE_DEPTH = 0.3125f;

    /** Which sides currently connect. Render and shape state; integrations may also expose it to their mod. */
    private final Map<Direction, Boolean> connections = new EnumMap<>(Direction.class);

    /**
     * Post-load countdown during which connections are periodically re-evaluated: neighbors in adjacent
     * chunks may not exist when the cable first loads, so one check can miss them. Server-side; not persisted.
     */
    private int loadSettleTicks = 0;

    /** Lower bound of the cable cross-section (block-local 0..1), shared by renderer, shape and hit test. */
    public abstract float coreMin();

    /** Upper bound of the cable cross-section (block-local 0..1). */
    public abstract float coreMax();

    /** In a bundle, unconnected sides show a stub from this depth (from the face) to the center cube. */
    public abstract float stubDepth();

    /** NBT key for the connection map; kept per subclass so existing saves stay readable. */
    protected abstract String connectionsNbtKey();

    /** Begin the post-load re-evaluation window (~2 seconds). */
    public void beginLoadSettle() {
        this.loadSettleTicks = 40;
    }

    /** Advance the settle window; true on the ticks where connections should be re-evaluated. */
    protected boolean tickLoadSettle() {
        if (loadSettleTicks <= 0) return false;
        loadSettleTicks--;
        return loadSettleTicks % 10 == 0;
    }

    @Override
    public int slotPos() {
        return SLOT;
    }

    @Override
    public TextureAtlasSprite getSprite() {
        // Center bundle uses this when the cable is the only pipe; colored geometry is drawn by the renderer.
        return RenderHelper.getSprite(ClientSetup.PIPE_TEXTURE);
    }

    public boolean isConnected(Direction direction) {
        return Boolean.TRUE.equals(connections.get(direction));
    }

    // Side state mirrors the connection set.
    @Override
    public PipeConnectionState getPipeSideStatus(Direction direction) {
        return isConnected(direction) ? PipeConnectionState.ENABLED : PipeConnectionState.DISABLED;
    }

    @Override
    public void autoConnectOnPlace(PipeBlockEntity pipeBlockEntity) {
        // The owning integration decides connections; the Tiny Pipes per-side auto-connect does not apply.
    }

    /**
     * Replace the connection state. Returns true if anything changed (so callers can decide whether
     * to mark the render cache dirty / sync).
     */
    public boolean setConnections(Map<Direction, Boolean> newConnections) {
        boolean changed = false;
        for (Direction direction : Direction.values()) {
            boolean now = Boolean.TRUE.equals(newConnections.get(direction));
            if (isConnected(direction) != now) {
                changed = true;
            }
            connections.put(direction, now);
        }
        return changed;
    }

    /** Collision/outline shape matching the rendered cable: core, arms on connected sides, stubs elsewhere when bundled. */
    public VoxelShape getShape(boolean bundle) {
        double lo = coreMin() * 16, hi = coreMax() * 16;
        VoxelShape shape = Block.box(lo, lo, lo, hi, hi, hi);
        for (Direction d : Direction.values()) {
            if (isConnected(d))
                shape = Shapes.or(shape, armBox(d, 0, lo));
            else if (bundle)
                shape = Shapes.or(shape, armBox(d, stubDepth() * 16, BUNDLE_CUBE_DEPTH * 16));
        }
        return shape;
    }

    // Box on the cable axis toward d, spanning [from, to] pixels measured inward from that face.
    private VoxelShape armBox(Direction d, double from, double to) {
        double lo = coreMin() * 16, hi = coreMax() * 16;
        return switch (d) {
            case NORTH -> Block.box(lo, lo, from, hi, hi, to);
            case SOUTH -> Block.box(lo, lo, 16 - to, hi, hi, 16 - from);
            case WEST  -> Block.box(from, lo, lo, to, hi, hi);
            case EAST  -> Block.box(16 - to, lo, lo, 16 - from, hi, hi);
            case DOWN  -> Block.box(lo, from, lo, hi, to, hi);
            case UP    -> Block.box(lo, 16 - to, lo, hi, 16 - from, hi);
        };
    }

    @Override
    public void rotate(Rotation rotation) {
        super.rotate(rotation);
        rotateMap(connections, rotation);
    }

    @Override
    public CompoundTag writeNBT() {
        CompoundTag nbt = super.writeNBT();
        if (!connections.isEmpty()) {
            CompoundTag conn = new CompoundTag();
            for (Map.Entry<Direction, Boolean> entry : connections.entrySet()) {
                if (entry.getKey() != null) {
                    conn.putBoolean(entry.getKey().name(), Boolean.TRUE.equals(entry.getValue()));
                }
            }
            nbt.put(connectionsNbtKey(), conn);
        }
        return nbt;
    }

    @Override
    public void readNBT(CompoundTag compoundTag) {
        super.readNBT(compoundTag);
        connections.clear();
        if (compoundTag.contains(connectionsNbtKey())) {
            CompoundTag conn = compoundTag.getCompound(connectionsNbtKey());
            for (String key : conn.getAllKeys()) {
                try {
                    connections.put(Direction.valueOf(key), conn.getBoolean(key));
                } catch (IllegalArgumentException ignored) {
                    // unknown direction key; skip
                }
            }
        }
    }
}
