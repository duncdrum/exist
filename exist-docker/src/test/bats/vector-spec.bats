#!/usr/bin/env bats

# Tests of the vector search image (:experimental, built with -Ponnx-model).
# They expect a running container named `exist-ci` and fail against the default image.

@test "logs show use of incubator module" {
  # the JVM prints this warning to stderr; without a TTY docker logs keeps the streams apart
  result=$(docker logs exist-ci 2>&1 | grep -o 'Using incubator modules: jdk.incubator.vector')
  [ "$result" == 'Using incubator modules: jdk.incubator.vector' ]
}

@test "default model is present" {
  # distroless has no ls: list the folder through a tar stream
  result=$(docker cp exist-ci:/exist/onnx-models - | tar -t)
  [[ "$result" == *'onnx-models/all-MiniLM-L6-v2/model.onnx'* ]]
  [[ "$result" == *'onnx-models/all-MiniLM-L6-v2/tokenizer.json'* ]]
}

@test "conf.xml enables the vector module" {
  docker cp exist-ci:/exist/etc/conf.xml "$BATS_TEST_TMPDIR/conf.xml"
  result=$(grep -A2 'uri="http://exist-db.org/xquery/vector"' "$BATS_TEST_TMPDIR/conf.xml")
  [[ "$result" == *'enabled="yes"'* ]]
}

@test "conf.xml registers the default model" {
  docker cp exist-ci:/exist/etc/conf.xml "$BATS_TEST_TMPDIR/conf.xml"
  result=$(grep '<model id="all-MiniLM-L6-v2"' "$BATS_TEST_TMPDIR/conf.xml")
  [[ "$result" == *'path="onnx-models/all-MiniLM-L6-v2"'* ]]
}

@test "conf.xml keeps upstream enabled attributes" {
  docker cp exist-ci:/exist/etc/conf.xml "$BATS_TEST_TMPDIR/conf.xml"
  result=$(grep -B1 'BouncyCastleJceProviderStartupTrigger' "$BATS_TEST_TMPDIR/conf.xml")
  [[ "$result" == *'enabled="yes"'* ]]
}

@test "vector module reports the default model as available" {
  run docker exec exist-ci java org.exist.start.Main client -q -u admin -P '' -x 'vector:diagnostics()'
  [ "$status" -eq 0 ]
  [[ "$output" == *'id="all-MiniLM-L6-v2" source="registry+builtin"'* ]]
  [[ "$output" == *'status="available"'* ]]
}

@test "the default model embeds text on the image's native ONNX runtime" {
  run docker exec exist-ci java org.exist.start.Main client -q -u admin -P '' -x 'count(vector:embed("Hello world", "all-MiniLM-L6-v2", "onnx-models/all-MiniLM-L6-v2")?*)'
  [ "$status" -eq 0 ]
  [[ "$output" == *'384'* ]]
}
