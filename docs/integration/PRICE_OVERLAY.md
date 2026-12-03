# Price reference overlay

Run from the repository root with Python 3.11. The tool reads local files and stages into a fresh directory.

~~~powershell
py -3.11 -B tools/integration/apply_price_overlay.py
~~~

The script checks the owner’s geo receipt, all geo file hashes, the pinned baseline and source hashes, and the draft classification. The 109 update indexes are checked against the one-based data row positions in the merged source. Cross-check discrepancies hold individual rows. Checkpoint, schema or protected-column failures stop the run and write a failure report alongside staging.

The bundle lives at `collection_work/teamlead/2026-12-02/staging/price/`. It contains the candidate, the overlay report and SHA256SUMS. The adjacent `inputs/` directory preserves byte-for-byte copies and SHA-256 hashes of the seven inputs. The price bundle references the approved geo inputs by hash.

The candidate retains the approved zones and PX bands. REF codes label the draft research as reference prices. No menu or budget evidence is produced. `priceCheckedAt` is the date the research was checked. The date does not describe the age of the underlying evidence.

An existing output directory is refused. For a reproducibility check, supply `--out-dir` with a fresh path directly under the checkpoint’s staging directory. Identical inputs produce identical candidate and report hashes.

Run the real Java loader in an isolated test directory with the opt-in smoke test.

~~~powershell
mvn -o -q -f backend/pom.xml '-Dtest=GeoStagingCompatibilityTest#actualPriceCandidateLoadsFromIsolatedCopy' '-Dprice.candidate=../collection_work/teamlead/2026-12-02/staging/price/restaurants_candidate.txt' test
~~~

