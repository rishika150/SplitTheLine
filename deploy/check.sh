#!/bin/sh
# Asks the running containers whether they work and are as closed as they should be. Changes nothing for good.
set -eu
demo=http://127.0.0.1:${DEMO_PORT:-8180}
organizer=http://127.0.0.1:${ORGANIZER_PORT:-8190}
jar=$(mktemp)
trap 'rm -f "$jar"' EXIT

expect() { # what, expected, actual
	if [ "$2" != "$3" ]; then
		echo "FAILED  $1: expected $2, got $3"
		exit 1
	fi
	echo "ok      $1"
}
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
header() { curl -sI "$1" | tr -d '\r' | sed -n "s/^$2: //p"; }

for page in "$demo" "$organizer"; do
	expect "$page is a page" 200 "$(status "$page/")"
	expect "$page loads nothing from elsewhere" "default-src 'none'" "$(header "$page/" Content-Security-Policy | cut -d';' -f1)"
	expect "$page does not pass the health check on" 404 "$(status "$page/health")"
done

expect "the simulator cannot use a camera" "camera=()" "$(header "$demo/" Permissions-Policy | cut -d, -f1)"
expect "the organizer can" "camera=(self)" "$(header "$organizer/" Permissions-Policy | cut -d, -f1)"

run=$(curl -s -c "$jar" -H 'Content-Type: application/json' -d '{"mode":"GUIDED"}' "$demo/v1/demo/runs" | sed 's/.*"id":"\([^"]*\)".*/\1/')
for step in 1 2 3 4 5 6 7 8 9; do
	at=$(curl -s -b "$jar" "$demo/v1/demo/runs/$run" | sed 's/.*"step":\([0-9]*\).*/\1/')
	curl -s -b "$jar" -o /dev/null -H 'Content-Type: application/json' \
		-d "{\"commandId\":\"milestone-$step\",\"expectedStep\":$at}" "$demo/v1/demo/runs/$run/guide/advance"
done
view=$(curl -s -b "$jar" "$demo/v1/demo/runs/$run/views/observer")
expect "the story ends with two admissions" '"admitted":2,"duplicateAdmissions":0' \
	"$(echo "$view" | grep -o '"admitted":2,"duplicateAdmissions":0')"
expect "the journals agree" '"reconciliation":"RECONCILED"' "$(echo "$view" | grep -o '"reconciliation":"RECONCILED"')"
expect "nobody else can see the run" 403 "$(status "$demo/v1/demo/runs/$run")"
expect "the run can be removed" 204 "$(status -b "$jar" -X DELETE "$demo/v1/demo/runs/$run")"
expect "the simulator has no organizer" 404 "$(status "$demo/v1/events")"
expect "the organizer has no simulator" 401 "$(status "$organizer/v1/demo/runs")"
expect "events need somebody who is signed in" 401 "$(status "$organizer/v1/events")"
