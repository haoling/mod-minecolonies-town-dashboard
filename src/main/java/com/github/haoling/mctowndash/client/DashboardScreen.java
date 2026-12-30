package com.github.haoling.mctowndash.client;

import com.github.haoling.mctowndash.Net;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

/** 町のダッシュボード。開いている間、見ている画面の分だけを取り直す。 */
final class DashboardScreen extends Screen {
    private static final List<String> TABS = List.of("overview", "map", "citizens", "buildings", "requests", "log");
    private static final List<String> LOG_KINDS =
            List.of("all", "alert", "meal", "status", "request", "work", "life");
    /** 標準のクリップボードに出るのは open、その「重要なリクエストのみ表示」が important。 */
    private static final List<String> REQUEST_FILTERS = List.of("all", "open", "important");
    private static final int REFRESH_TICKS = 40;
    private static final int MAP_REFRESH_TICKS = 100;

    private record Place(String view, String key, double scroll) {}

    private final Deque<Place> back = new ArrayDeque<>();
    private final MapPanel map = new MapPanel();
    private final Row.Hover hover = new Row.Hover();

    private String view;
    private String key;
    private CompoundTag data;
    /** 画面を移った直後で、まだ中身が届いていない。 */
    private boolean waiting;
    private String logKind = "all";
    /** 開き直しても残す。 */
    private static String requestFilter = "all";
    /** 1 回押されて、もう一度押されるのを待っている取り消し。 */
    private String confirming = "";
    private List<Row> rows = List.of();
    private double scroll;
    private int ticks;

    private int left;
    private int top;
    private int right;
    private int bottom;

    DashboardScreen(Net.Reply first) {
        super(Ui.t("title"));
        view = first.view();
        key = first.key();
        data = first.data();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        int panelW = Math.min(width - 12, 460);
        int panelX = (width - panelW) / 2;
        left = panelX + 6;
        right = panelX + panelW - 6;
        top = 58;
        bottom = height - 12;
        int each = (right - left) / TABS.size();
        for (int i = 0; i < TABS.size(); i++) {
            String tab = TABS.get(i);
            Button b =
                    Button.builder(Ui.t("tab." + tab), x -> go(tab, ""))
                            .bounds(left + i * each, 36, each - 2, 18)
                            .build();
            b.active = !tab.equals(view);
            addRenderableWidget(b);
        }
        if (!back.isEmpty()) {
            addRenderableWidget(
                    Button.builder(Ui.t("back"), x -> goBack()).bounds(right - 42, 9, 42, 16).build());
        }
        if (view.equals("log") || view.equals("citizen")) {
            addRenderableWidget(
                    Button.builder(Ui.t("log.filter", Ui.t("log.kind." + logKind)), x -> nextLogKind())
                            .bounds(right - (back.isEmpty() ? 100 : 144), 9, 100, 16)
                            .build());
        }
        if (view.equals("requests")) {
            addRenderableWidget(
                    Button.builder(
                                    Ui.t("log.filter", Ui.t("request.filter." + requestFilter)),
                                    x -> {
                                        int next = REQUEST_FILTERS.indexOf(requestFilter) + 1;
                                        requestFilter = REQUEST_FILTERS.get(next % REQUEST_FILTERS.size());
                                        rebuildWidgets();
                                    })
                            .bounds(right - (back.isEmpty() ? 130 : 174), 9, 130, 16)
                            .build());
        }
        map.bounds(left, top, right - left, bottom - top);
        if (view.equals("map") && !waiting) {
            map.update(data);
        }
        rebuild();
    }

    private void nextLogKind() {
        logKind = LOG_KINDS.get((LOG_KINDS.indexOf(logKind) + 1) % LOG_KINDS.size());
        rebuildWidgets();
    }

    private void go(String nextView, String nextKey) {
        back.push(new Place(view, key, scroll));
        show(nextView, nextKey, 0);
    }

    private void goBack() {
        if (!back.isEmpty()) {
            Place p = back.pop();
            show(p.view(), p.key(), p.scroll());
        }
    }

