#!/usr/bin/env python3
"""Tests phone and watch sync with the real apps on two paired emulators. See README.md.

  start     start both emulators
  pair      pair them (once)
  status    show whether they are connected
  cut       disconnect them
  join      connect them again
  install   install the phone and watch APKs:  install PHONE_APK WATCH_APK
  test      run the sync tests (erases ForgeLog's data on both emulators)
"""

import os
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "dev.bishnoi.forgelog.mobile"
COMPANION = "com.google.android.apps.wear.companion"
PHONE_AVD = os.environ.get("PHONE_AVD", "medium_phone")
WATCH_AVD = os.environ.get("WATCH_AVD", "wear34")
GMS_LINK = "am broadcast -a com.google.android.gms.wearable.EMULATOR --es operation"
PORT = "tcp:5601"
SCREENSHOTS = pathlib.Path(__file__).parent / "screenshots"

BENCH = "Barbell Bench Press - Medium Grip"
SHOULDER = "Dumbbell Shoulder Press"
SQUAT = "Barbell Full Squat"


class Failed(Exception):
    pass


ERRORS = (Failed, subprocess.TimeoutExpired)


def wait_for(what, check, seconds=30):
    end = time.monotonic() + seconds
    while True:
        result = check()
        if result:
            return result
        if time.monotonic() > end:
            raise Failed(f"Timed out waiting for {what}")
        time.sleep(0.5)


