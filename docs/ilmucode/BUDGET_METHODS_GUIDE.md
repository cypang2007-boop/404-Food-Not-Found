# Budget methods — your guide (contracts, expected results, guided exercises)

**For:** Jian Cheng (owner). **Status:** planning document, revision 4, 1 Dec 2026. No Java here: you write the three methods yourself.
**Where they live (created by ILMUCode as `// TODO(owner)` stubs):** `search/MealPortionSelector.selectSuitablePortion`, `search/BudgetCompatibility.classifyRange`, `search/BudgetCompatibility.tierFor`.
**Gate (4 Dec):** all three implemented, every `@Disabled` removed from `backend/src/test/java/**/search/`, no `TODO(owner)` markers, full suite green.
**Rules for you:** `MenuItem` keeps meal type, portion class and evidence as Strings, so compare with the constants (`MenuItem.MEAL_MAIN.equals(...)`), never `==`; integer sen only; arrays + counters; no `Collections`; validate input and throw `InvalidBudgetInputException` (unchecked); Javadoc with Precondition / Postcondition (copy the contract below and adjust the wording to your own).

> Money is stored in **sen**: RM15.50 = 1550. Comparing `int`s avoids floating-point errors such as `0.1 + 0.2 != 0.3`.

---

## 1. `classifyRange` — warm-up (about 8 lines)

```
public static RangeStatus classifyRange(int minSen, int maxSen, int budgetSen)
```

| Input rule | Behaviour |
|---|---|
| `budgetSen <= 0` | throw `InvalidBudgetInputException` |
| `minSen == NO_PRICE` or `maxSen == NO_PRICE` (−1) | return `UNKNOWN` (before any other price check) |
| other `minSen <= 0` or `maxSen <= 0` | throw `InvalidBudgetInputException` |
| `minSen > maxSen` (both valid) | throw `InvalidBudgetInputException` |
| `maxSen <= budgetSen` | `FULL_RANGE` |
| `minSen <= budgetSen` (and max above budget) | `SOME_AFFORDABLE` |
| otherwise | `OVER_BUDGET` |

A price **equal** to the budget is affordable. Expected results (min, max, budget → result):

| min | max | budget | result |
|---|---|---|---|
| 800 | 1500 | 1500 | FULL_RANGE |
| 1500 | 2500 | 1500 | SOME_AFFORDABLE |
| 1500 | 1500 | 1500 | FULL_RANGE |
| 1501 | 2500 | 1500 | OVER_BUDGET |
| 800 | 2600 | 3100 | FULL_RANGE |
| −1 | −1 | 1500 | UNKNOWN |
| 2000 | 1000 | 1500 | exception |
| 800 | 1500 | 0 | exception |

**Exercise 1.** Without writing code, answer: in what order must the checks run so that a range with `min > max` is rejected before it is classified? What happens if you test `minSen <= budgetSen` **before** `maxSen <= budgetSen`? (Hint: try min 800, max 1000, budget 1500 by hand.)

---

## 2. `tierFor` — integer maths (about 10–12 lines)

```
public static BudgetTier tierFor(int affordable, int total, int fullPct, int strongPct)
```

Meaning: `affordable` dishes out of `total` eligible dishes; `fullPct` (default 100) and `strongPct` (default 50) are configurable thresholds.

| Condition | Result |
|---|---|
| **Check first:** `affordable < 0`, `total < 0`, `affordable > total`, thresholds outside 1–100, or `strongPct > fullPct` | throw `InvalidBudgetInputException` (so affordable 1 with total 0 throws) |
| `total == 0` | `UNKNOWN` (no eligible dishes is not "zero affordable") |
| `affordable == 0` | `NO_RECORDED_MATCH` |
| `affordable × 100 ≥ total × fullPct` | `FULL_MATCH` |
| `affordable × 100 ≥ total × strongPct` | `STRONG_MATCH` |
| otherwise (above 0 %) | `LIMITED_MATCH` |

Use `long` for the two products. Do **not** divide to get a percentage.

| affordable | total | full | strong | result |
|---|---|---|---|---|
| 20 | 20 | 100 | 50 | FULL_MATCH |
| 12 | 20 | 100 | 50 | STRONG_MATCH |
| 10 | 20 | 100 | 50 | STRONG_MATCH (exactly 50 %) |
| 9 | 20 | 100 | 50 | LIMITED_MATCH (45 %) |
| 2 | 20 | 100 | 50 | LIMITED_MATCH |
| 0 | 20 | 100 | 50 | NO_RECORDED_MATCH |
| 0 | 0 | 100 | 50 | UNKNOWN |
| 1 | 0 | 100 | 50 | exception |
| −1 | 5 | 100 | 50 | exception |
| 6 | 5 | 100 | 50 | exception |
| 1 000 000 000 | 2 000 000 000 | 100 | 50 | STRONG_MATCH (no overflow) |
| 9 | 10 | 90 | 40 | FULL_MATCH (90 % ≥ 90) |
| 4 | 10 | 90 | 40 | STRONG_MATCH (40 % ≥ 40) |
| 3 | 10 | 90 | 40 | LIMITED_MATCH |