    private void show(String nextView, String nextKey, double nextScroll) {
        view = nextView;
        key = nextKey;
        scroll = nextScroll;
        confirming = "";
        waiting = true;
        ticks = 0;
        ask();
        rebuildWidgets();
    }

    private void showOnMap(int[] pos) {
        if (pos.length == 3) {
            map.lookAt(pos[0], pos[2]);
            go("map", "");
        }
    }

    private void ask() {
        PacketDistributor.sendToServer(new Net.Query(data.getString("dim"), data.getInt("colony"), view, key));
    }

    @Override
    public void tick() {
        int every = view.equals("map") && !map.more() ? MAP_REFRESH_TICKS : REFRESH_TICKS;
        if (++ticks >= every) {
            ticks = 0;
            ask();
        }
    }

    void receive(Net.Reply reply) {
        // 画面を移る前に頼んだ分は捨てる。
        if (!reply.view().equals(view) || !reply.key().equals(key)) {
            return;
        }
        data = reply.data();
        waiting = false;
        if (view.equals("map")) {
            map.update(data);
        } else {
            rebuild();
        }
    }

    @Override
    public void removed() {
        map.close();
    }

    // ---- 中身を並べる ----

    private int rowWidth() {
        return right - left - 6;
    }

    private void rebuild() {
        List<Row> out = new ArrayList<>();
        if (waiting) {
            out.add(line(Ui.t("loading"), Row.GRAY));
        } else if (data.getBoolean("missing")) {
            out.add(line(Ui.t("missing"), Row.GRAY));
        } else {
            switch (view) {
                case "overview" -> overview(out);
                case "happiness" -> happiness(out);
                case "citizens" -> list("citizens").forEach(c -> out.add(citizenRow(c)));
                case "citizen" -> citizen(out, data.getCompound("citizen"));
                case "buildings" -> list("buildings").forEach(b -> out.add(buildingRow(b)));
                case "building" -> building(out, data.getCompound("building"));
                case "requests" -> requests(out, data, true);
                case "request" -> request(out, data.getCompound("request"));
                case "log" -> log(out, true);
                default -> {}
            }
        }
        rows = out;
        if (!waiting) {
            clampScroll();
        }
    }

    private List<CompoundTag> list(String name) {
        return list(data, name);
    }

    private static List<CompoundTag> list(CompoundTag tag, String name) {
        ListTag tags = tag.getList(name, Tag.TAG_COMPOUND);
        List<CompoundTag> out = new ArrayList<>(tags.size());
        for (Tag t : tags) {
            out.add((CompoundTag) t);
        }
        return out;
    }

    private Row line(Component text, int color) {
        return Row.text(font, text, rowWidth(), color);
    }

    private void overview(List<Row> out) {
        out.add(
                line(
                        Ui.t(
                                "overview.people",
                                data.getInt("citizens"),
                                data.getInt("maxCitizens")),
                        Row.WHITE));
        out.add(line(Ui.t("overview.counts", data.getInt("buildings"), data.getInt("requests")), Row.WHITE));
        out.add(line(Ui.t("overview.health", data.getInt("hungry"), data.getInt("sick")), Row.WHITE));
        out.add(happinessSummary());
        if (data.getBoolean("raid")) {
            out.add(line(Ui.t("overview.raid"), Icon.color("alert")));
        }
        if (data.getInt("unloaded") + data.getInt("frozen") > 0) {
            out.add(line(Ui.t("overview.chunks", data.getInt("unloaded"), data.getInt("frozen")), Icon.color("frozen")));
        }

        out.add(Row.title(Ui.t("overview.problems")));
        List<CompoundTag> problems = list("problems");
        if (problems.isEmpty()) {
            out.add(line(Ui.t("overview.no_problems"), Icon.color("ok")));
        }
        for (CompoundTag p : problems) {
            Component what = Ui.text(p, "what");
            out.add(
                    Row.entry(
                                    Icon.of(p.getString("icon")),
                                    Ui.text(p, "who"),
                                    Component.empty(),
                                    Row.WHITE,
                                    what,
                                    List.of(what))
                            .onClick(() -> go(p.getString("view"), p.getString("key"))));
        }

        out.add(Row.title(Ui.t("overview.works")));
        List<CompoundTag> works = list("works");
        if (works.isEmpty()) {
            out.add(line(Ui.t("overview.no_works"), Row.GRAY));
        }
        for (CompoundTag w : works) {
            String state = w.getBoolean("claimed") ? "building" : "queued";
            Row row =
                    Row.entry(
                            Icon.of(state),
                            Ui.text(w, "name"),
                            Ui.t("status." + state),
                            Icon.color(state),
                            Ui.t("work.target", w.getInt("level"))
                                    .append(
                                            w.contains("stage")
                                                    ? Component.literal("  ").append(Ui.t("stage." + w.getString("stage")))
                                                    : Component.empty()),
                            List.of());
            out.add(w.contains("key") ? row.onClick(() -> go("building", w.getString("key"))) : row);
        }
    }

