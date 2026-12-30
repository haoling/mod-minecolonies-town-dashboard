package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 依頼の取り消し。端末から町を変えるのはここだけ。 */
final class Requests {
    private Requests() {}

    static String id(IToken<?> token) {
        return token.getIdentifier().toString();
    }

    /** ほかの依頼の材料になっている依頼は、取り消すと元の依頼が組み直されるので、MineColonies の画面と同じく対象にしない。 */
    static boolean canCancel(IRequest<?> request) {
        return !request.hasParent();
    }

    /** 端末に出している依頼だけを取り消す。もう片付いていたら何もしない。 */
    static void cancel(ServerPlayer player, IColony colony, String id) {
        for (IBuilding building : colony.getServerBuildingManager().getBuildings().values()) {
            for (Map.Entry<IToken<?>, IRequest<?>> e : Town.requestsOf(building).entrySet()) {
                if (id(e.getKey()).equals(id) && canCancel(e.getValue())) {
                    Component what = e.getValue().getShortDisplayString();
                    colony.getRequestManager().updateRequestState(e.getKey(), RequestState.CANCELLED);
                    LogWatcher.onCancelled(colony, building, e.getKey(), what, player);
                    return;
                }
            }
        }
    }
}
