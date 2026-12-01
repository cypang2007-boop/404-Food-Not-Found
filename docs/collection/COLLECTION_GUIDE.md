# Pilot collection guide (owner + Chihyang)

**Status:** planning document, 1 Dec 2026. Source of truth: `docs/M2_ENRICHMENT_AND_PRICE_PLAN.md` rev 4 (§5, §13.4–13.5, §14, §15). Real data only: never invent, estimate or copy prices from Google, delivery apps or AI. Unknown stays blank or UNKNOWN.
**Pilot outlets:** `pilot_register.csv` (9 + 1 reserve). Claim a row (write your name in the column) before collecting, so nobody repeats work.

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
| `mealType` | MAIN, LIGHT, SNACK, DESSERT, DRINK, **SIDE** (rice, side dish, any component that is not a complete meal) |
| `variantLabel` | Small / Regular / Large / Set A… |
| `portionClass` | `STANDARD_SINGLE` only when you can show it; `SNACK_SIZE`, `CHILD_SIZE`, `SHARING`, else `UNKNOWN` |
| `portionEvidence` | `LABELLED_ON_MENU` (menu says 1 pax / single / regular / set for one) · `STAFF_CONFIRMED` (write who and when) · `SEEN_IN_PHOTO` · `CONVENTIONAL_SINGLE_SERVE` (the menu is silent but it is an unmistakable individually plated dish with one price and no sharing wording) · `NONE` |
| `servesPeople` | only if the menu or staff state it (e.g. `4`, `2-3`); never guess a capacity |
| `isPromo` / `promoUntil` | promos are recorded but never set price bands |
Do **not**: judge portion by price, treat a platter, steamboat, whole fish/chicken, bucket, family set or "for 2+" as single, divide a sharing dish by guessed diners, or judge portion from the price, cuisine, restaurant name or restaurant style. Record sharing dishes and group sets too (class `SHARING`): they stay visible on the menu but are never used for an individual budget. A dish with several sizes and none labelled standard is `UNKNOWN`.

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

## 9. Serving classes (record all of them)
Judge **each item on its own evidence**, even in a restaurant where most dishes are for sharing. Three things stay separate: what the item is (`mealType`), how it is meant to be eaten (`portionClass`, `servesPeople`), and what proves it (`portionEvidence`, plus `sourceRef`).
| What you see | mealType | portionClass | servesPeople | portionEvidence |
|---|---|---|---|---|
| Complete individual main meal, including an explicitly priced set for one ("Set A", combo, Western lunch set) | MAIN | STANDARD_SINGLE | empty or 1 | per ladder |
| Drink, dessert, snack sold on its own | DRINK / DESSERT / SNACK | STANDARD_SINGLE | empty or 1 | per ladder |
| Plain rice, side dish, soup add-on | SIDE | any | empty | any |
| Dish meant for sharing, no capacity stated | MAIN | SHARING | empty | the source that shows it |
| Set with a stated capacity ("4 pax", "2-3人") | MAIN | SHARING | the stated value | LABELLED_ON_MENU or STAFF_CONFIRMED |
| Cannot tell | any | UNKNOWN | empty | NONE |
**Evidence ladder:** LABELLED_ON_MENU > STAFF_CONFIRMED > SEEN_IN_PHOTO > CONVENTIONAL_SINGLE_SERVE > NONE. Terms: EN "per person", "set", "for 2", "sharing"; MS "sorang", "untuk 2 orang", "hidang"; ZH "每位", "一人份", "2-3人", "例 / 中 / 大". S/M/L alone is not evidence. A receipt verifies price and charges only; it never proves a portion is suitable. Put the exact menu wording in `variantLabel` or `scopeNote`.

## 10. AI-assisted transcription (draft only)
1. AI may read a menu photo and draft rows into a working sheet **outside `data/`**.
2. A human checks **every price** against the original photo or menu, and every serving claim against what the source shows, before the row is entered. Unverified rows are not entered.
3. Where serving is unclear, enter `UNKNOWN` / `NONE`; do not let the draft guess.
4. Never use AI output as the evidence source: `sourceRef` points to the photo or the person, not the AI.

