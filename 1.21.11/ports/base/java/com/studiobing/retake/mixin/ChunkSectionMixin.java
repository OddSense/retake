package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Remembers that every save there is has a copy of this part of the world, so its next thousand changes cost nothing. */
@Mixin(LevelChunkSection.class)
public abstract class ChunkSectionMixin implements Journals.Copied {
    @Unique
    private int retake$copiedFor;

    @Override
    public int retake$copiedFor() {
        return retake$copiedFor;
    }

    @Override
    public void retake$copiedFor(int saves) {
        retake$copiedFor = saves;
    }
}
