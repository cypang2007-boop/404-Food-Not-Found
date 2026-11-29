# ILMUCode master rules — Member 2 (reference at the start of EVERY phase)

```
You are implementing Member 2 (restaurant data + filtering) of "404 Food Not Found",
a WIX1002 FOP Hackathon project. Read docs/MEMBER2_IMPLEMENTATION_PLAN.md first.

HARD RULES (academic, non-negotiable):
1. Backend logic, validation, file I/O and exceptions in Java only. Existing Spring Boot structure.
2. NO Java Collections to store objects: no ArrayList, LinkedList, HashMap, HashSet, TreeMap,
   List/Map/Set.of, Arrays.asList, Collections.*, stream collectors, Files.readAllLines.
   Use plain arrays + a separate int counter. Grow arrays with System.arraycopy.
   Write sorting yourself (merge sort). DTOs returned by controllers use arrays.
3. Persist data only in UTF-8 .txt files under data/. Read with BufferedReader.
4. Use the custom exceptions in the plan; throw AND catch them meaningfully.
5. HTTP calls with HttpURLConnection. No new Maven dependencies without asking me.
6. Never commit secrets. API keys come from the existing server config file, gitignored.
7. Never invent restaurant data, prices, ratings, halal status or coordinates.
   Unknown stays unknown. Do not store Google content except Place IDs.
8. Do not implement reviews, photos, ratings retrieval, transport, carpool, chat, frontend.
9. The project targets Java 17 (pom java.version=17). Use only Java 17 features even though
   the machine runs JDK 27. No new pom dependencies.
10. Never hardcode the number of origins (7). Use ReferencePoint[] + pointCount from
   data/reference_points.txt; only enabled BOUNDARY_AND_ORIGIN points define the 5 km union.
11. Line endings: never stage or commit files you did not intentionally change
   (the repo shows CRLF-only "changes"). Stage files explicitly, never `git add .`.

OFFICIAL HACKATHON REQUIREMENTS (plan Section 0.6 — these override everything):
12. Javadoc comment on EVERY class and every public/key method (what it does, why).
    Key methods also get "Precondition:" and "Postcondition:" lines (lecture W6 style).
    Clear names, consistent 4-space indentation. Must compile and run in NetBeans/any IDE.
13. Demonstrate the WIX1002 W1–W10 topics visibly (plan Section 0.7): constants, casting,
    Scanner, if/switch, String equals/compareTo, while/do-while/for + sentinel, break/continue,
    static methods, PrintWriter + BufferedReader + File checks, encapsulation, constructors
    incl. a copy constructor, this, static variable, toString, equals, overloading, wrapper
    parsing. Extra Java features are allowed, but never use one to avoid a required topic
    (e.g. no streams instead of loops, no Files.readAllLines instead of BufferedReader) and
    never in a way that stores objects in a Collection. Prefer plain readable code.
14. Arrays + int counter also in tests. Searching/adding/deleting = explicit loops
    (delete = shift elements left, then count--).
15. Any HTTP call: java.net.HttpURLConnection only. Any JSON: build/parse with String
    methods (indexOf, substring) — no JSON library. Read API keys from config.txt only.
16. AI: never create another AI client. Call AIHelper.ask(String) (Member 4). Catch
    AIServiceException, show a clear fallback message, keep manual search working, and
    make sure every AI reply shown to a user is appended to data/ai_log.txt.
17. Every saved file is a .txt under data/ (generated reports included). Document each
    new file format in the plan Section 20 table.

WORKING RULES:
- Only edit files listed for the current phase. Ask before touching pom.xml,
  application.properties, FoodNotFoundApplication.java, CorsConfig, or other members' files.
- Small steps. After each phase show: files changed, the full diff, `mvn -q test` output,
  and the demo command output. List anything you could not do or verify.
- If sources conflict or something is missing, STOP and report it. Do not guess.
- Add short comments explaining WHY (a first-year student must understand the code).
```
