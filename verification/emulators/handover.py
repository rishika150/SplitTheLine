#!/usr/bin/env python3
"""Plays the handover from A to E to F on Android emulators, through their screens and cameras.

Whatever one phone shows is photographed and held in front of the other one's camera. Nothing else
connects them, and their networks are off. At most two emulators run at the same time.

It needs the Android SDK, the image of SYSTEM below, and a debug build of the scanner app. See
docs/scanner.md. Everything it makes is in build/emulators. Emulators are not phones: this shows
nothing about real cameras, secure hardware or a loss of power.
"""

import concurrent.futures
import hashlib
import html
import os
import pathlib
import re
import shutil
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
WORK = ROOT / "build" / "emulators"
AVDS = ROOT / "build" / "avd"
SDK = pathlib.Path(os.environ.get("ANDROID_HOME", pathlib.Path.home() / "Library/Android/sdk"))
SYSTEM = "system-images;android-37.0;google_apis_playstore;arm64-v8a"
APK = ROOT / "scanner/build/outputs/apk/debug/scanner-debug.apk"
FIXTURE = ROOT / "organizer-fixture/build/install/organizer-fixture/bin/organizer-fixture"
APP = "splittheline.scanner"
PIN = "2580"  # Only ever set on these emulators.
MEMORY_MB = 2048


def run(*command, **options):
    return subprocess.run([str(part) for part in command], check=True, capture_output=True, **options)