## 11. Collection levels
L0 listing only · L1 price range (Chihyang) · L2 partial menu (at least 5 eligible dishes for a tier) · L3 complete menu · L4 complete menu with charges and serving evidence. Mark `priceCompleteness=COMPLETE_MENU` only when every page is entered and checked; that status lets "no individual option" be reported as NO_RECORDED_MATCH rather than UNKNOWN.

### Working sheet and original-photo folders

Use `templates/menu_working_sheet.csv` outside `data/`. Its first 20 columns exactly follow the loader's `price_items.v1` header; `verifiedBy`, `verifiedDate`, and `sourcePhoto` are working-sheet helpers only. Enter **integer sen** in `priceSen` (RM15.50 → `1550`, maximum `200000`), not RM decimals. This template uses the production unit rather than adding an RM column. `checkedAt` and `verifiedDate` use `YYYY-MM-DD`; both checker pairs must be filled. Every price needs a human source check (D-25). `SIDE` is accepted but never establishes main-meal affordability.

Original folder scaffold (documentation only; no placeholder photos):

```text
raw/<restaurantId>/menu/01.jpg
raw/<restaurantId>/menu/02.jpg
raw/<restaurantId>/storefront/01.jpg
```

Keep originals in Drive; a local copy may use this layout. Use permanent restaurant IDs, zero-padded page numbers in menu order, and separate folders for menu and storefront. Do not rename, replace or delete originals through these tools. `sourcePhoto` is a filename such as `01.jpg`, resolved only within that row's restaurant menu folder. Record exact capacity wording in `variantLabel` or `scopeNote`; filled `servesPeople` requires `LABELLED_ON_MENU` or `STAFF_CONFIRMED`, with the source/person in `sourceRef`. The validator checks recorded evidence, not whether the menu actually states the claim. A human must verify that. Unknown capacity stays blank; no new evidence columns are introduced.

From the repository root (Python 3.11+):

```sh
python tools/collection/validate_working_sheet.py path/to/filled_sheet.csv --raw path/to/raw
python tools/collection/prepare_photos.py --raw path/to/raw
python -m unittest discover -s tools/collection -p "test_*.py"
```

Validation prints every detected row error and exits non-zero on errors. It reads `data/restaurants.txt` only; it does not import or write production rows. `dishType` remains blank pending R3. Verification helpers must be removed by a later reviewed importer, not copied into `price_items.txt`.

### Compressed copies and staging manifest

Photo preparation needs Pillow (`python -m pip install Pillow` if unavailable). U-8 remains pending, so the default output is **`media_staging/`**, not the application media folder. Only local JPEG, PNG, WebP and TIFF files are processed. Originals are read only; filenames are sorted to give stable page numbering. Use a fresh output directory for each batch; existing outputs/manifests are never overwritten. A failed batch may leave partial staging copies: inspect them and choose a fresh output folder for retry.

Outputs are `media_staging/<restaurantId>/menu/<restaurantId>_menu_<nn>.jpg` and `media_staging/<restaurantId>/storefront/<restaurantId>_front_<nn>.jpg`: JPEG quality 80, long edge at most 1600/1000 pixels respectively, without upscaling. Orientation is applied before all metadata (including EXIF GPS) is stripped. Text readability still needs a human check at 100% zoom; adjust the source capture if unreadable. Compression is not permission to publish.

`media_staging/manifest.csv` contains exactly `restaurantId,type,original,compressed,width,height,bytes`. `type` is `menu` or `storefront`; `original` is relative to the input raw folder and `compressed` relative to the output folder. This is a staging manifest for the later importer, not either production TXT schema. Menu version/page completeness, asset IDs, source, hosting permission, branch verification and storefront privacy checks must still be supplied/reviewed before mapping to `menu_assets` / `storefront_photos`. No such facts are inferred from a filename. The script prints photo count and total bytes before/after; originals and unapproved copies must not be staged for Git. Only approved compressed assets may enter the final media directory once U-8 is resolved.

## 12. Asking the restaurant
Use `ENQUIRY_TEMPLATE.md` through public business contacts only; log each enquiry in the register so an outlet is not contacted twice.
