import com.studiobing.retake.state.Access;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.*;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;

/** Chunks that stay loaded while you're dead, and comparing chunks the game sent twice. */
public class DryChunks {
    static int wrong;

    static void check(boolean right, String what) {
        if (!right) { wrong++; System.out.println("WRONG " + what); }
    }

    static boolean alike(PalettedContainer<BlockState> a, PalettedContainer<BlockState> b) throws Exception {
        return (boolean) ALIKE.invoke(null, a, b);
    }

    static Method ALIKE;

    /** The way a chunk arrives in your game. */
    static PalettedContainer<BlockState> sent(PalettedContainer<BlockState> from, Strategy<BlockState> strategy) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        from.write(buffer);
        PalettedContainer<BlockState> to = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), strategy);
        to.read(buffer);
        return to;
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        ALIKE = Arrays.stream(Access.class.getDeclaredMethods()).filter(m -> m.getName().equals("storedAlike")).findFirst().orElseThrow();
        ALIKE.setAccessible(true);

        // Loaded, but not alive.
        TicketStorage tickets = new TicketStorage();
        Class<?> keep = Class.forName("com.studiobing.retake.state.KeepLoaded");
        Field f = keep.getDeclaredField("KEPT");
        f.setAccessible(true);
        TicketType kept = (TicketType) f.get(null);
        long chunk = 77;
        tickets.addTicket(chunk, new Ticket(TicketType.PLAYER_LOADING, 31));
        tickets.addTicket(chunk, new Ticket(TicketType.PLAYER_SIMULATION, 29));
        List<Integer> loading = new ArrayList<>();
        tickets.setLoadingChunkUpdatedListener((c, level, lower) -> loading.add(level));
        tickets.addTicket(chunk, new Ticket(kept, 31));
        check(loading.isEmpty(), "keeping a loaded chunk changes nothing");
        tickets.removeTicket(chunk, new Ticket(TicketType.PLAYER_LOADING, 31));
        tickets.removeTicket(chunk, new Ticket(TicketType.PLAYER_SIMULATION, 29));
        check(tickets.getTicketLevelAt(chunk, false) == 31 && loading.equals(List.of(31)), "still loaded as strongly: " + tickets.getTicketLevelAt(chunk, false) + " " + loading);
        check(tickets.getTicketLevelAt(chunk, true) > 33, "not alive: " + tickets.getTicketLevelAt(chunk, true));
        tickets.addTicket(chunk, new Ticket(TicketType.PLAYER_LOADING, 31));
        tickets.removeTicket(chunk, new Ticket(kept, 31));
        check(tickets.getTicketLevelAt(chunk, false) == 31, "handed back to the game");
        tickets.removeTicket(chunk, new Ticket(TicketType.PLAYER_LOADING, 31));
        check(tickets.getTicketLevelAt(chunk, false) > 33, "nothing left behind");
        check(!kept.persist(), "never in the world's files");

        // The same chunk sent twice.
        Strategy<BlockState> strategy = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
        List<BlockState> all = new ArrayList<>();
        Block.BLOCK_STATE_REGISTRY.forEach(all::add);
        RandomSource dice = RandomSource.create(5);
        int[] kinds = {1, 2, 9, 40, 300, 1, 5, 16, 17, 256, 257, 3000};
        List<PalettedContainer<BlockState>> first = new ArrayList<>(), second = new ArrayList<>();
        for (int n = 0; n < 960; n++) {
            PalettedContainer<BlockState> server = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), strategy);
            int count = kinds[n % kinds.length];
            BlockState[] some = new BlockState[count];
            for (int i = 0; i < count; i++) some[i] = all.get(dice.nextInt(all.size()));
            for (int i = 0; i < 4096; i++) server.set(i & 15, i >> 8, i >> 4 & 15, some[dice.nextInt(count)]);
            PalettedContainer<BlockState> one = sent(server, strategy), two = sent(server, strategy);
            check(alike(one.copy(), two), "sent twice, " + count + " kinds");
            first.add(one.copy());
            second.add(two);
            PalettedContainer<BlockState> other = sent(server, strategy);
            int x = dice.nextInt(16), y = dice.nextInt(16), z = dice.nextInt(16);
            BlockState before = other.get(x, y, z), after = all.get(dice.nextInt(all.size()));
            other.set(x, y, z, after);
            check(before == after || !alike(one, other), "one block differs, " + count + " kinds");
        }
        for (int round = 0; round < 6; round++) {
            long t = System.nanoTime();
            int same = 0;
            for (int n = 0; n < first.size(); n++) {
                boolean equal = true;
                for (int i = 0; i < 4096; i++) if (first.get(n).get(i & 15, i >> 8, i >> 4 & 15) != second.get(n).get(i & 15, i >> 8, i >> 4 & 15)) equal = false;
                if (equal) same++;
            }
            long slow = System.nanoTime() - t;
            t = System.nanoTime();
            for (int n = 0; n < first.size(); n++) if (alike(first.get(n), second.get(n))) same++;
            long fast = System.nanoTime() - t;
            check(same == first.size() * 2, "all the same " + same);
            if (round == 5) System.out.printf("400 chunks sent again: block by block %d ms, now %.1f ms%n", slow * 10 / 1_000_000, fast * 10 / 1e6);
        }
        System.out.println("DRYCHUNKS " + wrong + " wrong");
        System.exit(0);
    }
}
