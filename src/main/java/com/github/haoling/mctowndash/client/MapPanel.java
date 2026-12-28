package com.github.haoling.mctowndash.client;

import com.github.haoling.mctowndash.McTownDash;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.MapColor;

/** 真上から見た町。ドラッグで動かし、ホイールで拡大する。 */
final class MapPanel {
    private static final ResourceLocation TEXTURE = McTownDash.id("town_map");

    private DynamicTexture texture;
    private CompoundTag data = new CompoundTag();
    private int blocksW;
    private int blocksH;
    private int originX;
    private int originZ;

    private double centerX;
    private double centerZ;
    private double zoom;
    private boolean placed;

    private int x;
    private int y;
    private int w;
    private int h;

    private String overView;
    private String overKey;

    void bounds(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    void lookAt(int bx, int bz) {
        centerX = bx + 0.5;
        centerZ = bz + 0.5;
        zoom = 3;
        placed = true;
    }

    boolean more() {
        return data.getCompound("map").getBoolean("more");
    }

    void update(CompoundTag reply) {
        data = reply;
        CompoundTag map = reply.getCompound("map");
        byte[] colors = map.getByteArray("colors");
        byte[] states = map.getByteArray("states");
        int cw = map.getInt("w");
        int ch = map.getInt("h");
        if (cw <= 0 || ch <= 0 || colors.length != cw * ch * 256 || states.length != cw * ch) {
            return;
        }
        originX = map.getInt("x");
        originZ = map.getInt("z");
        if (texture == null || blocksW != cw * 16 || blocksH != ch * 16) {
            blocksW = cw * 16;
            blocksH = ch * 16;
            // 同じ名前で登録し直すと、前のものは TextureManager が片付ける。
            texture = new DynamicTexture(blocksW, blocksH, false);
            Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
        }
        NativeImage image = texture.getPixels();
        for (int bz = 0; bz < blocksH; bz++) {
            for (int bx = 0; bx < blocksW; bx++) {
                int state = states[(bz >> 4) * cw + (bx >> 4)];
                int color = MapColor.getColorFromPackedId(colors[bz * blocksW + bx] & 0xFF);
                boolean stripe = ((bx + bz) & 7) < 2;
                if (color == 0) {
                    color = stripe ? 0xFF4A4A4A : 0xFF2C2C2C;
                } else if (state != 2) {
                    color = stripe ? 0xFF3A3A3A : dark(color);
                }
                image.setPixelRGBA(bx, bz, color);
            }
        }
        texture.upload();
        if (!placed) {
            centerX = originX + blocksW / 2.0;
            centerZ = originZ + blocksH / 2.0;
            zoom = Mth.clamp(Math.min((double) w / blocksW, (double) h / blocksH), 0.5, 4);
            placed = true;
        }
    }

    private static int dark(int c) {
        return 0xFF000000 | (c >> 1 & 0x7F7F7F);
    }

    void close() {
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(TEXTURE);
            texture = null;
        }
    }

    private int sx(double wx) {
        return (int) Math.round(x + w / 2.0 + (wx - centerX) * zoom);
    }

    private int sz(double wz) {
        return (int) Math.round(y + h / 2.0 + (wz - centerZ) * zoom);
    }

    void render(GuiGraphics g, int mx, int my, Row.Hover hover) {
        overView = null;
        g.fill(x, y, x + w, y + h, 0xFF1C1C1C);
        if (texture == null) {
            return;
        }
        boolean inside = contains(mx, my);
        g.enableScissor(x, y, x + w, y + h);
        int left = sx(originX);
        int top = sz(originZ);
        g.blit(
                TEXTURE,
                left,
                top,
                sx(originX + blocksW) - left,
                sz(originZ + blocksH) - top,
                0,
                0,
                blocksW,
                blocksH,
                blocksW,
                blocksH);

        for (Tag tag : data.getList("buildings", Tag.TAG_COMPOUND)) {
            CompoundTag b = (CompoundTag) tag;
            int[] box = b.getIntArray("box");
            if (box.length != 4) {
                continue;
            }
            int x0 = sx(box[0]);
            int z0 = sz(box[1]);
            int x1 = Math.max(x0 + 4, sx(box[2] + 1));
            int z1 = Math.max(z0 + 4, sz(box[3] + 1));
            int color = Icon.color(b.getString("status"));
            g.fill(x0, z0, x1, z1, color & 0x00FFFFFF | 0x38000000);
            g.renderOutline(x0, z0, x1 - x0, z1 - z0, color);
            if (x1 - x0 >= 14 && z1 - z0 >= 14) {
                Icon.block(b.getString("block")).draw(g, (x0 + x1) / 2 - 6, (z0 + z1) / 2 - 6, 12);
            }
            if (inside && mx >= x0 && mx < x1 && my >= z0 && my < z1) {
                overView = "building";
                overKey = b.getString("key");
                hover.lines =
                        List.of(
                                Ui.name(b),
                                Ui.t("status." + b.getString("status"))
                                        .withStyle(s -> s.withColor(color & 0xFFFFFF)));
            }
        }

        // 立体の品物より手前に出す。
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        List<Component> people = new ArrayList<>();
        for (Tag tag : data.getList("citizens", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) tag;
            int[] pos = c.getIntArray("pos");
            int px = sx(pos[0] + 0.5);
            int pz = sz(pos[2] + 0.5);
            boolean bad = c.contains("problem");
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFF000000);
            g.fill(px - 1, pz - 1, px + 2, pz + 2, bad ? 0xFFFF5040 : 0xFFFFFFFF);
            if (inside && Math.abs(mx - px) <= 3 && Math.abs(my - pz) <= 3) {
                overView = "citizen";
                overKey = c.getString("key");
                people.add(
                        Component.literal(c.getString("name") + "  ")
                                .append(Ui.t("activity." + c.getString("activity"))));
            }
        }
        if (!people.isEmpty()) {
            hover.lines = people;
        }
        var player = Minecraft.getInstance().player;
        if (player != null && player.level().dimension().location().toString().equals(data.getString("dim"))) {
            int px = sx(player.getX());
            int pz = sz(player.getZ());
            g.fill(px - 3, pz - 3, px + 4, pz + 4, 0xFF000000);
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFF40C8FF);
        }
        g.pose().popPose();
        g.disableScissor();
    }

    boolean contains(double mx, double my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    void drag(double dx, double dy) {
        if (zoom > 0) {
            centerX -= dx / zoom;
            centerZ -= dy / zoom;
        }
    }

    void scroll(double mx, double my, double amount) {
        if (zoom <= 0) {
            return;
        }
        // マウスの下の場所を動かさずに拡大する。
        double wx = centerX + (mx - x - w / 2.0) / zoom;
        double wz = centerZ + (my - y - h / 2.0) / zoom;
        zoom = Mth.clamp(zoom * Math.pow(1.25, amount), 0.25, 16);
        centerX = wx - (mx - x - w / 2.0) / zoom;
        centerZ = wz - (my - y - h / 2.0) / zoom;
    }

    String overView() {
        return overView;
    }

    String overKey() {
        return overKey;
    }
}
