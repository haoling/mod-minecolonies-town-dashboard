package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** 町のログ。ワールドと一緒に保存する。住民ごとに分けて持ち、よく動く住民が他の人のログを押し流さないようにする。 */
final class TownLog extends SavedData {
    enum Kind {
        MEAL, STATUS, REQUEST, WORK, LIFE, ALERT
    }

    /** citizen が 0 のものは、町全体の出来事。 */
    record Entry(long time, int day, int clock, int citizen, String name, Kind kind, Component text) {
        CompoundTag save(HolderLookup.Provider p) {
            CompoundTag t = new CompoundTag();
            t.putLong("t", time);
            t.putInt("d", day);
            t.putInt("c", clock);
            t.putInt("who", citizen);
            t.putString("name", name);
            t.putString("k", kind.name());
            t.putString("text", Component.Serializer.toJson(text, p));
            return t;
        }

        static Entry load(CompoundTag t, HolderLookup.Provider p) {
            Component text = Component.Serializer.fromJson(t.getString("text"), p);
            return new Entry(
                    t.getLong("t"),
                    t.getInt("d"),
                    t.getInt("c"),
                    t.getInt("who"),
                    t.getString("name"),
                    Kind.valueOf(t.getString("k")),
                    text == null ? Component.empty() : text);
        }
    }

    private static final int PER_CITIZEN = 100;
    private static final int PER_TOWN = 300;
    private static final String FILE = "mctowndash_log";

    private final Map<String, Map<Integer, Deque<Entry>>> towns = new HashMap<>();

    static TownLog get(MinecraftServer server) {
        return server.overworld()
                .getDataStorage()
                .computeIfAbsent(new Factory<>(TownLog::new, TownLog::load), FILE);
    }

    static String key(IColony colony) {
        return colony.getDimension().location() + "#" + colony.getID();
    }

    void add(IColony colony, int citizen, String name, Kind kind, Component text) {
        Deque<Entry> list =
                towns.computeIfAbsent(key(colony), k -> new HashMap<>())
                        .computeIfAbsent(citizen, k -> new ArrayDeque<>());
        int clock = (int) (colony.getWorld().getDayTime() % 24000);
        list.addLast(new Entry(System.currentTimeMillis(), colony.getDay(), clock, citizen, name, kind, text));
        while (list.size() > (citizen == 0 ? PER_TOWN : PER_CITIZEN)) {
            list.removeFirst();
        }
        setDirty();
    }

    /** 新しい順。citizen が null なら全員分。番号は亡くなった住民と使い回されるので、名前も見る。 */
    List<Entry> read(IColony colony, ICitizenData citizen, int limit) {
        List<Entry> all = new ArrayList<>();
        Map<Integer, Deque<Entry>> town = towns.getOrDefault(key(colony), Map.of());
        if (citizen != null) {
            for (Entry e : town.getOrDefault(citizen.getId(), new ArrayDeque<>())) {
                if (e.name().equals(citizen.getName())) {
                    all.add(e);
                }
            }
        } else {
            town.values().forEach(all::addAll);
        }
        all.sort(Comparator.comparingLong(Entry::time).reversed());
        return all.size() > limit ? all.subList(0, limit) : all;
    }

    void forget(IColony colony) {
        towns.remove(key(colony));
        setDirty();
    }

    private static TownLog load(CompoundTag tag, HolderLookup.Provider p) {
        TownLog log = new TownLog();
        for (String town : tag.getAllKeys()) {
            for (Tag t : tag.getList(town, Tag.TAG_COMPOUND)) {
                try {
                    Entry e = Entry.load((CompoundTag) t, p);
                    log.towns
                            .computeIfAbsent(town, k -> new HashMap<>())
                            .computeIfAbsent(e.citizen(), k -> new ArrayDeque<>())
                            .addLast(e);
                } catch (RuntimeException ex) {
                    McTownDash.LOG.warn("読めないログを 1 件とばした", ex);
                }
            }
        }
        return log;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider p) {
        towns.forEach(
                (town, people) -> {
                    ListTag list = new ListTag();
                    people.values().forEach(q -> q.forEach(e -> list.add(e.save(p))));
                    tag.put(town, list);
                });
        return tag;
    }
}
