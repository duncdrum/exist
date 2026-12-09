#
# eXist-db Open Source Native XML Database
# Copyright (C) 2001 The eXist-db Authors
#
# info@exist-db.org
# http://www.exist-db.org
#
# This library is free software; you can redistribute it and/or
# modify it under the terms of the GNU Lesser General Public
# License as published by the Free Software Foundation; either
# version 2.1 of the License, or (at your option) any later version.
#
# This library is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
# Lesser General Public License for more details.
#
# You should have received a copy of the GNU Lesser General Public
# License along with this library; if not, write to the Free Software
# Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
#

# Flavors, selected with --build-arg. A plain build gives the default image
# (latest, root, full, no debugger).
#   DISTRO_TAG  tag of the distroless base image: latest, debug (adds a shell and
#               the JDK tools such as jcmd) or nonroot
#   USR         user and group the image runs as and owns /exist: root, or 65532:65532 with DISTRO_TAG=nonroot.
#               Use the numbers: Kubernetes can only verify runAsNonRoot for a numeric user
#   FLAVOR      full (ships the autodeploy packages) or slim (empty autodeploy folder)
#   JDWP        false, or true to start the JVM with a debugger agent on port 5005
ARG DISTRO_TAG=${docker.base.tag}
ARG FLAVOR=full
ARG JDWP=false

FROM ${docker.base.image}:${DISTRO_TAG}
ARG DISTRO_TAG
ARG USR=root
ARG FLAVOR
ARG JDWP

# Copy eXist-db. The build context holds both autodeploy-full and an empty autodeploy-slim,
# and an empty onnx-models folder, which the vector search build (-Ponnx-model) fills.
COPY --chown=${USR} LICENSE /exist/LICENSE
COPY --chown=${USR} autodeploy-${FLAVOR} /exist/autodeploy
# eXist-db creates its data folder at start. It has to exist, owned by the user of the image: Docker creates the
# mount point of a new named volume as root otherwise, which a non-root user can not write to.
COPY --chown=${USR} data /exist/data
COPY --chown=${USR} etc /exist/etc
COPY --chown=${USR} healthcheck /exist/healthcheck
COPY --chown=${USR} lib /exist/lib
COPY --chown=${USR} onnx-models /exist/onnx-models
COPY --chown=${USR} logs /exist/logs
COPY --chown=${USR} schema /exist/schema

# Extra JVM arguments of the entrypoint (a JDK argument file). Empty, except for JDWP=true,
# which adds the debugger agent here, and the vector search build (-Ponnx-model), which adds
# the vector module. It is not set in JAVA_TOOL_OPTIONS: the healthcheck
# JVM inherits that variable and would fail to bind the debugger port.
COPY --chown=${USR} jvm-jdwp-${JDWP}.args /exist/etc/jvm.args


# Build-time metadata as defined by OCI
# https://github.com/opencontainers/image-spec/blob/main/annotations.md
LABEL org.opencontainers.image.created="${maven.build.timestamp}" \
      org.opencontainers.image.description="${project.description}" \
      org.opencontainers.image.revision=${git.commit.id} \
      org.opencontainers.image.version=${project.version} \
      org.opencontainers.image.url="${docker.url}" \
      org.opencontainers.image.source="${docker.source}" \
      org.opencontainers.image.vendor="${docker.vendor}" \
      org.opencontainers.image.licenses="${docker.licenses}" \
      org.opencontainers.image.title="${docker.title}" \
      org.opencontainers.image.base.name=${docker.base.image}:${DISTRO_TAG}

# 5005 is the debugger port of JDWP=true; publish it explicitly, for example -p 127.0.0.1:5005:5005
EXPOSE 8080 8443

# make CACHE_MEM, MAX_BROKER, and JVM_MAX_RAM_PERCENTAGE available to users
ARG CACHE_MEM
ARG MAX_BROKER
ARG JVM_MAX_RAM_PERCENTAGE

ENV EXIST_HOME=/exist
ENV CLASSPATH=/exist/lib/*

ENV JAVA_TOOL_OPTIONS="\
  -Dfile.encoding=UTF8 \
  -Dsun.jnu.encoding=UTF-8 \
  -Djava.awt.headless=true \
  -Dorg.exist.db-connection.cacheSize=${CACHE_MEM:-256}M \
  -Dorg.exist.db-connection.pool.max=${MAX_BROKER:-20} \
  -Dlog4j.configurationFile=/exist/etc/log4j2-container.xml \
  -Dexist.home=/exist \
  -Dexist.configurationFile=/exist/etc/conf.xml \
  -Djetty.home=/exist \
  -Dexist.jetty.config=/exist/etc/jetty/standard.enabled-jetty-configs \
  -XX:+UseNUMA \
  -XX:+UseZGC \
  -XX:+UseStringDeduplication \
  -XX:+UseContainerSupport \
  -XX:MaxRAMPercentage=${JVM_MAX_RAM_PERCENTAGE:-75.0} \
  -XX:+ExitOnOutOfMemoryError"

USER ${USR}

# Probe a lightweight class instead of a second full eXist client JVM. The healthcheck JVM
# inherits JAVA_TOOL_OPTIONS, so the garbage collector and heap are set explicitly here.
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 CMD [ \
    "java", "-Xms4m", "-Xmx16m", \
    "-XX:-UseZGC", "-XX:-UseG1GC", "-XX:+UseSerialGC", \
    "-XX:-UseStringDeduplication", "-XX:-UseNUMA", \
    "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=1", \
    "-cp", "/exist/healthcheck", "org.exist.docker.HealthCheck" ]

ENTRYPOINT [ "java", "@/exist/etc/jvm.args", "org.exist.start.Main" ]
CMD [ "jetty" ]
