#!/bin/sh
# Starts the whole app from the current code: the Java server on 8080 serves the API and the web page.
# Run from anywhere: scripts/run_app.sh   (needs Java 17 and Maven on PATH)
# Always run this instead of an old jar: the page checks the server's API version
# and shows a banner if the backend is older than the page.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if curl -s -o /dev/null http://localhost:8080/api/health; then
  echo "Port 8080 is already in use, probably by an older backend. Stop it first, then run this again."
  exit 1
fi
(cd "$ROOT/backend" && mvn -q spring-boot:run) &
BACKEND=$!
trap 'kill $BACKEND 2>/dev/null' INT TERM EXIT
echo "Starting on http://localhost:8080/member4.html (takes ~20 s)"
echo "Press Ctrl+C to stop it."
wait
