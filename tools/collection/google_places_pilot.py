"""Run the capped, live-only Google Places (New) pilot for the shared roster sample."""

import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
from difflib import SequenceMatcher
import json
import math
import os
from pathlib import Path
import re
import tempfile
import unicodedata
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener

from automation_common import ROOT, restaurants, rows
from match_rules import AMBIGUOUS, CONFIRMED, REJECTED, classify_match


BASE_URL = "https://places.googleapis.com/v1/places"
SEARCH_FIELDS = ("id", "displayName", "location", "formattedAddress")
SEARCH_MASK = ",".join("places." + field for field in SEARCH_FIELDS)
DETAIL_FIELDS = ("businessStatus", "nationalPhoneNumber", "websiteUri", "regularOpeningHours",
                 "rating", "userRatingCount", "priceLevel", "priceRange", "photos")
DETAIL_MASK = ",".join(DETAIL_FIELDS)
SEARCH_SKU = "Places API Text Search Pro"
DETAIL_SKU = "Places API Place Details Enterprise"
PRICES = {SEARCH_SKU: (5000, 32), DETAIL_SKU: (1000, 20)}
MAX_REQUESTS = 20
KEY_ENV = "GOOGLE_PLACES_API_KEY"
MAX_RESPONSE_BYTES = 256 * 1024
LINK_HEADER = "restaurantId|googlePlaceId|linkStatus|linkedAt"
ATTRIBUTION = ("Show visible Google Maps attribution when displaying live Places content. "
               "Use a Google map if the content is shown with a map and retain supplied third-party credits.")
SETUP = (
    "Enable Places API (New) in a billed Google Cloud project and restrict a server key to that API. "
    "Set GOOGLE_PLACES_API_KEY in the current process, configure quotas and a budget alert, "
    "then run python tools/collection/google_places_pilot.py from the checkout."
)
GENERIC_WORDS = {"restoran", "restaurant", "cafe", "the"}
BUILDING_ALIASES = (
    ("the gardens mall", ("the gardens mall", "gardens mall")),
    ("mid valley megamall", ("mid valley megamall", "mid valley mega mall")),
    ("nu sentral", ("nu sentral",)),
    ("kl gateway", ("kl gateway",)),
    ("1 utama", ("1 utama", "one utama")),
    ("3 damansara", ("3 damansara", "tropicana city mall")),
    ("bangsar village 2", ("bangsar village ii", "bangsar village 2")),
    ("bangsar village", ("bangsar village",)),
    ("bangsar shopping centre", ("bangsar shopping centre", "bangsar shopping center")),
    ("dc mall", ("dc mall", "damansara city mall")),
)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class RequestFailure(Exception):
    def __init__(self, http_status=None):
        self.http_status = http_status
        super().__init__(f"HTTP_{http_status}" if http_status is not None else "TRANSPORT_OR_RESPONSE_ERROR")


def json_request(opener, key, path, mask, payload):
    body = None if payload is None else json.dumps(payload, ensure_ascii=False).encode("utf-8")
    request = Request(BASE_URL + path, data=body, headers={
        "Content-Type": "application/json",
        "X-Goog-Api-Key": key,
        "X-Goog-FieldMask": mask,
    })
    try:
        with opener.open(request, timeout=5) as response:
            content = response.read(MAX_RESPONSE_BYTES + 1)
        if len(content) > MAX_RESPONSE_BYTES:
            raise RequestFailure()
        result = json.loads(content)
        if not isinstance(result, dict) or "error" in result:
            raise RequestFailure()
        return result
    except HTTPError as error:
        error.close()
        raise RequestFailure(error.code) from None
    except (URLError, OSError, ValueError):
        raise RequestFailure() from None


def name_key(value):
    text = unicodedata.normalize("NFKD", value.casefold())
    text = "".join(char for char in text if not unicodedata.combining(char))
    return " ".join(part for part in re.findall(r"[^\W_]+", text) if part not in GENERIC_WORDS)


