#!/bin/zsh
# Carries every change made to Retake (1.21.11) into its 26.3 and 26.4 ports, then builds and checks both:
#   ports/port.sh          carry the changes over, build, check
#   ports/port.sh check    only build and check, for after a change made by hand. With a version after it, only that one:
#                          1.21.11, 26.3 or 26.4
#
# base/ is the 1.21.11 code as it was last carried over, already with the names 26.x uses. The difference between that
# and today's code is merged into each port, so what's special about a port stays as it is. Where a change touches a
# line that's different in a port, the port's file gets <<<<<<< marks and this stops: fix those, then run "check".
#
# The check opens no game: it hooks the mod onto the real game code, copies and restores one of everything a save can
# hold, and tries out luck, shared data, block updates, chunks, the minds of mobs, the game's clock over a few rewinds, the
# gliding cursor, open screens, going back by seconds, clicking faster than the game ticks, friends in the world, what they have when
# they come and go, copies of a world that's being written into, and what other mods hang on the game's things. And it does the same with the code of a server, which has none of what a screen needs.
set -u
here="${0:A:h}"; mod="${here:h}"; desktop="${mod:h}"
names=(26.3 26.4); typeset -A folder game reach
# On GitHub the three versions lie next to each other in folders of just their number.
for n in $names; do folder[$n]="$desktop/Retake ($n)"; [[ -d "${folder[$n]}" ]] || folder[$n]="$desktop/$n"; done
java21=$(/usr/libexec/java_home -v 21); java25=$(/usr/libexec/java_home -v 25)
# Everything temporary goes in here. macOS clears it by itself.
work=$(mktemp -d -t retake-ports)
# The tests take about 300 MB each. All of them at once make a computer that's also used for something else crawl.
room() { while (( $(pgrep -f "$here/tools/KnotCheck.java" | wc -l) >= ${RETAKE_TESTS:-5} )); do sleep 0.3; done; }
value() { sed -n "s/^$2=//p" "$1/gradle.properties"; }

carry() {
    rsync -a --exclude build --exclude .gradle --exclude logs --exclude ports --exclude share --exclude 'cutter*' "$mod/" "$work/mod/"
    (cd "$work/mod" && JAVA_HOME=$java21 ./gradlew migrateMappings --mappings "net.minecraft:mappings:1.21.11" --output remappedSrc -q > "$work/names.txt" 2>&1) || { cat "$work/names.txt"; exit 1; }
    mkdir -p "$work/new"
    rsync -a "$work/mod/remappedSrc/" "$work/new/java/"
    # The access widener is left out: each port writes its own, from what its code uses.
    rsync -a --exclude retake.accesswidener "$mod/src/main/resources/" "$work/new/resources/"
    local clash=0 changed=0 f port at
    for f in ${(f)"$(cd "$work/new" && find . -type f; cd "$here/base" && find . -type f)"}; do print -r -- "$f"; done | grep -v '\.DS_Store$' | sed 's|^\./||' | sort -u > "$work/files.txt"
    while IFS= read -r f; do
        cmp -s "$here/base/$f" "$work/new/$f" && continue
        changed=$((changed + 1)); echo "changed: $f"
        for n in $names; do
            at="${folder[$n]}/src/main/$f"
            if [[ ! -e "$here/base/$f" ]]; then
                if [[ -e "$at" ]]; then echo "  $n already has its own one, look at it by hand"; clash=1
                else mkdir -p "${at:h}"; cp "$work/new/$f" "$at"; fi
            elif [[ ! -e "$at" ]]; then echo "  $n doesn't have this file, look at it by hand"; clash=1
            elif [[ ! -e "$work/new/$f" ]]; then
                if cmp -s "$at" "$here/base/$f"; then rm "$at"; else echo "  gone in 1.21.11, but $n changed it, look at it by hand"; clash=1; fi
            elif cmp -s "$at" "$here/base/$f"; then cp "$work/new/$f" "$at"
            elif [[ $f == *.png ]]; then echo "  $n has its own picture, look at it by hand"; clash=1
            else git merge-file -L "$n" -L before -L 1.21.11 "$at" "$here/base/$f" "$work/new/$f" || { echo "  $n: fix the <<<<<<< marks in $at"; clash=1; }; fi
        done
    done < "$work/files.txt"
    rsync -a --delete "$work/new/" "$here/base/"
    local version=$(value "$mod" mod_version)
    for n in $names; do sed -i '' "s/^mod_version=.*/mod_version=$version+$n/" "${folder[$n]}/gradle.properties"; done
    echo "$changed files changed, version $version"
    (( clash == 0 )) || { echo "Not built yet. Fix the ones above, then run: ports/port.sh check"; exit 1; }
}

