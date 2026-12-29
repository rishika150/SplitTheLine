#!/usr/bin/env python3
"""Plays an event from its plan to its conclusion, with the organizer's page in a browser and two emulators.

The page and the phones share no network. Codes go from screen to camera, and at the end each phone saves a
file through Android's own dialog, which is carried over as somebody would do with a cable. Needs the same as
handover.py, and Node with the packages of web/. Everything it makes is in build/emulators.
"""

import json
import os
import re
import shutil
import subprocess
import sys
import time

sys.dont_write_bytecode = True
import handover  # noqa: E402
from handover import PIN, ROOT, WORK, Phone, ask, confirm, hold, release, say, take, together, wait  # noqa: E402

SERVICE, PAGE = 8097, 4187
HOME = WORK / "organizer"
# Made up for this run. The account exists only in its own database.
NAME, PASSWORD = "Test organizer", "only for this run"


class Page:
    """The organizer's browser."""

    def __init__(self):
        self.pictures = 0
        self.process = subprocess.Popen(
            ["node", ROOT / "verification/emulators/browser.mjs", f"http://127.0.0.1:{PAGE}"],
            cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)

    def __call__(self, action, **rest):
        self.process.stdin.write(json.dumps({"action": action, **{k: v if isinstance(v, (list, bool)) else str(v)
                                                                  for k, v in rest.items()}}) + "\n")
        self.process.stdin.flush()
        answer = json.loads(self.process.stdout.readline())
        if not answer["ok"]:
            raise RuntimeError(f"FAILED: the page, {action} {rest}: {answer['value']}")
        return answer["value"]

    def picture(self, what):
        self.pictures += 1
        self("shot", file=WORK / "pictures" / f"page-{self.pictures:02d}-{what}.png")

    def add(self, file, answer, button="Add evidence"):
        self("click", name=button)
        self("files", files=[str(file)])
        self("said", text=answer)


def start_services():
    """A service with a database of its own, and the built page."""
    log = open(WORK / "organizer.log", "w")
    environment = {**os.environ, "ORGANIZER_URL": f"http://127.0.0.1:{SERVICE}"}
    service = subprocess.Popen(
        ["./gradlew", "-q", ":organizer:runLocally", f"-Porganizer.local={HOME}",
         f"--args=--server.port={SERVICE}"], cwd=ROOT, stdout=log, stderr=log)
    page = subprocess.Popen(
        ["npx", "vite", "preview", "--config", "vite.organizer.config.ts", "--port", str(PAGE)],
        cwd=ROOT / "web", stdout=log, stderr=log, env=environment)
    wait("the organizer's service", 90, lambda: (HOME / "keys/setup-code.txt").exists())
    return [page, service]


def save_file(phone):
    """Through the system's own dialog. The app has no permission for storage."""
    name = f"phone-{phone.name}.evidence"
    phone.shell(f"rm -f '/sdcard/Download/{name}'")
    phone.tap("Save it as a file")
    for label in ("SAVE", "Save"):
        if any(label == text for text in phone.sees(name.split(".")[0])):
            phone.picture("save dialog")
            phone.tap(label)
            break
    phone.sees("Bring the file to the organizer's computer")
    target = WORK / name
    phone.adb("pull", f"/sdcard/Download/{name}", target)
    return target


def finish(phone):
    phone.tap("About this phone")
    phone.tap("Finish the event")
    phone.sees("This cannot be undone", "signs the end of its journal")
    phone.picture("finish")
    phone.tap("Finish the event")
    time.sleep(2)
    phone.shell(f"input text {PIN}; input keyevent ENTER")
    phone.sees("This phone has finished the event", "signed to the end")
    phone.picture("finished")
    return save_file(phone)


