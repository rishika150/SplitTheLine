#!/bin/sh
# Measures what docs/benchmarks.md reports, in about a minute, and writes it to build/benchmarks. Needs a simulator
# from compose.demo.yaml with nobody in it, and a computer that has nothing else to do.
set -eu
cd "$(dirname "$0")/../.."
out=build/benchmarks
mkdir -p "$out"
{
	date -u +'%Y-%m-%d %H:%M UTC'
	echo "commit $(git rev-parse --short HEAD)$(git diff --quiet HEAD || echo ', with changes')"
	if [ "$(uname)" = Darwin ]; then
		sysctl -n machdep.cpu.brand_string hw.ncpu hw.memsize | tr '\n' ' '
		sw_vers -productVersion
	else
		lscpu | grep -E '^(Model name|CPU\(s\))'
		free -g | sed -n 2p
	fi
	java -version 2>&1 | sed -n 2p
	docker version --format 'Docker {{.Server.Version}}, {{.Server.Arch}}'
	echo
	echo "Reconciliation and sealing, 100,000 tickets"
	./gradlew -q :reconciliation:test --rerun --tests '*LargeEventTest'
	./gradlew -q :organizer:test --rerun --tests '*aLargeEventCanBeSealed'
	sed -n 's/.*evidence: //p' reconciliation/build/test-results/test/*LargeEventTest.xml \
		organizer/build/test-results/test/*EventLifecycleTest.xml
	echo
	echo "Public simulator in containers, 768 MB at most, everything through its page server"
	python3 verification/load/demo.py
	docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' split-the-line-demo-simulator-1
} | tee "$out/$(date -u +%Y%m%d-%H%M).txt"
