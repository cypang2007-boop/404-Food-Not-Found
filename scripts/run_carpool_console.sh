#!/bin/sh
# Member 4 carpool console (independent Scanner workflow, course rule).
# Run from the project root: scripts/run_carpool_console.sh [dataDir]
cd "$(dirname "$0")/../backend" || exit 1
DATA_DIR="${1:-$(dirname "$0")/../data}"
mvn -q compile exec:java -Dexec.mainClass=com.foodnotfound.console.CarpoolConsoleApp -Dexec.args="$DATA_DIR"