class Phone:
    def __init__(self, name, port):
        self.name, self.port, self.avd = name, port, f"door-{name}"
        self.camera = WORK / f"camera-{name}.png"
        self.process = None
        self.last = None
        self.pictures = 0

    def adb(self, *arguments, check=True, timeout=120):
        result = subprocess.run(
            [SDK / "platform-tools/adb", "-s", f"emulator-{self.port}", *map(str, arguments)],
            capture_output=True, check=check, timeout=timeout)
        return result.stdout.decode(errors="replace")

    def shell(self, command, check=True):
        return self.adb("shell", command, check=check)

    def create(self):
        folder = AVDS / f"{self.avd}.avd"
        if folder.exists():
            return
        AVDS.mkdir(parents=True, exist_ok=True)
        run(SDK / "cmdline-tools/latest/bin/avdmanager", "create", "avd", "-n", self.avd, "-k", SYSTEM,
            "-d", "medium_phone", input=b"no\n", env={**os.environ, "ANDROID_AVD_HOME": str(AVDS)})
        config = folder / "config.ini"
        lines = [line for line in config.read_text().splitlines()
                 if not line.startswith(("hw.ramSize", "disk.dataPartition.path"))]
        config.write_text("\n".join(lines + [f"hw.ramSize={MEMORY_MB}", ""]))

    def start(self):
        hold(self, None)
        with open(WORK / f"{self.avd}.log", "w") as log:
            self.process = subprocess.Popen(
                [SDK / "emulator/emulator", "-avd", self.avd, "-port", str(self.port), "-no-window",
                 "-no-audio", "-no-boot-anim", "-no-snapshot", "-no-metrics",
                 "-camera-back", f"imagefile:{self.camera}"],
                stdout=log, stderr=log, env={**os.environ, "ANDROID_AVD_HOME": str(AVDS)})

    def ready(self, new=False):
        """A new phone has no app, no records and no key, so that an earlier run cannot help."""
        wait(f"{self.name} has started", 180,
             lambda: self.shell("getprop sys.boot_completed", check=False).strip() == "1")
        self.shell("settings put global window_animation_scale 0;"
                   "settings put global transition_animation_scale 0;"
                   "settings put global animator_duration_scale 0;"
                   "cmd connectivity airplane-mode enable; svc wifi disable; svc data disable;"
                   "svc power stayon true")
        if new:
            self.adb("uninstall", APP, check=False)
            if "Success" not in self.adb("install", "-t", APK):
                raise SystemExit("cannot install the app. Build it first")
        self.shell(f"locksettings set-pin {PIN}", check=False)
        self.shell(f"pm grant {APP} android.permission.CAMERA")
        self.unlock()
        self.open()

    def unlock(self):
        self.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; sleep 1.5")
        if "isKeyguardShowing=true" in self.shell("dumpsys window | grep isKeyguardShowing=; true") \
                or "mDreamingLockscreen=true" in self.shell("dumpsys window | grep mDreaming; true"):
            self.shell(f"input text {PIN}; input keyevent ENTER; sleep 1.5")

    def open(self):
        # Until somebody has unlocked a phone that has just started, Android says that there is no such app. The
        # first attempt to unlock it may have come before the lock screen was ready for it.
        def opens():
            if "Status: ok" in self.shell(f"am start -W -n {APP}/.MainActivity", check=False):
                return True
            self.unlock()
            return False

        wait(f"the app opens on {self.name}", 60, opens)

    def stop(self):
        """Switched off properly, as somebody would."""
        self.shell("sync")
        self.adb("emu", "kill", check=False)
        self.process.wait(timeout=60)
        self.process = None

    def kill_app(self):
        """No warning for the app, and no chance to save anything."""
        self.shell(f"run-as {APP} kill -9 $(pidof {APP})")
        wait("the app is dead", 10, lambda: not self.shell(f"pidof {APP}", check=False).strip())
        self.open()

    def nodes(self):
        found = []
        try:
            screen = self.adb("exec-out", "uiautomator", "dump", "/dev/tty", check=False, timeout=20)
        except subprocess.TimeoutExpired:
            return found  # The phone is busy. Whoever asks tries again.
        for node in re.findall(r"<node [^>]*>", screen):
            text = re.search(r' text="([^"]*)"', node)[1] or re.search(r'content-desc="([^"]*)"', node)[1]
            if text:
                box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
                found.append((html.unescape(text).replace("\u00a0", " "), tuple(map(int, box.groups()))))
        return found

    def texts(self):
        return [text for text, _ in self.nodes()]

    def sees(self, *wanted, seconds=60):
        """Waits until every one of these is on the screen, and nothing contradicts it."""
        last = []

        def shown():
            last[:] = self.texts()
            return all(any(part in text for text in last) for part in wanted)

        try:
            wait("", seconds, shown)
        except TimeoutError:
            self.picture("unexpected")
            raise RuntimeError(f"FAILED: {self.name} should show {wanted}, but shows {last}") from None
        return last

    def tap(self, text):
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            nodes = self.nodes()
            boxes = [box for found, box in nodes if found == text] or \
                [box for found, box in nodes if text in found]
            if boxes:
                left, top, right, bottom = boxes[0]
                self.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
                return
            if text != "Unlock" and any(found == "Locked" for found, _ in nodes):
                # Nobody has used the app for two minutes. A volunteer would unlock it and go on.
                print(f"  {self.name}  had locked itself")
                self.tap("Unlock")
                time.sleep(2)
                self.shell(f"input text {PIN}; input keyevent ENTER")
                wait(f"{self.name} is unlocked", 30, lambda: "Locked" not in self.texts())
        self.picture("unexpected")
        raise SystemExit(f"FAILED: {self.name} has nothing to tap that says {text!r}: {self.texts()}")

    def picture(self, what):
        """The emulator's own picture. The app does not allow screenshots."""
        folder = WORK / f"screen-{self.name}"
        shutil.rmtree(folder, ignore_errors=True)
        folder.mkdir(parents=True)
        self.adb("emu", "screenrecord", "screenshot", folder)
        wait("the picture is there", 10, lambda: any(f.stat().st_size for f in folder.glob("*.png")))
        time.sleep(0.2)
        self.pictures += 1
        target = WORK / "pictures" / f"{self.name}-{self.pictures:02d}-{what}.png"
        target.parent.mkdir(exist_ok=True)
        next(folder.glob("*.png")).rename(target)
        return target

    def scan(self, picture, *wanted, name):
        """From the door: the camera only looks at its file when it is opened."""
        for step in ((None, picture) if picture == self.last else (picture,)):
            # A copy only counts as the next ticket once the first one has been taken away.
            hold(self, step)
            self.tap("About this phone")
            self.tap("Back")
            if step is None:
                self.sees("Show a ticket")
                time.sleep(2)
        self.last = picture
        shown = self.sees(*wanted)
        self.picture(name)
        if any(text == "Admit" for text in shown) != (wanted[0] == "Admit"):
            raise SystemExit(f"FAILED: {self.name} shows {shown}")
        hold(self, None)
        print(f"  {self.name}  {name}: {' · '.join(wanted)}")
        self.tap("Next ticket")

    def database(self, folder):
        folder.mkdir(parents=True, exist_ok=True)
        self.shell(f"am force-stop {APP}")
        for suffix in ("", "-wal"):
            target = folder / f"{self.name}.db{suffix}"
            with open(target, "wb") as out:
                subprocess.run([SDK / "platform-tools/adb", "-s", f"emulator-{self.port}", "exec-out",
                                "run-as", APP, "cat", f"databases/scanner.db{suffix}"], stdout=out, check=True)


