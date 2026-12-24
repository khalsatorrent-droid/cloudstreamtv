#!/usr/bin/env bash
# Runs the TV simulation on the running emulator, see .github/workflows/tv-simulation.yml
set -u
APP=com.lagradost.cloudstream3
TEST=$APP.test
RUNNER=$TEST/androidx.test.runner.AndroidJUnitRunner
FAILED=0

# A Fire TV Stick 4K Plus has four small cores at 2.0 GHz, each about a sixth as fast as one of
# this machine. Every virtual core gets that share of a real one, a millisecond at a time.
slow_down() {
  local share_ms=$1
  local pid cg=/sys/fs/cgroup/emulator n=0
  pid=$(pgrep -f 'qemu-system' | head -n 1)
  echo "+cpu" | sudo tee /sys/fs/cgroup/cgroup.subtree_control > /dev/null
  sudo mkdir -p $cg && echo "$pid" | sudo tee $cg/cgroup.procs > /dev/null
  for task in /proc/"$pid"/task/*; do
    # Only the threads that run virtual cores have spent time in the guest
    local guest; guest=$(sed 's/.*) //' "$task/stat" | cut -d ' ' -f 41)
    [ "${guest:-0}" -gt 0 ] || continue
    sudo mkdir -p $cg/core$n
    echo threaded | sudo tee $cg/core$n/cgroup.type > /dev/null
    echo "+cpu" | sudo tee $cg/cgroup.subtree_control > /dev/null
    echo "1000 $share_ms" | sudo tee $cg/core$n/cpu.max > /dev/null
    basename "$task" | sudo tee $cg/core$n/cgroup.threads > /dev/null && n=$((n + 1))
  done
  echo "$n virtual cores slowed down"
}

full_speed() {
  for f in /sys/fs/cgroup/emulator/core*/cpu.max; do
    [ -e "$f" ] && echo "max 100000" | sudo tee "$f" > /dev/null
  done
}

set_speed() {
  for f in /sys/fs/cgroup/emulator/core*/cpu.max; do
    [ -e "$f" ] && echo "1000 $1" | sudo tee "$f" > /dev/null
  done
}

run() { # version, name, share, extra arguments
  local version=$1 name=$2 share=$3; shift 3
  adb shell am force-stop $APP; adb shell pm clear $APP > /dev/null
  # The app asks for it when it starts, and the question covers it. "clear" takes it away again
  for permission in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
    adb shell pm grant $APP android.permission.$permission
  done
  adb logcat -c; set_speed "$share"
  timeout 900 adb shell am instrument -w "$@" $RUNNER | tee "sim/$version-$name-instrument.txt" | tail -n 25
  local ok=0
  grep -q "^OK" "sim/$version-$name-instrument.txt" || {
    ok=1; FAILED=1; echo "!!! $version $name failed"
    full_speed
    adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'
    adb exec-out screencap -p > "sim/$version-$name.png"
    # Small enough to look at from the log alone
    command -v ffmpeg > /dev/null && ffmpeg -y -loglevel error -i "sim/$version-$name.png" -vf scale=640:-1 -q:v 9 /tmp/shot.jpg &&
      { echo "SCREENSHOT-BEGIN $version-$name"; base64 -w 0 /tmp/shot.jpg; echo; echo "SCREENSHOT-END"; }
    adb logcat -d > "sim/$version-$name-full.txt"
    echo "--- log of the app"
    local pid; pid=$(grep -m 1 ' SIM ' "sim/$version-$name-full.txt" | awk '{print $3}')
    awk -v p="${pid:-none}" '$3 == p' "sim/$version-$name-full.txt" | grep -v ' SIM \|TestRunner' |
      grep -E ' [EWF] |System.err|ApiError|PluginManager|SyncAPI' | head -n 120 | cut -c 20-260
    echo "--- log"
    grep -E ' [EWF] |ActivityTaskManager|ANR' "sim/$version-$name-full.txt" | grep -vE 'dex2oat|CPU variant|chatty|gralloc|netmgr|wifi' |
      tail -n 90 | cut -c 20-260
  }
  full_speed
  adb logcat -d -s SIM AndroidRuntime > "sim/$version-$name.txt"
  grep -h 'SIM *:' "sim/$version-$name.txt" | sed 's/.*SIM *: //'
  adb logcat -d | grep -m 2 'Found duplicate' | cut -c 20-200
  grep -h 'E AndroidRuntime' "sim/$version-$name.txt" | cut -c 32- | head -n 40
  return $ok
}

adb shell getprop ro.build.version.release; adb shell cat /proc/meminfo | head -n 2
adb shell settings put global package_verifier_enable 0
adb logcat -G 16M
# Same layout as a 1080p TV, with a quarter of the pixels. The machine has no graphics chip, and
# drawing them all by itself took longer than anything the app does
adb shell wm size 960x540
adb shell wm density 160
SLOW=6000
slow_down $SLOW
full_speed

SIM="$APP.simulation"
install() { # version
  version=$1
  [ -d "sim/$version" ] || return 1
  echo "=========== $version"
  adb uninstall $APP > /dev/null 2>&1; adb uninstall $TEST > /dev/null 2>&1
  for apk in sim/$version/*.apk; do
    adb install --no-incremental -g -t "$apk" || adb install -t "$apk"
  done
  # Fire OS compiles apps when they are installed
  adb shell cmd package compile -m speed -f $APP
}

works() { # At full speed, to see that everything works
  run $version check 1000 -e class $SIM.TvSimulationTest
  grep -q 'DONE' "sim/$version-check.txt"
}

smooth() { run $version "smooth$1" $SLOW -e class $SIM.TvSimulationTest; }
profile() { run $version profile $SLOW -e class $SIM.TvSimulationTest -e profile true; }

# In turns, so that a machine that gets slower or faster meanwhile does the same to both
if install new; then
  run new components 2000 -e class $SIM.ComponentSimulationTest
  works && smooth 1 && smooth 2
fi
if install old; then
  works && smooth 1 && smooth 2 && smooth 3 && smooth 4 && profile
fi
if install new; then
  smooth 3 && smooth 4 && profile
fi
exit $FAILED
