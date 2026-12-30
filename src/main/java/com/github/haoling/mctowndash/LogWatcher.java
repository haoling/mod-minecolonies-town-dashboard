package com.github.haoling.mctowndash;

import com.github.haoling.mctowndash.Town.Activity;
import com.github.haoling.mctowndash.TownLog.Kind;
import com.minecolonies.api.IMinecoloniesAPI;
import com.minecolonies.api.colony.ICitizen;
import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.interactionhandling.IInteractionResponseHandler;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.entity.citizen.AbstractEntityCitizen;
import com.minecolonies.api.eventbus.EventBus;
import com.minecolonies.api.eventbus.events.colony.ColonyDeletedModEvent;
import com.minecolonies.api.eventbus.events.colony.buildings.BuildingAddedModEvent;
import com.minecolonies.api.eventbus.events.colony.buildings.BuildingConstructionModEvent;
import com.minecolonies.api.eventbus.events.colony.buildings.BuildingRemovedModEvent;
import com.minecolonies.api.eventbus.events.colony.citizens.CitizenAddedModEvent;
import com.minecolonies.api.eventbus.events.colony.citizens.CitizenDiedModEvent;
import com.minecolonies.api.eventbus.events.colony.citizens.CitizenJobChangedModEvent;
import com.minecolonies.api.util.FoodUtils;
import com.minecolonies.api.util.constant.CitizenConstants;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** 町を見張って、変わったことをログに残す。 */
public final class LogWatcher {
    private static final int CITIZEN_TICKS = 20;
    private static final int REQUEST_TICKS = 100;
    /** 同じ状態がこの回数（秒）続いたら本物とみなす。一瞬の切り替わりでログを埋めないため。 */
    private static final int SETTLE = 3;
    /** 同じ困りごとを、続けて書かない時間。 */
    private static final long REPEAT_MS = 10 * 60 * 1000L;
    private static final int MAX_FAILURES = 3;
    /** 食べに行くはずの満腹度のまま、これだけたったら困っているとみなす（5 分）。 */
    static final int STARVING_TICKS = 5 * 60 * 20;

    private static final class Person {
        Activity logged;
        Activity candidate;
        int seen;
        boolean hungry;
        /** 食べに行くはずの満腹度になってから、動ける状態で過ごした時間。 */
        int hungryTicks;
        final Map<String, Long> troubles = new HashMap<>();
    }

    private static final class State {
        String colonyState;
        final Map<Integer, Person> people = new HashMap<>();
        /** 前回あった依頼。null は、まだ一度も見ていない。 */
        Map<BlockPos, Map<IToken<?>, Component>> requests;
    }

    private static final Map<String, State> STATES = new HashMap<>();
    private static boolean subscribed;
    private static int failures;

    private LogWatcher() {}

    /** 食べに行くはずの満腹度のまま、しばらく食べられていないか。 */
    static boolean isStarving(ICitizenData citizen) {
        State state = STATES.get(TownLog.key(citizen.getColony()));
        Person p = state == null ? null : state.people.get(citizen.getId());
        return p != null && p.hungryTicks >= STARVING_TICKS;
    }

    static void clear() {
        STATES.clear();
        failures = 0;
    }

