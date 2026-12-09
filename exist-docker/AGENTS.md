# exist-docker

## Docker image

```bash
# Build the Docker image
mvn -T1.5C clean package -DskipTests -Ddependency-check.skip=true -Ddocker=true \
  -Pskip-build-dist-archives \
  -pl exist-docker -am

cp exist-docker/target/classes/Dockerfile exist-docker/target/exist-docker-*-docker-dir/Dockerfile
docker build -t existdb/existdb:local exist-docker/target/exist-docker-*-docker-dir/

# Run
docker run -d --name existdb -p 8080:8080 -p 8443:8443 existdb/existdb:local
# Access at http://localhost:8080/exist/
```

## Flavors and the vector search image

One Dockerfile builds all flavors from the same build context, selected by build-args:
`DISTRO_TAG` (latest, debug, nonroot), `USR` (root, or the numeric `65532:65532` for nonroot), `FLAVOR` (full, slim), `JDWP` (false, true).
The entrypoint is `java @/exist/etc/jvm.args org.exist.start.Main`; `jvm.args` is empty unless `JDWP=true` or the vector build fills it.
Build a flavor from the context of a Maven build:

```bash
docker buildx build -f exist-docker/target/classes/Dockerfile --build-arg DISTRO_TAG=debug --build-arg JDWP=true \
  exist-docker/target/exist-docker-*-docker-dir
```

The `experimental` (vector search) image is a second Maven run with `-Pdocker,onnx-model`. It writes to the same
`target/` and context folder as the default build, so build the default image first. CI does this in `ci-container.yml`.

Pitfalls:

* `-Pdocker` (or `-Ddocker=true`) adds this module to the reactor; without it `-pl exist-docker` finds nothing.
* Do not select Dockerfile stages with an `ARG` (`FROM stage-${X}`): the fabric8 plugin pre-pulls every `FROM` and takes the stage name for an image.
* With `archiveBaseDirectory` set, an absolute `<fileSet><directory>` copied nothing and gave no error; relative ones resolve against the distribution. Use `<files>` for files of this module.
* Plugins of one phase run in POM order, and a profile appends its plugins last: anything that must run before the image build belongs in the assembly.
* Distroless images have no shell, `ls` or `grep`: tests read files with `docker cp`.
* Bats: `[0-9]*.bats` run against the default image, `flavor-spec.bats` against any flavor (`EXIST_FLAVOR`), `vector-spec.bats` only against `experimental`.
* Images are published by `.github/workflows/ci-container.yml` only, never by Maven: the plugin has no release entry and `docker:push` is skipped. A Maven `deploy` once pushed `latest` of a release (issue #4117).
