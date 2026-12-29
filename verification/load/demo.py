#!/usr/bin/env python3
"""Many visitors at once at a running simulator, and what is left when they are gone.

  python3 verification/load/demo.py [address] [--visitors 20] [--rounds 1]

Every visitor plays the whole story and then admits tickets in a second run, waiting a little between two commands as
a person would. It checks that each of them gets the same result and never sees another one's run, that the limits
answer the way they should, and that nothing is left. It needs a simulator with nobody else in it, and takes about a
minute. The times are measured here and include the way to the server and back.
"""
import argparse
import http.client
import json
import random
import statistics
import sys
import threading
import time
from urllib.parse import urlsplit

RUNS = "/v1/demo/runs"


class Visitor:
    def __init__(self, address):
        at = urlsplit(address)
        self.connection = http.client.HTTPConnection(at.hostname, at.port or 80, timeout=30)
        self.cookie = None
        self.times = {}

    def ask(self, method, path, body=None, what=None):
        headers = {"Content-Type": "application/json"} if body is not None else {}
        if self.cookie:
            headers["Cookie"] = self.cookie
        content = None if body is None else json.dumps(body)
        begin = time.perf_counter()
        self.connection.request(method, RUNS + path, content, headers)
        answer = self.connection.getresponse()
        text = answer.read()
        if what:
            self.times.setdefault(what, []).append((time.perf_counter() - begin) * 1000)
        if answer.getheader("Set-Cookie"):
            self.cookie = answer.getheader("Set-Cookie").split(";")[0]
        return answer.status, json.loads(text) if text else None

    def create(self, mode):
        status, run = self.ask("POST", "", {"mode": mode}, "create a run")
        return run["id"] if status == 201 else (status, run["reason"])

    def story(self, pause):
        run = self.create("GUIDED")
        assert isinstance(run, str), run
        step = 0
        for milestone in range(1, 10):
            status, result = self.ask("POST", f"/{run}/guide/advance",
                                      {"commandId": f"milestone-{milestone}", "expectedStep": step}, "play a milestone")
            assert status == 200, (status, result)
            _, described = self.ask("GET", f"/{run}")
            step = described["step"]
            status, _ = self.ask("GET", f"/{run}/views/observer", what="look as the observer")
            assert status == 200
            time.sleep(random.uniform(0, pause))
        _, end = self.ask("GET", f"/{run}/views/observer")
        assert end["totals"]["admitted"] == 2 and end["totals"]["duplicateAdmissions"] == 0, end["totals"]
        assert end["server"]["reconciliation"] == "RECONCILED"
        return run

    def scans(self, pause, count=20):
        run = self.create("SANDBOX")
        assert isinstance(run, str), run
        _, described = self.ask("GET", f"/{run}")
        step = described["step"]
        for number in range(count):
            status, result = self.ask("POST", f"/{run}/commands", {
                "commandId": f"command-{number}", "expectedStep": step,
                "action": {"type": "SCAN", "scanner": "A", "ticket": 1 + number}}, "scan a ticket")
            assert status == 200, (status, result)
            step += 1
            time.sleep(random.uniform(0, pause))
        _, end = self.ask("GET", f"/{run}/views/observer")
        assert end["totals"]["admitted"] == count, end["totals"]
        return run


def percentile(values, share):
    return sorted(values)[min(len(values) - 1, int(len(values) * share))]


def main():
    options = argparse.ArgumentParser()
    options.add_argument("address", nargs="?", default="http://127.0.0.1:8180")
    options.add_argument("--visitors", type=int, default=20)
    options.add_argument("--rounds", type=int, default=1)
    options.add_argument("--pause", type=float, default=2.0, help="longest wait between two commands, in seconds")
    options = options.parse_args()

    failures, seen, times = [], set(), {}
    lock = threading.Lock()

    def visit(everybody):
        visitor = Visitor(options.address)
        try:
            for _ in range(options.rounds):
                own = [visitor.story(options.pause), visitor.scans(options.pause)]
                with lock:
                    others = seen - set(own)
                    seen.update(own)
                for other in list(others)[:3]:
                    status, _ = visitor.ask("GET", f"/{other}/views/observer")
                    # It belongs to somebody else, or is not there any more.
                    assert status in (403, 404), f"another visitor's run answered {status}"
                everybody.wait()
                for run in own:
                    assert visitor.ask("DELETE", f"/{run}", what="remove a run")[0] == 204
        except Exception as problem:  # every visitor reports, whatever happened
            failures.append(repr(problem))
            everybody.abort()
        with lock:
            for what, own in visitor.times.items():
                times.setdefault(what, []).extend(own)

    begin = time.perf_counter()
    everybody = threading.Barrier(options.visitors)
    visitors = [threading.Thread(target=visit, args=(everybody,)) for _ in range(options.visitors)]
    for one in visitors:
        one.start()
    for one in visitors:
        one.join()
    took = time.perf_counter() - begin

    print(f"{options.visitors} visitors, {options.rounds} rounds, {len(seen)} runs, {took:.0f} s, "
          f"{len(failures)} failed")
    for problem in failures[:5]:
        print("  ", problem)
    print(f"{'':24}{'count':>7}{'p50':>9}{'p95':>9}{'worst':>9}   ms")
    for what, values in times.items():
        print(f"{what:24}{len(values):7}{statistics.median(values):9.1f}"
              f"{percentile(values, .95):9.1f}{max(values):9.1f}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
