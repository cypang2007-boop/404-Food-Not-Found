# R01148 enrichment promotion

From the repository root, run the rehearsal with the offline Maven cache and Python 3.11.

~~~powershell
py -3.11 -B tools/collection/promote_staging.py R01148
~~~

The tool replays the owner batch validation, receipt checks and staging import in a disposable directory. It compares all six staging artifacts byte for byte and checks that the schema name and version and the column header match the live files. The source metadata can differ. Appends preserve the live schema line. A passing plan appends only the 154 approved price items and one profile. Existing rows from other restaurants keep their original bytes. Duplicate item IDs and a second promotion for the same outlet are refused.

The plan, confirmation manifest, test log and complete before/after hash map are written under collection_work/R01148/promotion. A failed gate, a Java result mismatch or any Maven failure prevents a token.

The Java probe is compiled only in the disposable backend. It checks the real loader, price block and strict search. A partial charge profile can put an outlet in unconfirmed alternatives. The 997 reference estimates themselves provide no budget or band evidence. The pilot can qualify separately through its approved menu items.

After all gates pass, the owner can review the plan and run:

~~~powershell
py -3.11 -B tools/collection/promote_staging.py R01148 --apply --reviewer "<name>" --confirm <token>
~~~

Apply preserves the two originals in promotion/backup and marks the code checkpoint with the local pre-r01148-promotion tag. It replaces the two files atomically, verifies the loaders and records the receipt. A failed replacement or verification restores both originals and checks the hashes. The promoted restaurants.txt is protected throughout. For manual rollback, restore the two verified files from backup and compare the hashes with the plan. AI agents require the owner's message I CONFIRM PROMOTION R01148 <token> before invoking apply.

