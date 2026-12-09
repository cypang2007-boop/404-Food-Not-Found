# Member 4 Handover — 2026-12-09

- **Branch / HEAD / working tree:** `phase-1-integration`, HEAD `112330a`. Many uncommitted changes (below). The owner commits; push target `git push origin phase-1-integration:restaurant-integration`.
- **Live site:** https://food404-um-djcve2f2dugjacd7.eastasia-01.azurewebsites.net (Azure App Service B1, East Asia). Redeployed 9 Dec with everything below (`az webapp deploy -g food404 -n food404-um --src-path deploy/app.jar --type jar`). Health 200; manifest, icons and `phone.js` served.

## Done this session (implemented, with evidence)
| Area | What | Evidence |
|---|---|---|
| Trip timing | Walk row counts from your live position; train times use the planner's exact time only while it is still ahead, otherwise marked "about"; walkers are not "boarded" onto a bus (speed < 2 m/s) | Node checks of `minsToClock`/`timetableWait` 8/8 |
| Novice transit | Clock times for buses ("1:08 pm (in 4 min), 1:44 pm"); "First time on a bus/train?" steps (`rideHowTo` in travel.js); "Copy all steps" plain text; STOP-bell reminder | Node print of `stepsText` |
| Trip precedence | Start trip closes the restaurant panel / Assistant / dialogs; minimise or end puts them back (`tripCoverOthers`/`tripUncoverOthers`) | Playwright phone run |
| Driver's view | Drive/moto/Bike only: map turns heading-up and tilts (32° phone, less on wide screens); GPS course leads; back on route after a detour returns to the planned route | Playwright phone + desktop screenshots |
| Phone UI | Filters fold behind one button (`js/phone.js`); compact hero; chip row scrolls; phone numbers as 03-7781 1743; Assistant starters fixed; titles no longer cut | Playwright screenshots 390×844 |
| Desktop UI | `body.main-narrow/main-tight` from the page's own width; Assistant max width leaves the page 640 px | Playwright 1916×972 |
| Installable app | `manifest.json`, `img/app/icon-192/512.png`, iOS tags | Live URLs 200 |
| Assistant | Every reply worded by ILMU AI (plain Java sentences are re-worded, with checks that every number and quoted button name is kept); exact answers (`javaOnly`: maths, clock) stay Java; area and budget are hard limits in food picks; replies labelled "✦ ILMU AI · from our data" / "From our data" | Assistant tests 133 pass; live Azure replies `aiComposed: true` |

## Tests
- Full suite before the last fix: 861 tests, 1 failure (`AssistantOrchestratorTest.groundedAiReplyIsUsed`, old #65 rule), 7 skipped. Fixed the test to the new rule; assistant tests then 133/133 pass. Full suite not re-run after that fix.
- Command: `/c/Users/User/.ilmucode/tools/apache-maven-3.9.9/bin/mvn -o -q test` from `backend/` (takes ~10 min).

## Known limits / next steps
1. Phone pass still to do on Menu, Social, Saved, Settings (same approach: screenshot at 390×844 with the Playwright script, fix in the phone block of `studio.css`).
2. Numbered ride lists and English trip plans stay exact Java on purpose (`javaWhenEnglish`), so no ride is dropped.
3. "Plan again from where you are" when far from a trip's start is not built.
4. Restaurant card photos: need the Google Maps browser key to allow the Azure address (HTTP referrer) and a project off the demo tier.
5. Any changed JS/CSS needs a new `?v=` in `member4.html` (30-day cache).
6. After the redeploy, delete the old home-screen shortcut and install again so it opens without the browser bar.
