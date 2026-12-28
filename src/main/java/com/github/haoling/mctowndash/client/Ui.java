package com.github.haoling.mctowndash.client;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

/** サーバーから来たデータを、画面の文字や品物に直す。 */
final class Ui {
    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter OLDER = DateTimeFormatter.ofPattern("M/d HH:mm");

    private Ui() {}

    static MutableComponent t(String key, Object... args) {
        return Component.translatable("mctowndash." + key, args);
    }

    static Component text(CompoundTag tag, String key) {
        var level = Minecraft.getInstance().level;
        if (level == null || !tag.contains(key)) {
            return Component.empty();
        }
        Component c = Component.Serializer.fromJson(tag.getString(key), level.registryAccess());
        return c == null ? Component.empty() : c;
    }

    static MutableComponent name(CompoundTag building) {
        return Component.empty()
                .append(text(building, "name"))
                .append(" ")
                .append(t("level", building.getInt("level"), building.getInt("maxLevel")));
    }

    static ItemStack stack(CompoundTag tag) {
        var level = Minecraft.getInstance().level;
        return level == null || !tag.contains("item")
                ? ItemStack.EMPTY
                : ItemStack.parseOptional(level.registryAccess(), tag.getCompound("item"));
    }

    static List<Row.Stock> stocks(ListTag list) {
        List<Row.Stock> out = new ArrayList<>();
        for (Tag tag : list) {
            ItemStack stack = stack((CompoundTag) tag);
            if (!stack.isEmpty()) {
                out.add(new Row.Stock(stack, ((CompoundTag) tag).getInt("n")));
            }
        }
        return out;
    }

    static String realTime(long millis) {
        ZonedDateTime time = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault());
        return time.format(time.toLocalDate().equals(LocalDate.now()) ? TODAY : OLDER);
    }

    /** ゲーム内の時刻。0 が朝 6 時。 */
    static String gameTime(int clock) {
        int minutes = (clock + 6000) % 24000 * 60 / 1000;
        return String.format("%02d:%02d", minutes / 60, minutes % 60);
    }
}
