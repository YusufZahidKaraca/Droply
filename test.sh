#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/test
javac -encoding UTF-8 -d build/test src/io/droply/Wire.java Test.java
timeout 30 java -cp build/test io.droply.Test
