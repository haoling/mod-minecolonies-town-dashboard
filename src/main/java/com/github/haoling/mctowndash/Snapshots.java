package com.github.haoling.mctowndash;

import com.github.haoling.mctowndash.Town.Activity;
import com.github.haoling.mctowndash.Town.Chunk;
import com.github.haoling.mctowndash.Town.Status;
import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.buildings.modules.IAssignsJob;
import com.minecolonies.api.colony.interactionhandling.IInteractionResponseHandler;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.requestable.IDeliverable;
import com.minecolonies.api.colony.requestsystem.requestable.IStackBasedTask;
import com.minecolonies.api.colony.requestsystem.requestable.deliveryman.Delivery;
import com.minecolonies.api.colony.requestsystem.requestable.deliveryman.Pickup;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.colony.workorders.IServerWorkOrder;
import com.minecolonies.core.tileentities.TileEntityRack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** 画面 1 枚分のデータを作る。 */
final class Snapshots {
    private static final int LOG_LINES = 300;
    /** 「燃料」のように候補の多い依頼で、送る品物の上限。 */
    private static final int LIST_STACKS = 20;
    private static final int DETAIL_STACKS = 400;

    private final IColony colony;
    private final CompoundTag out = new CompoundTag();

    private Snapshots(IColony colony) {
        this.colony = colony;
    }

    /** いま立っている町。町の外なら自分の町、それも無ければ近くの町。 */
    static IColony findColony(ServerPlayer player) {
        IColonyManager manager = IColonyManager.getInstance();
        IColony here = manager.getColonyByPosFromWorld(player.level(), player.blockPosition());
        if (here != null && canView(player, here)) {
            return here;
        }
        IColony own = manager.getIColonyByOwner(player.level(), player);
        return own != null ? own : manager.getClosestColony(player.level(), player.blockPosition());
    }

    static boolean canView(ServerPlayer player, IColony colony) {
        return player.hasPermissions(2) || colony.getPermissions().hasPermission(player, Action.ACCESS_HUTS);
    }

    /** 依頼を取り消せるか。MineColonies の画面から取り消すときと同じ権限。 */
    static boolean canManage(ServerPlayer player, IColony colony) {
        return player.hasPermissions(2) || colony.getPermissions().hasPermission(player, Action.MANAGE_HUTS);
    }

    static CompoundTag build(ServerPlayer player, IColony colony, String view, String key) {
        Snapshots s = new Snapshots(colony);
        s.header();
        s.out.putBoolean("manage", canManage(player, colony));
        switch (view) {
            case "overview" -> s.overview();
            case "happiness" -> s.happiness(key);
            case "map" -> s.map();
            case "citizens" -> s.citizens();
            case "citizen" -> s.citizen(key);
            case "buildings" -> s.buildings();
            case "building" -> s.building(key);
            case "requests" -> s.requests(player.blockPosition());
            case "request" -> s.request(key);
            case "log" -> s.log("log", null);
            default -> {}
        }
        return s.out;
    }

    // ---- 部品 ----

    private void text(CompoundTag tag, String key, Component text) {
        tag.putString(key, Component.Serializer.toJson(text, colony.getWorld().registryAccess()));
    }

    /** 個数は 99 を超えると保存できないので、分けて送る。 */
    private void item(CompoundTag tag, ItemStack stack, int count) {
        if (!stack.isEmpty()) {
            // MineColonies が前のワールドの品物を覚えていて、保存できないことがある（不吉な旗など）。そのときは飾りを捨てる。
            var ops = colony.getWorld().registryAccess().createSerializationContext(NbtOps.INSTANCE);
            tag.put(
                    "item",
                    ItemStack.CODEC
                            .encodeStart(ops, stack.copyWithCount(1))
                            .result()
                            .orElseGet(() -> new ItemStack(stack.getItem()).save(colony.getWorld().registryAccess())));
            tag.putInt("n", count);
        }
    }

