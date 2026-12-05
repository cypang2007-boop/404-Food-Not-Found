# Makamakan and Nero Nero owner review

Collective review token **`bacae918e047`**. This covers both menus and the Tier B portion proposals. The bundle is unsigned. Retain the earlier review directory for its audit history and use the new directory for this decision.

## Evidence and portions

The package contains 78 Makamakan and 48 Nero Nero fixed-price item rows. A portion proposal uses the existing Tier A/B review and the existing conventional-serving projection. The web evidence is the exact retained dish name, section, price and variant. Tier B means a normal single portion is supported by the dish and section, while the menu leaves portion size unstated. The same photo requirements continue to apply to the physical-menu workflow.

- Makamakan has 21 conventional-single price rows covering 20 dishes. The two Char Kuey Teow variants share one dish ID. The eight rows under `For Sharing` carry that explicit label in scenario B and cannot count as individual meals. The partial payable display adds the stated 10% service charge. The menu gives no tax rate. The 26 August 2026 date is PDF modification metadata. The printed publication date is unestablished.
- Nero Nero has 13 conventional-single rows from the pasta and risotto course and selected plated mains. Pizza size and ambiguous mains remain unknown. The publication date stays `UNDATED` and the receipt requires `--accept-undated`. The recorded `++` wording gives neither a tax rate nor a service-charge rate.
- The complete review CSV classifies all 126 rows. The exceptions CSV lists the rows excluded from individual-main classification, the four Makamakan add-ons, the Nero market-price and unfixed-price observations, the set-lunch note, and the preserved stored reference-source discrepancy.

## Java rehearsal

Both scenarios used the real loaders and API at localhost, with separate disposable copies of the dataset. The protected data retained one outlet with item-level prices. Both copies loaded three outlets with item-level prices, 280 item rows and three profiles. Each loaded 2,248 restaurants with zero skipped and no enrichment orphans.

| Scenario and restaurant | Eligible MAIN dishes | Listed meal range | Known payable range | Generated bands |
|---|---:|---|---|---|
| A · Makamakan | 0 | Unknown | Unknown | PX |
| A · Nero Nero | 0 | Unknown | Unknown | PX |
| B · Makamakan | 20 | RM21.90–32.90 | RM24.09–36.19 including known charges | P3, P4 |
| B · Nero Nero | 13 | RM58.00–168.00 | Unknown | P5 |

At RM10, RM15, RM20, RM25 and RM50, scenario A has no eligible dishes and strict search returns neither outlet. In scenario B, the evaluator finds Makamakan counts of 0, 0, 0, 2 and 20 out of 20. Strict search returns the last two as unconfirmed alternatives (`LIMITED_MATCH` and `STRONG_MATCH`). Nero Nero has no recorded match at all five thresholds. Requiring confirmed charges excludes both outlets from all five searches. Confirmed budget coverage gains zero outlets at these thresholds. Strict search gains one unconfirmed outlet at RM25 and RM50.

## Portable evidence

`R2_WEB_MENU_PROVENANCE.json` is a compact companion for the proposed data commit. It contains source URLs, retrieval timestamps, capture and extracted-fact digests, outlet and access evidence, freshness flags, 18 factual price samples and the proposed item IDs. It carries the factual evidence needed to explain the change without reproducing menu descriptions, images, HTML or PDFs. Batch approval and promotion receipt fields are null until those owner actions occur. Attach the actual receipts and their hashes separately after those actions.

The team lead can inspect this metadata and reconcile the samples, receipt hashes and published tables. To reproduce the exact pre-promotion gates, the team lead needs the original owner host/scope CSVs, capture outcome logs, retained factual extract CSVs and the exact review package from `collection_work`. The full package can be transferred internally where the recorded terms permit factual extraction and storage. A SHA-256 comparison proves byte equality given the corresponding bytes. It cannot recover or authenticate the deleted HTML/PDF or establish that the transcription was accurate. The two spot-check sheets support that separate human check.

## Owner commands

Review `portion_proposals.csv`, `exceptions.csv` and `spotcheck.csv` under `collection_work/wave1/v1_staging/r2/web_price_portion_review/`. Use the collective token only if you accept the Tier B proposals and the dated and undated evidence described above. A requested exception requires revising the proposal set and issuing a new token before approval.

```powershell
py -B tools/collection/approve_batch.py --web-price-manifest collection_work/wave1/v1_staging/r2/web_price_portion_review/web_price_manifest.json --reviewer "Jian Cheng" --confirm bacae918e047 --accept-undated
py -B tools/collection/promote_staging.py --wave-stage collection_work/wave1/v1_staging/r2/web_price_portion_review --batch 6
```

The second command is a dry run. After approval it prepares a separate owner promotion token. Before approval it runs with all portions unknown and produces only a simulation.

To reproduce the localhost API and evaluator rehearsal from the unsigned package, first build the existing jar with offline Maven, then run the existing scenario helper. Use `--java` with the installed Java executable if the system command is a launcher shim.

```powershell
mvn -o -q -f backend/pom.xml "-DskipTests" package
py -B tools/collection/simulate_web_price_budget.py collection_work/wave1/v1_staging/r2/web_price_portion_review --jar backend/target/food-not-found-backend-0.1.0-SNAPSHOT.jar --maven
```
