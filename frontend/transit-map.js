const configUrl = new URL("./maps.local.json", import.meta.url);

async function loadEmbedKey() {
  let response;
  try {
    response = await fetch(configUrl, { cache:"no-store", signal:AbortSignal.timeout(5000) });
  } catch {
    return { message:"The app could not reach its local map configuration. Try Find route again." };
  }
  if (response.status === 404) {
    return { message:"The local map configuration was not found. Serve the frontend folder that contains maps.local.json." };
  }
  if (!response.ok) {
    return { message:"The local map configuration could not be loaded (HTTP " + response.status + ")." };
  }

  let config;
  try {
    config = await response.json();
  } catch {
    return { message:"maps.local.json could not be read as JSON. Check that it contains valid JSON and is saved as UTF-8." };
  }
  const key = typeof config?.mapsEmbedApiKey === "string" ? config.mapsEmbedApiKey.trim() : "";
  return key ? { key } : { message:"No Maps Embed API key is configured in maps.local.json." };
}

async function showPreview(container, origin, destination) {
  // Recheck on submission so creating or correcting the local file works in an open tab.
  const { key, message } = await loadEmbedKey();
  if (!container.isConnected) return;

  const note = document.createElement("p");
  note.className = "meta";
  if (!key) {
    note.textContent = "Google Maps preview unavailable. " + message + " The directions button is still available below.";
    container.append(note);
    container.hidden = false;
    return;
  }

  const url = new URL("https://www.google.com/maps/embed/v1/directions");
  url.search = new URLSearchParams({key,origin,destination,mode:"transit"}).toString();
  const frame = document.createElement("iframe");
  frame.className = "transit-map-frame";
  frame.title = "Google Maps transit route preview from " + origin + " to " + destination;
  frame.loading = "lazy";
  frame.allowFullscreen = true;
  frame.referrerPolicy = "strict-origin-when-cross-origin";
  frame.width = "100%";
  frame.height = "350";

  note.textContent = "Google Maps calculates this preview separately. It may differ from the journey instructions below. If the map is blank or Google shows an error, use the directions button below.";
  frame.addEventListener("error", () => {
    frame.remove();
    note.textContent = "The Google Maps preview is unavailable. Use the directions button below.";
  }, { once:true });
  frame.src = url.href;
  container.append(frame,note);
  container.hidden = false;
}

export function mountTransitMap(container, origin, destination) {
  void showPreview(container,origin,destination);
}