def wait(what, seconds, condition):
    deadline = time.monotonic() + seconds
    while not condition():
        if time.monotonic() > deadline:
            raise TimeoutError(what)
        time.sleep(0.3)


def hold(phone, picture):
    run("java", ROOT / "verification/emulators/Frame.java", phone.camera, *([picture] if picture else []))


def together(task, *phones):
    with concurrent.futures.ThreadPoolExecutor(len(phones)) as pool:
        for result in [pool.submit(task, phone) for phone in phones]:
            result.result()


def say(text):
    print(f"\n{text}  [{time.monotonic() - STARTED:.0f} s]", flush=True)


def join(phone, event):
    hold(phone, event / "event.png")
    phone.tap("Scan the event code")
    phone.sees("Is this your event?", EVENT)
    phone.picture("event")
    phone.tap("The numbers are the same")
    phone.sees("Joined the event")
    hold(phone, event / "start.png")
    phone.tap("Scan the opening code")
    phone.sees("Take the last code away")
    hold(phone, None)
    print(f"  {phone.name}  joined and opened")


def ask(to, source):
    to.tap("Lanes and handover")
    to.tap("Take over a lane")
    to.tap("Blue 02")
    to.sees("Who has Blue 02?")
    to.tap(source.name)
    to.tap(f"Ask phone {source.name}")
    to.sees(f"Show this request to phone {source.name}")
    return to.picture("request")


def release(source, to, request, facts):
    source.tap("Lanes and handover")
    source.tap("Blue 02")
    hold(source, request)
    source.tap("Give this lane to a spare")
    source.sees(f"Give Blue 02 to {to.name}?", "This cannot be undone", *facts)
    source.picture("confirm")
    source.tap(f"Give Blue 02 to {to.name}")
    hold(source, None)
    time.sleep(2)
    source.shell(f"input text {PIN}; input keyevent ENTER")
    source.sees(f"Let phone {to.name} scan this handover code", "stays locked")
    return source.picture("grant")


def take(to, source, grant):
    hold(to, grant)
    to.tap("Scan the handover code")
    to.sees("Active on this phone", "Now move the Blue 02 sign", f"Let phone {source.name} scan this receipt")
    hold(to, None)
    return to.picture("receipt")


def confirm(source, receipt):
    hold(source, receipt)
    source.tap("Scan the receipt")
    source.sees("Given away, receipt saved")
    hold(source, None)
    source.picture("confirmed")
    source.tap("Back to scanning")


def payload(picture):
    """What the code in a picture says, as the organizer's fixture reads it."""
    result = run("java", "-cp", FIXTURE.parents[1] / "lib/*", "splittheline.organizer.ReadCode", picture)
    return hashlib.sha256(result.stdout.strip()).hexdigest()