check() { # name
    local n=$1 port="${folder[$1]}" w="$work/$1" out; mkdir -p "$w/classes" "$w/run/mods" "$w/tests"
    local bin="$java25/bin" g=$(value "$port" minecraft_version) api=$(value "$port" fabric_version)
    local loom="$HOME/.gradle/caches/fabric-loom/$g"
    export JAVA_HOME=$java25
    # iCloud leaves copies like "Saves 2.java" behind now and then. They'd break the build.
    out=$(find "$port/src" -name '* [0-9].*'); [[ -z $out ]] || { echo "$n: copies made by iCloud, delete them first:"; echo "$out"; return 1; }
    (cd "$port" && ./gradlew -q -I "$here/tools/classpath.gradle" libraries) > "$w/libraries.txt" 2>&1
    local libs=$(sed -n 's/^LIBRARIES //p' "$w/libraries.txt"); [[ -n $libs ]] || { cat "$w/libraries.txt"; return 1; }
    local asm=$(tr ':' '\n' <<< "$libs" | grep 'org.ow2.asm/' | tr '\n' ':')

    # Compiled against a copy of the game with everything public, to see which doors the mod needs opened.
    "$bin/java" -cp "$asm" "$here/tools/Open.java" "$loom/minecraft-merged.jar" "$w/open.jar" || return 1
    rsync -a "$port/src/main/java/" "$w/java/"
    sed -i '' 's/protected void init()/public void init()/' "$w"/java/com/studiobing/retake/ui/*Screen.java
    "$bin/javac" -g -proc:none -nowarn -encoding UTF-8 -cp "$w/open.jar:$libs" -d "$w/classes" "$w"/java/**/*.java > "$w/compile.txt" 2>&1 || { echo "$n doesn't compile:"; grep -A3 error "$w/compile.txt" | sed "s|$w/java|$port/src/main/java|"; return 1; }
    "$bin/java" -cp "$asm" "$here/tools/AwGen.java" "$loom/minecraft-merged.jar" "$w/classes" official > "$w/widener" 2> "$w/widener.txt" || { cat "$w/widener.txt"; return 1; }
    cmp -s "$w/widener" "$port/src/main/resources/retake.accesswidener" || cp "$w/widener" "$port/src/main/resources/retake.accesswidener"

    (cd "$port" && ./gradlew -q clean build) > "$w/build.txt" 2>&1 || { echo "$n doesn't build:"; cat "$w/build.txt"; return 1; }
    local jar="$port/build/libs/retake-$(value "$port" mod_version).jar"; clean "$jar" || return 1; cp "$jar" "$w/run/mods/retake.jar"
    cp "$(find ~/.gradle/caches/modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api/"$api" -name "fabric-api-$api.jar" | head -1)" "$w/run/mods/"
    "$bin/javac" -proc:none -nowarn -encoding UTF-8 -cp "$w/open.jar:$w/classes:$libs" -d "$w/tests" "$here"/tools/tests/*.java > "$w/tests.txt" 2>&1 || { echo "$n: the tests don't compile:"; grep -A3 error "$w/tests.txt"; return 1; }
    echo '{"schemaVersion":1,"id":"drytest","version":"1","name":"dry"}' > "$w/tests/fabric.mod.json"; "$bin/jar" cf "$w/run/mods/tests.jar" -C "$w/tests" .
    # Every class a save can reach, for the first test.
    local s=net.minecraft.world.entity.Entity,net.minecraft.world.level.block.entity.BlockEntity,net.minecraft.server.level.ServerLevel,net.minecraft.world.level.saveddata.SavedData,net.minecraft.server.ServerScoreboard,net.minecraft.server.bossevents.CustomBossEvents,net.minecraft.server.ServerTickRateManager,net.minecraft.server.network.ServerGamePacketListenerImpl,net.minecraft.world.level.CustomSpawner
    local c=net.minecraft.client.multiplayer.ClientLevel,net.minecraft.client.multiplayer.MultiPlayerGameMode,net.minecraft.client.gui.Hud,net.minecraft.client.particle.ParticleEngine,net.minecraft.client.gui.components.toasts.ToastManager,net.minecraft.client.multiplayer.chat.ChatListener,net.minecraft.client.sounds.MusicManager,net.minecraft.client.multiplayer.ClientPacketListener,net.minecraft.client.Camera,net.minecraft.client.renderer.LightmapRenderStateExtractor,net.minecraft.client.resources.sounds.SoundInstance,net.minecraft.client.renderer.item.properties.numeric.NeedleDirectionHelper,net.minecraft.client.tutorial.Tutorial
    "$bin/java" -cp "$asm" "$here/tools/Reach.java" "$loom/minecraft-merged.jar" "$s,$c" "$w/reach.txt" "$w/classes:$loom/minecraft-merged.jar:$libs" > "$w/reach-log.txt" 2>&1 || { cat "$w/reach-log.txt"; return 1; }

    # What a server gets of the mod mustn't name anything only a game has.
    "$bin/java" -cp "$asm" "$here/tools/SideCheck.java" "$w/classes" "$loom/minecraft-merged.jar" "$port/src/main/resources/retake.mixins.json" "$loom/minecraft-extracted_server.jar" "$w/server.txt" > "$w/side.txt" || { echo "$n: a server can't run this:"; cat "$w/side.txt"; return 1; }
    sed "s/^/$n: /" "$w/side.txt"

    local plain=$(tr ':' '\n' <<< "$libs" | grep -v 'net.fabricmc.fabric-api\|dev-launch-injector\|fabric-log4j-util' | tr '\n' ':') t bad=0; local -a args
    for t in DryWorld DryRun DryChunks DryMobs DryClock DryCursor DryTrail DryPlace DryParty DryHomes DryFiles DryScreen DryOthers; do
        args=(); [[ $t == DryRun ]] && args=("$w/reach.txt")
        rsync -a "$w/run/" "$w/$t/"; room
        (cd "$w/$t" && "$bin/java" -Djava.awt.headless=true -Dfabric.noGui=true -Dfabric.gameJarPath="$loom/minecraft-client.jar" -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar" $t $args) > "$w/$t.txt" 2>&1 &
    done
    rsync -a --exclude tests.jar "$w/run/" "$w/server/"; room
    (cd "$w/server" && "$bin/java" -Djava.awt.headless=true -Dfabric.gameJarPath="$loom/minecraft-extracted_server.jar" -Dretake.server="$w/server.txt" -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar") > "$w/server-log.txt" 2>&1 &
    wait
    sed -En "s/.*(SERVER [0-9]+ game classes.*)/$n: \1/p" "$w/server-log.txt"
    for t in "$w"/Dry*.txt; do grep -Eq 'DRY[A-Z]+ .*[0-9]+ (wrong|bad)' "$t" || echo "$n: ${${t:t}:r} didn't get to the end: $(grep -Eom1 'Caused by: .*|Exception.*' "$t")"; done
    grep -h '^RESULT' "$w/DryRun.txt" | sed "s/^RESULT/$n:/"; sed -n "s/.*\[STDOUT\]: \(DRY.*\)/$n: \1/p" "$w"/Dry*.txt; sed -n "s/^DRYCURSOR/$n: DRYCURSOR/p" "$w/DryCursor.txt"; sed -En "s/^(DRY|WRONG)/$n: \\1/p" "$w/DryTrail.txt" "$w/DryParty.txt" "$w/DryHomes.txt" "$w/DryFiles.txt"
    grep -q 'SERVER .* 0 problems' "$w/server-log.txt" && grep -q '^RESULT.* 0 problems' "$w/DryRun.txt" && grep -q 'DRYWORLD 0 wrong' "$w/DryWorld.txt" && grep -q 'DRYCHUNKS 0 wrong' "$w/DryChunks.txt" && grep -q 'DRYMOBS 0 wrong' "$w/DryMobs.txt" && grep -q 'DRYCLOCK 0 wrong' "$w/DryClock.txt" && grep -q 'DRYCURSOR 0 wrong' "$w/DryCursor.txt" && grep -q 'DRYTRAIL 0 wrong' "$w/DryTrail.txt" && grep -q 'DRYPLACE 0 wrong' "$w/DryPlace.txt" && grep -q 'DRYPARTY 0 wrong' "$w/DryParty.txt" && grep -q 'DRYHOMES 0 wrong' "$w/DryHomes.txt" && grep -q 'DRYFILES 0 wrong' "$w/DryFiles.txt" && grep -q 'DRYSCREEN 0 wrong' "$w/DryScreen.txt" && grep -q 'DRYOTHERS 0 wrong' "$w/DryOthers.txt" && grep -q 'DRYRUN .* 0 bad' "$w/DryRun.txt" || { echo "$n: something's wrong, see $w"; return 1; }
    echo "$n is fine: $jar"
}

# The 1.21.11 version itself. Its finished file runs on a game whose classes and methods have other names than the ones in the code, and
# the loader changes the real game's to those. So that's what it's hooked onto here, as a game and as a server.
original() {
    local w="$work/original" bin="$java21/bin" g=$(value "$mod" minecraft_version) api=$(value "$mod" fabric_version) s; mkdir -p "$w"/{game,server}/mods "$w/names/mappings"
    local loom="$HOME/.gradle/caches/fabric-loom/$g" jar="$mod/build/libs/retake-$(value "$mod" mod_version).jar"
    export JAVA_HOME=$java21
    s=$(find "$mod/src" -name '* [0-9].*'); [[ -z $s ]] || { echo "$g: copies made by iCloud, delete them first:"; echo "$s"; return 1; }
    (cd "$mod" && ./gradlew -q clean build && ./gradlew -q -I "$here/tools/classpath.gradle" libraries) > "$w/build.txt" 2>&1 || { echo "$g doesn't build:"; cat "$w/build.txt"; return 1; }
    clean "$jar" || return 1
    local libs=$(sed -n 's/^LIBRARIES //p' "$w/build.txt") asm game=$(find "$mod/.gradle/loom-cache" -name 'minecraft-merged-*.jar' ! -name '*sources*' | xargs ls -t | head -1)
    asm=$(tr ':' '\n' <<< "$libs" | grep 'org.ow2.asm/' | tr '\n' ':')
    "$bin/java" -cp "$asm" "$here/tools/SideCheck.java" "$mod/build/classes/java/main" "$game" "$mod/src/main/resources/retake.mixins.json" - "$w/server.txt" > "$w/side.txt" || { echo "$g: a server can't run this:"; cat "$w/side.txt"; return 1; }
    sed "s/^/$g: /" "$w/side.txt"
    cp "$loom/intermediary-v2.tiny" "$w/names/mappings/mappings.tiny"; "$bin/jar" cf "$w/names.jar" -C "$w/names" mappings
    local plain=$(tr ':' '\n' <<< "$libs" | grep -v 'net_fabricmc\|/fabric-[a-z-]*-v[0-9]\|/fabric-api\|renderer-indigo\|mappings.jar\|dev-launch-injector\|fabric-log4j-util' | tr '\n' ':')"$w/names.jar"
    for s in game server; do cp "$jar" "$w/$s/mods/retake.jar"; cp "$(find ~/.gradle/caches/modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api/"$api" -name "fabric-api-$api.jar" | head -1)" "$w/$s/mods/"; done
    (cd "$w/game" && "$bin/java" -Djava.awt.headless=true -Dfabric.noGui=true -Dfabric.gameJarPath="$loom/minecraft-client.jar" -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar") > "$w/game.txt" 2>&1 &
    # A game without OpenGL, as with mods that draw with Vulkan.
    mkdir -p "$w/drawing"; "$bin/javac" -proc:none -d "$w/drawing" "$here"/tools/tests-1.21.11/DryDrawing.java || return 1
    rsync -a "$w/game/" "$w/draw/"; echo '{"schemaVersion":1,"id":"drytest","version":"1","name":"dry"}' > "$w/drawing/fabric.mod.json"; "$bin/jar" cf "$w/draw/mods/tests.jar" -C "$w/drawing" .
    (cd "$w/draw" && "$bin/java" -Djava.awt.headless=true -Dfabric.noGui=true -Dfabric.gameJarPath="$loom/minecraft-client.jar" -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar" DryDrawing) > "$w/drawing.txt" 2>&1 &
    (cd "$w/server" && "$bin/java" -Djava.awt.headless=true -Dfabric.gameJarPath="$loom/minecraft-extracted_server.jar" -Dretake.server="$w/server.txt" -Dretake.start=net.minecraft.class_155.method_36208,net.minecraft.class_2966.method_12851 -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar") > "$w/server-log.txt" 2>&1 &
    wait
    sed -En "s/.*(SERVER [0-9]+ game classes.*)/$g: \1/p" "$w/server-log.txt"; sed -n "s/^RESULT/$g:/p" "$w/game.txt"
    grep -q 'DRYDRAWING 0 wrong' "$w/drawing.txt" && echo "$g: DRYDRAWING 0 wrong of 1" || { echo "$g: without OpenGL the game is gone: $(grep -Eom1 'FATAL.*|Caused by: .*|Exception.*' "$w/drawing.txt")"; return 1; }
    grep -q 'SERVER .* 0 problems' "$w/server-log.txt" && grep -q '^RESULT.* 0 problems' "$w/game.txt" || { echo "$g: something's wrong, see $w"; return 1; }
    echo "$g is fine: $jar"
}

# iCloud's copies in the build folder would end up in the finished file.
clean() { # jar
    local copies=$(unzip -l "$1" | grep ' [0-9]\.[a-z]*$'); [[ -z $copies ]] || { echo "copies made by iCloud in $1:"; echo "$copies"; return 1; }
}

[[ ${1:-} == check ]] || carry
pids=(); only=${2:-}
[[ -n $only && $only != 1.21.11 ]] || { original & pids+=($!); }
for n in $names; do [[ -n $only && $only != $n ]] || { check $n & pids+=($!); }; done
failed=0; for p in $pids; do wait $p || failed=1; done
exit $failed
