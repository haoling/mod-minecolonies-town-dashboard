package com.github.haoling.mctowndash;

import com.github.haoling.mctowndash.mixin.CitizenDataAccessor;
import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.buildings.modules.IAssignsJob;
import com.minecolonies.api.colony.interactionhandling.ChatPriority;
import com.minecolonies.api.colony.interactionhandling.IInteractionResponseHandler;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.requestable.IDeliverable;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.colony.workorders.IServerWorkOrder;
import com.minecolonies.api.entity.ai.JobStatus;
import com.minecolonies.api.entity.ai.statemachine.states.CitizenAIState;
import com.minecolonies.api.entity.ai.statemachine.states.IState;
import com.minecolonies.core.entity.ai.minimal.EntityAIEatTask;
import com.minecolonies.core.entity.citizen.EntityCitizen;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/** MineColonies から町の状態を読み取る。何も変えず、チャンクも読み込ませない。 */
final class Town {
    /** その場所で、住民や施設が動けるか。 */
    enum Chunk {
        /** ふつうに動いている。 */
        RUNNING,
        /** 読み込まれてはいるが、遠いので住民は動かない。 */
        FROZEN,
        /** 読み込まれていない。 */
        UNLOADED
    }

    /** 施設の状態。上にあるものほど先に知らせる。 */
    enum Status {
        UNLOADED, FROZEN, STUCK, HUNGRY, SICK, NO_WORKER, WAITING, UNBUILT, QUEUED, BUILDING, OK
    }

    enum Activity {
        UNLOADED, FROZEN, ABSENT, IDLE, WORK, EAT, SLEEP, SICK, MOURN, FLEE
    }

    private Town() {}

    static Chunk chunkAt(IColony colony, BlockPos pos) {
        if (pos == null || !(colony.getWorld() instanceof ServerLevel level)) {
            return Chunk.UNLOADED;
        }
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
            return Chunk.UNLOADED;
        }
        return level.isPositionEntityTicking(pos) ? Chunk.RUNNING : Chunk.FROZEN;
    }

    static BlockPos positionOf(ICitizenData citizen) {
        return citizen.getEntity().map(e -> e.blockPosition()).orElse(citizen.getLastPosition());
    }

    static Activity activityOf(ICitizenData citizen) {
        Chunk chunk = chunkAt(citizen.getColony(), positionOf(citizen));
        if (chunk == Chunk.UNLOADED) {
            return Activity.UNLOADED;
        }
        if (citizen.getEntity().isEmpty()) {
            return Activity.ABSENT;
        }
        if (chunk == Chunk.FROZEN) {
            return Activity.FROZEN;
        }
        if (citizen.isAsleep()) {
            return Activity.SLEEP;
        }
        IState state =
                citizen.getEntity().get() instanceof EntityCitizen e ? e.getCitizenAI().getState() : null;
        if (!(state instanceof CitizenAIState ai)) {
            return Activity.IDLE;
        }
        return switch (ai) {
            case WORK, WORKING -> Activity.WORK;
            case EATING -> Activity.EAT;
            case SLEEP -> Activity.SLEEP;
            case SICK -> Activity.SICK;
            case MOURN -> Activity.MOURN;
            case FLEE -> Activity.FLEE;
            case IDLE, INACTIVE -> Activity.IDLE;
        };
    }

    /** 食べに行くはずの満腹度になっているか。ここまで減るまでは、食べないのがふつう。 */
    static boolean shouldEat(ICitizenData citizen) {
        return citizen.getSaturation() <= EntityAIEatTask.RESTAURANT_LIMIT;
    }

    /** 食べに行くはずなのに、しばらく食べられずに困っているか。 */
    static boolean isHungry(ICitizenData citizen) {
        return shouldEat(citizen) && LogWatcher.isStarving(citizen);
    }

    static boolean isSick(ICitizenData citizen) {
        return citizen.getCitizenDiseaseHandler().isSick();
    }

    /** 話しかけると出る困りごと。深刻な順。 */
    static List<IInteractionResponseHandler> troublesOf(ICitizenData citizen) {
        // mixin が当たらない版でも動くように、型を確かめてから使う。
        if (!((Object) citizen instanceof CitizenDataAccessor access)) {
            return List.of();
        }
        List<IInteractionResponseHandler> out = new ArrayList<>();
        for (IInteractionResponseHandler h : access.mctowndash$getChatOptions().values()) {
            if (h.getPriority().getPriority() > ChatPriority.CHITCHAT.getPriority()
                    && h.isVisible(citizen.getColony().getWorld())) {
                out.add(h);
            }
        }
        out.sort(Comparator.comparingInt(h -> -h.getPriority().getPriority()));
        return out;
    }

    static Status statusOf(IBuilding building) {
        Chunk chunk = chunkAt(building.getColony(), building.getPosition());
        if (chunk != Chunk.RUNNING) {
            return chunk == Chunk.UNLOADED ? Status.UNLOADED : Status.FROZEN;
        }
        Collection<ICitizenData> staff = building.getAllAssignedCitizen();
        boolean workplace = building.hasModule(IAssignsJob.class);
        if (workplace) {
            for (ICitizenData c : staff) {
                if (c.getJobStatus() == JobStatus.STUCK) {
                    return Status.STUCK;
                }
            }
        }
        for (ICitizenData c : staff) {
            if (isHungry(c)) {
                return Status.HUNGRY;
            }
            if (isSick(c)) {
                return Status.SICK;
            }
        }
        IServerWorkOrder order = workOrderAt(building);
        if (order != null) {
            return order.isClaimed() ? Status.BUILDING : Status.QUEUED;
        }
        if (building.getBuildingLevel() <= 0) {
            return Status.UNBUILT;
        }
        if (workplace && staff.isEmpty()) {
            return Status.NO_WORKER;
        }
        return requestsOf(building).isEmpty() ? Status.OK : Status.WAITING;
    }

    static IServerWorkOrder workOrderAt(IBuilding building) {
        for (IServerWorkOrder order : building.getColony().getWorkManager().getWorkOrders().values()) {
            if (building.getPosition().equals(order.getLocation())) {
                return order;
            }
        }
        return null;
    }

    /** 品物の依頼だけ。配達や集荷の指示は、町の中の段取りなので除く。 */
    static Map<IToken<?>, IRequest<?>> requestsOf(IBuilding building) {
        Map<IToken<?>, IRequest<?>> out = new LinkedHashMap<>();
        for (Collection<IToken<?>> tokens : building.getOpenRequestsByRequestableType().values()) {
            for (IToken<?> token : tokens) {
                IRequest<?> request = find(building.getColony(), token);
                if (request != null && request.getRequest() instanceof IDeliverable) {
                    out.put(token, request);
                }
            }
        }
        return out;
    }

    static IRequest<?> find(IColony colony, IToken<?> token) {
        try {
            return colony.getRequestManager().getRequestForToken(token);
        } catch (IllegalArgumentException e) {
            return null; // ちょうど片付いたところ。
        }
    }

    static Component nameOf(IBuilding building) {
        return Component.translatable(building.getBuildingDisplayName());
    }

    static Component jobOf(ICitizenData citizen) {
        if (citizen.isChild()) {
            return Component.translatable("mctowndash.job.child");
        }
        return citizen.getJob() == null
                ? Component.translatable("mctowndash.job.none")
                : Component.translatable(citizen.getJob().getJobRegistryEntry().getTranslationKey());
    }
}
