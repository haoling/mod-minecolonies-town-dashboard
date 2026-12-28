package com.github.haoling.mctowndash;

import com.minecolonies.api.entity.citizen.AbstractEntityCitizen;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(McTownDash.MOD_ID)
public final class McTownDash {
    public static final String MOD_ID = "mctowndash";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, MOD_ID);
    public static final DeferredHolder<Item, DashboardItem> DASHBOARD =
            ITEMS.register("dashboard", () -> new DashboardItem(new Item.Properties().stacksTo(1)));

    public McTownDash(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(Net::register);
        modBus.addListener(McTownDash::addToTab);
        NeoForge.EVENT_BUS.addListener(McTownDash::onEntityInteract);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> LogWatcher.tick(e.getServer()));
        NeoForge.EVENT_BUS.addListener(
                (ServerStoppedEvent e) -> {
                    LogWatcher.clear();
                    TownMap.clear();
                });
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    private static void addToTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(DASHBOARD.get());
        }
    }

    /** 端末を持って住民を右クリックしたら、会話の代わりに、その住民の画面を開く。 */
    private static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!event.getItemStack().is(DASHBOARD.get())
                || !(event.getTarget() instanceof AbstractEntityCitizen citizen)) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getEntity() instanceof ServerPlayer player && citizen.getCitizenData() != null) {
            Net.open(
                    player,
                    citizen.getCitizenData().getColony(),
                    "citizen",
                    String.valueOf(citizen.getCitizenData().getId()));
        }
    }
}
