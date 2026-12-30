# Third-party software

The [MIT License](LICENSE) of this project covers its own code and documents. It does not cover what is listed here. Each
of these keeps its own license, also where a copy is part of this repository: both fonts and the Gradle wrapper.

| Component | Use | License |
|---|---|---|
| Gradle wrapper | Build | Apache-2.0 |
| SQLite JDBC, including SQLite | `sqlite-store` | Apache-2.0, public domain |
| Spring Boot, Spring Framework | `server`, `organizer` | Apache-2.0 |
| Spring Security, Flyway, HikariCP | `organizer` | Apache-2.0 |
| PostgreSQL JDBC driver | `organizer` | BSD-2-Clause |
| PostgreSQL 18, as packaged by zonky.io | Tests of `organizer`, and running it on one computer | PostgreSQL License, Apache-2.0 |
| Tomcat, Jackson, SnakeYAML, Micrometer, Log4j API, JSpecify, Commons Logging | `server`, `organizer`, through Spring Boot | Apache-2.0 |
| SLF4J | `server`, `organizer`, through Spring Boot | MIT |
| Logback | `server`, `organizer`, through Spring Boot | EPL-2.0 or LGPL-2.1 |
| Jakarta Annotations | `server`, `organizer`, through Spring Boot | EPL-2.0 or GPL-2.0 with the Classpath Exception |
| JUnit | Tests | EPL-2.0 |
| ZXing core | `qr`, and with it `scanner`, `organizer` and `organizer-fixture` | Apache-2.0 |
| AndroidX: Activity, CameraX, Compose, Lifecycle, Media3, Room | `scanner` | Apache-2.0, and BSD-3-Clause for parts of CameraX |
| Kotlin, its coroutines and serialization, JetBrains annotations | `scanner` | Apache-2.0 |
| Guava, Dagger, AutoValue, Jakarta Inject, JSpecify, Error Prone and J2ObjC annotations | `scanner`, through CameraX | Apache-2.0 |
| Checker Framework qualifiers | `organizer`, through the PostgreSQL driver | MIT |
| Android Gradle plugin, KSP | Build of `scanner` | Apache-2.0 |
| AndroidX Test, JUnit 4 | Tests of `scanner` | Apache-2.0, EPL-1.0 |
| React | `web` | MIT |
| Plus Jakarta Sans, from Fontsource | `web`, and as a TTF in `scanner` | OFL-1.1 |
| Space Grotesk Bold | `web`, `scanner` | OFL-1.1 |
| Vite, Vitest, Testing Library, jsdom, ESLint, typescript-eslint | Build and tests of `web` | MIT |
| TypeScript, Playwright | Build and tests of `web` | Apache-2.0 |
| axe-core | Tests of `web` | MPL-2.0 |

The built page contains `licenses.md` with the full licences of Plus Jakarta Sans and of React, and
`fonts/SpaceGrotesk-OFL.txt` with the one of Space Grotesk. The app has the licences of both fonts in
`assets/licenses`.

`python3 verification/dependencies/check.py` lists every library that ships in the services and in the app with the
licence from its own description, and asks osv.dev for known vulnerabilities.

The images of the services also contain Eclipse Temurin (GPL-2.0 with the Classpath Exception) and Ubuntu, the one of the
database PostgreSQL (PostgreSQL License) and Alpine Linux, and the ones of the pages Caddy (Apache-2.0) with its Go
modules. Each is under its own terms. The notices are in the images of the first two kinds. Whoever passes on the image of
a page has to add those of Caddy and its modules.
