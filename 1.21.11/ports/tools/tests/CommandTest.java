package com.studiobing.retake;

import static com.studiobing.retake.PartyTest.*;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.commands.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.*;

/** {@code /retake}, the way the game runs it: who can use it, who can be put in charge, and what's said about it. */
class CommandTest {
    static final List<String> said = new ArrayList<>();
    static CommandDispatcher<CommandSourceStack> dispatcher;
    static MinecraftServer world;
    static final List<String> NO = List.of("Can't change the Retake Moderator");
    static final CommandSource EAR = new CommandSource() {
        public void sendSystemMessage(Component c) { said.add(c.getString()); }
        public boolean acceptsSuccess() { return true; }
        public boolean acceptsFailure() { return true; }
        public boolean shouldInformAdmins() { check(false, "everyone else hears of it"); return true; }
    };

    static void put(Object on, String field, Object value) throws Exception {
        for (Class<?> c = on.getClass(); c != null; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (f.getName().equals(field)) { U.putObject(on, U.objectFieldOffset(f), value); return; }
        throw new NoSuchFieldException(field);
    }

    /** Someone who's in the list of players. {@code guest} is null for the host. */
    static ServerPlayer player(UUID id, String name, Party.Guest guest) throws Exception {
        ServerPlayer p = (ServerPlayer) U.allocateInstance(ServerPlayer.class);
        put(p, "gameProfile", new GameProfile(id, name)); put(p, "uuid", id); put(p, "connection", guest == null ? null : guest.listener);
        world.getPlayerList().getPlayers().add(p); return p;
    }

    static MinecraftServer world(String type, GameProfile owner) throws Exception {
        MinecraftServer w = (MinecraftServer) U.allocateInstance(Class.forName(type)); Object list = U.allocateInstance(net.minecraft.server.dedicated.DedicatedPlayerList.class);
        put(list, "players", new ArrayList<>()); put(w, "playerList", list); put(w, "singleplayerProfile", owner); return w;
    }

    /** 26.4 makes a list of its own out of all commands first, which not every command survives, and reads what's typed with that. */
    static int execute(String command, CommandSourceStack source, PermissionSet may) throws Exception {
        Class<?> box, context;
        try { box = Class.forName("net.minecraft.commands.ParseBox"); context = Class.forName("net.minecraft.commands.ParseContext"); } catch (ClassNotFoundException e) { return dispatcher.execute(command, source); }
        Object typing = Proxy.newProxyInstance(context.getClassLoader(), new Class<?>[]{context}, (me, m, args) -> m.getName().equals("permissions") ? may : m.isDefault() ? InvocationHandler.invokeDefault(me, m, args) : null);
        try {
            Method from = box.getDeclaredMethod("fromFullTree", CommandDispatcher.class); from.setAccessible(true);
            Method parse = box.getDeclaredMethod("parse", String.class, context); parse.setAccessible(true);
            Object read = parse.invoke(from.invoke(null, dispatcher), command, typing); Method unpack = read.getClass().getDeclaredMethod("unpack"); unpack.setAccessible(true);
            @SuppressWarnings("unchecked") var chain = (com.mojang.brigadier.context.ContextChain<CommandSourceStack>) unpack.invoke(read);
            return chain.executeAll(source, (c, good, result) -> { });
        } catch (InvocationTargetException e) { throw e.getCause() instanceof Exception cause ? cause : e; }
    }

    /** Returns whether the command did something, or null if whoever it is doesn't even have it. */
    static Boolean run(ServerPlayer who, PermissionSet may, String command) throws Exception {
        said.clear(); CommandSourceStack source = null;
        // The plainest of them: the others want things a made-up one doesn't have.
        for (Constructor<?> c : Arrays.stream(CommandSourceStack.class.getConstructors()).filter(c -> List.of(c.getParameterTypes()).contains(Entity.class)).sorted(Comparator.comparingInt(Constructor::getParameterCount)).limit(1).toList()) {
            Object[] args = Arrays.stream(c.getParameterTypes()).map(t -> t == CommandSource.class ? EAR : t == Vec3.class ? Vec3.ZERO : t == Vec2.class ? Vec2.ZERO : t == PermissionSet.class ? may
                    : t == MinecraftServer.class ? world : t == Entity.class ? who : t == String.class ? "someone" : t == Component.class ? Component.literal("someone") : null).toArray();
            source = (CommandSourceStack) c.newInstance(args);
        }
        try { return execute(command, source, may) > 0; } catch (CommandSyntaxException e) { return e.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand() || e.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument() ? null : false; }
    }

    static void in(Party.Guest who, String what) { check(Moderator.is(who.listener), what); }

    static void run() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
        PermissionSet none = PermissionSet.NO_PERMISSIONS, some = LevelBasedPermissionSet.forLevel(PermissionLevel.MODERATORS), operator = LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS), all = LevelBasedPermissionSet.forLevel(PermissionLevel.OWNERS);
        String set = "retake moderator set ";

