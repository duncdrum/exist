#!/usr/bin/env bats

# Checks that the JVM honours the memory limit of the container.
# These tests create a container named "cgroup" on port 8899 from the image TEST_TAG
# (default existdb/existdb:ci), independent of the container named "exist-ci".

setup_file() {
  docker rm -f cgroup >/dev/null 2>&1 || true
}

@test "create cgroup container" {
  # 500m was too tight: startup thrashes and the container can die before the check.
  run docker run -d -p 8899:8080 -m 1g --cpus="1" --name cgroup --rm "${TEST_TAG:-existdb/existdb:ci}"
  [ "$status" -eq 0 ]
}

@test "memory limit is used at startup" {
  # poll for the startup log line instead of a fixed sleep
  for _ in $(seq 1 30); do
    docker logs cgroup 2>&1 | grep -q "Approximate maximum amount of memory for JVM:" && break
    sleep 3
  done
  result=$(docker logs cgroup 2>&1 | grep -o -m 1 "Approximate maximum amount of memory for JVM:")
  [ "$result" == 'Approximate maximum amount of memory for JVM:' ]
}

@test "logs have no cgroup file warning" {
  result=$(docker logs cgroup 2>&1 | grep -ow -c 'Unable to open cgroup memory limit file' || true)
  [ "$result" -eq 0 ]
}

@test "teardown cgroup container" {
  run docker stop cgroup
  [ "$status" -eq 0 ]
  [ "$output" == "cgroup" ]
}
