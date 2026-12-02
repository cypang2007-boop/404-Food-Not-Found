# Integration promotion rehearsal

Run from the repository root with Python 3.11, Node and the local Maven cache. The default command checks both owner receipts and the protected baseline, then runs offline Maven with disposable copies of the backend and all 55 data files. The checkout's data hashes are compared before and after.

~~~powershell
py -3.11 -B tools/integration/promote_integration.py
~~~

The checkpoint's promotion directory contains the plan, precondition report, confirmation manifest, before/after hash map and Maven logs. Review the plan's exact file hashes, counts and data-dependent test results. Dirty backend or tooling paths are recorded as a warning. The token binds the current backend sources, protected data snapshot, two approved file replacements, bundle checksums, receipt hashes and simulated results.

The proposed promotion copies only the staged restaurant candidate and destination zones. The staging bundle keeps the remaining geography artifacts. The rehearsal runs the existing Java smoke tests and the full suite with the copied dataset. If the suite hits one of the three known baseline-only assertions, the tool checks that the exact assertion passes against the original files in the same copy. The plan records the failed suite status and the baseline checks separately. An unexpected failure prevents a fresh promotion token.

## Owner apply and rollback

The owner reviews the plan and uses its token for a separate apply. An AI agent requires the owner's message I CONFIRM PROMOTION <token> before invoking apply.

~~~powershell
py -3.11 -B tools/integration/promote_integration.py --apply --reviewer "<name>" --confirm <token>
~~~

Apply rechecks the plan and receipts, saves and verifies both originals under promotion/backup, and creates the local tag pre-integration-promotion at the current HEAD. It atomically replaces each file, checks the dataset hashes, runs the loaders again and records the receipt. A failed copy or loader check restores both original files and checks their hashes. The backup and the tag remain available for recovery.

For a manual rollback, use the two verified originals in the checkpoint's promotion/backup directory to restore data/restaurants.txt and data/destination_zones.txt. Compare their SHA-256 values with the old hashes in the plan before using the dataset. The Git tag identifies the code checkpoint. Keep any eventual data commit separate from code.