        now = "command on a server"; server = true; checked = 0; dispatcher = new CommandDispatcher<>(); dispatcher.register(RetakeCommand.all()); Party.clear();
        world = world("net.minecraft.server.dedicated.DedicatedServer", null);
        Party.Guest a = comes(0), b = comes(1), c = comes(2); a.met = b.met = true;
        ServerPlayer first = player(id(0), "First", a), second = player(id(1), "Second", b), third = player(id(2), "Third", c);
        Moderator.onFrame(); in(a, "whoever came first isn't in charge");
        check(run(second, none, set + "Second") == Boolean.FALSE && said.equals(NO), "anyone can put themselves in charge"); check(run(second, some, set + "Second") == Boolean.FALSE && said.equals(NO), "the lowest kind of operator can"); in(a, "it changed anyway");
        check(run(second, operator, set + "Second"), "an operator can't"); in(b, "an operator changed nothing"); check(said.equals(List.of("Second is now Retake Moderator")), "said " + said);
        check(run(first, none, set + "First") == Boolean.FALSE && said.equals(NO), "whoever was in charge before still can"); in(b, "it changed back");
        check(run(second, none, set + "First"), "whoever is in charge can't"); in(a, "whoever was in charge changed nothing");
        check(run(null, all, set + "Second"), "the console can't"); in(b, "the console changed nothing");
        check(run(null, all, set + "Second"), "once more is a problem"); in(b, "once more changed it");
        check(!run(null, all, set + "Third"), "someone whose game hasn't answered is in charge"); in(b, "nobody is in charge now"); check(said.equals(List.of("Try again later")), "said " + said);
        check(!run(null, all, set + "Nobody"), "someone who isn't here is in charge"); in(b, "it changed for nobody");
        check(run(null, all, "retake moderator") == null && run(null, all, "retake") == null, "half a command does something");
        check(run(null, all, "retake check") == null && run(second, all, "retake check") == null && checked == 0, "a server can check itself");

        now = "command in someone's own world"; server = false; Party.clear(); dispatcher = new CommandDispatcher<>(); dispatcher.register(RetakeCommand.all());
        world = world("net.minecraft.client.server.IntegratedServer", new GameProfile(HOST, "host"));
        a = comes(0); a.met = true; ServerPlayer host = player(HOST, "host", null), friend = player(id(0), "Friend", a);
        check(Moderator.you(), "the host isn't in charge");
        check(run(friend, none, set + "Friend") == Boolean.FALSE && said.equals(NO) && Moderator.you(), "a friend can put themselves in charge");
        check(run(host, none, set + "Friend"), "the host can't"); in(a, "the host changed nothing");
        check(run(friend, none, "retake check") == Boolean.FALSE && checked == 0, "a friend can check the host's game");
        check(run(host, none, set + "host") && Moderator.you(), "the host can't take it back"); check(said.equals(List.of("host is now Retake Moderator")), "said " + said);
        run(host, none, set + "Friend"); check(run(friend, none, set + "host") && Moderator.you(), "a friend in charge can't give it back");
        check(run(host, none, "retake check") && checked == 1, "the host can't check their game");
        Party.clear();
    }
}
