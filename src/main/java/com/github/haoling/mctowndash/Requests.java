package com.github.haoling.mctowndash;

import com.google.common.reflect.TypeToken;
import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.requestable.MinimumStack;
import com.minecolonies.api.colony.requestsystem.resolver.IRequestResolver;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.core.colony.buildings.modules.WarehouseRequestQueueModule;
import com.minecolonies.core.colony.jobs.AbstractJobCrafter;
import com.minecolonies.core.colony.jobs.JobDeliveryman;
import com.minecolonies.core.colony.requestsystem.management.IStandardRequestManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 依頼を読む。標準のクリップボードと同じ見分け方をする。取り消しだけは町を変える。 */
final class Requests {
    enum State {
        /** プレイヤーが渡すしかない。 */
        PLAYER,
        /** 用意できる人が見つからず、時間をおいて試している。 */
        RETRYING,
        /** 自分は手配できたが、材料のほうが上の 2 つのどちらか。 */
        BLOCKED,
        WORKING
    }

    private final IColony colony;
    private final Set<IToken<?>> player;
    private final Set<IToken<?>> retrying;
    private final Set<IToken<?>> async = new HashSet<>();

    Requests(IColony colony) {
        this.colony = colony;
        player = new HashSet<>(colony.getRequestManager().getPlayerResolver().getAllAssignedRequests());
        retrying = new HashSet<>(colony.getRequestManager().getRetryingRequestResolver().getAllAssignedRequests());
        for (ICitizenData c : colony.getCitizenManager().getCitizens()) {
            if (c.getJob() != null) {
                async.addAll(c.getJob().getAsyncRequests());
            }
        }
    }

    /** 画面とのやり取りに使う名前。問い合わせの長さに収まるように、区切りを除く。 */
    static String id(IToken<?> token) {
        return token.getIdentifier().toString().replace("-", "");
    }

    IRequest<?> get(IToken<?> token) {
        return token == null ? null : Town.find(colony, token);
    }

    static IRequest<?> byId(IColony colony, String id) {
        if (colony.getRequestManager() instanceof IStandardRequestManager manager) {
            for (Map.Entry<IToken<?>, IRequest<?>> e :
                    manager.getRequestIdentitiesDataStore().getIdentities().entrySet()) {
                if (id(e.getKey()).equals(id)) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    /** 施設の品物の依頼と、クリップボードに出る依頼（元の依頼までさかのぼる）。近い順。 */
    List<IRequest<?>> all(BlockPos from) {
        Map<IToken<?>, IRequest<?>> out = new LinkedHashMap<>();
        for (IBuilding b : colony.getServerBuildingManager().getBuildings().values()) {
            out.putAll(Town.requestsOf(b));
        }
        for (Set<IToken<?>> tokens : List.of(player, retrying)) {
            for (IToken<?> token : tokens) {
                IRequest<?> r = get(token);
                while (r != null && r.hasParent()) {
                    r = get(r.getParent());
                }
                if (r != null) {
                    out.putIfAbsent(r.getId(), r);
                }
            }
        }
        List<IRequest<?>> list = new ArrayList<>(out.values());
        list.sort(Comparator.comparingDouble(r -> positionOf(r).distSqr(from)));
        return list;
    }

    State stateOf(IRequest<?> r) {
        if (player.contains(r.getId())) {
            return State.PLAYER;
        }
        if (retrying.contains(r.getId())) {
            return State.RETRYING;
        }
        for (IToken<?> token : r.getChildren()) {
            IRequest<?> child = get(token);
            if (child != null && stateOf(child) != State.WORKING) {
                return State.BLOCKED;
            }
        }
        return State.WORKING;
    }

    /** 急がない依頼。クリップボードの「重要なリクエストのみ表示」で隠れるもの。 */
    boolean isMinor(IRequest<?> r) {
        return async.contains(r.getId()) || r.getType().equals(TypeToken.of(MinimumStack.class));
    }

    static BlockPos positionOf(IRequest<?> r) {
        return r.getRequester().getLocation().getInDimensionLocation();
    }

    private IBuilding buildingAt(BlockPos pos) {
        return colony.getServerBuildingManager().getBuilding(pos);
    }

    IBuilding buildingOf(IRequest<?> r) {
        return buildingAt(positionOf(r));
    }

    Component whereOf(IRequest<?> r) {
        IBuilding b = buildingOf(r);
        return b != null ? Town.nameOf(b) : r.getRequester().getRequesterDisplayName(colony.getRequestManager(), r);
    }

    /** 依頼した住民。施設としての依頼は、働き手が 1 人だけならその人（クリップボードと同じ）。 */
    String whoOf(IRequest<?> r) {
        IBuilding b = buildingOf(r);
        if (b == null) {
            return "";
        }
        Optional<ICitizenData> citizen = b.getCitizenForRequest(r.getId());
        if (citizen.isEmpty() && b.getAllAssignedCitizen().size() == 1) {
            citizen = Optional.of(b.getAllAssignedCitizen().iterator().next());
        }
        return citizen.map(ICitizenData::getName).orElse("");
    }

    /** 引き受けている施設。プレイヤー待ちと再試行中は、まだ決まっていないので null。 */
    Component resolverOf(IRequest<?> r) {
        if (player.contains(r.getId()) || retrying.contains(r.getId())) {
            return null;
        }
        try {
            IRequestResolver<?> resolver = colony.getRequestManager().getResolverForRequest(r.getId());
            if (resolver == null) {
                return null;
            }
            IBuilding b = buildingAt(resolver.getLocation().getInDimensionLocation());
            return b != null ? Town.nameOf(b) : resolver.getRequesterDisplayName(colony.getRequestManager(), r);
        } catch (IllegalArgumentException e) {
            return null; // まだ誰にも割り当てられていない。
        }
    }

    /** 作る人や運ぶ人の順番。0 は作業中、-1 は順番に入っていない。 */
    int queueOf(IRequest<?> r) {
        for (ICitizenData c : colony.getCitizenManager().getCitizens()) {
            int at =
                    c.getJob() instanceof AbstractJobCrafter<?, ?> crafter
                            ? crafter.getTaskQueue().indexOf(r.getId())
                            : c.getJob() instanceof JobDeliveryman courier
                                    ? courier.getTaskQueue().indexOf(r.getId())
                                    : -1;
            if (at >= 0) {
                return at;
            }
        }
        for (IBuilding b : colony.getServerBuildingManager().getBuildings().values()) {
            for (WarehouseRequestQueueModule m : b.getModulesByType(WarehouseRequestQueueModule.class)) {
                int at = m.getMutableRequestList().indexOf(r.getId());
                if (at >= 0) {
                    return at + 1; // まだ誰も運び始めていない。
                }
            }
        }
        return -1;
    }

    /** ほかの依頼の材料になっている依頼は、取り消すと元の依頼が組み直されるので、MineColonies の画面と同じく対象にしない。 */
    static boolean canCancel(IRequest<?> request) {
        return !request.hasParent();
    }

    /** もう片付いていたら何もしない。 */
    static void cancel(ServerPlayer player, IColony colony, String id) {
        IRequest<?> r = byId(colony, id);
        if (r == null || !canCancel(r)) {
            return;
        }
        Requests requests = new Requests(colony);
        Component what = r.getShortDisplayString();
        Component where = requests.whereOf(r);
        IBuilding building = requests.buildingOf(r);
        IToken<?> token = r.getId();
        colony.getRequestManager().updateRequestState(token, RequestState.CANCELLED);
        LogWatcher.onCancelled(colony, building, where, token, what, player);
    }
}
