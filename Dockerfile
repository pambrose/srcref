# The tests run on this Java version, set by `jre` in gradle/libs.versions.toml; change the two together. Dependabot
# bumps the digest as the tag moves, but never the Java version.
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
LABEL maintainer="Paul Ambrose <pambrose@mac.com>"

# Clear the base image's fixable CVEs ahead of a Temurin rebuild: take Alpine's patched packages (zlib, openssl and
# libfontenc as of this writing) from its repo. Alpine's stable branch only ships fixes, so this upgrades nothing else.
# The patched versions then follow the build date rather than the digest; `make docker-scan` shows what is left.
RUN apk upgrade --no-cache

# Define the user to use in this instance to prevent using root that even in a container, can be a security risk.
ENV APPLICATION_USER=srcref

# Then add the user, create the /app folder and give permissions to our user.
RUN adduser --disabled-password --gecos '' $APPLICATION_USER
RUN mkdir /app
RUN chown -R $APPLICATION_USER /app

# Mark this container to use the specified $APPLICATION_USER
USER $APPLICATION_USER

COPY srcref-server/build/libs/srcref-all.jar /app/srcref-all.jar
COPY srcref-server/src/main/resources /app/src/main/resources

# Make /app the working directory
WORKDIR /app

EXPOSE 8080

CMD []
# Launch java to execute the jar with defaults intended for containers. --enable-native-access lets Jansi and Netty's
# native TLS library load without Java 24+'s warning; --sun-misc-unsafe-memory-access lets Netty use sun.misc.Unsafe
# for its buffers on Java 24+.
ENTRYPOINT ["java", "-server", "-Xmx2048m", "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "-Dlogback.configurationFile=/app/src/main/resources/logback-srcref.xml", "-jar", "/app/srcref-all.jar"]
