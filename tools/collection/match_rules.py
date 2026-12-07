"""Shared, conservative provider identity and field safeguards."""
import math
import re
import unicodedata

CONFIRMED, AMBIGUOUS, REJECTED = "CONFIRMED", "AMBIGUOUS", "REJECTED"


def normalized_name(value):
    """Normalize punctuation and a trailing CJK translation after a Latin name."""
    text = unicodedata.normalize("NFKC", value or "").casefold()
    text = "".join(char for char in unicodedata.normalize("NFKD", text)
                   if not unicodedata.combining(char))
    # Only a trailing translation is removed. CJK-only names retain their identity.
    if re.search(r"[a-z]", text):
        text = re.sub(r"[\s(（\-–/]*[\u3400-\u9fff][\u3400-\u9fff\s、，,()（）]*$", "", text)
    words = re.findall(r"[^\W_]+", text, re.UNICODE)
    return " ".join(word for word in words if word not in {"restoran", "restaurant", "cafe", "the"})


def classify_match(name_sim, distance_m, same_brand, same_building,
                   phone_match, website_match, *, field=None, shared_phone=False,
                   same_brand_neighbour=False, address_conflict=False):
    """Classify identity, with optional field and branch context.

    The six positional arguments preserve existing caller compatibility.
    Shared phones cannot corroborate identity. Neighbour competition and
    conflicting premises require review. Field acceptance is distinct from identity.
    """
    if not math.isfinite(name_sim) or not 0 <= name_sim <= 1:
        return AMBIGUOUS, "invalid_name_similarity"
    if distance_m is None or not math.isfinite(distance_m) or distance_m < 0:
        return AMBIGUOUS, "coordinate_gap"
    if distance_m > 250 or name_sim < .50:
        return REJECTED, "outside_distance_or_name_threshold"
    if same_brand and not same_building and distance_m > 60:
        return REJECTED, "same_brand_without_same_building_beyond_60m"
    if address_conflict or same_brand_neighbour:
        return AMBIGUOUS, "conflicting_premise_or_competing_branch"
    if field == "phone" and shared_phone:
        return AMBIGUOUS, "shared_phone_excluded"
    if field in {"phone", "address"} and same_brand and distance_m > 30 and not same_building:
        return AMBIGUOUS, "same_brand_over_30m_without_same_building"
    if distance_m <= 60 and name_sim >= .85:
        return CONFIRMED, "close_location_and_strong_name"
    if distance_m <= 150 and name_sim >= .70 and (phone_match and not shared_phone or website_match):
        return CONFIRMED, "nearby_name_with_phone_or_website_match"
    return AMBIGUOUS, "insufficient_combined_evidence"
