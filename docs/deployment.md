# Running it

There are two products, and they are kept apart. The **simulator** is for everybody and has synthetic data only. The
**organizer** has signing keys and evidence, and belongs on one person's computer or behind a login of your own.

## With Docker

It was tried with Docker 29 and Compose 5. The first build downloads its libraries and takes some minutes.

**The simulator** is then at `http://127.0.0.1:8180`:

```sh
docker compose -f compose.demo.yaml up -d --build --wait
```

**The organizer** needs a password for its database first. `.env` is ignored by Git:

```sh
(umask 077; echo "ORGANIZER_DB_PASSWORD=$(openssl rand -hex 24)" > .env)
```
```sh
docker compose up -d --build --wait
```

It is at `http://127.0.0.1:8190`. The first account needs a code that only somebody at the server can read:

```sh
docker compose exec organizer cat /data/keys/setup-code.txt
```

`DEMO_PORT` and `ORGANIZER_PORT` change the ports. `deploy/check.sh` asks both whether they work and are closed where
they should be. `docker compose down` stops the organizer and keeps its data. With `-v` it deletes every event and key.

## Without Docker

[The simulator](simulator.md) and [the organizer](organizer.md) each start with one Gradle task, and the pages with
Vite. That way needs JDK 21 and Node, and no database of your own.

## What runs

| Container | From outside | Memory | Keeps |
|---|---|---|---|
| Page server, one for each product | Yes, on this computer only | 128 MB, and half a processor core | Nothing |
| Simulator | No | 768 MB | Nothing. Its storage is in memory and at most 256 MB |
| Organizer | No | 1 GB | The key file, in the volume `keys` |
| PostgreSQL | No | 512 MB | Everything else, in the volume `database` |

- The page server serves the page and passes `/v1` on. Page and service have one origin, so there is no CORS rule.
- Services are in networks that lead nowhere else. The two products have no network in common.
- Everything but PostgreSQL runs without any special right, as a user that owns nothing, on a file system that cannot
  be written to.
- Base images are named by their digest, and a build adds what the distributions have fixed since. The page server is
  Caddy and the page, and nothing else: no shell, no tools. No image contains a password, a key or a database.
- The page stays there if its service is gone. It says so, and offers the recorded walkthrough.

## For everybody

Only the simulator is meant for the public. Its two containers may use 896 MB together, so
a small server with 2 GB of memory should do. That has not been tried on a server yet, only on one computer with a
certificate of its own:

```sh
SITE_ADDRESS=demo.example.org docker compose -f compose.demo.yaml -f compose.public.yaml up -d --build --wait
```

The page server gets a certificate by itself and sends everybody to HTTPS. Ports 80 and 443 have to be reachable, and
the name has to lead to the server.

**One simulator, not several.** A run is in the memory and storage of one process. Two of them would need to know which
visitor belongs to which, and nothing here needs that many places.

**A restart ends every run.** The page then starts a new one and says so. Nothing has to be backed up.

**Against floods** the page server may not use more than half a processor core and 128 MB, so the rest of the computer
goes on. That protects the computer, and not the visitors. For them, put something in front that sees addresses, such as a
firewall or a proxy with a limit for each of them. The service has limits for everybody together. It cannot tell one
visitor with many cookies from many visitors.

**Going back** to an earlier version means building and starting that commit. For the organizer, restore the database and
the key file of the same moment, and never put a phone back to an older copy of its data.

**Build again every month** or when something serious becomes known, with `--pull --no-cache`. An image that was built once
only gets older. On 30 December 2026 scans with Grype 0.124 and, for Caddy, with govulncheck 1.11 found nothing critical or
high in any image, and nothing for which there is a fix:

| Image | Left | Why |
|---|---|---|
| Database | Nothing | |
| Page servers | Nothing | Caddy is built here with newer versions of some libraries. The released 2.11.9 still contains `go-jose` 3, which has a known high finding and no fix. Caddy's main branch has replaced it since |
| Simulator, organizer | 55 medium, 7 low | Ubuntu has no fix for them yet. Java uses its C library, and nothing uses the rest. The services run without any right and cannot open a connection to the outside |

## Settings

| Variable | For | Otherwise |
|---|---|---|
| `DEMO_RUNS`, `DEMO_RUNS_PER_SESSION`, `DEMO_CREATIONS_PER_MINUTE` | How many runs there may be | 40, 3, 60 |
| `DEMO_IDLE`, `DEMO_IDLE_WHEN_FULL` | How long an unused run stays | 20 and 2 minutes |
| `ORGANIZER_DB_PASSWORD` | The organizer's database | Has to be set |
| `SERVER_FORWARD_HEADERS_STRATEGY=native` | Believing a proxy that says a request came by HTTPS | Not believed. Compose sets it, because only the page server can reach the services |

`GET /health` answers 200 if a service can really work, and 503 if not. For the simulator that means making and writing
a database. The page servers do not pass it on.

## Back up the organizer

The database and the key file belong together and should be kept in different places. Without the file nobody can
use a sealed event any more, and with both of them anybody can sign tickets.

```sh
docker compose exec database pg_dump -U organizer organizer > organizer.sql
```
```sh
docker compose cp organizer:/data/keys/event-keys.key event-keys.key
```

After an event is over, its page can save everything as one file, and then remove the event for good.
