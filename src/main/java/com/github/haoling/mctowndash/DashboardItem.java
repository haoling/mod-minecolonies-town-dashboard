package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.tileentities.AbstractTileEntityColonyBuilding;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/** 町の端末。空中なら町全体、施設のブロックならその施設の画面を開く。 */
public final class DashboardItem extends Item {
    public DashboardItem(Properties properties) {
        super(properties);
    }

    /** ブロック側の処理（施設の画面を開く）より先に呼ばれる。 */
    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        Level level = ctx.getLevel();
        if (!(level.getBlockEntity(ctx.getClickedPos()) instanceof AbstractTileEntityColonyBuilding)) {
            return InteractionResult.PASS;
        }
        if (ctx.getPlayer() instanceof ServerPlayer player) {
            IBuilding building = IColonyManager.getInstance().getBuilding(level, ctx.getClickedPos());
            if (building == null) {
                player.displayClientMessage(Component.translatable("mctowndash.msg.no_building"), true);
            } else {
                Net.open(player, building.getColony(), "building", String.valueOf(building.getID().asLong()));
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer sp) {
            Net.open(sp, Snapshots.findColony(sp), "overview", "");
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        for (int i = 1; i <= 3; i++) {
            lines.add(Component.translatable("item.mctowndash.dashboard.tip" + i).withStyle(ChatFormatting.GRAY));
        }
    }
}
