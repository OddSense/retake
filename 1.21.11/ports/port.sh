#!/bin/zsh
# Carries every change made to Retake (1.21.11) into its 26.3 and 26.4 ports, then builds and checks both:
#   ports/port.sh          carry the changes over, build, check
#   ports/port.sh check    only build and check, for after a change made by hand
#
# base/ is the 1.21.11 code as it was last carried over, already with the names 26.x uses. The difference between that
# and today's code is merged into each port, so what's special about a port stays as it is. Where a change touches a
# line that's different in a port, the port's file gets <<<<<<< marks and this stops: fix those, then run "check".
#
# The check opens no game: it hooks the mod onto the real game code, copies and restores one of everything a save can
# hold, and tries out luck, shared data, block updates, chunks, the minds of mobs, the game's clock over a few rewinds, the
# gliding cursor, going back by seconds, clicking faster than the game ticks, and friends in the world.
set -u
here="${0:A:h}"; mod="${here:h}"; desktop="${mod:h}"
names=(26.3 26.4); typeset -A folder game reach
# On GitHub the three versions lie next to each other in folders of just their number.
for n in $names; do folder[$n]="$desktop/Retake ($n)"; [[ -d "${folder[$n]}" ]] || folder[$n]="$desktop/$n"; done
java21=$(/usr/libexec/java_home -v 21); java25=$(/usr/libexec/java_home -v 25)
# Everything temporary goes in here. macOS clears it by itself.
work=$(mktemp -d -t retake-ports)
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
    sed -i '' 's/protected void init()/public void init()/' "$w/java/com/studiobing/retake/ui/SavesScreen.java"
    "$bin/javac" -g -proc:none -nowarn -encoding UTF-8 -cp "$w/open.jar:$libs" -d "$w/classes" "$w"/java/**/*.java > "$w/compile.txt" 2>&1 || { echo "$n doesn't compile:"; grep -A3 error "$w/compile.txt" | sed "s|$w/java|$port/src/main/java|"; return 1; }
    "$bin/java" -cp "$asm" "$here/tools/AwGen.java" "$loom/minecraft-merged.jar" "$w/classes" official > "$w/widener" 2> "$w/widener.txt" || { cat "$w/widener.txt"; return 1; }
    cmp -s "$w/widener" "$port/src/main/resources/retake.accesswidener" || cp "$w/widener" "$port/src/main/resources/retake.accesswidener"

    (cd "$port" && ./gradlew -q clean build) > "$w/build.txt" 2>&1 || { echo "$n doesn't build:"; cat "$w/build.txt"; return 1; }
    local jar="$port/build/libs/retake-$(value "$port" mod_version).jar"; cp "$jar" "$w/run/mods/retake.jar"
    cp "$(find ~/.gradle/caches/modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api/"$api" -name "fabric-api-$api.jar" | head -1)" "$w/run/mods/"
    "$bin/javac" -proc:none -nowarn -encoding UTF-8 -cp "$w/open.jar:$w/classes:$libs" -d "$w/tests" "$here"/tools/tests/*.java > "$w/tests.txt" 2>&1 || { echo "$n: the tests don't compile:"; grep -A3 error "$w/tests.txt"; return 1; }
    echo '{"schemaVersion":1,"id":"drytest","version":"1","name":"dry"}' > "$w/tests/fabric.mod.json"; "$bin/jar" cf "$w/run/mods/tests.jar" -C "$w/tests" .
    # Every class a save can reach, for the first test.
    local s=net.minecraft.world.entity.Entity,net.minecraft.world.level.block.entity.BlockEntity,net.minecraft.server.level.ServerLevel,net.minecraft.world.level.saveddata.SavedData,net.minecraft.server.ServerScoreboard,net.minecraft.server.bossevents.CustomBossEvents,net.minecraft.server.ServerTickRateManager,net.minecraft.server.network.ServerGamePacketListenerImpl
    local c=net.minecraft.client.multiplayer.ClientLevel,net.minecraft.client.multiplayer.MultiPlayerGameMode,net.minecraft.client.gui.Hud,net.minecraft.client.particle.ParticleEngine,net.minecraft.client.gui.components.toasts.ToastManager,net.minecraft.client.multiplayer.chat.ChatListener,net.minecraft.client.sounds.MusicManager,net.minecraft.client.multiplayer.ClientPacketListener,net.minecraft.client.Camera,net.minecraft.client.renderer.LightmapRenderStateExtractor,net.minecraft.client.resources.sounds.SoundInstance,net.minecraft.client.renderer.item.properties.numeric.NeedleDirectionHelper
    "$bin/java" -cp "$asm" "$here/tools/Reach.java" "$loom/minecraft-merged.jar" "$s,$c" "$w/reach.txt" "$w/classes:$loom/minecraft-merged.jar:$libs" > "$w/reach-log.txt" 2>&1 || { cat "$w/reach-log.txt"; return 1; }

    local plain=$(tr ':' '\n' <<< "$libs" | grep -v 'net.fabricmc.fabric-api\|dev-launch-injector\|fabric-log4j-util' | tr '\n' ':') t bad=0; local -a args
    for t in DryWorld DryRun DryChunks DryMobs DryClock DryCursor DryTrail DryPlace DryParty; do
        args=(); [[ $t == DryRun ]] && args=("$w/reach.txt")
        rsync -a "$w/run/" "$w/$t/"
        (cd "$w/$t" && "$bin/java" -Djava.awt.headless=true -Dfabric.noGui=true -Dfabric.gameJarPath="$loom/minecraft-client.jar" -cp "$plain" "$here/tools/KnotCheck.java" "$g" "$jar" $t $args) > "$w/$t.txt" 2>&1 &
    done
    wait
    grep -h '^RESULT' "$w/DryRun.txt" | sed "s/^RESULT/$n:/"; sed -n "s/.*\[STDOUT\]: \(DRY.*\)/$n: \1/p" "$w"/Dry*.txt; sed -n "s/^DRYCURSOR/$n: DRYCURSOR/p" "$w/DryCursor.txt"; sed -En "s/^(DRY|WRONG)/$n: \\1/p" "$w/DryTrail.txt" "$w/DryParty.txt"
    grep -q '^RESULT.* 0 problems' "$w/DryRun.txt" && grep -q 'DRYWORLD 0 wrong' "$w/DryWorld.txt" && grep -q 'DRYCHUNKS 0 wrong' "$w/DryChunks.txt" && grep -q 'DRYMOBS 0 wrong' "$w/DryMobs.txt" && grep -q 'DRYCLOCK 0 wrong' "$w/DryClock.txt" && grep -q 'DRYCURSOR 0 wrong' "$w/DryCursor.txt" && grep -q 'DRYTRAIL 0 wrong' "$w/DryTrail.txt" && grep -q 'DRYPLACE 0 wrong' "$w/DryPlace.txt" && grep -q 'DRYPARTY 0 wrong' "$w/DryParty.txt" && grep -q 'DRYRUN .* 0 bad' "$w/DryRun.txt" || { echo "$n: something's wrong, see $w"; return 1; }
    echo "$n is fine: $jar"
}

[[ ${1:-} == check ]] || carry
pids=(); for n in $names; do check $n & pids+=($!); done
failed=0; for p in $pids; do wait $p || failed=1; done
exit $failed