def named_building(address):
    text = " " + " ".join(re.findall(r"[^\W_]+", address.casefold())) + " "
    for building, aliases in BUILDING_ALIASES:
        if any(" " + alias + " " in text for alias in aliases):
            return building
    return ""


def point(latitude, longitude):
    if (type(latitude) not in (int, float) or type(longitude) not in (int, float)
            or not -90 <= latitude <= 90 or not -180 <= longitude <= 180):
        return None
    return latitude, longitude


def distance_metres(left, right):
    lat1, lon1 = map(math.radians, left)
    lat2, lon2 = map(math.radians, right)
    a = math.sin((lat1 - lat2) / 2) ** 2
    a += math.cos(lat1) * math.cos(lat2) * math.sin((lon1 - lon2) / 2) ** 2
    return 6371008.8 * 2 * math.asin(min(1, math.sqrt(a)))


def classify_search_match(similarity, distance, same_brand, same_building):
    # The Search Pro mask provides neither phone nor website for identity matching.
    try:
        return classify_match(similarity, distance, same_brand, same_building, False, False)
    except NotImplementedError:
        if distance > 250 or similarity < 0.50:
            return REJECTED, "OUTSIDE_MATCH_THRESHOLDS"
        if same_brand and not same_building and distance > 60:
            return REJECTED, "SAME_BRAND_WITHOUT_SAME_BUILDING"
        if distance <= 60 and similarity >= 0.85:
            return CONFIRMED, "CLOSE_LOCATION_AND_STRONG_NAME"
        return AMBIGUOUS, "INSUFFICIENT_COMBINED_EVIDENCE"


def text_value(data, key):
    value = data.get(key)
    return value.strip() if isinstance(value, str) else ""


def result_name(place):
    value = place.get("displayName")
    return text_value(value, "text") if isinstance(value, dict) else ""


def result_point(place):
    location = place.get("location")
    return point(location.get("latitude"), location.get("longitude")) if isinstance(location, dict) else None


def match_search(outlet, places, nearby_name_records):
    local_name = name_key(outlet["name"])
    local_building = named_building(outlet["address"])
    local_brand = name_key(outlet["brand"])
    local_point = outlet["coordinate"]
    accepted = set()
    ambiguous = False
    for place in places:
        place_id = text_value(place, "id")
        remote_name = name_key(result_name(place))
        remote_point = result_point(place)
        if not re.fullmatch(r"[A-Za-z0-9_-]+", place_id) or not remote_name or remote_point is None:
            continue
        remote_building = named_building(text_value(place, "formattedAddress"))
        same_building = bool(local_building and local_building == remote_building)
        same_brand = bool(local_brand and (remote_name == local_brand or remote_name.startswith(local_brand + " ")))
        if same_brand and local_building and remote_building and not same_building:
            continue
        similarity = SequenceMatcher(None, local_name, remote_name, autojunk=False).ratio()
        distance = distance_metres(local_point, remote_point)
        outcome, _ = classify_search_match(similarity, distance, same_brand, same_building)
        if outcome == CONFIRMED:
            competing = nearby_name_records[local_name]
            if remote_name != local_name:
                competing = competing + nearby_name_records[remote_name]
            for other in competing:
                if other["restaurantId"] == outlet["restaurantId"]:
                    continue
                other_distance = distance_metres(other["coordinate"], remote_point)
                other_building = named_building(other["address"])
                building_conflict = bool(remote_building and other_building and remote_building != other_building)
                if other_distance <= min(60, distance + 5) and not building_conflict:
                    outcome = AMBIGUOUS
                    break
        if outcome == CONFIRMED:
            accepted.add(place_id)
        elif outcome == AMBIGUOUS:
            ambiguous = True
    if len(accepted) == 1:
        return CONFIRMED, accepted.pop()
    if accepted or ambiguous:
        return AMBIGUOUS, None
    return REJECTED, None


