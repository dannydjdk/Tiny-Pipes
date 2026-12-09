package com.dannyandson.tinypipes.components.full;

import com.dannyandson.tinypipes.TinyPipes;
import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.blocks.PipeConnectionState;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A Refined Storage network cable that lives as a sub-pipe inside the shared {@link PipeBlockEntity},
 * using the center slot {@link #SLOT} (not a 2x2 quadrant) and rendered through the block's center
 * core; at most one center cable per block. Holds <b>no RS types</b> — the provider is an opaque {@link Object} and
 * all RS calls live in {@code RefinedStorageIntegration}, loaded only when {@link TinyPipes#RS_LOADED}.
 */
public class RefinedStorageCablePipe extends AbstractCenterCablePipe {

    /** Tint used for the center-core cable geometry (steel blue-gray). */
    public static final int CABLE_COLOR = 0xFF9DB2C4;

    /** Cable cross-section bounds (block-local 0..1), shared by renderer, shape and hit test. */
    public static final float CORE_MIN = 0.45f, CORE_MAX = 0.55f;

    /** In a bundle, unconnected sides show a stub from this depth (from the face) to the center cube. */
    public static final float STUB_DEPTH = 0.265625f;

    /**
     * RS {@code NetworkNodeContainerProvider}, kept opaque so this class references no RS types.
     * Created/consumed only via RefinedStorageIntegration; server-side only, never set on the client.
     */
    @Nullable
    private Object rsProvider = null;

    // Connections (see AbstractCenterCablePipe) are computed server-side by RefinedStorageIntegration and
    // read by the renderer for connection nubs — render state only, not the RS graph.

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
        return "rsConnections";
    }

    @Override
    public int getColor() {
        return CABLE_COLOR;
    }

    /** Opaque accessor used by RefinedStorageIntegration only. */
    @Nullable
    public Object getRsProvider() {
        return rsProvider;
    }

    /** Opaque setter used by RefinedStorageIntegration only. */
    public void setRsProvider(@Nullable Object provider) {
        this.rsProvider = provider;
    }

    // RS owns connections, so wrench toggles and GUI packets are no-ops.
    @Override
    public void setConnectionState(PipeBlockEntity pipeBlockEntity, Direction direction, PipeConnectionState state) { }

    // No per-side configuration for cables.
    @Override
    public void openGUI(PipeBlockEntity pipeBlockEntity, Player player) { }

    @Override
    public void appendOverlayInfo(List<Component> lines, PipeBlockEntity pipeBlockEntity, Direction side) {
        // RS cables track their own per-side connection set rather than the push/pull side state,
        // so the generic state line doesn't apply; the type name in the header is enough here.
    }

    @Override
    public boolean onPlace(PipeBlockEntity pipeBlockEntity, ItemStack itemStack) {
        // Join the RS network and refresh render connections when the cable is placed into a block.
        if (TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.onConnect(pipeBlockEntity, this);
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.refreshConnections(pipeBlockEntity, this);
            pipeBlockEntity.getLevel().invalidateCapabilities(pipeBlockEntity.getBlockPos());
            // Trigger a neighbor *shape* update now that our capability is live. Refined Storage's
            // CableBlock recomputes its visual connections in updateShape() (not neighborChanged), so a
            // shape update is what makes an already-placed RS cable re-scan and draw the connection.
            // Minecraft's own placement shape-update fires before onConnect, and adding the cable to an
            // existing pipe block changes no block state at all, so this explicit re-poke is required.
            pipeBlockEntity.getBlockState().updateNeighbourShapes(pipeBlockEntity.getLevel(),
                    pipeBlockEntity.getBlockPos(), net.minecraft.world.level.block.Block.UPDATE_ALL);
        }
        return super.onPlace(pipeBlockEntity, itemStack);
    }

    @Override
    public void onRemove(PipeBlockEntity pipeBlockEntity) {
        // Leave the RS network while the provider is still valid (before any block removal).
        if (TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.onDisconnect(pipeBlockEntity, this);
            pipeBlockEntity.getLevel().invalidateCapabilities(pipeBlockEntity.getBlockPos());
        }
    }

    @Override
    public void onLoad(PipeBlockEntity pipeBlockEntity) {
        // Join the RS network on load. Do NOT scan neighbors here: clearRemoved runs in chunk post-load,
        // where a neighbor lookup blocks on a not-yet-FULL chunk and hangs world load. The settle window
        // refreshes render connections once chunks are FULL.
        if (TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.onConnect(pipeBlockEntity, this);
            beginLoadSettle();
        }
    }

    @Override
    public void onUnload(PipeBlockEntity pipeBlockEntity) {
        // Leave the RS network when the block entity is removed or its chunk unloads.
        if (TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.onDisconnect(pipeBlockEntity, this);
        }
    }

    @Override
    public boolean neighborChanged(PipeBlockEntity pipeBlockEntity, @Nullable Direction updateDirection) {
        boolean change = super.neighborChanged(pipeBlockEntity, updateDirection);
        // Recompute which sides have an RS connection so the renderer can update. Guarded so the RS
        // integration class is never loaded when Refined Storage is absent.
        if (TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.refreshConnections(pipeBlockEntity, this);
        }
        return change;
    }

    @Override
    public boolean tick(PipeBlockEntity pipeBlockEntity) {
        boolean change = super.tick(pipeBlockEntity);
        // Re-evaluate render connections across the settle window; refreshConnections only syncs on
        // actual change, so repeats are cheap. Guarded so the RS class stays unloaded when RS is absent.
        if (tickLoadSettle()
                && TinyPipes.RS_LOADED
                && pipeBlockEntity.getLevel() != null
                && !pipeBlockEntity.getLevel().isClientSide) {
            com.dannyandson.tinypipes.setup.RefinedStorageIntegration.refreshConnections(pipeBlockEntity, this);
        }
        return change;
    }
}
