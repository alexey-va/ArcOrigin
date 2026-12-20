#!/usr/bin/env bash
# Start Paper only on a private loopback port with a fresh world and staged test jars.
set -euo pipefail
server_dir=$(mktemp -d "$PWD/build/paper-test/run.XXXXXX")
cd "$server_dir"
cp -R ../plugins .
cat > server.properties <<'PROPERTIES'
server-ip=127.0.0.1
server-port=0
level-name=cart-probe
level-type=minecraft:flat
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
generate-structures=false
view-distance=3
simulation-distance=3
allow-nether=false
PROPERTIES

echo "Paper cart probe log: $server_dir/../cart-console.log"
if ! python3 - <<'PY'
import os
import subprocess

java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if "JAVA_HOME" in os.environ else "java"
with open("../cart-console.log", "w") as log:
    subprocess.run([java, "-XX:ActiveProcessorCount=2", "-Xmx2G", "-Dcom.mojang.eula.agree=true",
                    "-Darcorigin.cartProbe=true", "-jar", "../../paper-e2e/paper.jar", "--nogui", "--nojline"],
                   stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT, timeout=240, check=True)
PY
then
  tail -n 100 ../cart-console.log
  exit 1
fi

if grep -E '/(ERROR|FATAL)\]|[[:alnum:]]+(Exception|Error):|Failed to register events for ' logs/latest.log; then
  tail -n 100 ../cart-console.log
  exit 1
fi
grep -F 'Implementing API version 26.3.build.277-stable' logs/latest.log
grep -F '[ArcOriginCartProbe] ARCORIGIN_CART_PROBE_OK forge=view,wall,delivery stable=height,cart,three-portions,home' logs/latest.log
