# Pilot collection guide (owner + Chihyang)

**Status:** planning document, 1 Dec 2026. Source of truth: `docs/M2_ENRICHMENT_AND_PRICE_PLAN.md` rev 3.1 (§5, §13.4–13.5, §14). Real data only: never invent, estimate or copy prices from Google, delivery apps or AI. Unknown stays blank or UNKNOWN.
**Pilot outlets:** `pilot_register.csv` (8 + 1 reserve). Claim a row (write your name in the column) before collecting, so nobody repeats work.

## 1. Who collects what
| Person | Collects | Goes into |
|---|---|---|
| Owner | menu photos (every page), item rows, storefront photo, halal evidence, public contacts, receipt photo | `menu_assets`, `price_items`, `price_profile`, `storefront_photos`, `dietary_evidence`, `restaurant_contacts` |
| Chihyang | price **range** rows for outlets where no menu is in hand; destination zones | `menus.txt` (range rows) |
When the owner has an outlet's item rows, that outlet's range row is marked superseded and not collected again. If a range row already exists, item rows replace it and the range is kept for audit.

## 2. Menu photos (owner)
1. Ask permission first ("Boleh saya ambil gambar menu untuk projek universiti?" / "可以拍菜单做大学项目吗？"). Write down yes/no and the person's role. No permission → record only an official link.
2. One photo per page, straight-on, prices readable at 100% zoom, in menu order. Save originals to the shared Google Drive folder: `raw/<restaurantId>/menu/<page>.jpg`. Drive is for originals only; Git gets only approved compressed copies.
3. Photos done does **not** mean prices done. Structured prices are a separate step (section 3).

## 3. Item rows (`price_items`): one row per dish **variant**
Type RM with two decimals in your sheet; the loader stores integer sen (RM15.50 → 1550).
| Column | Rule |
|---|---|
| `dishId` | `<restaurantId>-D001`, `D002`…; all sizes of one dish share it |
| `mealType` | MAIN, LIGHT, SNACK, DESSERT, DRINK |
| `variantLabel` | Small / Regular / Large / Set A… |
| `portionClass` | `STANDARD_SINGLE` only when you can show it; `SNACK_SIZE`, `CHILD_SIZE`, `SHARING`, else `UNKNOWN` |
| `portionEvidence` | `LABELLED_ON_MENU` (menu says 1 pax / single / regular / set for one) · `STAFF_CONFIRMED` (write who and when) · `SEEN_IN_PHOTO` · `CONVENTIONAL_SINGLE_SERVE` (the menu is silent but it is an unmistakable individually plated dish with one price and no sharing wording) · `NONE` |
| `servesPeople` | only if the menu states it |
| `isPromo` / `promoUntil` | promos are recorded but never set price bands |
Do **not**: judge portion by price, treat a platter, steamboat, whole fish/chicken, bucket, family set or "for 2+" as single, divide a sharing dish by guessed diners, or count drinks, snacks and desserts as meals. A dish with several sizes and none labelled standard is `UNKNOWN`.

## 4. Range rows (`menus.txt`, Chihyang)
Minimum and maximum must come from **real main meals** (never water, fries, a drink or a snack). Record: `minItemName`, `maxItemName`, `minRM`, `maxRM`, `rangeScope` (`COMPLETE_MENU_RANGE` only if the whole menu was checked, else `PARTIAL_ITEMS_RANGE`), source, checked date, checker. A range row without both item names is rejected.
Example: water RM2, fries RM5, chicken rice RM8, fried noodles RM10, chicken chop RM18 → range RM8 (chicken rice) to RM18 (chicken chop), never RM2.

## 5. Charges (`price_profile`, owner, from the menu footer or a receipt)
Record each separately: `serviceChargeMode` and `taxMode` = `INCLUDED`, `EXCLUDED` (needs the percentage), `ABSENT_VERIFIED` (the menu or receipt says none) or `UNKNOWN`. Never assume 6% or 10%. Per the guide the owner cited (Customs F&B guide; Claude has not read it), service tax is calculated on the listed price, not on the service charge. **Photograph one receipt per outlet where possible** and write the listed total, the service charge, the tax and the final total, to test the formula in the pilot. Also set `priceCompleteness`: `COMPLETE_MENU` (every main dish captured), `PARTIAL_MENU`, `RANGE_ONLY`.

## 6. Halal evidence (`dietary_evidence`, owner)
Certified: JAKIM/state directory entry or a displayed certificate with number and expiry (photo); confirm it covers this outlet. Indicated: official website/social claim or in-person signage. Non-halal: explicit evidence only. Unknown otherwise; never from cuisine or name. OSM tags are recorded as `OSM_TAG_SUPPORTED` and are never presented as verified.

## 7. Contacts and storefront
Business phone, WhatsApp, website, social links only; chain hotlines are `BRAND_HOTLINE`. No personal numbers. Storefront: landscape, sign and entrance visible, no recognisable faces or number plates, one per outlet.

## 8. Handling checks
- Two people transcribe the **same** menu independently for 2 outlets; compare prices (target ≥ 98% identical).
- Before the engine runs, hand-calculate the expected affordable count at RM8, 10, 15 and 20.
- Send Claude each finished batch for audit before it is loaded.
