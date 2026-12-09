// Where the pages find the backend API.
// - On your computer, pages from Live Server (or any other port) or opened as a file: the backend on port 8080.
// - Hosted (e.g. Azure), or pages served by the backend itself: the API is on this same address.
(function () {
 const devPort = location.port && location.port !== "8080" && location.port !== "80" && location.port !== "443";
 const api = location.protocol === "file:" ? "http://localhost:8080/api"
  : devPort ? `${location.protocol}//${location.hostname}:8080/api`
  : `${location.origin}/api`;
 window.APP_CONFIG = { API_BASE_URL: api };
})();
