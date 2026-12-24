package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Every change to a chunk's blocks or block entities is first copied into every save that's recording. */
@Mixin(LevelChunk.class)
public abstract class WorldChunkMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void retake$block(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        Journals.beforeBlockChange((LevelChunk) (Object) this, pos, state);
    }

    @Inject(method = "setBlockEntity", at = @At("HEAD"))
    private void retake$setBe(BlockEntity be, CallbackInfo ci) {
        Journals.beforeBlockEntityChange(((LevelChunk) (Object) this).getLevel(), be.getBlockPos());
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void retake$removeBe(BlockPos pos, CallbackInfo ci) {
        Journals.beforeBlockEntityChange(((LevelChunk) (Object) this).getLevel(), pos);
    }

    @Inject(method = "replaceWithPacketData", at = @At("HEAD"))
    private void retake$reload(FriendlyByteBuf buf, Map<Heightmap.Types, long[]> heightmaps,
                               Consumer<?> blockEntities, CallbackInfo ci) {
        Journals.beforeChunkReload((LevelChunk) (Object) this);
    }

    @Inject(method = "registerTickContainerInLevel", at = @At("HEAD"))
    private void retake$loaded(ServerLevel world, CallbackInfo ci) {
        Journals.onServerChunkLoaded((LevelChunk) (Object) this);
    }
}
