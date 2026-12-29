#!/usr/bin/env python3
"""Lists every library that ships, with its licence, and asks osv.dev for known vulnerabilities.

Only names and versions of published libraries are sent. Fails if anything is known, or if a licence is none
of those that README.md lists. The scanner app is included if Gradle finds an Android SDK.
"""
import json
import pathlib
import re
import subprocess
import sys
import urllib.request
import xml.etree.ElementTree as xml
from concurrent.futures import ThreadPoolExecutor

ROOT = pathlib.Path(__file__).resolve().parents[2]
SHIPPED = {"server": "runtimeClasspath", "organizer": "runtimeClasspath", "scanner": "releaseRuntimeClasspath"}
KNOWN = re.compile(
    r"apache|\bmit\b|bsd|epl|lgpl|gpl2 w/ cpe|classpath", re.I)
MAVEN = ["https://repo1.maven.org/maven2", "https://dl.google.com/dl/android/maven2"]


def libraries(module, configuration):
    listed = subprocess.run(
        ["./gradlew", "-q", "--console=plain", f":{module}:dependencies", "--configuration", configuration],
        cwd=ROOT, capture_output=True, text=True)
    if listed.returncode != 0:
        if module == "scanner":
            print("scanner: left out, because there is no Android SDK")
            return set()
        sys.exit(listed.stderr)
    found = set()
    for line in listed.stdout.splitlines():
        if line.rstrip().endswith("(c)"):
            continue  # a rule about a version, not a library
        # "group:name:asked", "group:name -> got", and what was asked for may be a rule in braces
        match = re.search(r"--- ([\w.-]+):([\w.-]+)(?::(\{[^}]*\}|\S+))?(?: -> (?:[\w.-]+:[\w.-]+:)?(\S+))?", line)
        version = match and (match[4] or match[3])
        if version and not version.startswith("{"):
            found.add((match[1], match[2], version))
    return found


def ask(url, body=None):
    request = urllib.request.Request(url, data=None if body is None else json.dumps(body).encode())
    with urllib.request.urlopen(request, timeout=30) as answer:
        return answer.read()


def licences(group, name, version, depth=0):
    for repository in MAVEN:
        try:
            pom = xml.fromstring(ask(
                f"{repository}/{group.replace('.', '/')}/{name}/{version}/{name}-{version}.pom"))
        except (urllib.error.HTTPError, xml.ParseError):
            continue
        space = {"m": "http://maven.apache.org/POM/4.0.0"} if "}" in pom.tag else {"m": ""}
        own = [(one.text or "").strip() for one in pom.findall(".//m:licenses/m:license/m:name", space)]
        parent = pom.find("m:parent", space)
        if own or parent is None or depth > 4:
            return own
        return licences(*(parent.find(f"m:{part}", space).text.strip()
                          for part in ("groupId", "artifactId", "version")), depth + 1)
    return []


def main():
    shipped = {module: libraries(module, configuration) for module, configuration in SHIPPED.items()}
    every = sorted(set().union(*shipped.values()))
    answers = json.loads(ask("https://api.osv.dev/v1/querybatch", {"queries": [
        {"package": {"ecosystem": "Maven", "name": f"{group}:{name}"}, "version": version}
        for group, name, version in every]}))["results"]
    wrong = 0
    with ThreadPoolExecutor(12) as several:
        terms_of = list(several.map(lambda one: licences(*one), every))
    for (group, name, version), answer, terms in zip(every, answers, terms_of):
        where = ", ".join(module for module, own in shipped.items() if (group, name, version) in own)
        known = [one["id"] for one in answer.get("vulns", [])]
        problem = bool(known) or not terms or not all(KNOWN.search(term) for term in terms)
        wrong += problem
        print(f"{'!!' if problem else '  '} {group}:{name}:{version}  [{'; '.join(terms) or 'no licence found'}]"
              f"  {where}  {' '.join(known)}")
    print(f"{len(every)} libraries, {wrong} to look at")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main())