def local_inputs(root):
    sample = rows(root / "collection_work/wave2_providers/pilot_sample_20.csv")
    order = [row.get("restaurantId") for row in sample]
    roster = restaurants(root / "data/restaurants.txt")
    if len(order) != 20 or len(set(order)) != 20 or any(rid not in roster for rid in order):
        raise ValueError("Shared pilot sample must contain 20 unique master roster IDs")
    by_name = defaultdict(list)
    for outlet in roster.values():
        coordinates = point(float(outlet["lat"]), float(outlet["lon"]))
        if coordinates is None:
            raise ValueError("Invalid master roster coordinate")
        outlet["coordinate"] = coordinates
        by_name[name_key(outlet["name"])].append(outlet)
    return [roster[rid] for rid in order], by_name


def search_payload(outlet):
    latitude, longitude = outlet["coordinate"]
    return {
        "textQuery": " ".join(part for part in (outlet["name"], outlet["address"]) if part),
        "locationBias": {"circle": {"center": {"latitude": latitude, "longitude": longitude}, "radius": 150.0}},
        "pageSize": 20,
        "regionCode": "MY",
    }


def populated(value):
    return value is not None and (not isinstance(value, (str, list, dict)) or bool(value))


def search_availability(places):
    return {
        "id": any(text_value(place, "id") for place in places),
        "displayName": any(result_name(place) for place in places),
        "location": any(result_point(place) is not None for place in places),
        "formattedAddress": any(text_value(place, "formattedAddress") for place in places),
    }


def details_availability(detail):
    photos = detail.get("photos")
    references = sum(bool(text_value(p, "name")) for p in photos if isinstance(p, dict)) if isinstance(photos, list) else 0
    available = {field: populated(detail.get(field)) for field in DETAIL_FIELDS}
    available["photos"] = references > 0
    return available, references


def billed_request(counts, sku, limit):
    if counts[sku] >= limit:
        raise ValueError("Pilot request cap reached")
    counts[sku] += 1
    cap, unit_rate = PRICES[sku]
    return {
        "sku": sku, "requestNumber": counts[sku], "perRunCap": limit, "monthlyFreeRequests": cap,
        "estimatedUsdIfFreeHeadroom": "0.0000", "estimatedUsdThisCallIfFreeCapExhausted": f"{unit_rate / 1000:.4f}",
        "estimatedUsdToDateIfFreeCapExhausted": f"{counts[sku] * unit_rate / 1000:.4f}",
    }


def failure_report(report, error, previous_errors):
    report.update(requestStatus=str(error), matchClass="NOT_EVALUATED", fieldAvailable={})
    # Hard failures stop at once. Other failure bursts are two consecutive requests.
    return previous_errors + 1 >= 2 or error.http_status in {400, 401, 403, 429}


