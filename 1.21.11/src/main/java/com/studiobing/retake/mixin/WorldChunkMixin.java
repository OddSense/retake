package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.function.Consumer;

/** Every change to a chunk's blocks or block entities is first copied into every save that's recording. */
@Mixin(WorldChunk.class)
public abstract class WorldChunkMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void retake$block(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        Journals.beforeBlockChange((WorldChunk) (Object) this, pos, state);
    }

    @Inject(method = "setBlockEntity", at = @At("HEAD"))
    private void retake$setBe(BlockEntity be, CallbackInfo ci) {
        Journals.beforeBlockEntityChange(((WorldChunk) (Object) this).getWorld(), be.getPos());
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void retake$removeBe(BlockPos pos, CallbackInfo ci) {
        Journals.beforeBlockEntityChange(((WorldChunk) (Object) this).getWorld(), pos);
    }

    @Inject(method = "loadFromPacket", at = @At("HEAD"))
    private void retake$reload(PacketByteBuf buf, Map<Heightmap.Type, long[]> heightmaps,
                               Consumer<?> blockEntities, CallbackInfo ci) {
        Journals.beforeChunkReload((WorldChunk) (Object) this);
    }

    @Inject(method = "addChunkTickSchedulers", at = @At("HEAD"))
    private void retake$loaded(ServerWorld world, CallbackInfo ci) {
        Journals.onServerChunkLoaded((WorldChunk) (Object) this);
    }
}
