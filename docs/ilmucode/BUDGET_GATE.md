# Phase 5 budget integration gate

Before the 4 December integration release, the owner implements the three `TODO(owner)` methods in `MealPortionSelector` and `BudgetCompatibility` using the decision tables in `BUDGET_METHODS_GUIDE.md`.

1. Remove `@Disabled` from the owner method tests under `backend/src/test/java/com/foodnotfound/search/`.
2. Confirm no `TODO(owner)` method body remains under `backend/src/main/java/`.
3. Run the focused owner tests, then `mvn -q test` from `backend/`.
4. Check that budget requests work and that ordinary search still works.
5. Confirm test, fixture and protected-data counts in `HANDOVER.md` before review.
