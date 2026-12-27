#!/usr/bin/env bats

# Lightweight HTTP healthcheck tests.
# Expects a running container named `exist-ci`.

hc_exec() {
  local args=()
  local line
  while IFS= read -r line; do
    [ -n "$line" ] && args+=("$line")
  done < <(docker inspect -f '{{range $i, $v := .Config.Healthcheck.Test}}{{if $i}}{{println $v}}{{end}}{{end}}' exist-ci)
  docker exec exist-ci "${args[@]}" "$@"
}

@test "image healthcheck runs HealthCheck in a JVM with a capped heap" {
  hc=$(docker inspect -f '{{json .Config.Healthcheck.Test}}' exist-ci)
  grep -qF '"org.exist.start.HealthCheck"' <<<"$hc"
  grep -qF '"-Xmx16m"' <<<"$hc"
  ! grep -qF '"org.exist.start.Main"' <<<"$hc"
}

@test "HealthCheck succeeds against the running exist-ci" {
  run hc_exec
  [ "$status" -eq 0 ]
}

@test "HealthCheck fails against an answer without the ping result" {
  run hc_exec "http://127.0.0.1:8080/exist/status?c=memory"
  [ "$status" -ne 0 ]
}

@test "HealthCheck fails when connection is refused" {
  run hc_exec "http://127.0.0.1:1/exist/status?c=instances"
  [ "$status" -ne 0 ]
}
