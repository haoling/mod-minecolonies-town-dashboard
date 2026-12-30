package com.github.haoling.mctowndash.client;

import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;

/** 品物か、MineColonies の絵。 */
interface Icon {
    void draw(GuiGraphics g, int x, int y, int size);

    static Icon item(ItemStack stack) {
        return (g, x, y, size) -> {
            g.pose().pushPose();
            g.pose().translate(x, y, 0);
            g.pose().scale(size / 16f, size / 16f, 1);
            g.renderItem(stack, 0, 0);
            g.pose().popPose();
        };
    }

    /** 候補がいくつもあるときは、順に見せる。Shift を押している間は止める。 */
    static ItemStack cycle(List<ItemStack> stacks) {
        if (!Screen.hasShiftDown()) {
            Cycle.step = Util.getMillis() / 1500;
        }
        return stacks.isEmpty() ? ItemStack.EMPTY : stacks.get((int) (Cycle.step % stacks.size()));
    }

    final class Cycle {
        private static long step;

        private Cycle() {}
    }

    static Icon item(ItemLike item) {
        return item(new ItemStack(item));
    }

    static Icon block(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        return item(rl == null ? Items.BARRIER : BuiltInRegistries.BLOCK.get(rl));
    }

    static Icon colony(String file) {
        return texture("textures/icons/" + file + ".png");
    }

    private static Icon texture(String path) {
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath("minecolonies", path);
        // 絵の元の大きさに関係なく、全体を枠に収める。
        return (g, x, y, size) -> g.blit(rl, x, y, size, size, 0, 0, 16, 16, 16, 16);
    }

    /** 施設の状態、住民の様子、困りごと、ログの種類に共通の絵。 */
    static Icon of(String name) {
        return switch (name) {
            case "hungry", "eat", "meal" -> colony("hungry");
            case "sick" -> colony("sick_icon");
            case "stuck", "alert" -> colony("blocking");
            case "sleep" -> colony("bed_icon");
            case "mourn" -> colony("mourning");
            case "flee" -> colony("raid_icon");
            case "work", "ok" -> colony("working");
            case "unloaded", "absent" -> item(Items.BARRIER);
            case "frozen" -> item(Items.ICE);
            case "no_worker" -> item(Items.PLAYER_HEAD);
            case "waiting", "request" -> item(Items.CHEST);
            case "unbuilt" -> item(Items.SCAFFOLDING);
            case "queued" -> item(Items.CLOCK);
            case "building" -> item(Items.IRON_AXE);
            case "idle" -> colony("leisure");
            case "life" -> item(Items.CAKE);
            case "happy" -> texture("textures/gui/happy_icon.png");
            case "unhappy" -> texture("textures/gui/unhappy_icon.png");
            default -> colony("information");
        };
    }

    static int color(String name) {
        return switch (name) {
            case "ok", "work", "meal", "happy" -> 0xFF7FE07F;
            case "stuck", "hungry", "sick", "alert", "flee", "player", "unhappy" -> 0xFFFF7B6B;
            case "waiting", "no_worker", "queued", "building", "retrying", "blocked", "request" -> 0xFFFFD04A;
            case "unloaded", "frozen", "absent" -> 0xFFC79BFF;
            default -> 0xFFC8D4DC;
        };
    }
}