**Exercise 2.** (a) Show by hand why `affordable / total >= 0.5` is risky and `affordable * 100 >= total * strongPct` is not. (b) With `int` multiplication, which row above would overflow? (c) Why does `total == 0` return UNKNOWN rather than NO_RECORDED_MATCH? (Think about a restaurant that only sells sharing platters.)

Not your job: the partial-menu rule (at least 5 dishes, cap at STRONG). ILMUCode's evaluator applies that **after** your method returns.

---

## 3. `selectSuitablePortion` — the core method (about 15–20 lines)

```
public static int selectSuitablePortion(MenuItem[] variants, int count)
```

`variants` holds all rows of **one dish** (same `dishId`), `count` is how many are filled. Return the **index** of the cheapest *eligible* variant, or −1.

This method decides **portion suitability only**. Which kind of item the user is searching for (main meal, drink, dessert, snack) is decided before your method is called; `SIDE` items and rows outside the search intent never reach it. So you do **not** check `getMealType()`.

**A variant is eligible when all of these hold:**
1. `MenuItem.PORTION_STANDARD.equals(getPortionClass())`
2. `getPortionEvidence()` is one of the four evidence values and **not** `"NONE"` (or empty)
3. `getPriceSen() > 0`
4. `!isPromo()`
5. `getServesPeople()` is `""` (not stated) or `"1"` (it is a String)

Among eligible variants return the lowest price; on a tie, the **first** in array order. If none is eligible, return −1. Never look at the price to decide suitability, and never estimate a portion.

| Case | variants (class, price) | result |
|---|---|---|
| Your example | SNACK_SIZE 500, STANDARD_SINGLE 900, SHARING 2000 | index of 900 |
| Two standard sizes | STANDARD 1100, STANDARD 900 | index of 900 |
| Tie | STANDARD 900 (first), STANDARD 900 | first |
| All unknown portion | UNKNOWN 700, UNKNOWN 900 | −1 |
| Promo only | STANDARD 600 promo | −1 |
| Individual drink | DRINK 400, standard, evidence LABELLED | index of 400 (meal type is filtered upstream) |
| Explicit set for one | MAIN "Set A" 1400, standard, LABELLED | index of 1400 |
| Group set | SHARING 5800, `servesPeople` 4, LABELLED | −1 |
| Sharing dish | SHARING 8800, `servesPeople` empty | −1 |
| Serves two | STANDARD 1500, `servesPeople` 2 | −1 |
| Evidence NONE | STANDARD 800, evidence NONE | −1 |
| Empty / count 0 | any | −1 |
| `variants == null`, `count < 0` or `count > variants.length` | | exception |

**Heads-up:** the committed `MenuItem.isEligibleForBands()` applies these rules plus a MAIN-meal check, because price bands describe main meals only. Write your own loop and conditions first (that is the exercise). After yours passes, compare the two; ILMUCode may later refactor so both use your method.

Display note (ILMUCode's job): `CONVENTIONAL_SINGLE_SERVE` counts as eligible but the card says "portion not stated on menu".

**Exercise 3.** (a) Trace the first row on paper with a column for the loop index, the current best index and the current best price. (b) What should `bestIndex` start as, and why must you never start the best price at 0? (c) What is wrong with this rule: "a variant under RM6 is probably a snack"? Which of the owner's rules does it break? (d) A restaurant sells mostly sharing dishes but one row is "Lunch set, per person, RM15" (labelled). Should your method accept it, and why must it not look at the restaurant's other dishes?

---

## 4. Optional fourth: `countAffordable`

```
public static int countAffordable(int[] payableSen, int count, int budgetSen)
```
Counts entries `≤ budgetSen` among the first `count`. A small loop; invalid arguments throw. Take it if you have time, otherwise ILMUCode writes it.

---

## 5. How to work (suggested order, 2–3 Dec)
1. Do Exercises 1–3 on paper first (20 minutes).
2. Open the stub, copy the contract into Javadoc, write the method, enable its tests, run only that test class.
3. When your three test classes pass, run the full suite. Tell Claude if a test and this guide disagree: the test table is generated from this document, so one of them is wrong and I will fix it.
4. Before the gate: `grep -rn "@Disabled" backend/src/test/java/` must print nothing under `search/`, and `grep -rn "TODO(owner)" backend/src/main/java/` must print nothing.

## 6. Synthetic fixtures (test resources only)
Fixtures T90001–T90015 and their expected `BudgetResult` live in plan §14.6. ILMUCode creates them under `backend/src/test/resources/budget/` (fictional IDs, never in `data/`). Until your methods exist, ILMUCode's evaluator tests run against a **test-scope** reference implementation, so the pipeline is checked now and your methods are checked independently.

## 7. Until you finish
With the stubs in place, a search with `maxBudgetRM` returns 400 `FILTER_NOT_AVAILABLE`; all other search works. This is a development state only and must not reach the 4 Dec integration release.