def play():
    global EVENT
    shutil.rmtree(WORK, ignore_errors=True)
    WORK.mkdir(parents=True)
    a, e, f = PHONES
    for phone in PHONES:
        phone.create()

    say("F makes its key, and is switched off again")
    f.start()
    f.ready(new=True)
    f.sees("Set up this phone")
    keys = {f: f.picture("key")}
    f.stop()

    say("A and E make their keys")
    a.start()
    e.start()

    def first_start(phone):
        phone.ready(new=True)
        phone.sees("Set up this phone")
        keys[phone] = phone.picture("key")

    together(first_start, a, e)

    say("The organizer makes an event for these three keys")
    pairs = [f"{phone.name}={picture}" for phone, picture in keys.items()]
    event, other = WORK / "event", WORK / "other-event"
    EVENT = re.search(r"Event (.*)", run(FIXTURE, event, "1,145-148,300", *pairs).stdout.decode())[1]
    run(FIXTURE, other, "145", *pairs)
    together(lambda phone: join(phone, event), a, e)

    def ticket(number):
        return event / f"ticket-{number}.png"

    say("The same ticket at both phones")
    a.scan(ticket(145), "Admit", "145", "Blue 02", name="ticket 145")
    a.scan(ticket(145), "Already used", "Do not admit", name="copy of 145")
    e.scan(ticket(145), "Go to Blue 02", "Do not admit", name="copy of 145")
    a.scan(ticket(300), "Go to Blue 03", "Do not admit", name="ticket 300")
    a.scan(other / "ticket-145.png", "Cannot verify", "another event", name="ticket of another event")

    say("A gives Blue 02 to E, and is killed while it shows the code")
    request = ask(e, a)
    grant = release(a, e, request, ["1 used, 124 left", "handed over once more"])
    a.kill_app()
    a.sees("Restarted", "145")
    a.picture("restarted")
    a.tap("Checked with the supervisor")
    a.tap("no receipt")
    a.sees("stays locked")
    again = a.picture("grant after the restart")
    if payload(grant) != payload(again):
        raise SystemExit("FAILED: the code changed when A was restarted")
    print("  A  shows the very same handover code after the restart")

    say("E takes the lane. Its receipt is lost")
    take(e, a, again)
    e.kill_app()
    e.scan(ticket(145), "Already used", "Do not admit", name="copy of 145 after the handover")
    e.scan(ticket(146), "Admit", "146", "Blue 02", name="ticket 146")
    a.tap("Back to scanning")
    a.scan(ticket(146), "Go to Blue 02", "gave the lane away", name="copy of 146")
    a.scan(ticket(1), "Admit", "1", "Blue 01", name="ticket 1, lane kept")
    a.stop()

    say("F takes over from E")
    f.start()
    f.ready()
    f.sees("Set up this phone")
    join(f, event)
    request = ask(f, e)
    grant = release(e, f, request, ["2 used, 123 left", "cannot be handed over again"])
    receipt = take(f, e, grant)
    confirm(e, receipt)
    f.tap("Scan tickets")
    for number in (145, 146):
        f.scan(ticket(number), "Already used", "Do not admit", name=f"copy of {number}")
    f.scan(ticket(147), "Admit", "147", "Blue 02", name="ticket 147")
    e.scan(ticket(147), "Go to Blue 02", "gave the lane away", name="copy of 147")
    f.tap("Blue 02")
    if any("Give this lane" in text for text in f.sees("as often as it can be")):
        raise SystemExit("FAILED: F offers a third handover")
    print("  F  offers no third handover")
    e.tap("given away")
    e.sees("Let phone A scan this receipt")
    late = e.picture("late receipt for A")
    f.database(WORK / "phones")
    f.stop()

    say("A comes back after being switched off, and only now gets the receipt of E")
    a.start()
    a.ready()
    a.sees("Restarted", "1")
    a.tap("Checked with the supervisor")
    a.scan(ticket(148), "Go to Blue 02", "gave the lane away", name="ticket 148")
    a.tap("no receipt")
    confirm(a, late)
    a.scan(ticket(148), "Go to Blue 02", "gave the lane away", name="ticket 148 after the receipt")
    a.database(WORK / "phones")
    e.database(WORK / "phones")
    say("Done. The phones' records are in build/emulators/phones")


STARTED = time.monotonic()
EVENT = ""
PHONES = [Phone("A", 5570), Phone("E", 5572), Phone("F", 5574)]

if __name__ == "__main__":
    try:
        play()
    finally:
        for running in PHONES:
            if running.process is not None:
                running.adb("emu", "kill", check=False)