    // ---- 幸福度 ----

    /** 概要に出す 1 行。効いている順に 3 つまで名前を出す。 */
    private Row happinessSummary() {
        List<CompoundTag> factors = list("factors");
        List<CompoundTag> down = factors.stream().filter(f -> f.getDouble("points") < 0).toList();
        List<CompoundTag> up = factors.stream().filter(f -> f.getDouble("points") >= 0).toList().reversed();
        var sub = Component.empty();
        if (!down.isEmpty()) {
            sub.append(Ui.t("happiness.summary.down", names(down))).append("  ");
        }
        if (!up.isEmpty()) {
            sub.append(Ui.t("happiness.summary.up", names(up)));
        }
        double score = data.getDouble("happiness");
        return Row.entry(
                        Icon.of(score < 5 ? "unhappy" : "happy"),
                        Ui.t("citizen.happiness", Ui.score(score)),
                        Ui.t("happiness.open"),
                        0xFF8FC8FF,
                        factors.isEmpty() ? Ui.t("happiness.even") : sub,
                        List.of())
                .onClick(() -> go("happiness", ""));
    }

    private static Component names(List<CompoundTag> factors) {
        var out = Component.empty();
        for (int i = 0; i < Math.min(3, factors.size()); i++) {
            out.append(i == 0 ? Component.empty() : Ui.t("happiness.comma"))
                    .append(Ui.factor(factors.get(i).getString("id")));
        }
        return out;
    }

    private void happiness(List<Row> out) {
        if (!key.isEmpty()) {
            factorCitizens(out);
            return;
        }
        out.add(line(Ui.t("citizen.happiness", Ui.score(data.getDouble("happiness"))), Row.WHITE));
        out.add(line(Ui.t("happiness.note"), Row.GRAY));
        List<CompoundTag> all = list("factors");
        for (boolean up : new boolean[] {false, true}) {
            out.add(Row.title(Ui.t(up ? "happiness.up" : "happiness.down")));
            // 効いているものを上に出す。
            List<CompoundTag> side = all.stream().filter(f -> f.getDouble("points") >= 0 == up).toList();
            if (side.isEmpty()) {
                out.add(line(Ui.t("none"), Row.GRAY));
            }
            for (CompoundTag f : up ? side.reversed() : side) {
                String id = f.getString("id");
                Component reason = Ui.reason(id, up);
                Row row =
                        Row.entry(
                                Icon.of(up ? "happy" : "unhappy"),
                                Ui.factor(id),
                                Ui.t("happiness.people", f.getInt("n"), Ui.points(f.getDouble("points"))),
                                Icon.color(up ? "happy" : "unhappy"),
                                reason,
                                List.of(reason));
                out.add(row.onClick(() -> go("happiness", id)));
            }
        }
    }

