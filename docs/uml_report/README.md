# 404 Food Not Found: UML figures for the report

All figures are black and white, one image per figure, drawn with Graphviz from a parser that reads the Java source (commit c3c6f4b). Every class, attribute, operation, `extends`, `implements` and association field shown was checked against the source; the generator stops if one does not exist.

Use the PNG (220 dpi) for Word, or the SVG if you want to resize without blur. `source/*.dot` can be edited and re-rendered with `dot -Tpng file.dot`.

## Figure list and where to put each in the report

| File | Figure | Shows | Report section |
|---|---|---|---|
| fig00 | Key classes overview | 17 key classes, names only | Class diagram (overall) |
| fig01 | System architecture | 5 layers + external services | System architecture design |
| fig02a | Filter hierarchy | abstract `RestaurantFilter` + 7 subclasses | Inheritance, polymorphism, abstraction |
| fig02b | Catalog search collaboration | `CatalogManager`, `RestaurantFilter`, `SearchContext`, `MatchStatus` | Food discovery module |
| fig02c | Web search path | `RestaurantController` → `RestaurantManager` | Food discovery module (web) |
| fig03a | Budget matching | `BudgetEvaluator.Decisions` interface + `OwnerDecisions` | Interface and realization |
| fig03b | Rating providers | abstract `RatingProvider`, `NoRatingProvider` | Abstraction (fallback) |
| fig04a | Ride-Buddy matching | request/group arrays and counters | Arrays of objects |
| fig04b | Group chat + entry points | `ChatManager`, `Events`, console, controller | Ride-Buddy module |
| fig05a | AI assistant routing | orchestrator, router, specialists | AI integration |
| fig05b | Central AIHelper | `ask(String)`, `AIServiceException` | AI integration and fallback |
| fig06a | Reviews and feedback | review, feedback, admin access | Reviews and feedback |
| fig06b | Personalisation | `SmartService`, preferences, profiles, moderation | Personalisation |
| fig07a | restaurants.txt | `RestaurantFileManager`, `TxtCodec` | File handling |
| fig07b | Shared FileStore | five managers → `FileStore` | File handling |
| fig08 | Exceptions | representative custom exceptions | Error handling (or appendix) |
| fig09 | Travel planning | planner + transit/road/rail (optional) | Optional |
| fig10 | Notation key | symbols used | Put once before the diagrams |

## Notation (follows the Visual Paradigm and GeeksforGeeks tutorials)
- Class box with three compartments: name, attributes, operations. Visibility `+ - # ~` is taken from the Java modifier, never assumed.
- Abstract class and abstract operations in italics; static members underlined; `«interface»`, `«enumeration»`, `«record»` stereotypes.
- Generalization (`extends`): solid line, hollow triangle at the parent. Realization (`implements`): dashed line, hollow triangle at the interface.
- Association: solid line, open arrow; the multiplicity written on the arrow refers to the class at the arrow tip. Dependency: dashed open arrow with `«use»`, `«create»`, `«throw»` or `«catch»`.
- Aggregation and composition are not used, because the code does not show a clear ownership or lifecycle relationship that would justify a diamond.

## Suggested placement in the report
- Main report: Fig 0, 1, 2A, 2B, 2C (the web Food tab uses this path), 3A, 4A, 4B, 5A, 5B, 7A, 7B. Put the notation key (fig10) before the first class diagram.
- Appendix: 3B, 6A, 6B, 8, 9.

## Round 2 changes (checked against the Java source)
- Fig 3B: RatingProvider only *uses* RatingInfo; NoRatingProvider is the class that creates it.
- Fig 5B: relabelled to plain `throws` / `catches`.
- Setter-injected links (AssistantController->AIHelper, FeedbackManager->AdminAccess, TravelPlanner->journeys/timetable/roads) are now `0..1`. Fixed-array caps (0..500, 0..2000) kept: they are real limits in the code.
- Fig 1: states that the console calls the managers directly and the controller layer is web-only.
- Notation key: added «record» and how to read multiplicity.
- Composition not drawn (optional; kept simple).

## Decisions you should know about
1. **Two food-search paths exist in the code.** The web Food tab posts to `/api/restaurants/search`, which uses `RestaurantManager` (fig02c). The seven-filter polymorphic engine is `CatalogManager.search()` (fig02a, fig02b), used by `RestaurantConsole` and `CatalogController`. In the report, describe both, and use fig02a as the polymorphism evidence. `CatalogManager` builds a local `RestaurantFilter[7]` and calls `evaluate()` through the parent type, so it is shown as a dependency, not an association.
2. **Multiplicities come from the code.** `CarpoolManager` arrays are fixed at 500 (`MAX_RECORDS`), chat messages 2000, reviews 2000, feedback 500. `CatalogManager.restaurants` starts at 2500 and grows, so it is `0..*`.
3. **`CarpoolGroup` does not hold `User` objects.** Members are a `String[] memberUserIds`, so no object association to a user class is drawn. The group size limit is the `capacity` field, not a fixed number.
4. **Ride-Buddy and AI diagrams omit** prompt constants, JSON helpers, nested result classes, getters and setters, as the review suggested. Getters and setters appear only where they illustrate encapsulation (`getName`, `getSeatsLeft`).
5. `FareEstimator` (named in the ChatGPT review) does not exist in the source, so it is not drawn.

## File storage table (for the report)
Records are text lines with fields separated by `|` (escaped by `TxtCodec`). `restaurants.txt` has a `#schema=restaurants.v2` line, then a header row of 37 columns, then one row per outlet (2,248 rows).

| File | Written / read by | Purpose |
|---|---|---|
| restaurants.txt | `RestaurantFileManager`, `RestaurantDataset` | Restaurant dataset |
| carpool_requests.txt, carpool_groups.txt, carpool_counters.txt | `CarpoolManager` | Ride requests, groups, id counters |
| group_messages.txt, reports.txt, moderation_log.txt, chat_counters.txt | `ChatManager` | Group chat and reports |
| reviews.txt | `ReviewManager` | Student reviews |
| feedback.txt | `FeedbackManager` | Reports about restaurants |
| preferences.txt | `PreferenceManager` | Taste notes |
| profiles.txt | `ProfileStore` | Student profile fields |
| user_pins.txt, auth_tokens.txt | `AuthManager` | Hashed PINs and sign-in tokens |
| sanctions.txt, hidden_places.txt, notices.txt | `ModerationDesk` | Admin decisions |
| ai_log.txt | `AIHelper` | AI call log |
