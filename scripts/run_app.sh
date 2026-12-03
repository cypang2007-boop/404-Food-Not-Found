#!/bin/sh
# Starts the whole app from the current code: backend on 8080, web page on 5500.
# Run from anywhere: scripts/run_app.sh   (needs Java 17, Maven and Python 3 on PATH)
# Always run this instead of an old jar: the page checks the server's API version
# and shows a banner if the backend is older than the page.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if curl -s -o /dev/null http://localhost:8080/api/health; then
  echo "Port 8080 is already in use, probably by an older backend. Stop it first, then run this again."
  exit 1
fi
(cd "$ROOT/backend" && mvn -q spring-boot:run) &
BACKEND=$!
(cd "$ROOT/frontend" && python3 -m http.server 5500) &
WEB=$!
trap 'kill $BACKEND $WEB 2>/dev/null' INT TERM EXIT
echo "Backend starting on http://localhost:8080 (takes ~20 s); page: http://localhost:5500/member4.html"
echo "Press Ctrl+C to stop both."
wait
