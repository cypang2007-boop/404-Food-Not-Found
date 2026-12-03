let snapshot;

async function records() {
  if (!snapshot) {
    snapshot = fetch(new URL("./data/restaurants.json", import.meta.url)).then(response => {
      if (!response.ok) throw new Error("The bundled restaurant catalog could not be loaded.");
      return response.json();
    }).catch(error => {
      snapshot = undefined;
      throw error;
    });
  }
  return snapshot;
}

export const localCatalog = {
  async list(limit) {
    const items = await records();
    return limit == null ? items : items.slice(0, limit);
  },
  async cuisines() {
    const tags = new Map();
    for (const item of await records()) {
      for (const tag of item.cuisines) if (!tags.has(tag.toLowerCase())) tags.set(tag.toLowerCase(), tag);
    }
    return [...tags.values()].sort((a,b) => a.localeCompare(b));
  },
  async restaurant(id) {
    const record = (await records()).find(row => row.restaurantId === id);
    if (!record) throw new Error("Restaurant unavailable.");
    return record;
  },
  async search({keyword = "", radiusKm = 10, cuisines = [], maxBudget, minimumRating,
                minPriceRM, maxPriceRM, maxPriceExclusive} = {}) {
    const numeric = [radiusKm, maxBudget, minimumRating, minPriceRM, maxPriceRM];
    if (numeric.some(value => value != null && (!Number.isFinite(value) || value < 0))
        || minPriceRM != null && maxPriceRM != null && minPriceRM > maxPriceRM) {
      throw new Error("Enter valid numeric filters. The minimum price must not exceed the maximum.");
    }
    const query = keyword.trim().toLowerCase();
    const tags = new Set(cuisines.map(cuisine => cuisine.toLowerCase()));
    const exactMatches = [], closeMatches = [], alternatives = [];
    for (const row of await records()) {
      if (row.distanceKm > radiusKm || query && ![row.name,row.address,row.cuisine,row.zoneName].join(" ").toLowerCase().includes(query)) continue;
      const low = row.minPriceRM, high = row.maxPriceRM;
      const hasPrices = low != null && high != null;
      const intersects = minPriceRM == null && maxPriceRM == null || hasPrices
        && (minPriceRM == null || high >= minPriceRM)
        && (maxPriceRM == null || (maxPriceExclusive ? low < maxPriceRM : low <= maxPriceRM));
      const cuisineMatch = !tags.size || row.cuisines.some(tag => tags.has(tag.toLowerCase()));
      const budgetMatch = maxBudget == null || hasPrices && high <= maxBudget;
      const rating = row.externalRating?.value;
      const ratingMatch = minimumRating == null || rating != null && rating >= minimumRating;
      const failures = [];
      if (!cuisineMatch) failures.push("Cuisine differs from your selection.");
      if (!intersects || !budgetMatch) failures.push(hasPrices ? "Price does not satisfy your budget." : "Price unavailable.");
      if (!ratingMatch) failures.push(rating == null ? "Rating unavailable." : "Rating is below your minimum.");
      if (!failures.length) {
        const partial = hasPrices && (minPriceRM != null && low < minPriceRM ||
          maxPriceRM != null && (maxPriceExclusive ? high >= maxPriceRM : high > maxPriceRM));
        exactMatches.push({...row, matchExplanation:partial ? "Only some options may fall within this price range." : null});
      } else {
        const close = cuisineMatch && intersects && (ratingMatch && !budgetMatch && hasPrices && high <= maxBudget + 5 ||
          budgetMatch && !ratingMatch && rating != null && rating >= minimumRating - 0.3);
        (close ? closeMatches : alternatives).push({...row, matchExplanation:failures.join(" ")});
      }
    }
    return { exactMatches, closeMatches: exactMatches.length < 3 ? closeMatches : [],
      alternatives: exactMatches.length < 3 ? alternatives : [] };
  },
};