def play(services):
    shutil.rmtree(WORK, ignore_errors=True)
    WORK.mkdir(parents=True)
    (WORK / "pictures").mkdir()
    a, b = PHONES
    services += start_services()
    page = Page()

    say("The organizer makes an account and plans an event")
    page("go", to="/")
    page("sees", text="Make the first account")
    page("fill", label="Setup code", value=(HOME / "keys/setup-code.txt").read_text())
    page("fill", label="Name", value=NAME)
    page("fill", label="Password", value=PASSWORD)
    page("click", name="Make the account")
    page("click", role="link", name="Plan an event")
    page("fill", label="Name of the event", value="North Lawn Fest")
    page("fill", label="Tickets", value="250")
    page("fill", label="Scanners", value="1")
    page("fill", label="Spare phones", value="1")
    page.picture("plan")
    page("click", name="Go on to the phones")

    def first_start(phone):
        phone.create()
        phone.start()
        phone.ready(new=True)
        phone.sees("Set up this phone")

    together(first_start, a, b)
    for phone in PHONES:
        page("click", name=f"Register phone {phone.name}")
        page("files", files=[str(phone.picture("key"))])
        page("sees", text="Compare with the number on the phone")
        number = page("text", selector="dialog[open] strong").strip()
        phone.sees(number)
        page("said", text="Compare with the number on the phone")
        print(f"  {phone.name}  registered, both show {number}")
    page.picture("phones")
    page("click", name="Seal the event")
    page("click", name="Seal it")
    page("sees", text="Let phone A and B join")

    say("The phones join, and prove it")
    page("click", role="link", name="Codes and tickets")
    page("code", name="Event code", file=WORK / "event.png")
    page.picture("event code")
    for phone in PHONES:
        hold(phone, WORK / "event.png")
        phone.tap("Scan the event code")
        number = page("value", script="document.querySelector('[class*=fingerprint]').textContent").strip()
        phone.sees("Is this your event?", number)
        phone.tap("The numbers are the same")
        phone.sees("It proves that this phone is ready")
        hold(phone, None)
        page.add(phone.picture("ready"), f"Phone {phone.name}: 1 new entry.", button="Read a phone's code")
        print(f"  {phone.name}  joined event {number}, and has proved it")
    page("click", name="Open the doors")
    page("click", name="Open")
    page("sees", text="The doors are open")
    page("code", name="Opening code", file=WORK / "start.png")
    page("fill", label="From", value="145")
    page("fill", label="To", value="146")
    for ticket in (145, 146):
        page("code", name=f"Code of ticket {ticket}", file=WORK / f"ticket-{ticket}.png")
    page("sees", text="145")
    page.picture("tickets")
    for phone in PHONES:
        hold(phone, WORK / "start.png")
        phone.tap("Scan the opening code")
        phone.sees("Take the last code away")
        hold(phone, None)

    say("At the doors, without the organizer")
    ticket_145, ticket_146 = WORK / "ticket-145.png", WORK / "ticket-146.png"
    a.scan(ticket_145, "Admit", "145", "Blue 02", name="ticket 145")
    a.scan(ticket_145, "Already used", "Do not admit", name="copy of 145")
    b.scan(ticket_145, "Go to Blue 02", "Do not admit", name="copy of 145")
    grant = release(a, b, ask(b, a), ["1 used, 124 left"])
    confirm(a, take(b, a, grant))
    b.tap("Scan tickets")
    b.scan(ticket_145, "Already used", "Do not admit", name="copy of 145 after the handover")
    b.scan(ticket_146, "Admit", "146", "Blue 02", name="ticket 146")
    page("click", role="link", name="Overview")
    page("sees", text="The event is still running")

    say("The event is over. The spare hands in first")
    page("click", name="Start collecting")
    page("click", name="Start collecting", within=True)
    page("sees", text="Evidence is still missing")
    page.add(finish(b), "Phone B:")
    page("sees", text="1 used ticket has no record of which phone admitted it.")
    page.picture("incomplete")
    page("click", role="link", name="Missing 1 used ticket of Blue 02 without a record")
    page("sees", text="It is not a second admission.")
    page.picture("incident")
    page.add(finish(a), "Phone A:")
    page("sees", text="Cleared up by later evidence")
    page("click", role="link", name="Overview")
    page("sees", text="Everything adds up")
    page.picture("reconciled")
    page("click", role="link", name="Records")
    page("click", name="Refused scans")
    page("sees", text="3 refused scans")
    page.picture("refused scans")
    page("click", name="Conclude the event")
    page("click", name="Conclude it")
    page("sees", text="The event is concluded")
    page.picture("concluded")
    say("Done. Two tickets were admitted, once each, and three copies were refused")


PHONES = [Phone("A", 5570), Phone("B", 5572)]
# The emulator of handover.py that is called E there.
PHONES[1].avd = "door-E"

if __name__ == "__main__":
    running = []
    try:
        play(running)
    finally:
        for phone in PHONES:
            if phone.process is not None:
                phone.adb("emu", "kill", check=False)
        for process in running:
            process.terminate()
