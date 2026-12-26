package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Luck;
import net.minecraft.command.EntitySelectorReader;
import net.minecraft.entity.ai.brain.task.GoIndoorsTask;
import net.minecraft.entity.ai.brain.task.LongJumpTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

/** Where a goat jumps, which way a villager goes home and who {@code @r} picks: the same again after a rewind. */
@Mixin({LongJumpTask.class, GoIndoorsTask.class, EntitySelectorReader.class})
public abstract class ShuffleMixin {
    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Ljava/util/Collections;shuffle(Ljava/util/List;)V", remap = false))
    private static void retake$sameAgain(List<?> list) {
        Luck.shuffle(list);
    }
}
