# The two products, each as a service and as a page. A target builds only what it needs, and none contains a key,
# a password or a database.
FROM node:24.24-alpine3.25@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f AS pages
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY docs /src/docs
COPY web ./
RUN npm run build && npm run organizer:build

FROM eclipse-temurin:21-jdk-noble@sha256:94b1944cddd1829ecf6adec6f7b0dd9eb8727320d91309cf053ee9429baf5630 AS jars
WORKDIR /src
COPY gradlew settings.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --version > /dev/null
COPY . .
RUN ./gradlew --no-daemon :server:bootJar :organizer:bootJar
# SQLite's driver would unpack its native part into /tmp, where a container should not be able to run anything.
RUN mkdir /native && cd /native && jar xf /src/server/build/libs/server.jar \
    && jar xf BOOT-INF/lib/sqlite-jdbc-*.jar org/sqlite/native/Linux \
    && cp "org/sqlite/native/Linux/$(uname -m)/libsqlitejdbc.so" /libsqlitejdbc.so

FROM eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7 AS service
# The base is named by its digest and stays as it was. What the distribution has fixed since comes with the build.
RUN apt-get update && apt-get upgrade -y && apt-get purge -y --auto-remove curl gnupg && rm -rf /var/lib/apt/lists/*
# Nobody can write to the program, and it runs as a user that owns nothing but its data.
RUN useradd --system --uid 10001 --no-create-home app && install -d -o app -g app -m 700 /data
WORKDIR /app
USER app
ENV SERVER_ADDRESS=0.0.0.0 JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "app.jar"]

FROM postgres:18.7-alpine3.25@sha256:8b91ad9fee480dd9c050dd82285299bd6922db2a7cf19afb00fdb936ec561ce5 AS database
RUN apk upgrade --no-cache

FROM service AS demo
ENV SPRING_PROFILES_ACTIVE=demo DEMO_STORAGE=/data/runs
COPY --from=jars /src/server/build/libs/server.jar app.jar
COPY --from=jars /libsqlitejdbc.so ./
ENTRYPOINT ["java", "-Dorg.sqlite.lib.path=/app", "-jar", "app.jar"]
EXPOSE 8080

FROM service AS organizer
ENV ORGANIZER_DIRECTORY=/data/keys
COPY --from=jars /src/organizer/build/libs/organizer.jar app.jar
EXPOSE 8090

# The released program was built with an older Go and has known vulnerabilities from it. This is the same version, built
# with the present Go and with newer versions of some libraries. All but the one of OpenTelemetry are those that Caddy's
# own main branch uses by now. Drop these lines once a release contains them.
FROM caddy:2.11.9-builder-alpine@sha256:9b3b78b3c3217d80a9c3b1ed0bef225f88a08b13b6ab49d2acb9c25236ce2d8b AS caddy
RUN XCADDY_SETCAP=0 xcaddy build v2.11.9 --output /caddy \
        --replace github.com/smallstep/certificates=github.com/smallstep/certificates@v0.31.0 \
        --replace go.step.sm/crypto=go.step.sm/crypto@v0.96.0 \
        --replace github.com/go-chi/chi/v5=github.com/go-chi/chi/v5@v5.5.0 \
        --replace go.opentelemetry.io/otel/sdk/log=go.opentelemetry.io/otel/sdk/log@v1.47.0 \
        --replace golang.org/x/net=golang.org/x/net@v0.65.0 \
        --replace github.com/klauspost/compress=github.com/klauspost/compress@v1.20.3 \
    && mkdir -m 700 /empty

# Nothing else is in it: no shell, no tools, no packages that would have to be kept up to date.
FROM scratch AS page
COPY --from=caddy /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/
COPY --from=caddy /caddy /caddy
COPY --from=caddy --chown=10001:10001 /empty /data
COPY --from=caddy --chown=10001:10001 /empty /config
COPY deploy/Caddyfile /Caddyfile
ENV XDG_DATA_HOME=/data XDG_CONFIG_HOME=/config
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["/caddy", "run", "--config", "/Caddyfile"]

FROM page AS demo-page
COPY --from=pages /src/web/dist /srv

FROM page AS organizer-page
COPY --from=pages /src/web/dist-organizer /srv