    private void factorCitizens(List<Row> out) {
        out.add(Row.title(Ui.factor(key)));
        List<CompoundTag> citizens = list("citizens");
        if (citizens.isEmpty()) {
            out.add(line(Ui.t("happiness.nobody"), Row.GRAY));
        }
        for (CompoundTag c : citizens) {
            CompoundTag f = c.getCompound("factor");
            boolean up = f.getDouble("points") >= 0;
            out.add(
                    Row.entry(
                                    Icon.of(up ? "happy" : "unhappy"),
                                    Component.literal(c.getString("name") + "  ").append(Ui.text(c, "job")),
                                    Component.literal(Ui.points(f.getDouble("points"))),
                                    Icon.color(up ? "happy" : "unhappy"),
                                    factorReason(f),
                                    factorTip(f))
                            .onClick(() -> go("citizen", c.getString("key"))));
        }
    }

    private static Component factorReason(CompoundTag f) {
        var text = Ui.reason(f.getString("id"), f.getDouble("points") >= 0);
        int days = f.getInt("days");
        return days > 0 ? text.append(Ui.t(f.getBoolean("expires") ? "happiness.left" : "happiness.days", days)) : text;
    }

    private static List<Component> factorTip(CompoundTag f) {
        String value = String.format("%.2f", f.getDouble("value"));
        return List.of(
                factorReason(f),
                f.getDouble("weight") > 0
                        ? Ui.t("happiness.factor", value, String.format("%.1f", f.getDouble("weight")))
                        : Ui.t("happiness.multiplier", value));
    }

    private Row citizenRow(CompoundTag c) {
        String activity = c.getString("activity");
        boolean stopped = Icon.color(activity) == Icon.color("frozen");
        // 困りごとがあれば、いましていることより先に見せる。
        String icon =
                stopped
                        ? activity
                        : c.getBoolean("hungry")
                                ? "hungry"
                                : c.getBoolean("sick") ? "sick" : c.contains("problem") ? "stuck" : activity;
        Component food = Ui.t("citizen.food", (int) c.getDouble("food"));
        Component sub = c.contains("problem") ? Ui.text(c, "problem") : food;
        List<Component> tip = new ArrayList<>();
        tip.add(food);
        if (c.contains("hp")) {
            tip.add(Ui.t("citizen.health", (int) c.getFloat("hp"), (int) c.getFloat("maxHp")));
        }
        if (c.contains("problem")) {
            tip.add(Ui.text(c, "problem"));
        }
        return Row.entry(
                        Icon.of(icon),
                        Component.literal(c.getString("name") + "  ").append(Ui.text(c, "job")),
                        Ui.t("activity." + activity),
                        Icon.color(activity),
                        sub,
                        tip)
                .onClick(() -> go("citizen", c.getString("key")));
    }

    private Row buildingRow(CompoundTag b) {
        String status = b.getString("status");
        List<CompoundTag> staff = list(b, "staff");
        Component sub;
        if (!staff.isEmpty()) {
            List<String> names = new ArrayList<>();
            staff.forEach(c -> names.add(c.getString("name")));
            sub = Component.literal(String.join(", ", names));
        } else {
            sub = b.getBoolean("workplace") ? Ui.t("building.no_staff") : Component.empty();
        }
        if (b.getInt("requests") > 0) {
            sub = Ui.t("building.requests", b.getInt("requests")).append("  ").append(sub);
        }
        return Row.entry(
                        Icon.block(b.getString("block")),
                        Ui.name(b),
                        Ui.t("status." + status),
                        Icon.color(status),
                        sub,
                        List.of(Ui.t("status." + status + ".tip")))
                .onClick(() -> go("building", b.getString("key")));
    }