class Device:
    def __init__(self, name, serial):
        # These commands erase app data, so never run them on a real device.
        if not serial.startswith("emulator-"):
            raise SystemExit(f"{serial} is not an emulator")
        self.name, self.serial = name, serial

    def adb(self, *args, check=True):
        result = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, text=True, timeout=120)
        if check and result.returncode != 0:
            raise Failed(f"{self.name}: adb {' '.join(args)}: {result.stderr.strip() or result.stdout.strip()}")
        return result.stdout

    def shell(self, command, check=True):
        return self.adb("shell", command, check=check)

    def booted(self):
        return self.shell("getprop sys.boot_completed", check=False).strip() == "1"

    # Screen

    def nodes(self):
        # Fails now and then while the screen is changing, so the callers retry.
        self.shell("rm -f /sdcard/e2e.xml; uiautomator dump /sdcard/e2e.xml", check=False)
        try:
            return [n.attrib for n in ET.fromstring(self.shell("cat /sdcard/e2e.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def find(self, label):
        """The first element whose id, text or description is `label`, or starts with it if it ends in *."""
        def matches(value):
            return value.startswith(label[:-1]) if label.endswith("*") else value == label

        nodes = self.nodes()
        if any(n.get("text", "").endswith("isn't responding") for n in nodes):
            # Android shows this over the app when an emulator is busy, mostly just after it starts.
            nodes = [n for n in nodes if n.get("text") == "Wait"]
            if nodes:
                self.tap_node(nodes[0])
            return None
        for node in nodes:
            if any(matches(node.get(k, "")) for k in ("resource-id", "text", "content-desc")):
                return node
        return None

    def see(self, label, seconds=30):
        return wait_for(f"{label!r} on the {self.name}", lambda: self.find(label), seconds)

    def gone(self, label, seconds=30):
        def check():
            nodes = self.nodes()
            return nodes and not any(label in (n.get("text"), n.get("content-desc")) for n in nodes)

        wait_for(f"{label!r} to disappear from the {self.name}", check, seconds)

    def tap(self, label):
        self.tap_node(self.see(label))

    def tap_node(self, node):
        left, top, right, bottom = map(int, re.findall(r"\d+", node["bounds"]))
        self.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
        time.sleep(0.7)

    def type(self, label, text):
        self.tap(label)
        self.shell(f"input text '{text}'")

    def hide_keyboard(self):
        if "mInputShown=true" in self.shell("dumpsys input_method"):
            self.back()

    def back(self):
        self.shell("input keyevent KEYCODE_BACK")
        time.sleep(0.7)

    def scroll_to(self, label):
        for _ in range(8):
            if self.find(label):
                return
            self.shell("input swipe 227 330 227 130 300")
        raise Failed(f"Could not scroll to {label!r} on the {self.name}")

    def open_app(self):
        launcher = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        activity = self.shell(f"cmd package resolve-activity --brief {launcher} {PACKAGE}").split()[-1]
        self.shell(f"am start {launcher} -n {activity}")

    def screenshot(self, name):
        SCREENSHOTS.mkdir(exist_ok=True)
        png = subprocess.run(["adb", "-s", self.serial, "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
        (SCREENSHOTS / f"{name}-{self.name}.png").write_bytes(png.stdout)


phone = Device("phone", os.environ.get("PHONE_SERIAL", "emulator-5554"))
watch = Device("watch", os.environ.get("WATCH_SERIAL", "emulator-5556"))


# Connection


def connected():
    return "true,true]" in watch.shell(f"{GMS_LINK} get-pairing-status")


def online():
    return subprocess.run(
        ["adb", "-s", phone.serial, "shell", "ping -c 1 -W 2 8.8.8.8"], capture_output=True, timeout=30
    ).returncode == 0


def refresh_link():
    watch.shell(f"{GMS_LINK} refresh-emulator-connection")


def cut():
    # Without the phone's network off too, Google would keep them in sync through the cloud.
    phone.shell("svc wifi disable; svc data disable")
    watch.adb("reverse", "--remove", PORT, check=False)
    phone.adb("forward", "--remove", PORT, check=False)
    refresh_link()
    wait_for("the emulators to disconnect", lambda: not connected() and not online())


def join():
    phone.shell("svc wifi enable; svc data enable")
    phone.adb("forward", PORT, PORT)
    watch.adb("reverse", PORT, PORT)
    refresh_link()
    wait_for("the emulators to connect", connected, 60)


# Commands


def start():
    home = os.environ.get("ANDROID_HOME") or pathlib.Path.home() / "Library/Android/sdk"
    for device, avd in ((phone, PHONE_AVD), (watch, WATCH_AVD)):
        if not device.booted():
            port = device.serial.removeprefix("emulator-")
            subprocess.Popen(
                [f"{home}/emulator/emulator", "-avd", avd, "-port", port],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True,
            )
    for device in (phone, watch):
        wait_for(f"the {device.name} to start", device.booted, 180)
    print("Both emulators are running")


def pair():
    if "versionName" not in phone.shell(f"dumpsys package {COMPANION}"):
        raise Failed("Install Google Pixel Watch from the Play Store on the phone emulator first (see README.md)")
    phone.adb("forward", PORT, PORT)
    watch.adb("reverse", PORT, PORT)
    refresh_link()
    paired = "Peer:[null" not in watch.shell(f"{GMS_LINK} get-pairing-status")
    if paired:
        wait_for("the paired emulators to connect", connected, 60)
    else:
        node = re.search(r"local: (\S+)", watch.shell("dumpsys activity service WearableService")).group(1)
        phone.shell(f"pm grant {COMPANION} android.permission.BLUETOOTH_CONNECT")
        phone.shell(f"am start -n {COMPANION}/.EmulatorActivity --es emulator-name {WATCH_AVD} --es emulator-id {node}")
        print("Accept the terms on the phone emulator...")
        wait_for("the pairing", connected, 300)
        phone.shell(f"am force-stop {COMPANION}")  # the rest of its setup is not needed
    print("Paired and connected")


def install(phone_apk, watch_apk):
    for device, apk in ((phone, phone_apk), (watch, watch_apk)):
        # Uninstall first: a build signed with another key cannot replace the installed one.
        device.adb("uninstall", PACKAGE, check=False)
        device.adb("install", apk)
    print("Installed")


# Tests


def add_starter_routine(name):
    phone.tap(f"Starter routine {name}*")
    phone.tap("starter-routine-create")
    phone.tap("Save")
    phone.see(f"Start routine {name}")
    watch.see(name, 60)


def prepare():
    join()
    phone.shell(f"am force-stop {COMPANION}")
    for device in (phone, watch):
        device.shell(f"pm clear {PACKAGE}")
        device.shell("input keyevent KEYCODE_WAKEUP")
        device.open_app()
    phone.type("onboarding-name-input", "Tester")
    phone.hide_keyboard()
    phone.tap("onboarding-continue")
    add_starter_routine("Push Day")
    add_starter_routine("Leg Day")


def start_on_phone(name):
    phone.tap("Workout")
    phone.tap(f"Start routine {name}")
    phone.see("Discard workout")


def finish_on_phone():
    phone.tap("Finish")
    phone.tap("finish-without-routine")


def expect_history(*names):
    phone.tap("History")
    phone.see(f"Open workout {names[0]}" if names else "History")

    def shown():
        found = [n.get("content-desc", "") for n in phone.nodes()]
        return [d.removeprefix("Open workout ") for d in found if d.startswith("Open workout ")]

    wait_for(f"the history to be {list(names)} (it is {shown()})", lambda: shown() == list(names), 10)


def expect_done_sets(workout, *expected):
    """Checks exactly which sets are done, as (exercise, set number)."""
    phone.tap("History")
    phone.tap(f"Open workout {workout}")
    phone.see("Done")
    texts = [n["text"] for n in phone.nodes() if n.get("text")]
    done, exercise = [], None
    for index, text in enumerate(texts):
        # An exercise is its name, then for each set: number, values, Done or Skipped.
        if texts[index + 1 : index + 2] == ["1"]:
            exercise = text
        elif text == "Done":
            done.append((exercise, int(texts[index - 2])))
    if done != list(expected):
        raise Failed(f"The finished sets of {workout} are {done}, expected {list(expected)}")
    phone.back()


def tick_on_watch(exercise):
    watch.tap(exercise)
    watch.tap("✓")
    watch.back()
    watch.see("1/3 sets")


def test_finish():
    """A set ticked on each device while apart: both survive when the watch finishes."""
    start_on_phone("Push Day")
    watch.see("Resume Workout", 60)
    watch.tap("Resume Workout")
    cut()
    phone.tap(f"Complete set 1 for {BENCH}")
    phone.see(f"Uncomplete set 1 for {BENCH}")
    tick_on_watch(SHOULDER)
    watch.scroll_to("Finish Workout")
    watch.tap("Finish Workout")
    watch.see("Push Day")
    phone.see("Discard workout")  # the phone cannot know yet
    join()
    phone.see("Start Empty Workout", 60)
    expect_history("Push Day")
    expect_done_sets("Push Day", (BENCH, 1), (SHOULDER, 1))


def test_discard():
    """Discarded on the phone while apart: it goes away on the watch and never reaches the history."""
    start_on_phone("Push Day")
    watch.see("Resume Workout", 60)
    cut()
    phone.tap("Discard workout")
    phone.tap("Discard")
    phone.see("Start Empty Workout")
    watch.see("Resume Workout")  # the watch cannot know yet
    join()
    watch.gone("Resume Workout", 60)
    expect_history("Push Day")


def start_different_workouts():
    """Push Day on the phone and Leg Day on the watch while apart, one set done in each."""
    cut()
    start_on_phone("Push Day")
    phone.tap(f"Complete set 1 for {BENCH}")
    phone.see(f"Uncomplete set 1 for {BENCH}")
    watch.scroll_to("Leg Day")
    watch.tap("Leg Day")
    watch.tap("Start Workout")
    tick_on_watch(SQUAT)
    join()
    phone.see("Which workout do you want to keep?", 60)
    watch.see(SQUAT)  # nothing changes on the watch until the phone's answer


def test_keep_watch():
    """A different workout on each while apart, and the phone keeps the watch's."""
    start_different_workouts()
    phone.tap("Keep watch")
    phone.see(f"Uncomplete set 1 for {SQUAT}")
    watch.see(SQUAT)
    finish_on_phone()
    phone.see("Start Empty Workout")
    watch.gone(SQUAT, 60)
    watch.gone("Resume Workout", 60)
    expect_history("Leg Day", "Push Day")  # this Push Day is from test_finish
    expect_done_sets("Leg Day", (SQUAT, 1))


def test_keep_phone():
    """A different workout on each while apart, and the phone keeps its own."""
    start_different_workouts()
    phone.tap("Keep phone")
    phone.see(f"Uncomplete set 1 for {BENCH}")
    watch.gone(SQUAT, 60)
    watch.see("Resume Workout")  # Push Day, now on the watch too
    finish_on_phone()
    phone.see("Start Empty Workout")
    watch.gone("Resume Workout", 60)
    expect_history("Push Day", "Leg Day", "Push Day")
    expect_done_sets("Push Day", (BENCH, 1))


def test():
    prepare()
    for run in (test_finish, test_discard, test_keep_watch, test_keep_phone):
        name = run.__name__
        try:
            run()
        except ERRORS as error:
            for cleanup in (lambda: phone.screenshot(name), lambda: watch.screenshot(name), join):
                try:
                    cleanup()
                except (*ERRORS, OSError) as problem:
                    print(f"Could not clean up: {problem}")
            # The tests build on each other, so stop here.
            raise Failed(f"FAILED {name}: {error}\nScreenshots are in {SCREENSHOTS}") from None
        print(f"PASSED {name}", flush=True)


def status():
    print("Connected" if connected() else "Not connected")


COMMANDS = {f.__name__: f for f in (start, pair, status, cut, join, install, test)}

if __name__ == "__main__":
    command, *arguments = sys.argv[1:] or ["help"]
    if command not in COMMANDS or len(arguments) != (2 if command == "install" else 0):
        sys.exit(__doc__)
    try:
        COMMANDS[command](*arguments)
    except ERRORS as error:
        sys.exit(str(error))