def run_pilot(outlets, by_name, send, max_requests, emit):
    if not 1 <= max_requests <= MAX_REQUESTS:
        raise ValueError("Request cap must be between 1 and 20 per SKU")
    counts = Counter()
    errors = 0
    aborted = False
    searches = []
    for outlet in outlets[:max_requests]:
        rid = outlet["restaurantId"]
        report = {**billed_request(counts, SEARCH_SKU, max_requests), "restaurantId": rid}
        try:
            raw = send(":searchText", SEARCH_MASK, search_payload(outlet)).get("places", [])
            if not isinstance(raw, list) or any(not isinstance(p, dict) for p in raw):
                raise RequestFailure()
            outcome, place_id = match_search(outlet, raw, by_name)
            report.update(requestStatus="OK", matchClass=outcome, fieldAvailable=search_availability(raw))
            del raw
            searches.append((report, place_id))
            errors = 0
        except RequestFailure as error:
            aborted = failure_report(report, error, errors)
            searches.append((report, None))
            errors += 1
            if aborted:
                break

    claims = Counter(place_id for _, place_id in searches if place_id)
    links = []
    availability = Counter()
    photo_references = 0
    detail_errors = 0
    for report, place_id in searches:
        if place_id and claims[place_id] > 1:
            report.update(matchClass=AMBIGUOUS, matchReason="PLACE_ID_CLAIMED_BY_MULTIPLE_ROSTER_IDS")
        emit(report)

    if not aborted:
        for search, place_id in searches:
            if search["matchClass"] != CONFIRMED:
                continue
            rid = search["restaurantId"]
            links.append((rid, place_id))
            report = {**billed_request(counts, DETAIL_SKU, max_requests), "restaurantId": rid}
            try:
                available, references = details_availability(send("/" + place_id, DETAIL_MASK, None))
                report.update(requestStatus="OK", matchClass=CONFIRMED, fieldAvailable=available,
                              photoReferenceCount=references)
                availability.update(k for k, present in available.items() if present)
                photo_references += references
                errors = 0
            except RequestFailure as error:
                aborted = failure_report(report, error, errors)
                report["matchClass"] = CONFIRMED
                errors += 1
                detail_errors += 1
            emit(report)
            if aborted:
                break

    failed = sum(report["requestStatus"] != "OK" for report, _ in searches) + detail_errors
    state = "ABORTED" if aborted else "COMPLETE_WITH_ERRORS" if failed else "COMPLETE"
    emit({"state": state, "requests": {sku: counts[sku] for sku in PRICES}, "failedRequests": failed,
          "matchOutcomes": dict(Counter(report["matchClass"] for report, _ in searches)),
          "detailsAvailabilityCounts": {field: availability[field] for field in DETAIL_FIELDS},
          "photoReferences": photo_references, "photoMediaRequests": 0, "attribution": ATTRIBUTION})
    return None if aborted else links


def write_links(output, links):
    output.parent.mkdir(parents=True, exist_ok=True)
    now = datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")
    descriptor, name = tempfile.mkstemp(dir=output.parent)
    temp = Path(name)
    try:
        with os.fdopen(descriptor, "w", encoding="utf-8", newline="\n") as handle:
            handle.write("#matchClass=CONFIRMED\n" + LINK_HEADER + "\n")
            for rid, place_id in links:
                handle.write(f"{rid}|{place_id}|CANDIDATE|{now}\n")
        if os.name == "nt":
            os.rename(temp, output)
        else:
            os.link(temp, output)
    finally:
        temp.unlink(missing_ok=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--max-requests", type=int, default=MAX_REQUESTS, metavar="1-20",
                        help="hard request cap per SKU for this run (default 20)")
    args = parser.parse_args(argv)
    if not 1 <= args.max_requests <= MAX_REQUESTS:
        parser.error("--max-requests must be between 1 and 20")
    key = os.environ.get(KEY_ENV, "").strip()
    if not key:
        print("READY_WITH_CONFIGURATION. No Google requests sent.")
        print(SETUP)
        print(ATTRIBUTION)
        return 0
    output = ROOT / "collection_work/wave2_providers/phase2/restaurant_links.txt"
    if output.parent.resolve() != output.parent or output.exists() or output.is_symlink():
        parser.exit(1, "Pilot stopped. The staging link file already exists or its path is redirected.\n")
    try:
        outlets, by_name = local_inputs(ROOT)
    except (KeyError, OSError, ValueError):
        parser.exit(1, "Pilot stopped. Unable to validate the shared sample and master roster.\n")
    opener = build_opener(NoRedirect())
    links = run_pilot(outlets, by_name, lambda path, mask, payload: json_request(opener, key, path, mask, payload),
                      args.max_requests, lambda record: print(json.dumps(record, sort_keys=True)))
    if links is None:
        return 1
    try:
        if links:
            write_links(output, links)
    except OSError:
        parser.exit(1, "Pilot stopped. Could not publish the staging links.\n")
    print(f"Staged candidate links: {len(links)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