    private void citizen(List<Row> out, CompoundTag c) {
        out.add(citizenRow(c).onClick(null));
        if (c.contains("doing")) {
            out.add(line(Ui.t("citizen.doing", Ui.text(c, "doing")), Row.WHITE));
        }
        if (c.contains("hp")) {
            out.add(line(Ui.t("citizen.health", (int) c.getFloat("hp"), (int) c.getFloat("maxHp")), Row.WHITE));
        }
        out.add(
                line(
                        Component.empty()
                                .append(Ui.t("citizen.food", (int) c.getDouble("food")))
                                .append("  ")
                                .append(Ui.t("citizen.happiness", Ui.score(c.getDouble("happiness")))),
                        c.getBoolean("hungry") ? Icon.color("hungry") : Row.WHITE));
        if (c.contains("disease")) {
            out.add(line(Ui.t("citizen.disease", Ui.text(c, "disease")), Icon.color("sick")));
        }
        for (String place : List.of("home", "work")) {
            Component where = c.contains(place) ? Ui.text(c, place) : Ui.t("none");
            Row row = line(Ui.t("citizen." + place, where), Row.WHITE);
            out.add(c.contains(place) ? row.onClick(() -> go("building", c.getString(place + "Key"))) : row);
        }
        position(out, c);

        List<CompoundTag> troubles = list(c, "troubles");
        if (!troubles.isEmpty()) {
            out.add(Row.title(Ui.t("citizen.troubles")));
            troubles.forEach(x -> out.add(line(Ui.text(x, "text"), Icon.color("alert"))));
        }
        out.add(Row.title(Ui.t("happiness.title")));
        List<CompoundTag> factors = list(c, "factors");
        if (factors.isEmpty()) {
            out.add(line(Ui.t("happiness.even"), Row.GRAY));
        }
        for (CompoundTag f : factors) {
            boolean up = f.getDouble("points") >= 0;
            out.add(
                    Row.entry(
                            Icon.of(up ? "happy" : "unhappy"),
                            Ui.factor(f.getString("id")),
                            Component.literal(Ui.points(f.getDouble("points"))),
                            Icon.color(up ? "happy" : "unhappy"),
                            factorReason(f),
                            factorTip(f)));
        }
        out.add(Row.title(Ui.t("citizen.eaten")));
        items(out, c, "eaten");
        out.add(Row.title(Ui.t("citizen.items")));
        items(out, c, "items");

        out.add(Row.title(Ui.t("citizen.skills")));
        var skills = Component.empty();
        for (CompoundTag s : list(c, "skills")) {
            skills.append(Component.translatable("com.minecolonies.coremod.gui.citizen.skills." + s.getString("skill")))
                    .append(" " + s.getInt("level") + "   ");
        }
        out.add(line(skills, Row.WHITE));

        out.add(Row.title(Ui.t("tab.log")));
        log(out, false);
    }

    private void building(List<Row> out, CompoundTag b) {
        String status = b.getString("status");
        out.add(buildingRow(b).onClick(null));
        out.add(line(Ui.t("status." + status + ".tip"), Icon.color(status)));
        position(out, b);

        List<CompoundTag> staff = list(b, "staff");
        if (!staff.isEmpty() || b.getBoolean("workplace")) {
            out.add(Row.title(Ui.t("building.staff")));
            if (staff.isEmpty()) {
                out.add(line(Ui.t("building.no_staff"), Row.GRAY));
            }
            staff.forEach(c -> out.add(citizenRow(c)));
        }

        out.add(Row.title(Ui.t("building.wants")));
        requests(out, b, false);

        out.add(Row.title(Ui.t("building.items")));
        if (b.getInt("hidden") > 0) {
            out.add(line(Ui.t("building.hidden", b.getInt("hidden")), Icon.color("unloaded")));
        }
        items(out, b, "items");
    }

    private void position(List<Row> out, CompoundTag tag) {
        int[] pos = tag.getIntArray("pos");
        if (pos.length == 3) {
            out.add(line(Ui.t("position", pos[0], pos[1], pos[2]), 0xFF8FC8FF).onClick(() -> showOnMap(pos)));
        }
    }

    private void items(List<Row> out, CompoundTag tag, String name) {
        List<Row.Stock> stocks = Ui.stocks(tag.getList(name, Tag.TAG_COMPOUND));
        out.add(stocks.isEmpty() ? line(Ui.t("none"), Row.GRAY) : Row.items(stocks, rowWidth()));
    }

