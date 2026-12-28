package com.github.haoling.mctowndash.client;

import com.github.haoling.mctowndash.McTownDash;
import com.github.haoling.mctowndash.Net;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;

@Mod(value = McTownDash.MOD_ID, dist = Dist.CLIENT)
public final class McTownDashClient {
    public McTownDashClient() {
        Net.clientHandler = McTownDashClient::receive;
    }

    private static void receive(Net.Reply reply) {
        Minecraft mc = Minecraft.getInstance();
        if (reply.open()) {
            mc.setScreen(new DashboardScreen(reply));
        } else if (mc.screen instanceof DashboardScreen screen) {
            screen.receive(reply);
        }
    }
}
