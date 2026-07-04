package com.dannyandson.tinypipes.components.full;

import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.caphandlers.PushWrapper;
import com.dannyandson.tinypipes.components.IFilterPipe;
import com.dannyandson.tinypipes.components.RenderHelper;
import com.dannyandson.tinypipes.gui.ItemFilterContainerMenu;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.Arrays;
import java.util.List;

public class ItemFilterPipe extends ItemPipe implements IFilterPipe {

    boolean changed = false;

    //saved fields
    private static final int filterSlots = 18;
    private String[] filters = new String[filterSlots];
    boolean blacklist = false;

    private static TextureAtlasSprite sprite = null;

    @Override
    public TextureAtlasSprite getSprite() {
        if (sprite == null)
            sprite = RenderHelper.getSprite(RenderHelper.ITEM_FILTER_PIPE_TEXTURE);
        return sprite;
    }


    @Override
    public boolean onPlace(PipeBlockEntity pipeBlockEntity, ItemStack stack) {
        if (stack != ItemStack.EMPTY && stack.has(net.minecraft.core.component.DataComponents.CUSTOM_DATA)) {
            CompoundTag itemNBT = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA).copyTag();
            String filterString = itemNBT.getStringOr("filters", "");
            filters = Arrays.copyOf(filterString.split("\n",filterSlots),filterSlots);
        }

        return super.onPlace(pipeBlockEntity, stack);
    }

    @Override
    protected void populatePushWrapper(PipeBlockEntity pipeBlockEntity, @org.jetbrains.annotations.Nullable Direction side, ItemStack itemStack, PushWrapper<ResourceHandler<ItemResource>> pushWrapper, int distance) {
        Identifier itemReg = BuiltInRegistries.ITEM.getKey(itemStack.getItem());
        boolean hasItem = itemReg != null && hasItem(itemReg.toString());
        if ((!blacklist && !hasItem) || (blacklist && hasItem)) {
            return;
        }
        super.populatePushWrapper(pipeBlockEntity, side, itemStack, pushWrapper, distance);
    }

    @Override
    public void appendOverlayInfo(List<Component> lines, PipeBlockEntity pipeBlockEntity, Direction side) {
        super.appendOverlayInfo(lines, pipeBlockEntity, side);
        lines.add(Component.translatable("tinypipes.overlay.filter_mode",
                Component.translatable(blacklist ? "tinypipes.blacklist" : "tinypipes.whitelist")));
        lines.add(Component.translatable("tinypipes.overlay.filter_count", filterCount()));
    }

    // Count of non-empty filter entries currently configured.
    private int filterCount() {
        int count = 0;
        for (String filter : filters)
            if (filter != null && !filter.isEmpty() && !filter.equals("null"))
                count++;
        return count;
    }

    public boolean hasItem(String itemRegistryName){
        for (String filter : filters) {
            if(filter!=null && filter.equals(itemRegistryName))
                return true;
        }
        return false;
    }

    public boolean getBlackList(){
        return blacklist;
    }

    public void serverSetBlacklist(boolean blacklist) {
        this.blacklist = blacklist;
        setChanged();
    }

    @Override
    public void openGUI(PipeBlockEntity pipeBlockEntity, Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(new ItemFilterContainerMenu.Provider(this));
        }
    }

    @Override
    public boolean tick(PipeBlockEntity pipeBlockEntity) {
        if (changed){
            pipeBlockEntity.sync();
            changed=false;
        }
        return super.tick(pipeBlockEntity);
    }

    @Override
    public CompoundTag writeNBT() {
        CompoundTag nbt = super.writeNBT();
        String filterString = "";
        for (String filter : filters){
            filterString = ((filterString.length()>0)?filterString+"\n":"") + filter;
        }
        nbt.putString("filters",filterString);
        nbt.putBoolean("blacklist",blacklist);

        return nbt;
    }

    @Override
    public void readNBT(CompoundTag compoundTag) {
        super.readNBT(compoundTag);
        String filterString = compoundTag.getStringOr("filters", "");
        filters = Arrays.copyOf(filterString.split("\n",filterSlots),filterSlots);
        blacklist = compoundTag.getBooleanOr("blacklist", false);
    }

    @Override
    public CompoundTag getItemTag() {
        boolean empty = true;
        CompoundTag nbt = new CompoundTag();
        String filterString = "";
        for (String filter : filters){
            filterString = ((filterString.length()>0)?filterString+"\n":"") + filter;
            if (filter!=null && !filter.equals("null") && filter.length()>0)
                empty=false;
        }
        if (empty)return null;

        nbt.putString("filters",filterString);
        return nbt;
    }

    //Container Implementation

    @Override
    public int getContainerSize() {
        return filterSlots;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public ItemStack getItem(int slot) {
        if (slot<filters.length && filters[slot]!=null && !filters[slot].equals("null") && !filters[slot].isEmpty()) {
            net.minecraft.resources.Identifier rl = net.minecraft.resources.Identifier.tryParse(filters[slot]);
            if (rl != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl))
                return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(rl));
            return ItemStack.EMPTY;
        }
        return ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int p_18943_) {
        return removeItemNoUpdate(slot);
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        if (slot<filters.length)
            filters[slot]="";
        setChanged();
        return ItemStack.EMPTY;
    }

    @Override
    public void setItem(int slot, ItemStack itemStack) {
        if (slot<filters.length && BuiltInRegistries.ITEM.getKey(itemStack.getItem())!=null) {
            String itemName = BuiltInRegistries.ITEM.getKey(itemStack.getItem()).toString();
            if(hasItem(itemName))
                return;
            filters[slot] = BuiltInRegistries.ITEM.getKey(itemStack.getItem()).toString();
        }
        setChanged();
    }

    @Override
    public void setChanged() {
        this.changed=true;
    }

    @Override
    public boolean stillValid(Player p_18946_) {
        return true;
    }

    @Override
    public void clearContent() {
        filters=new String[filterSlots];
        setChanged();
    }

    //End Container Implementation
}