    private void requests(List<Row> out, CompoundTag from, boolean withPlace) {
        boolean any = false;
        for (CompoundTag r : list(from, "requestList")) {
            // 絞り込みは、町全体の一覧だけ。
            boolean shown =
                    !withPlace
                            || switch (requestFilter) {
                                case "open" -> !r.getString("state").equals("working");
                                case "important" ->
                                        !r.getString("state").equals("working") && !r.getBoolean("minor");
                                default -> true;
                            };
            if (shown) {
                any = true;
                Row row = requestRow(r, withPlace).onClick(() -> go("request", r.getString("token")));
                out.add(requestExtras(r, row));
            }
        }
        if (!any) {
            out.add(line(Ui.t("request.none"), Row.GRAY));
        }
    }

    private static List<ItemStack> stacksOf(CompoundTag r) {
        List<ItemStack> out = new ArrayList<>();
        for (Row.Stock s : Ui.stocks(r.getList("stacks", Tag.TAG_COMPOUND))) {
            out.add(s.stack());
        }
        return out;
    }

    private static Component stateText(CompoundTag r) {
        String state = r.getString("state");
        if (!r.contains("queue") || state.equals("player") || state.equals("retrying")) {
            return Ui.t("request." + state);
        }
        // 作る、運ぶといった作業は、順番を出す。
        int queue = r.getInt("queue");
        return queue > 0
                ? Ui.t("request.queued", queue)
                : Ui.t(
                        queue == 0
                                ? "request.active"
                                : r.getBoolean("finished") ? "request.finished" : "request.missing");
    }

    private Row requestRow(CompoundTag r, boolean withPlace) {
        String state = r.getString("state");
        List<ItemStack> stacks = stacksOf(r);
        var sub = Component.empty();
        if (withPlace) {
            sub.append(Ui.text(r, "where"));
        }
        if (!r.getString("who").isEmpty()) {
            sub.append(withPlace ? ": " : "").append(r.getString("who"));
        }
        if (r.getInt("partCount") > 0) {
            sub.append("  ").append(Ui.t("request.parts", r.getInt("partCount")));
        }
        List<Component> tip = new ArrayList<>();
        if (stacks.isEmpty()) {
            tip.add(Ui.text(r, "what"));
        }
        if (r.getInt("stackTotal") > 1) {
            tip.add(Ui.t("request.any", r.getInt("stackTotal")).withStyle(ChatFormatting.GRAY));
        }
        tip.add((r.contains("queue") ? stateText(r).copy() : Ui.t("request." + state + ".tip")).withStyle(ChatFormatting.YELLOW));
        return Row.entry(
                (g, x, y, size) ->
                        Icon.item(stacks.isEmpty() ? new ItemStack(Items.CHEST) : Icon.cycle(stacks)).draw(g, x, y, size),
                Ui.text(r, "what"),
                stateText(r),
                Icon.color(state),
                sub,
                tip);
    }

    private Row requestExtras(CompoundTag r, Row row) {
        List<ItemStack> stacks = stacksOf(r);
        Row full = stacks.isEmpty() ? row : row.withStacks(stacks);
        return data.getBoolean("manage") && r.getBoolean("cancel") ? cancelButton(full, r.getString("token")) : full;
    }

