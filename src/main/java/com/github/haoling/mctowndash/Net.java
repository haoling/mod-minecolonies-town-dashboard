package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import io.netty.buffer.ByteBuf;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 画面は、開いている間だけ「いま見ている画面の分」をサーバーに問い合わせる。 */
public final class Net {
    /** クライアントの受け口。専用サーバーで画面のクラスを読み込まないように、外から差し込む。 */
    public static Consumer<Reply> clientHandler = r -> {};

    /** view = 画面の種類、key = 住民の番号や施設の座標。 */
    public record Query(String dim, int colony, String view, String key) implements CustomPacketPayload {
        public static final Type<Query> TYPE = new Type<>(McTownDash.id("query"));
        public static final StreamCodec<ByteBuf, Query> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(128), Query::dim,
                        ByteBufCodecs.VAR_INT, Query::colony,
                        ByteBufCodecs.stringUtf8(16), Query::view,
                        ByteBufCodecs.stringUtf8(32), Query::key,
                        Query::new);

        @Override
        public Type<Query> type() {
            return TYPE;
        }
    }

    /** open = true なら、画面を新しく開く。 */
    public record Reply(boolean open, String view, String key, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(McTownDash.id("reply"));
        public static final StreamCodec<ByteBuf, Reply> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.BOOL, Reply::open,
                        ByteBufCodecs.stringUtf8(16), Reply::view,
                        ByteBufCodecs.stringUtf8(32), Reply::key,
                        ByteBufCodecs.TRUSTED_COMPOUND_TAG, Reply::data,
                        Reply::new);

        @Override
        public Type<Reply> type() {
            return TYPE;
        }
    }

    /** 依頼の取り消し。 */
    public record Cancel(String dim, int colony, String token) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE = new Type<>(McTownDash.id("cancel"));
        public static final StreamCodec<ByteBuf, Cancel> CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(128), Cancel::dim,
                        ByteBufCodecs.VAR_INT, Cancel::colony,
                        ByteBufCodecs.stringUtf8(64), Cancel::token,
                        Cancel::new);

        @Override
        public Type<Cancel> type() {
            return TYPE;
        }
    }

    private Net() {}

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(
                Query.TYPE,
                Query.CODEC,
                (q, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer player) {
                        answer(player, q);
                    }
                });
        registrar.playToServer(
                Cancel.TYPE,
                Cancel.CODEC,
                (c, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer player) {
                        cancel(player, c);
                    }
                });
        registrar.playToClient(Reply.TYPE, Reply.CODEC, (r, ctx) -> clientHandler.accept(r));
    }

    static void open(ServerPlayer player, IColony colony, String view, String key) {
        if (colony == null) {
            player.displayClientMessage(Component.translatable("mctowndash.msg.no_colony"), true);
        } else if (!Snapshots.canView(player, colony)) {
            player.displayClientMessage(Component.translatable("mctowndash.msg.no_permission"), true);
        } else {
            send(player, colony, true, view, key);
        }
    }

    private static IColony find(String dimension, int id) {
        ResourceLocation dim = ResourceLocation.tryParse(dimension);
        return dim == null
                ? null
                : IColonyManager.getInstance()
                        .getColonyByDimension(id, ResourceKey.create(Registries.DIMENSION, dim));
    }

    private static void cancel(ServerPlayer player, Cancel c) {
        IColony colony = find(c.dim(), c.colony());
        if (colony == null || !Snapshots.canManage(player, colony)) {
            return;
        }
        try {
            Requests.cancel(player, colony, c.token());
        } catch (RuntimeException | LinkageError e) {
            McTownDash.LOG.error("依頼を取り消せなかった: {}", c.token(), e);
            player.displayClientMessage(Component.translatable("mctowndash.msg.cancel_error"), false);
        }
    }

    private static void answer(ServerPlayer player, Query q) {
        IColony colony = find(q.dim(), q.colony());
        if (colony != null && Snapshots.canView(player, colony)) {
            send(player, colony, false, q.view(), q.key());
        }
    }

    private static void send(ServerPlayer player, IColony colony, boolean open, String view, String key) {
        try {
            PacketDistributor.sendToPlayer(player, new Reply(open, view, key, Snapshots.build(player, colony, view, key)));
        } catch (RuntimeException | LinkageError e) {
            // MineColonies の版が違っても、サーバーは落とさない。
            McTownDash.LOG.error("画面のデータを作れなかった: {} {}", view, key, e);
            player.displayClientMessage(Component.translatable("mctowndash.msg.error"), true);
        }
    }
}
