#!/usr/bin/env bash
# Runs the client gametest on a private Xvfb display (no window, no focus steal), muted, and fails fast:
# a crashed Minecraft client tends to sit on an error screen until killed, so the log is watched and the whole
# run is torn down as soon as a fatal signature appears.
#
#   scripts/test-client.sh [extra gradle args]      (or `test-client` inside devenv shell)
#
# Full log: fabric-26.2/build/client-gametest.log (override with MCWF_TEST_LOG). Exit code: 0 pass, 1 crash/fail.
set -u
cd "$(dirname "$0")/.."

log=${MCWF_TEST_LOG:-fabric-26.2/build/client-gametest.log}
display=${MCWF_TEST_DISPLAY:-:99}
mkdir -p "$(dirname "$log")"
: > "$log"

# Signatures of a run that will never pass. Kept broad on purpose: a false stop is cheaper than a 20-minute hang.
fatal='Crash Report|Mixin prepare for mod .* failed|MixinApplyError|InvalidMixinException|InvalidInjectionException|Incompatible mods found|NoSuchFieldError|NoSuchMethodError|NoClassDefFoundError|AbstractMethodError|IncompatibleClassChangeError|ExceptionInInitializerError|java\.lang\.AssertionError|Unreported exception thrown|Failed to start the minecraft server|Encountered an unexpected exception|required tests failed'

killtree() {
    local pid=$1 child
    for child in $(pgrep -P "$pid"); do killtree "$child"; done
    kill "$pid" 2>/dev/null
}

Xvfb "$display" -screen 0 1600x900x24 -nolisten tcp >/dev/null 2>&1 &
xvfb=$!
sleep 1

# --no-daemon so the display env reaches the client JVM instead of a daemon started from another shell.
env -u WAYLAND_DISPLAY -u NIRI_SOCKET ALSOFT_DRIVERS=null DISPLAY="$display" XDG_SESSION_TYPE=x11 \
    ./gradlew --no-daemon --console=plain :fabric-26.2:runClientGameTest "$@" >> "$log" 2>&1 &
gradle=$!
trap 'killtree $gradle; kill $xvfb 2>/dev/null' EXIT
tail -n +1 -f --pid="$gradle" "$log" &

status=0
while kill -0 "$gradle" 2>/dev/null; do
    if grep -qE "$fatal" "$log"; then
        sleep 3 # let the stack trace finish writing
        echo
        echo "test-client: FATAL signature in $log, stopping the run:"
        grep -nE "$fatal" "$log" | grep -v 'Error loading class' | head -5
        killtree "$gradle"
        status=1
        break
    fi
    sleep 2
done

if [ "$status" -eq 0 ]; then
    wait "$gradle"
    status=$?
fi
# Keep the screenshots: `runGameTest` (test-server) deletes build/run, theirs included.
shots=fabric-26.2/build/client-gametest-screenshots
rm -rf "$shots" && mkdir -p "$shots"
cp fabric-26.2/build/run/clientGameTest/screenshots/*.png "$shots"/ 2>/dev/null
echo "test-client: screenshots in $shots"
echo "test-client: $([ "$status" -eq 0 ] && echo PASS || echo "FAIL (exit $status)"), log: $log"
exit "$status"