    private void request(List<Row> out, CompoundTag r) {
        String state = r.getString("state");
        out.add(requestExtras(r, requestRow(r, true)));
        out.add(line(Ui.t("request." + state + ".tip"), Icon.color(state)));
        if (!Ui.text(r, "long").getString().equals(Ui.text(r, "what").getString()) && !r.contains("queue")) {
            out.add(line(Ui.text(r, "long"), Row.WHITE));
        }
        var from = Component.empty().append(Ui.text(r, "where"));
        if (!r.getString("who").isEmpty()) {
            from.append(": " + r.getString("who"));
        }
        Row asker = line(Ui.t("request.from", from), r.contains("key") ? 0xFF8FC8FF : Row.WHITE);
        out.add(r.contains("key") ? asker.onClick(() -> go("building", r.getString("key"))) : asker);
        position(out, r);
        out.add(line(Ui.t("request.resolver", r.contains("resolver") ? Ui.text(r, "resolver") : Ui.t("request.nobody")), Row.WHITE));
        if (r.getBoolean("minor")) {
            out.add(line(Ui.t("request.minor"), Row.GRAY));
        }

        if (r.getInt("stackTotal") > 1) {
            out.add(Row.title(Ui.t("request.any", r.getInt("stackTotal"))));
            items(out, r, "stacks");
        }
        if (r.contains("parent")) {
            CompoundTag parent = r.getCompound("parent");
            out.add(Row.title(Ui.t("request.parent")));
            out.add(requestRow(parent, true)
                    .onClick(() -> go("request", parent.getString("token")))
                    .withStacks(stacksOf(parent)));
        }
        List<CompoundTag> parts = list(r, "parts");
        if (!parts.isEmpty()) {
            out.add(Row.title(Ui.t("request.part_list")));
            for (CompoundTag part : parts) {
                Row row = requestRow(part, true).onClick(() -> go("request", part.getString("token")));
                out.add(requestExtras(part, row).indent(Math.min(6, part.getInt("depth")) * 10));
            }
        }
    }

    /** 押し間違いで消えないように、2 回押して取り消す。 */
    private Row cancelButton(Row row, String token) {
        boolean sure = token.equals(confirming);
        return row.withButton(
                Ui.t(sure ? "request.cancel.sure" : "request.cancel"),
                sure ? Icon.color("alert") : 0xFFC8D4DC,
                List.of(Ui.t("request.cancel.tip")),
                () -> {
                    if (sure) {
                        confirming = "";
                        PacketDistributor.sendToServer(
                                new Net.Cancel(data.getString("dim"), data.getInt("colony"), token));
                        // 続けて頼めば、取り消した後の一覧が届く。
                        ticks = 0;
                        ask();
                    } else {
                        confirming = token;
                    }
                    rebuild();
                });
    }

    private void log(List<Row> out, boolean withName) {
        boolean any = false;
        for (CompoundTag e : list("log")) {
            String kind = e.getString("k");
            if (!logKind.equals("all") && !logKind.equals(kind)) {
                continue;
            }
            any = true;
            var text = Component.empty();
            if (withName && !e.getString("name").isEmpty()) {
                text.append(e.getString("name")).append(": ");
            }
            text.append(Ui.text(e, "text"));
            Component time =
                    Component.literal(Ui.realTime(e.getLong("t")) + "  ")
                            .append(Ui.t("day", e.getInt("d"), Ui.gameTime(e.getInt("c"))));
            Row row = Row.entry(Icon.of(kind), text, Component.empty(), Row.WHITE, time, List.of(text));
            boolean link = withName && e.getInt("who") != 0;
            out.add(link ? row.onClick(() -> go("citizen", String.valueOf(e.getInt("who")))) : row);
        }
        if (!any) {
            out.add(line(Ui.t("log.none"), Row.GRAY));
        }
    }

    // ---- 描く ----

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.fill(left - 6, 4, right + 6, height - 4, 0xE0181C22);
        g.renderOutline(left - 6, 4, right - left + 12, height - 8, 0xFF96683F);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        hover.stack = ItemStack.EMPTY;
        hover.lines = List.of();

        Component head =
                Component.literal(data.getString("name") + "  ")
                        .append(Ui.t("day", data.getInt("day"), Ui.gameTime(data.getInt("clock"))));
        Row.clipped(g, font, head, left, 12, right - left - 178, 0xFFFFD37A);
        String state = data.getString("state");
        int stopped = data.getInt("unloaded") + data.getInt("frozen");
        Component banner =
                !state.equals("active")
                        ? Ui.t("banner." + state)
                        : stopped == 0
                                ? Ui.t("banner.active")
                                : stopped == data.getInt("total")
                                        ? Ui.t("banner.all")
                                        : Ui.t("banner.partial", stopped);
        int color = !state.equals("active") ? Icon.color("alert") : Icon.color(stopped > 0 ? "frozen" : "ok");
        Row.clipped(g, font, banner, left, 26, right - left, color);

