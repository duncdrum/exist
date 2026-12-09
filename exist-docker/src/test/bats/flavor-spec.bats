#!/usr/bin/env bats

# Smoke tests of one image flavor. They expect a running container named "exist-ci"
# that publishes port 5005 as 127.0.0.1:5005, and EXIST_FLAVOR set to the flavor under test:
# default, slim, debug, debug-slim, nonroot, nonroot-slim or experimental.
#
# Distroless images have no shell, ls or grep: files are read with docker cp.

setup_file() {
  : "${EXIST_FLAVOR:?set EXIST_FLAVOR to the flavor of the container exist-ci}"
}

is_debug()   { [[ "$EXIST_FLAVOR" == debug* ]]; }
is_nonroot() { [[ "$EXIST_FLAVOR" == nonroot* ]]; }
is_slim()    { [[ "$EXIST_FLAVOR" == *slim ]]; }

# print a file of the container
cat_file() {
  docker cp "exist-ci:$1" - | tar -xO
}

@test "container reports healthy to docker, also with the debugger agent" {
  [ "$(docker inspect -f '{{.State.Health.Status}}' exist-ci)" == 'healthy' ]
}

@test "image is built on the expected Distroless variant" {
  if is_debug; then expected=debug; elif is_nonroot; then expected=nonroot; else expected=latest; fi
  base=$(docker inspect -f '{{index .Config.Labels "org.opencontainers.image.base.name"}}' exist-ci)
  [ "$base" == "gcr.io/distroless/java21-debian13:$expected" ]
}

@test "jvm runs as the expected user" {
  if is_nonroot; then expected=nonroot; else expected=root; fi
  result=$(docker exec exist-ci java -XshowSettings:properties -version 2>&1 | grep -o 'user.name = .*')
  [ "$result" == "user.name = $expected" ]
}

@test "autodeploy folder matches the flavor" {
  count=$(docker cp exist-ci:/exist/autodeploy - | tar -t | grep -c '\.xar$' || true)
  if is_slim; then [ "$count" -eq 0 ]; else [ "$count" -gt 0 ]; fi
}

@test "shell and JDK tools are in debug images only" {
  if is_debug; then
    run docker exec exist-ci /busybox/sh -c 'echo shell'
    [ "$status" -eq 0 ]
    [ "$output" == 'shell' ]
    run docker exec exist-ci /busybox/sh -c 'ls /usr/lib/jvm/*/bin/jcmd'
    [ "$status" -eq 0 ]
  else
    run docker exec exist-ci /busybox/sh -c 'echo shell'
    [ "$status" -ne 0 ]
  fi
}

@test "debugger agent is configured in JDWP images only" {
  args=$(cat_file /exist/etc/jvm.args)
  if is_debug; then
    [[ "$args" == *'-agentlib:jdwp='* ]]
  else
    [[ "$args" != *'jdwp'* ]]
  fi
}

@test "debugger answers on port 5005 in JDWP images only" {
  run python3 -I - <<'PY'
import socket
try:
    s = socket.create_connection(("127.0.0.1", 5005), timeout=5)
    s.settimeout(5)
    s.sendall(b"JDWP-Handshake")
    print(s.recv(32).decode(errors="replace"))
except Exception:
    print("no answer")
PY
  [ "$status" -eq 0 ]
  if is_debug; then [ "$output" == 'JDWP-Handshake' ]; else [ "$output" != 'JDWP-Handshake' ]; fi
}
