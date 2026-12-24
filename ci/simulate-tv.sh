#!/usr/bin/env bash
# Runs the TV simulation on the running emulator, see .github/workflows/tv-simulation.yml
set -u
APP=com.lagradost.cloudstream3
TEST=$APP.test
RUNNER=$TEST/androidx.test.runner.AndroidJUnitRunner
FAILED=0

# A Fire TV Stick 4K Plus has four small cores at 2.0 GHz, each about an eighth as fast as one of
# this machine. Every virtual core gets that share of a real one, a millisecond at a time.
slow_down() {
  local share_ms=$1
  local pid cg=/sys/fs/cgroup/emulator n=0
  pid=$(pgrep -f 'qemu-system' | head -n 1)
  echo "+cpu" | sudo tee /sys/fs/cgroup/cgroup.subtree_control > /dev/null
  sudo mkdir -p $cg && echo "$pid" | sudo tee $cg/cgroup.procs > /dev/null
  for task in /proc/"$pid"/task/*; do
    local name; name=$(cat "$task/comm")
    case "$name" in
      *CPU*|*cpu*|*KVM*)
        sudo mkdir -p $cg/core$n
        echo threaded | sudo tee $cg/core$n/cgroup.type > /dev/null
        echo "+cpu" | sudo tee $cg/cgroup.subtree_control > /dev/null
        echo "1000 $share_ms" | sudo tee $cg/core$n/cpu.max > /dev/null
        basename "$task" | sudo tee $cg/core$n/cgroup.threads > /dev/null && echo "slowed $name"
        n=$((n + 1)) ;;
    esac
  done
  echo "$n virtual cores slowed down"
  [ "$n" -gt 0 ] || { echo "Threads of the emulator:"; cat /proc/"$pid"/task/*/comm | sort | uniq -c; }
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
  adb logcat -c; set_speed "$share"
  timeout 900 adb shell am instrument -w "$@" $RUNNER | tee "sim/$version-$name-instrument.txt" | tail -n 25
  grep -q "^OK" "sim/$version-$name-instrument.txt" || {
    FAILED=1; echo "!!! $version $name failed"
    adb exec-out screencap -p > "sim/$version-$name.png"
    adb logcat -d > "sim/$version-$name-full.txt"
  }
  full_speed
  adb logcat -d -s SIM AndroidRuntime > "sim/$version-$name.txt"
  grep -h 'RESULT\|CPU' "sim/$version-$name.txt" | sed 's/.*SIM *: //'
}

adb shell getprop ro.build.version.release; adb shell cat /proc/meminfo | head -n 2
adb shell settings put global package_verifier_enable 0
slow_down 8000
full_speed

SIM="$APP.simulation"
for version in old new; do
  [ -d sim/$version ] || continue
  echo "=========== $version"
  adb uninstall $APP > /dev/null 2>&1; adb uninstall $TEST > /dev/null 2>&1
  for apk in sim/$version/*.apk; do adb install -g -t "$apk" || adb install -t "$apk"; done
  # Fire OS compiles apps when they are installed
  adb shell cmd package compile -m speed -f $APP
  if [ "$version" = new ]; then
    run new components 2000 -e class $SIM.ComponentSimulationTest
  fi
  run $version smooth1 8000 -e class $SIM.TvSimulationTest
  run $version smooth2 8000 -e class $SIM.TvSimulationTest
  run $version profile 8000 -e class $SIM.TvSimulationTest -e profile true
done
exit $FAILED