    private static String low(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    private static String key(IBuilding building) {
        return String.valueOf(building.getID().asLong());
    }

    private Collection<IBuilding> allBuildings() {
        return colony.getServerBuildingManager().getBuildings().values();
    }

    private void header() {
        out.putInt("colony", colony.getID());
        out.putString("dim", colony.getDimension().location().toString());
        out.putString("name", colony.getName());
        out.putString("state", low(colony.getState()));
        out.putInt("day", colony.getDay());
        out.putInt("clock", (int) (colony.getWorld().getDayTime() % 24000));
        int unloaded = 0;
        int frozen = 0;
        for (IBuilding b : allBuildings()) {
            Chunk chunk = Town.chunkAt(colony, b.getPosition());
            unloaded += chunk == Chunk.UNLOADED ? 1 : 0;
            frozen += chunk == Chunk.FROZEN ? 1 : 0;
        }
        out.putInt("total", allBuildings().size());
        out.putInt("unloaded", unloaded);
        out.putInt("frozen", frozen);
    }

    // ---- 概要 ----

    private void overview() {
        List<ICitizenData> citizens = colony.getCitizenManager().getCitizens();
        out.putInt("citizens", citizens.size());
        out.putInt("maxCitizens", colony.getCitizenManager().getMaxCitizens());
        out.putInt("buildings", allBuildings().size());
        out.putDouble("happiness", colony.getOverallHappiness());
        out.put("factors", townFactors());
        out.putBoolean("raid", colony.getRaiderManager().isRaided());

        ListTag problems = new ListTag();
        int requests = 0;
        int hungry = 0;
        int sick = 0;
        for (ICitizenData c : citizens) {
            hungry += Town.isHungry(c) ? 1 : 0;
            sick += Town.isSick(c) ? 1 : 0;
            Component what = problemOf(c);
            if (what != null) {
                CompoundTag t = new CompoundTag();
                t.putString("view", "citizen");
                t.putString("key", String.valueOf(c.getId()));
                t.putString("icon", Town.isHungry(c) ? "hungry" : Town.isSick(c) ? "sick" : "stuck");
                text(t, "who", Component.literal(c.getName()));
                text(t, "what", what);
                problems.add(t);
            }
        }
        for (IBuilding b : allBuildings()) {
            requests += Town.requestsOf(b).size();
            int manual = 0;
            for (IToken<?> token : Town.requestsOf(b).keySet()) {
                manual += waitsForPlayer(token) ? 1 : 0;
            }
            if (manual > 0) {
                CompoundTag t = new CompoundTag();
                t.putString("view", "building");
                t.putString("key", key(b));
                t.putString("icon", "waiting");
                text(t, "who", Town.nameOf(b));
                text(t, "what", Component.translatable("mctowndash.problem.request", manual));
                problems.add(t);
            }
            Status status = Town.statusOf(b);
            if (status == Status.NO_WORKER || status == Status.STUCK) {
                CompoundTag t = new CompoundTag();
                t.putString("view", "building");
                t.putString("key", key(b));
                t.putString("icon", low(status));
                text(t, "who", Town.nameOf(b));
                text(t, "what", Component.translatable("mctowndash.status." + low(status)));
                problems.add(t);
            }
        }
        out.putInt("requests", requests);
        out.putInt("hungry", hungry);
        out.putInt("sick", sick);
        out.put("problems", problems);

        ListTag works = new ListTag();
        for (IServerWorkOrder order : colony.getWorkManager().getWorkOrders().values()) {
            CompoundTag t = new CompoundTag();
            text(t, "name", order.getDisplayName());
            t.putInt("level", order.getTargetLevel());
            t.putBoolean("claimed", order.isClaimed());
            if (order.isClaimed() && order.getStage() != null) {
                t.putString("stage", low(order.getStage()));
            }
            IBuilding at = colony.getServerBuildingManager().getBuilding(order.getLocation());
            if (at != null) {
                t.putString("key", key(at));
            }
            works.add(t);
        }
        out.put("works", works);
    }

    private Component problemOf(ICitizenData c) {
        if (Town.isHungry(c)) {
            return Component.translatable("mctowndash.problem.hungry", LogWatcher.oneDigit(c.getSaturation()));
        }
        if (Town.isSick(c)) {
            return Component.translatable("mctowndash.problem.sick");
        }
        List<IInteractionResponseHandler> troubles = Town.troublesOf(c);
        return troubles.isEmpty() ? null : troubles.get(0).getInquiry();
    }

    // ---- 幸福度 ----

    private static CompoundTag factorTag(Happiness.Factor f) {
        CompoundTag t = new CompoundTag();
        t.putString("id", f.id());
        t.putDouble("value", f.value());
        t.putDouble("weight", f.weight());
        t.putDouble("points", f.points());
        t.putInt("days", f.days());
        t.putBoolean("expires", f.expires());
        return t;
    }

    /** 要因ごとに、下げている人と上げている人を分けて数える。点数は町の平均への影響。 */
    private ListTag townFactors() {
        List<ICitizenData> citizens = colony.getCitizenManager().getCitizens();
        Map<String, double[]> down = new HashMap<>();
        Map<String, double[]> up = new HashMap<>();
        for (ICitizenData c : citizens) {
            for (Happiness.Factor f : Happiness.of(colony, c)) {
                double[] sum = (f.points() < 0 ? down : up).computeIfAbsent(f.id(), id -> new double[2]);
                sum[0]++;
                sum[1] += f.points() / citizens.size();
            }
        }
        List<CompoundTag> rows = new ArrayList<>();
        for (Map<String, double[]> side : List.of(down, up)) {
            side.forEach(
                    (id, sum) -> {
                        CompoundTag t = new CompoundTag();
                        t.putString("id", id);
                        t.putInt("n", (int) sum[0]);
                        t.putDouble("points", sum[1]);
                        rows.add(t);
                    });
        }
        rows.sort(Comparator.comparingDouble(t -> t.getDouble("points")));
        ListTag list = new ListTag();
        list.addAll(rows);
        return list;
    }

    /** key が空なら町全体の要因、要因の名前ならその影響を受けている住民。 */
    private void happiness(String key) {
        out.putDouble("happiness", colony.getOverallHappiness());
        if (key.isEmpty()) {
            out.put("factors", townFactors());
            return;
        }
        List<CompoundTag> rows = new ArrayList<>();
        for (ICitizenData c : colony.getCitizenManager().getCitizens()) {
            for (Happiness.Factor f : Happiness.of(colony, c)) {
                if (f.id().equals(key)) {
                    CompoundTag t = citizenRow(c);
                    t.put("factor", factorTag(f));
                    rows.add(t);
                }
            }
        }
        rows.sort(Comparator.comparingDouble(t -> t.getCompound("factor").getDouble("points")));
        ListTag list = new ListTag();
        list.addAll(rows);
        out.put("citizens", list);
    }

    // ---- 地図 ----

    private void map() {
        out.put("map", TownMap.build(colony));
        ListTag buildings = new ListTag();
        for (IBuilding b : allBuildings()) {
            CompoundTag t = buildingRow(b);
            Tuple<BlockPos, BlockPos> corners = b.getCorners();
            BlockPos p = b.getPosition();
            BlockPos a = corners == null || corners.getA() == null ? p : corners.getA();
            BlockPos z = corners == null || corners.getB() == null ? p : corners.getB();
            t.putIntArray(
                    "box",
                    new int[] {
                        Math.min(a.getX(), z.getX()),
                        Math.min(a.getZ(), z.getZ()),
                        Math.max(a.getX(), z.getX()),
                        Math.max(a.getZ(), z.getZ())
                    });
            buildings.add(t);
        }
        out.put("buildings", buildings);
        ListTag people = new ListTag();
        for (ICitizenData c : colony.getCitizenManager().getCitizens()) {
            BlockPos p = Town.positionOf(c);
            if (p == null || p.equals(BlockPos.ZERO)) {
                continue;
            }
            CompoundTag t = citizenRow(c);
            t.putIntArray("pos", new int[] {p.getX(), p.getY(), p.getZ()});
            people.add(t);
        }
        out.put("citizens", people);
    }

    // ---- 住民 ----

    private CompoundTag citizenRow(ICitizenData c) {
        CompoundTag t = new CompoundTag();
        t.putString("key", String.valueOf(c.getId()));
        t.putString("name", c.getName());
        text(t, "job", Town.jobOf(c));
        Activity activity = Town.activityOf(c);
        t.putString("activity", low(activity));
        t.putDouble("food", c.getSaturation());
        t.putBoolean("hungry", Town.isHungry(c));
        t.putBoolean("sick", Town.isSick(c));
        c.getEntity()
                .ifPresent(
                        e -> {
                            t.putFloat("hp", e.getHealth());
                            t.putFloat("maxHp", e.getMaxHealth());
                        });
        Component problem = problemOf(c);
        if (problem != null) {
            text(t, "problem", problem);
        }
        return t;
    }

    private void citizens() {
        ListTag list = new ListTag();
        List<ICitizenData> all = new ArrayList<>(colony.getCitizenManager().getCitizens());
        all.sort(Comparator.comparingInt(ICitizenData::getId));
        all.forEach(c -> list.add(citizenRow(c)));
        out.put("citizens", list);
    }

    private void citizen(String key) {
        ICitizenData c = null;
        try {
            c = colony.getCitizenManager().getCivilian(Integer.parseInt(key));
        } catch (NumberFormatException ignored) {
            // 下の「見つからない」に任せる。
        }
        if (c == null) {
            out.putBoolean("missing", true);
            return;
        }
        CompoundTag t = citizenRow(c);
        t.putDouble("happiness", c.getCitizenHappinessHandler().getHappiness(colony, c));
        ListTag factors = new ListTag();
        Happiness.of(colony, c).forEach(f -> factors.add(factorTag(f)));
        t.put("factors", factors);
        BlockPos p = Town.positionOf(c);
        if (p != null) {
            t.putIntArray("pos", new int[] {p.getX(), p.getY(), p.getZ()});
        }
        if (c.getStatus() != null) {
            text(t, "doing", Component.translatable(c.getStatus().getTranslationKey()));
        }
        if (Town.isSick(c) && c.getCitizenDiseaseHandler().getDisease() != null) {
            text(t, "disease", c.getCitizenDiseaseHandler().getDisease().name());
        }
        link(t, "home", c.getHomeBuilding());
        link(t, "work", c.getWorkBuilding());

        ListTag troubles = new ListTag();
        for (IInteractionResponseHandler h : Town.troublesOf(c)) {
            CompoundTag row = new CompoundTag();
            text(row, "text", h.getInquiry());
            troubles.add(row);
        }
        t.put("troubles", troubles);

        ListTag eaten = new ListTag();
        for (Item food : c.getCitizenFoodHandler().getLastEatenFoods()) {
            CompoundTag row = new CompoundTag();
            item(row, new ItemStack(food), 1);
            eaten.add(row);
        }
        t.put("eaten", eaten);

        ListTag skills = new ListTag();
        c.getCitizenSkillHandler()
                .getSkills()
                .forEach(
                        (skill, data) -> {
                            CompoundTag row = new CompoundTag();
                            row.putString("skill", low(skill));
                            row.putInt("level", data.getLevel());
                            skills.add(row);
                        });
        t.put("skills", skills);

        List<ItemStack> stock = new ArrayList<>();
        collect(c.getInventory(), stock);
        t.put("items", stockTag(stock));
        out.put("citizen", t);
        log("log", c);
    }

    private void link(CompoundTag tag, String name, IBuilding building) {
        if (building != null) {
            text(tag, name, Town.nameOf(building));
            tag.putString(name + "Key", key(building));
        }
    }

    // ---- 施設 ----

    private CompoundTag buildingRow(IBuilding b) {
        CompoundTag t = new CompoundTag();
        t.putString("key", key(b));
        text(t, "name", Town.nameOf(b));
        t.putString(
                "block", BuiltInRegistries.BLOCK.getKey(b.getBuildingType().getBuildingBlock()).toString());
        t.putInt("level", b.getBuildingLevel());
        t.putInt("maxLevel", b.getMaxBuildingLevel());
        t.putString("status", low(Town.statusOf(b)));
        t.putInt("requests", Town.requestsOf(b).size());
        t.putIntArray("pos", new int[] {b.getPosition().getX(), b.getPosition().getY(), b.getPosition().getZ()});
        ListTag staff = new ListTag();
        for (ICitizenData c : b.getAllAssignedCitizen()) {
            staff.add(citizenRow(c));
        }
        t.put("staff", staff);
        t.putBoolean("workplace", b.hasModule(IAssignsJob.class));
        return t;
    }

    private void buildings() {
        List<IBuilding> all = new ArrayList<>(allBuildings());
        // 困っている施設を上に出す。
        all.sort(
                Comparator.<IBuilding>comparingInt(b -> Town.statusOf(b).ordinal())
                        .thenComparing(b -> b.getBuildingType().getRegistryName().toString())
                        .thenComparing(IBuilding::getID));
        ListTag list = new ListTag();
        all.forEach(b -> list.add(buildingRow(b)));
        out.put("buildings", list);
    }

    private void building(String key) {
        IBuilding b = null;
        try {
            b = colony.getServerBuildingManager().getBuilding(BlockPos.of(Long.parseLong(key)));
        } catch (NumberFormatException ignored) {
            // 下の「見つからない」に任せる。
        }
        if (b == null) {
            out.putBoolean("missing", true);
            return;
        }
        CompoundTag t = buildingRow(b);
        ListTag requests = new ListTag();
        addRequests(b, requests);
        t.put("requestList", requests);

        Set<BlockPos> containers = new LinkedHashSet<>();
        containers.add(b.getPosition());
        containers.addAll(b.getContainers());
        List<ItemStack> stock = new ArrayList<>();
        int hidden = 0;
        for (BlockPos pos : containers) {
            if (Town.chunkAt(colony, pos) == Chunk.UNLOADED) {
                hidden++;
            } else if (colony.getWorld().getBlockEntity(pos) instanceof TileEntityRack rack) {
                collect(rack.getInventory(), stock);
            }
        }
        t.putInt("hidden", hidden);
        t.put("items", stockTag(stock));
        out.put("building", t);
    }

    private static void collect(IItemHandler from, List<ItemStack> into) {
        for (int i = 0; i < from.getSlots(); i++) {
            ItemStack stack = from.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            ItemStack same = null;
            for (ItemStack seen : into) {
                if (ItemStack.isSameItemSameComponents(seen, stack)) {
                    same = seen;
                    break;
                }
            }
            if (same == null) {
                into.add(stack.copy());
            } else {
                same.grow(stack.getCount());
            }
        }
    }

    private ListTag stockTag(List<ItemStack> stock) {
        stock.sort(Comparator.comparingInt(ItemStack::getCount).reversed());
        ListTag list = new ListTag();
        for (ItemStack stack : stock) {
            CompoundTag t = new CompoundTag();
            item(t, stack, stack.getCount());
            list.add(t);
        }
        return list;
    }

    // ---- 依頼とログ ----

    private void requests(BlockPos from) {
        Requests requests = new Requests(colony);
        ListTag list = new ListTag();
        requests.all(from).forEach(r -> list.add(requestTag(requests, r, LIST_STACKS)));
        out.put("requestList", list);
    }

    private void addRequests(IBuilding b, ListTag into) {
        Requests requests = new Requests(colony);
        Town.requestsOf(b).values().forEach(r -> into.add(requestTag(requests, r, LIST_STACKS)));
    }

    /** 1 件の詳細。材料の依頼も、下の段まで並べる。 */
    private void request(String key) {
        IRequest<?> r = Requests.byId(colony, key);
        if (r == null) {
            out.putBoolean("missing", true);
            return;
        }
        Requests requests = new Requests(colony);
        CompoundTag t = requestTag(requests, r, DETAIL_STACKS);
        text(t, "long", r.getLongDisplayString());
        BlockPos p = Requests.positionOf(r);
        t.putIntArray("pos", new int[] {p.getX(), p.getY(), p.getZ()});
        Component resolver = requests.resolverOf(r);
        if (resolver != null) {
            text(t, "resolver", resolver);
        }
        IRequest<?> parent = r.hasParent() ? requests.get(r.getParent()) : null;
        if (parent != null) {
            t.put("parent", requestTag(requests, parent, LIST_STACKS));
        }
        ListTag parts = new ListTag();
        addParts(requests, r, 0, parts);
        t.put("parts", parts);
        out.put("request", t);
    }

    private void addParts(Requests requests, IRequest<?> r, int depth, ListTag into) {
        for (IToken<?> token : r.getChildren()) {
            IRequest<?> child = requests.get(token);
            if (child != null) {
                CompoundTag t = requestTag(requests, child, LIST_STACKS);
                t.putInt("depth", depth);
                into.add(t);
                addParts(requests, child, depth + 1, into);
            }
        }
    }

    private CompoundTag requestTag(Requests requests, IRequest<?> r, int maxStacks) {
        CompoundTag t = new CompoundTag();
        t.putString("token", Requests.id(r.getId()));
        t.putBoolean("cancel", Requests.canCancel(r));
        t.putString("state", low(requests.stateOf(r)));
        t.putBoolean("minor", requests.isMinor(r));
        text(t, "where", requests.whereOf(r));
        t.putString("who", requests.whoOf(r));
        IBuilding b = requests.buildingOf(r);
        if (b != null) {
            t.putString("key", key(b));
        }
        t.putInt("partCount", r.getChildren().size());

        List<ItemStack> show = r.getDisplayStacks();
        int count = countOf(r);
        if (r instanceof IStackBasedTask task) {
            // 作る、運ぶといった作業。MineColonies の文は訳の書式が崩れて個数が出ないので、作り直す。
            show = List.of(task.getTaskStack());
            count = task.getDisplayCount();
            text(
                    t,
                    "what",
                    Component.translatable(
                            r.getRequest() instanceof Delivery
                                    ? "mctowndash.request.deliver"
                                    : "mctowndash.request.craft",
                            count,
                            task.getTaskStack().getHoverName()));
        } else {
            text(t, "what", r.getShortDisplayString());
        }
        if (r instanceof IStackBasedTask || r.getRequest() instanceof Pickup) {
            t.putInt("queue", requests.queueOf(r));
            t.putBoolean("finished", r.getState() == RequestState.FOLLOWUP_IN_PROGRESS);
        }
        ListTag stacks = new ListTag();
        for (ItemStack stack : show) {
            if (!stack.isEmpty() && stacks.size() < maxStacks) {
                CompoundTag one = new CompoundTag();
                item(one, stack, count);
                stacks.add(one);
            }
        }
        t.put("stacks", stacks);
        t.putInt("stackTotal", show.size());
        return t;
    }

    private boolean waitsForPlayer(IToken<?> token) {
        return colony.getRequestManager().getPlayerResolver().getAllAssignedRequests().contains(token);
    }

    private static int countOf(IRequest<?> request) {
        return request.getRequest() instanceof IDeliverable d ? d.getCount() : 1;
    }

    private void log(String name, ICitizenData citizen) {
        ListTag list = new ListTag();
        for (TownLog.Entry e : TownLog.get(colony.getWorld().getServer()).read(colony, citizen, LOG_LINES)) {
            CompoundTag t = new CompoundTag();
            t.putLong("t", e.time());
            t.putInt("d", e.day());
            t.putInt("c", e.clock());
            t.putString("name", e.name());
            t.putInt("who", e.citizen());
            t.putString("k", low(e.kind()));
            text(t, "text", e.text());
            list.add(t);
        }
        out.put(name, list);
    }
}
