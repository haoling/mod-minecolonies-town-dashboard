package com.github.haoling.mctowndash.mixin;

import com.minecolonies.api.colony.interactionhandling.IInteractionResponseHandler;
import com.minecolonies.core.colony.CitizenData;
import java.util.Map;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 住民の頭の上の「!」の中身（話しかけると出る困りごと）を読む。 */
@Mixin(value = CitizenData.class, remap = false)
public interface CitizenDataAccessor {
    @Accessor("citizenChatOptions")
    Map<Component, IInteractionResponseHandler> mctowndash$getChatOptions();
}
