# ${project.description}
${project.description}

[![Build Status](https://travis-ci.com/eXist-db/exist.png?branch=develop)](https://travis-ci.com/eXist-db/exist)
[![Codacy Badge](https://api.codacy.com/project/badge/Grade/c5d7a02842dd4a3c85b1b2ad421b0d13)](https://www.codacy.com/app/eXist-db/exist?utm_source=github.com&amp;utm_medium=referral&amp;utm_content=eXist-db/exist&amp;utm_campaign=Badge_Grade)
[![License](https://img.shields.io/badge/license-AGPL%203.1-orange.svg)](https://www.gnu.org/licenses/agpl-3.0.html)
[![](https://images.microbadger.com/badges/image/existdb/existdb.svg)](https://microbadger.com/images/existdb/existdb "Get your own image badge on microbadger.com")
[![](https://images.microbadger.com/badges/version/existdb/existdb.svg)](https://microbadger.com/images/existdb/existdb "Get your own version badge on microbadger.com")
[![](https://images.microbadger.com/badges/commit/existdb/existdb.svg)](https://microbadger.com/images/existdb/existdb "Get your own commit badge on microbadger.com")

This module holds the source files for building a minimal docker image of the [exist-db](https://www.exist-db.org) xml 
database, images are automatically updated as part of the build-test life-cycle. 
The images are based on Google Cloud Platform's ["Distroless" Docker Images](https://github.com/GoogleCloudPlatform/distroless).


## Requirements
*   [Docker](https://www.docker.com): `18-stable`
### For building
*   [maven](https://maven.apache.org/): `^3.9.x`
*   [java](https://www.java.com/): `21`
*   [bats](https://github.com/bats-core/bats-core): `^1.1.0` (for testing)

## How to use
Pre-build images are available on [DockerHub](https://hub.docker.com/r/existdb/existdb/). 
The images are built on [Distroless](https://github.com/GoogleContainerTools/distroless) Java 21. 
The default image has no shell and is the smallest. The other tags differ in the Distroless variant, in whether they ship the packages
from the `autodeploy` folder, and in what they add for debugging or vector search.

| Tags | What it is |
|------|------------|
| `latest`, `release` | The default image. No shell. |
| `latest-slim`, `release-slim` | Same, with an empty `autodeploy` folder, e.g. as a base for your own image. |
| `latest-debug`, `release-debug`, `debug` | The Distroless `debug` variant: adds a shell (`/busybox/sh`) and the JDK tools such as `jcmd`, and starts the JVM with a JDWP debugger agent on port 5005. Runs as `root`. See [Heap dumps and debugging](#heap-dumps-and-debugging). |
| `latest-debug-slim`, `release-debug-slim`, `debug-slim` | `debug` with an empty `autodeploy` folder. |
| `latest-nonroot`, `release-nonroot`, `nonroot` | The Distroless `nonroot` variant: runs as uid and gid 65532. Fresh named volumes work; a host directory you mount has to be writable for uid 65532. |
| `latest-nonroot-slim`, `release-nonroot-slim`, `nonroot-slim` | `nonroot` with an empty `autodeploy` folder. |
| `latest-experimental`, `release-experimental`, `experimental` | The default image plus vector search: the `exist-vector` module, the ONNX runtime, the `all-MiniLM-L6-v2` embedding model in `/exist/onnx-models`, and the JDK incubator vector module. See [Vector search](#vector-search-simd). |

Two channels, which never write the same tag:
*   `release-*` and `release` follow the stable releases (from [`master`](https://github.com/eXist-db/exist/tree/master))
*   `latest-*` and `latest` follow the latest commit on [`develop`](https://github.com/eXist-db/exist/tree/develop). The plain names `debug`, `debug-slim`, `nonroot`, `nonroot-slim` and `experimental` are aliases of the `latest-*` tags, so they follow `develop` as well. Use the `release-*` tags for stable releases.

Every image also exists with the exact version in its name, e.g. `existdb/existdb:7.0.0`, `existdb/existdb:7.0.0-slim`, `existdb/existdb:7.0.0-debug`. Builds of `develop` carry the snapshot version, e.g. `existdb/existdb:7.0.0-SNAPSHOT-debug`.

To download the image run:
```bash
docker pull existdb/existdb:latest
```

Once the download is complete, you can run the image
```bash
docker run -dit -p 8080:8080 -p 8443:8443 --name exist existdb/existdb:latest
```

### What does this do?

*   `-it` allocates a TTY and keeps STDIN open.  This allows you to interact with the running Docker container via your console.
*   `-d` detaches the container from the terminal that started it. So your container won't stop when you close the terminal.
*   `-p` maps the Containers internal and external port assignments (we recommend sticking with matching pairs). This allows you to connect to the eXist-db Web Server running in the Docker container.
*   `--name` lets you provide a name (instead of using a randomly generated one)

The only required parts are `docker run existdb/existdb`. 
For a full list of available options see the official [Docker documentation](https://docs.docker.com/engine/reference/commandline/run/)

After running the `pull` and `run` commands, you can access eXist-db via [localhost:8080](localhost:8080) in your browser.

To stop the container issue:
```bash
docker stop exist
```

or if you omitted the `-d` flag earlier press `CTRL-C` inside the terminal showing the exist logs.

### Interacting with the running container
You can interact with a running container as if it were a regular Linux host (without a shell in our case). 
You can issue shell-like commands to the Java admin client, as we do throughout this readme, but you can't open the shell in interactive mode.

The name of the container in this readme is `exist`, adjust the name in the commands to suit your needs:

```bash
# Using java syntax on a running eXist-db instances
docker exec exist java org.exist.start.Main client --no-gui --xpath "system:get-version()"

# Interacting with the JVM
docker exec exist java -version
```

Containers build from this image run periodical healthchecks to ensure that eXist-db is operating normally. 
If `docker ps` reports `unhealthy` you can get a more detailed report with this command:  
```bash
docker inspect --format='{{json .State.Health}}' exist
```

### Logging
The container writes all its logs to the console, where Docker collects them:
```bash
docker logs exist
```

There are no log files inside the container, `/exist/logs` stays empty. 
The image uses `/exist/etc/log4j2-container.xml` instead of the `log4j2.xml` of a regular installation. 
Messages that usually go to separate files, e.g. `restxq.log`, are part of the same output. 
Each line has the name of the Java source file it comes from, which you can use as a filter:
```bash
docker logs exist 2>&1 | grep -E '\((RestXq|ExistXqueryRegistry|ResourceFunctionExecutorImpl)'
```

HTTP requests are not logged by default, because the entries contain the IP addresses of clients. 
Use `-e EXIST_REQUEST_LOG_LEVEL=info` with `docker run` to log them.

To get the separate log files back, switch to `log4j2.xml`. Mount a directory to read them from the host:
```bash
docker run -dit -p 8080:8080 \
  -e JDK_JAVA_OPTIONS="-Dlog4j.configurationFile=/exist/etc/log4j2.xml" \
  -v "$(pwd)/logs:/exist/logs" \
  --name exist existdb/existdb:latest
```

Without a mounted directory you can copy single files out of the container:
```bash
docker cp exist:/exist/logs/restxq.log .
```

With this configuration `EXIST_REQUEST_LOG_LEVEL=info` writes the HTTP requests to `logs/jetty/requests.log`.

The request log then also shows the requests of the health check.

To change the logging, mount your own configuration over the file, or copy it in a derived image:
```bash
docker run -d --name exist -p 8080:8080 -v "$PWD/my-log4j2.xml:/exist/etc/log4j2-container.xml:ro" existdb/existdb:latest
```

## Heap dumps and debugging
The default images have no shell and no JDK tools such as `jcmd` or `jmap`, so you can not `docker exec` into them for a heap or thread dump.
These are the ways to get them. The examples use a container called `exist`.

Heap dumps contain everything that is in memory, including data and credentials: handle them like a database backup.

### Heap dump when the JVM runs out of memory
This works with every image. Mount a folder for the dump and add the options with `JDK_JAVA_OPTIONS` (see [Adding JVM options](#adding-jvm-options)):

```bash
mkdir dumps
docker run -d --name exist -p 8080:8080 -v "$PWD/dumps:/dumps" \
  -e JDK_JAVA_OPTIONS="-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/dumps" \
  existdb/existdb:latest
```

After an `OutOfMemoryError` the JVM writes `dumps/java_pid1.hprof` and then exits, because the image sets `-XX:+ExitOnOutOfMemoryError`.
The folder must be writable for the user of the image. A new named volume belongs to `root`: with a `nonroot` image no dump was written to one in our tests, use a folder owned by the `nonroot` user instead.

### Heap and thread dumps of a running container
**With a JDK container, for any image.** Share the process namespace of the running container with a JDK image and run `jcmd` against process 1:

```bash
# thread dump
docker run --rm --pid=container:exist --user 0 eclipse-temurin:21-jdk-noble jcmd 1 Thread.print

# heap dump: the JVM of the exist container writes the file, so write it to /tmp there and copy it out
docker run --rm --pid=container:exist --user 0 eclipse-temurin:21-jdk-noble jcmd 1 GC.heap_dump /tmp/exist.hprof
docker cp exist:/tmp/exist.hprof .
```

`--user` has to be the user of the exist container: `0` for `root`, which is the user of every image except `nonroot`.

**With a `debug` image.** These ship `jcmd` and a shell:

```bash
docker exec exist /busybox/sh -c '$(ls /usr/lib/jvm/*/bin/jcmd) 1 GC.heap_dump /tmp/exist.hprof'
docker cp exist:/tmp/exist.hprof .
```

### Attaching a debugger
The `debug` images start the JVM with a [JDWP](https://docs.oracle.com/en/java/javase/21/docs/specs/jdwp/jdwp-spec.html) agent that listens on port 5005 inside the container.
Publish the port to your own machine only: JDWP has no authentication, anyone who can reach the port can run code in the JVM.

```bash
docker run -d --name exist -p 8080:8080 -p 127.0.0.1:5005:5005 existdb/existdb:debug
```

Then attach your IDE, or `jdb -attach localhost:5005`, to port 5005.

The agent options are in the file `/exist/etc/jvm.args` of the image. To stop the JVM at startup until a debugger has attached, mount a file with `suspend=y` over it.
This works with any image, not only the `debug` ones. The healthcheck JVM does not read the file, so it does not clash with the agent. eXist-db itself does not start, and the container is not healthy, until a debugger has attached and resumed the JVM:

```bash
echo '-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:5005' > jvm.args
docker run -d --name exist -p 8080:8080 -p 127.0.0.1:5005:5005 -v "$PWD/jvm.args:/exist/etc/jvm.args:ro" existdb/existdb:latest
```

Use `address=*:5005`. With `address=5005` the agent only listens on the loopback interface *inside* the container and the published port refuses connections.

Do not put the agent into `JAVA_TOOL_OPTIONS` or `JDK_JAVA_OPTIONS`: the healthcheck is a second JVM that inherits both, fails to bind the port, and the container is reported `unhealthy`.
If you still do, run the container with `--no-healthcheck`.

## Use as base image
A common usage of these images is as a base image for your own applications. 
We'll take a quick look at three scenarios of increasing complexity, to demonstrate how to achieve common tasks from inside `Dockerfile`.

### A simple app image
The simplest and straightforward case assumes that you have a `.xar` app inside a `build` folder on the same level as the `Dockerfile`. 
To get an image of an eXist-db instance with your app installed and running, simply adopt the `docker cp ...` command to the appropriate `Dockerfile` syntax.
```docker
FROM existdb/existdb:5.0.0

COPY build/*.xar /exist/autodeploy
```

You should see something like this:

```bash
Sending build context to Docker daemon  4.337MB
Step 1/2 : FROM existdb/existdb:5.0.0
 ---> 3f4dbbce9afa
Step 2/2 : COPY build/*.xar /exist/autodeploy
 ---> ace38b0809de
```

The result is a new image of your app installed into eXist-db. 
Since you didn't provide further instructions it will simply reuse the `EXPOSE`, `CMD`, `HEALTHCHECK`, etc instructions defined by the base image. 
You can now publish this image to a docker registry and share it with others.

### A slightly more complex single stage image
The following example will install your app, but also modify the underlying eXist-db instance in which your app is running. 
Instead of a local build directory, we'll download the `.xar` from the web, and copy a modified `conf.xml` from a `src/` directory along side your `Dockerfile`. 
To execute any of the `docker exec …` style commands from this readme, we need to use `RUN`.

```docker
FROM existdb/existdb

# NOTE: this is for syntax demo purposes only
RUN [ "java", "org.exist.start.Main", "client", "--no-gui",  "-l", "-u", "admin", "-P", "", "-x", "sm:passwd('admin','123')" ]

# use a modified conf.xml
COPY src/conf.xml /exist/etc

ADD https://github.com/eXist-db/documentation/releases/download/4.0.4/exist-documentation-4.0.4.xar /exist/autodeploy
```

The above is intended to demonstrate the kind of operations available to you in a single stage build. 
For security reasons [more elaborate techniques](https://docs.docker.com/engine/swarm/secrets/) for not sharing your password in the clear are highly recommended, 
such as the use of secure variables inside your CI environment. 
However, the above shows you how to execute the [Java Admin Client](http://www.exist-db.org/exist/apps/doc/java-admin-client.xml) from inside a `Dockerfile`, 
which in turn allows you to run any XQuery code you want when modifying the eXist-db instance that will ship with your images. You can also chain multiple `RUN` commands.

As for the sequence of the commands, those with the most frequent changes should come last to avoid cache busting. 
Chances are, you wouldn't change the admin password very often, but the `.xar` might change more frequently.

### Multi-stage build with ant
Lastly, you can eliminate external dependencies even further by using a multi-stage build. 
To ensure compatibility between different Java engines we recommend sticking with debian based images for the builder stage.

The following 2-stage build will download and install `ant` and `nodeJS` into a builder stage which then downloads frontend dependencies before building the `.xar` file.
The second stage (each `FROM` begins a stage) is just the simple example from above. 
Such a setup ensures that non of your collaborators has to have `java` or `nodeJS` installed, and is great for fully automated builds and deployment.

```docker
# START STAGE 1
FROM openjdk:8-jdk-slim as builder

USER root

ENV ANT_VERSION 1.10.5
ENV ANT_HOME /etc/ant-${ANT_VERSION}

WORKDIR /tmp

RUN wget http://www-us.apache.org/dist/ant/binaries/apache-ant-${ANT_VERSION}-bin.tar.gz \
    && mkdir ant-${ANT_VERSION} \
    && tar -zxvf apache-ant-${ANT_VERSION}-bin.tar.gz \
    && mv apache-ant-${ANT_VERSION} ${ANT_HOME} \
    && rm apache-ant-${ANT_VERSION}-bin.tar.gz \
    && rm -rf ant-${ANT_VERSION} \
    && rm -rf ${ANT_HOME}/manual \
    && unset ANT_VERSION

ENV PATH ${PATH}:${ANT_HOME}/bin

WORKDIR /home/my-app
COPY . .
RUN apk add --no-cache --virtual .build-deps \
 nodejs \
 nodejs-npm \
 git \
 && npm i npm@latest -g \
 && ant


# START STAGE 2
FROM existdb/existdb:release

COPY --from=builder /home/my-app/build/*.xar /exist/autodeploy

EXPOSE 8080 8443

CMD [ "java", "org.exist.start.Main", "jetty" ]
```

The basic idea of the multi-staging is that everything you need for building your software should be managed by docker, 
so that all collaborators can rely on one stable environment. In the end, and after how ever many stages you need, 
only the files necessary to run your app should go into the final stage. The possibilities are virtually endless, 
but with this example and the `Dockerfile` in this repo you should get a pretty good idea of how you might apply this idea to your own projects.

## Development use via `docker-compose`
We highly recommend use of a `docker-compose.yml` for use with [docker-compose](https://docs.docker.com/compose/). 
docker-compose for local development or integration into multi-container environments. 
For options on how to configure your own compose file, follow the link at the beginning of this paragraph.

To start exist using a compose file, type:
```bash
# starting eXist-db
docker-compose up -d
# stop eXist-db
docker-compose down
```

[Volumes](https://docs.docker.com/storage/volumes/) let you ensure data persistence between reboots, 
in particular:

*   `exist/data` so that any database changes persist through reboots and updates.
*   `exist/etc` so you can configure eXist startup options.

can be declared as mount volumes. 

You can configure additional volumes e.g. for backups, 
or additional services such as an nginx reverse proxy via a `docker-compose.yml`, to suite your needs.

To update the exist-docker image from a newer version
```bash
docker-compose pull
```

### Caveat
As with normal installations, the password for the default dba user `admin` is empty. 
Change it via the [usermanager](http://localhost:8080/exist/apps/usermanager/index.html) or from CLI \(s.a.\).

## Building the Image
Building is integrated into maven via the [fabric8 plugin](https://dmp.fabric8.io): 
To build a docker image from a local clone of exist:
```bash
mvn -Pdocker -DskipTests -Ddependency-check.skip=true clean package
```

`-P` activates the docker profile. The image that this builds is a local image for testing, for the architecture of your machine.
Images are published by CI only, see `.github/workflows/ci-container.yml`; `docker:push` does nothing. The plugin has more commands to work with containers, for a full list see its documentation.

The Maven build builds the default image. The build context is in `exist-docker/target/exist-docker-<version>-docker-dir`, the Dockerfile in `exist-docker/target/classes/Dockerfile`.

### Image flavors
All flavors are built from the same Dockerfile with build arguments. CI builds and publishes them, see the table of tags above.

| Argument | Values | Effect |
|----------|--------|--------|
| `DISTRO_TAG` | `latest` (default), `debug`, `nonroot` | Tag of the Distroless base image. |
| `USR` | `root` (default), `65532:65532` | User that owns `/exist` and runs the image. Use `65532:65532`, the user of the Distroless `nonroot` variant, together with `DISTRO_TAG=nonroot`. The number is needed: Kubernetes can only verify `runAsNonRoot` for a numeric user. |
| `FLAVOR` | `full` (default), `slim` | `slim` has an empty `autodeploy` folder. |
| `JDWP` | `false` (default), `true` | `true` puts a debugger agent on port 5005 into `/exist/etc/jvm.args`. |

To build a flavor from the context of a Maven build, e.g. the `debug-slim` image:

```bash
docker buildx build -f exist-docker/target/classes/Dockerfile \
  --build-arg DISTRO_TAG=debug --build-arg JDWP=true --build-arg FLAVOR=slim \
  -t existdb/existdb:debug-slim exist-docker/target/exist-docker-*-docker-dir
```

### Vector search image
The `experimental` image comes from a second Maven build with the profile `onnx-model`. It downloads the embedding model (once, into `~/.m2/onnx-models`) and adds the vector search module to the distribution:

```bash
mvn -Pdocker,onnx-model -DskipTests -Ddependency-check.skip=true clean package
```

Both builds write to the same `target` folder: build and use the default image first, then run this one.
The result is the local image `existdb/existdb:experimental`. 

### Testing
There are unit tests for our images that run on CI using the [bats](https://github.com/bats-core/bats-core) framework. The test are located in `exist-docker/src/test/bats`.

To execute them run:
```bash
bats exist-docker/src/test/bats/[0-9]*.bats 
```
`flavor-spec.bats` checks one image flavor and needs the name of the flavor (`default`, `slim`, `debug`, `debug-slim`, `nonroot`, `nonroot-slim` or `experimental`):
```bash
EXIST_FLAVOR=debug bats exist-docker/src/test/bats/flavor-spec.bats
```
It expects a container `exist-ci` that also publishes the debugger port: `-p 127.0.0.1:5005:5005`. `vector-spec.bats` only passes against the `experimental` image.

The tests use fixtures and are creating a modified image call `ex-mod`. By default they expect a name container `exist-ci` to be up and running. When running test locally you must ensure that no previous image `ex-mod` exists, and that `exist-ci` is running before starting the testsuite. 

### Cache Size and Brokers
The image sets eXist-db's cache size (256 MB) and the maximum number of brokers (20) as Java system properties in `JAVA_TOOL_OPTIONS`.
To change them, set the properties in `JDK_JAVA_OPTIONS`. The `java` launcher applies it after `JAVA_TOOL_OPTIONS`, so all other settings of the image stay in place.

```bash
docker run -dit -p 8080:8080 \
  -e JDK_JAVA_OPTIONS="-Dorg.exist.db-connection.cacheSize=512M -Dorg.exist.db-connection.pool.max=15" \
  existdb/existdb:latest
```

Or in your own image:

```docker
FROM existdb/existdb:latest
ENV JDK_JAVA_OPTIONS="-Dorg.exist.db-connection.cacheSize=512M"
```

### Build Arguments
`CACHE_MEM`, `MAX_BROKER` and `JVM_MAX_RAM_PERCENTAGE` are build arguments of our `Dockerfile`. They only apply when you build the image from this repository:

```bash
mvn -DskipTests -Ddependency-check.skip=true -Ddocker=true -pl exist-docker -am clean package
cp exist-docker/target/classes/Dockerfile exist-docker/target/exist-docker-*-docker-dir/
docker build --build-arg CACHE_MEM=512 --build-arg MAX_BROKER=15 \
  -t existdb/existdb:local exist-docker/target/exist-docker-*-docker-dir/
```

NOTE: `docker run -e CACHE_MEM=512`, or an `ARG CACHE_MEM` in a Dockerfile that starts `FROM` our image, has no effect.

You can also modify eXist-db's configuration files via xslt scripts located at `exist-docker/src/main/xslt/`.
For multi-stage builds e.g. [xmlstarlet](http://xmlstar.sourceforge.net) let's you modify the default config files from within the builder stage, 
e.g.:
```docker
# Config files are modified here: raise the level of the root logger to WARN
RUN echo 'modifying conf files'\
&& cd $EXIST_HOME/etc \
&& xmlstarlet ed -L -u '/Configuration/Loggers/Root/@level' -v 'debug' \
 log4j2-container.xml
```


#### JVM configuration
This image uses an advanced JVM configuration, via the  `JAVA_TOOL_OPTIONS` env variable inside the Dockerfile. 
You should avoid the traditional way of setting the heap size via `-Xmx` arguments, 
this can lead to frequent crashes since Java8 and Docker are (literally) not on the same page concerning available memory.

Instead, use the `-XX:MaxRAMFraction=1` argument to modify the memory available to the JVM *inside* the container. 
For production use we recommend to increase the value to `2` or even `4`. 
This value expresses a ratio, so setting it to `2` means half the container's memory will be available to the JVM, '4' means ¼,  etc.

To allocate e.g. 600mb to the container *around* the JVM use:
```bash
docker run -m 600m …
```

Lastly, this image uses a new garbage collection mechanism 
[The Z Garbage Collector](https://docs.oracle.com/en/java/javase/11/gctuning/z-garbage-collector1.html) `-XX:+UseZGC`
and [string deduplication](http://openjdk.java.net/jeps/192) `-XX:+UseStringDeduplication` to improve performance.

To disable or further tweak these features edit the relevant parts of the `Dockerfile`, or when running the image, see [Adding JVM options](#adding-jvm-options). 
As always when using the latest and greatest, YMMV. 
Feedback about real world experiences with these features in connection with eXist-db is very much welcome.

#### Adding JVM options
The entrypoint of the images is `java @/exist/etc/jvm.args org.exist.start.Main`. There are two ways to add JVM options at run time without losing the defaults of `JAVA_TOOL_OPTIONS`:

*   `-e JDK_JAVA_OPTIONS="…"` is read by the `java` launcher in addition to `JAVA_TOOL_OPTIONS`. If both set the same option, `JDK_JAVA_OPTIONS` wins.
    The healthcheck JVM sees it as well, so it is not the place for options that open a port.
*   Mount a file over `/exist/etc/jvm.args`. The options are separated by white space or new lines, `#` starts a comment. Only the JVM of eXist-db reads the file.
    It is empty in most images; in the `debug` images it holds the debugger agent, and the `experimental` image holds the vector module options.
    A mounted file replaces the one of the image.

Do not set `-e JAVA_TOOL_OPTIONS=…`: it replaces *all* defaults of the image (`exist.home`, the configuration paths, the garbage collector) and eXist-db does not find its configuration.
For the cache size and the number of brokers see [Cache Size and Brokers](#cache-size-and-brokers).

#### JMX
To connect a JMX client such as `jconsole` or VisualVM, put the JMX options into a file that you mount over `/exist/etc/jvm.args`, and publish the port:

```bash
cat > jvm.args <<'EOF'
-Dcom.sun.management.jmxremote=true
-Dcom.sun.management.jmxremote.port=1099
-Dcom.sun.management.jmxremote.rmi.port=1099
-Dcom.sun.management.jmxremote.authenticate=false
-Dcom.sun.management.jmxremote.ssl=false
-Djava.rmi.server.hostname=127.0.0.1
EOF
docker run -d --name exist -p 8080:8080 -p 127.0.0.1:1099:1099 -v "$PWD/jvm.args:/exist/etc/jvm.args:ro" existdb/existdb:latest
```

Connect your client to `service:jmx:rmi:///jndi/rmi://127.0.0.1:1099/jmxrmi`. These options switch off authentication and encryption, so publish the port to your own machine only.

Do not put these options into `JAVA_TOOL_OPTIONS` or `JDK_JAVA_OPTIONS`, not even with an `ENV` line in your own image. The healthcheck is a second JVM that inherits both, tries to open the same port, fails, and the container is reported `unhealthy`.

#### Vector search (SIMD)
The `experimental` image has everything for vector search: the `exist-vector` module, enabled in `conf.xml`, the ONNX runtime, the embedding model
`all-MiniLM-L6-v2` in `/exist/onnx-models`, and the JDK incubator vector module with native access in `/exist/etc/jvm.args`, so that Lucene can use SIMD instructions.
Try it with:

```bash
docker run -d --name exist -p 8080:8080 existdb/existdb:experimental
docker exec exist java org.exist.start.Main client --no-gui -u admin -P '' -x 'vector:diagnostics()'
```

The other images neither contain the module, nor a model. To build your own image with vector search, see [Vector search image](#vector-search-image) below.
