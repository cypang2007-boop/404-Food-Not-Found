# Integration bundle review

From the repository root, run the validator using Python 3.11 and the existing offline Maven cache.

~~~powershell
py -3.11 -B tools/integration/validate_integration_bundle.py
~~~

The validator reads the baseline, approved geo bundle, staged price bundle and archived overlay inputs. It checks the byte-level column differences, price rules, zone membership, waiver and checksums. It rebuilds the overlay for comparison to the candidate and report. The opt-in Java test loads the candidate and zones from an isolated copy and checks that every reference price returns UNKNOWN from the real band filter and strict budget path.

The validation report, diff report and confirmation manifest live under the checkpoint's staging directory. The diff report contains held restaurant IDs and reasons, the top 15 zones by outlet count and up to 20 sample rows per price basis. A passing run prints the owner review token. Re-running with the same inputs produces identical artifacts.

The owner can record their decision from the repository root:

~~~powershell
py -3.11 -B tools/integration/approve_integration.py --reviewer "<name>" --confirm <token>
~~~

The approval command rechecks the live staged hashes and saved reports before creating the checkpoint's integration_approval.json. It carries over the geo waiver, its reason and evidence level. Reference prices are unverified estimates. Walking access is unverified. Approval applies only to the staged bundle. An AI agent requires the owner's message I CONFIRM INTEGRATION <token> before invoking approval.