    static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        if (now % CITIZEN_TICKS != 0 || failures >= MAX_FAILURES) {
            return;
        }
        guard(
                "見張り",
                () -> {
                    subscribe();
                    for (IColony colony : IColonyManager.getInstance().getAllColonies()) {
                        if (colony.getWorld() == null) {
                            continue;
                        }
                        State state = STATES.computeIfAbsent(TownLog.key(colony), k -> new State());
                        watchColony(colony, state);
                        watchCitizens(colony, state);
                        if (now % REQUEST_TICKS == 0) {
                            watchRequests(colony, state);
                        }
                    }
                });
    }

    /** ログのためにサーバーを落とさない。続けて失敗したら、見張りだけをやめる。 */
    private static void guard(String what, Runnable run) {
        try {
            run.run();
        } catch (RuntimeException | LinkageError e) {
            failures++;
            McTownDash.LOG.error("{}に失敗した（{} 回目。{} 回で止める）", what, failures, MAX_FAILURES, e);
        }
    }

    private static void write(IColony colony, ICitizen citizen, Kind kind, Component text) {
        if (colony.getWorld() == null || colony.getWorld().getServer() == null) {
            return;
        }
        TownLog.get(colony.getWorld().getServer())
                .add(
                        colony,
                        citizen == null ? 0 : citizen.getId(),
                        citizen == null ? "" : citizen.getName(),
                        kind,
                        text);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mctowndash.log." + key, args);
    }

    private static void watchColony(IColony colony, State state) {
        String now = colony.getState().name().toLowerCase(Locale.ROOT);
        if (state.colonyState != null && !state.colonyState.equals(now)) {
            write(colony, null, "active".equals(now) ? Kind.LIFE : Kind.ALERT, text("colony." + now));
        }
        state.colonyState = now;
    }

    private static void watchCitizens(IColony colony, State state) {
        Set<Integer> alive = new HashSet<>();
        for (ICitizenData citizen : colony.getCitizenManager().getCitizens()) {
            alive.add(citizen.getId());
            Person p = state.people.get(citizen.getId());
            Activity now = Town.activityOf(citizen);
            if (p == null) {
                p = new Person();
                p.logged = now;
                state.people.put(citizen.getId(), p);
            }
            watchActivity(colony, citizen, p, now);
            if (now == Activity.UNLOADED || now == Activity.FROZEN) {
                continue;
            }
            if (!Town.shouldEat(citizen)) {
                p.hungryTicks = 0;
            } else if (now != Activity.SLEEP && now != Activity.FLEE && now != Activity.ABSENT) {
                // 寝ている間や逃げている間は食べに行けないので、数えない。
                p.hungryTicks += CITIZEN_TICKS;
            }
            boolean hungry = Town.isHungry(citizen);
            if (hungry && !p.hungry) {
                write(colony, citizen, Kind.ALERT, text("hungry", oneDigit(citizen.getSaturation())));
            }
            p.hungry = hungry;
            watchTroubles(colony, citizen, p);
        }
        state.people.keySet().retainAll(alive);
    }

    private static void watchActivity(IColony colony, ICitizenData citizen, Person p, Activity now) {
        if (now == p.logged) {
            p.candidate = null;
            return;
        }
        if (now != p.candidate) {
            p.candidate = now;
            p.seen = 0;
        }
        if (++p.seen < SETTLE) {
            return;
        }
        boolean stopped = now == Activity.UNLOADED || now == Activity.FROZEN;
        boolean bad = stopped || now == Activity.SICK || now == Activity.FLEE;
        write(
                colony,
                citizen,
                bad ? Kind.ALERT : Kind.STATUS,
                text("activity." + now.name().toLowerCase(Locale.ROOT)));
        p.logged = now;
        p.candidate = null;
    }

    private static void watchTroubles(IColony colony, ICitizenData citizen, Person p) {
        long now = System.currentTimeMillis();
        for (IInteractionResponseHandler h : Town.troublesOf(citizen)) {
            Long last = p.troubles.put(h.getId().getString(), now);
            if (last == null || now - last > REPEAT_MS) {
                write(colony, citizen, Kind.ALERT, text("trouble", h.getInquiry()));
            }
        }
        p.troubles.values().removeIf(t -> now - t > REPEAT_MS);
    }

    private static void watchRequests(IColony colony, State state) {
        Map<BlockPos, Map<IToken<?>, Component>> now = new HashMap<>();
        for (IBuilding building : colony.getServerBuildingManager().getBuildings().values()) {
            Map<IToken<?>, Component> open = new HashMap<>();
            for (Map.Entry<IToken<?>, IRequest<?>> e : Town.requestsOf(building).entrySet()) {
                open.put(e.getKey(), e.getValue().getShortDisplayString());
            }
            now.put(building.getID(), open);
            Map<IToken<?>, Component> before =
                    state.requests == null ? null : state.requests.getOrDefault(building.getID(), Map.of());
            if (before != null) {
                open.forEach(
                        (token, what) -> {
                            if (!before.containsKey(token)) {
                                write(colony, null, Kind.REQUEST, text("request.new", Town.nameOf(building), what));
                            }
                        });
                before.forEach(
                        (token, what) -> {
                            if (!open.containsKey(token)) {
                                write(colony, null, Kind.REQUEST, text("request.done", Town.nameOf(building), what));
                            }
                        });
            }
        }
        state.requests = now;
    }

    /** 端末から取り消した依頼を、「片付いた」とは別に残す。 */
    static void onCancelled(
            IColony colony, IBuilding building, Component where, IToken<?> token, Component what, Player player) {
        State state = STATES.get(TownLog.key(colony));
        if (state != null && state.requests != null && building != null
                && state.requests.containsKey(building.getID())) {
            state.requests.get(building.getID()).remove(token);
        }
        write(
                colony,
                null,
                Kind.REQUEST,
                text("request.cancelled", player.getName(), where, what));
    }

    /** 食べる直前に呼ばれる（まだ食べ物が減っていない）。 */
    public static void onMeal(ItemStack food, AbstractEntityCitizen citizen, Player player) {
        if (citizen.level().isClientSide || citizen.getCitizenData() == null || food.isEmpty()) {
            return;
        }
        guard(
                "食事のログ",
                () -> {
                    ICitizenData data = citizen.getCitizenData();
                    double full = data.getSaturation() + FoodUtils.getFoodValue(food, citizen);
                    String before = oneDigit(data.getSaturation());
                    String after = oneDigit(Math.min(full, CitizenConstants.FULL_SATURATION));
                    Component name = food.getHoverName();
                    write(
                            data.getColony(),
                            data,
                            Kind.MEAL,
                            player == null
                                    ? text("meal", name, before, after)
                                    : text("meal.given", name, before, after, player.getDisplayName()));
                });
    }

    static String oneDigit(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static void subscribe() {
        if (subscribed) {
            return;
        }
        subscribed = true;
        EventBus bus = IMinecoloniesAPI.getInstance().getEventBus();
        bus.subscribe(
                CitizenDiedModEvent.class,
                e ->
                        guard(
                                "死亡のログ",
                                () ->
                                        write(
                                                e.getColony(),
                                                e.getCitizen(),
                                                Kind.ALERT,
                                                text("died", Component.literal(e.getDamageSource().getMsgId())))));
        bus.subscribe(
                CitizenAddedModEvent.class,
                e ->
                        guard(
                                "住民のログ",
                                () ->
                                        write(
                                                e.getColony(),
                                                e.getCitizen(),
                                                Kind.LIFE,
                                                text("added." + e.getSource().name().toLowerCase(Locale.ROOT)))));
        bus.subscribe(
                CitizenJobChangedModEvent.class,
                e ->
                        guard(
                                "仕事のログ",
                                () -> {
                                    if (e.getCitizen() instanceof ICitizenData data) {
                                        write(e.getColony(), data, Kind.WORK, text("job", Town.jobOf(data)));
                                    }
                                }));
        bus.subscribe(
                BuildingConstructionModEvent.class,
                e ->
                        guard(
                                "工事のログ",
                                () ->
                                        write(
                                                e.getColony(),
                                                null,
                                                Kind.WORK,
                                                text(
                                                        "work."
                                                                + e.getWorkOrder()
                                                                        .getWorkOrderType()
                                                                        .name()
                                                                        .toLowerCase(Locale.ROOT),
                                                        Town.nameOf(e.getBuilding()),
                                                        e.getWorkOrder().getTargetLevel()))));
        bus.subscribe(
                BuildingAddedModEvent.class,
                e ->
                        guard(
                                "施設のログ",
                                () -> write(e.getColony(), null, Kind.WORK, text("placed", Town.nameOf(e.getBuilding())))));
        bus.subscribe(
                BuildingRemovedModEvent.class,
                e ->
                        guard(
                                "施設のログ",
                                () -> write(e.getColony(), null, Kind.WORK, text("gone", Town.nameOf(e.getBuilding())))));
        // 番号は使い回されるので、消えた町のログを次の町に見せない。
        bus.subscribe(
                ColonyDeletedModEvent.class,
                e ->
                        guard(
                                "町の削除",
                                () -> {
                                    STATES.remove(TownLog.key(e.getColony()));
                                    if (e.getColony().getWorld() != null && e.getColony().getWorld().getServer() != null) {
                                        TownLog.get(e.getColony().getWorld().getServer()).forget(e.getColony());
                                    }
                                }));
    }
}