        if (view.equals("map")) {
            map.render(g, mx, my, hover);
        } else {
            renderRows(g, mx, my);
        }

        if (!hover.stack.isEmpty() && !hover.lines.isEmpty()) {
            List<net.minecraft.util.FormattedCharSequence> lines = new ArrayList<>();
            getTooltipFromItem(minecraft, hover.stack).forEach(l -> lines.addAll(font.split(l, 240)));
            hover.lines.forEach(l -> lines.addAll(font.split(l, 240)));
            g.renderTooltip(font, lines, mx, my);
        } else if (!hover.stack.isEmpty()) {
            List<Component> lines = new ArrayList<>(getTooltipFromItem(minecraft, hover.stack));
            lines.add(1, Ui.t("count", hover.stack.getCount()));
            g.renderTooltip(font, lines, Optional.empty(), mx, my);
        } else if (!hover.lines.isEmpty()) {
            List<net.minecraft.util.FormattedCharSequence> lines = new ArrayList<>();
            hover.lines.forEach(l -> lines.addAll(font.split(l, 240)));
            g.renderTooltip(font, lines, mx, my);
        }
    }

    private void renderRows(GuiGraphics g, int mx, int my) {
        g.enableScissor(left, top, right, bottom);
        int y = top - (int) scroll;
        boolean inside = inList(mx, my);
        for (Row row : rows) {
            int h = row.height();
            if (y + h >= top && y < bottom) {
                boolean over = inside && my >= y && my < y + h && mx < left + rowWidth();
                row.render(g, font, left, y, rowWidth(), mx, my, over, hover);
            }
            y += h;
        }
        g.disableScissor();
        int total = totalHeight();
        int visible = bottom - top;
        if (total > visible) {
            int bar = Math.max(12, visible * visible / total);
            int at = top + (int) ((visible - bar) * scroll / (total - visible));
            g.fill(right - 3, top, right, bottom, 0x40FFFFFF);
            g.fill(right - 3, at, right, at + bar, 0xFFB0B0B0);
        }
    }

    private int totalHeight() {
        int sum = 0;
        for (Row row : rows) {
            sum += row.height();
        }
        return sum;
    }

    private void clampScroll() {
        scroll = Mth.clamp(scroll, 0, Math.max(0, totalHeight() - (bottom - top)));
    }

    private boolean inList(double mx, double my) {
        return mx >= left && mx < right && my >= top && my < bottom;
    }

    // ---- 操作 ----

    private boolean dragged;
    private boolean pressedOnMap;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) {
            return true;
        }
        dragged = false;
        pressedOnMap = view.equals("map") && map.contains(mx, my);
        if (button != 0 || view.equals("map") || !inList(mx, my)) {
            return false;
        }
        int y = top - (int) scroll;
        for (Row row : rows) {
            int h = row.height();
            if (my >= y && my < y + h) {
                return mx < left + rowWidth() && row.press(font, mx - left, rowWidth());
            }
            y += h;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (pressedOnMap && view.equals("map")) {
            dragged = true;
            map.drag(dx, dy);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        // 地図を動かしただけのときは、詳細を開かない。
        if (pressedOnMap && !dragged && button == 0 && view.equals("map") && map.overView() != null) {
            pressedOnMap = false;
            go(map.overView(), map.overKey());
            return true;
        }
        pressedOnMap = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (view.equals("map")) {
            if (map.contains(mx, my)) {
                map.scroll(mx, my, dy);
            }
            return true;
        }
        scroll -= dy * 24;
        clampScroll();
        return true;
    }

    @Override
    public boolean keyPressed(int code, int scan, int mods) {
        if (super.keyPressed(code, scan, mods)) {
            return true;
        }
        if (minecraft.options.keyInventory.matches(code, scan)) {
            onClose();
            return true;
        }
        return false;
    }
}
