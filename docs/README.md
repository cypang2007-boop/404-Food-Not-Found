# Docs index

This folder holds the team's plans, specs, contracts and handovers, written while the app was being built
(25 Nov – 9 Dec 2026). Many are **planning notes**: they show how decisions were made, but some details changed
later. When a planning note and the code disagree, **the code and its tests are the truth**.

For what the app does today, start with the main [README](../README.md).

## Current: read these first
| Doc | What it covers |
|---|---|
| [DEPLOY_AZURE.md](DEPLOY_AZURE.md) | How the live app is deployed on Azure, and how keys and data are uploaded |
| [HANDOVER_MEMBER4.md](HANDOVER_MEMBER4.md) | Latest state of carpool, Plan, live trips and the AI assistant (Member 4) |
| [ilmucode/HANDOVER.md](ilmucode/HANDOVER.md) | Latest state of the restaurant data and search engine (Member 2) |
| [TEAM_API_CONTRACT.md](TEAM_API_CONTRACT.md) | The API between the page and the Java server, shared by all members |
| [integration/RESTAURANT_FIELDS_FOR_MEMBERS.md](integration/RESTAURANT_FIELDS_FOR_MEMBERS.md) | The restaurant fields other modules may use |
| [PROVIDER_AND_PRIVACY_RULES.md](PROVIDER_AND_PRIVACY_RULES.md) | Rules for OpenStreetMap, Google and student privacy |
| [ilmucode/MASTER_RULES.md](ilmucode/MASTER_RULES.md) | Course coding rules the Java code follows (arrays, Javadoc, file I/O, exceptions) |

## Module specs and plans (mostly still accurate)
| Doc | Module |
|---|---|
| [SPEC_MEMBER4_CARPOOL.md](SPEC_MEMBER4_CARPOOL.md) | Carpool matching, groups and chat |
| [M4_AI_ASSISTANT_PLAN.md](M4_AI_ASSISTANT_PLAN.md) | AI assistant design: AI words the reply, Java checks it |
| [TRANSPORT_PLANNER_PLAN.md](TRANSPORT_PLANNER_PLAN.md) | Bus and train journey planner |
| [MEMBER2_IMPLEMENTATION_PLAN.md](MEMBER2_IMPLEMENTATION_PLAN.md) | Food Discovery Engine: geography, IDs, classification, search |
| [M2_ENRICHMENT_AND_PRICE_PLAN.md](M2_ENRICHMENT_AND_PRICE_PLAN.md) | Menu, price and halal evidence rules |
| [FRAMEWORK_V6_1_AMENDMENT.md](FRAMEWORK_V6_1_AMENDMENT.md) | Later amendment to the Member 2 framework |
| [MEDIA_GUIDE.md](MEDIA_GUIDE.md) | Rules for restaurant photos and menu images |

## Data collection (Member 2, offline work)
How the restaurant data was collected and checked. The offline helper scripts these docs describe are not part of the
app; they are kept in the separate `data-tools` branch.

- [collection/](collection/): collection guide, automation rules, live-test notes, templates and worklists
- [integration/](integration/): geography staging, price overlay, promotion of checked data into `data/`

## Historical planning notes (kept for the record; may not match the final app)
| Doc(s) | Note |
|---|---|
| [TEAM_TASK_ALLOCATION.md](TEAM_TASK_ALLOCATION.md) | The first split of work. Its "10 km from one point" was later changed to 5 km from seven UM gates. |
| [404_Food_Not_Found_Revised_Project_Blueprint_Positioning_Updated.docx](404_Food_Not_Found_Revised_Project_Blueprint_Positioning_Updated.docx) | The original blueprint (same 10 km note) |
| [ilmucode/](ilmucode/) `ILMUCODE_PHASE*.md`, `PHASE3*_FILE_FORMATS.md`, `BUDGET_*.md`, `ILMUCODE_ENRICHMENT_*.md` | Step-by-step prompts and file formats for each Member 2 build phase |
| [PHASE3C_R3_REFINEMENT_PROPOSAL.md](PHASE3C_R3_REFINEMENT_PROPOSAL.md), [PHASE3D_ZONE_CANDIDATES.md](PHASE3D_ZONE_CANDIDATES.md), [PHASE3E_SAMPLE_DESIGN.md](PHASE3E_SAMPLE_DESIGN.md), [M2_REVISED_PLANNING_2026-11-30.md](M2_REVISED_PLANNING_2026-11-30.md) | Member 2 phase proposals and planning |
| [TICKETS_MEMBER4.md](TICKETS_MEMBER4.md), [M4_PRODUCT_DIRECTION.md](M4_PRODUCT_DIRECTION.md), [M4_V2_CONTRACT_AND_FIX_PLAN.md](M4_V2_CONTRACT_AND_FIX_PLAN.md), [SPEC_UNIFIED_ASSISTANT.md](SPEC_UNIFIED_ASSISTANT.md) | Member 4 early tickets and direction |
| [SPEC_REDESIGN.md](SPEC_REDESIGN.md), [PRODUCT_AUDIT_AND_PLAN.md](PRODUCT_AUDIT_AND_PLAN.md) | Page redesign and product audit |
| [PRODUCT.md](PRODUCT.md) | Design notes for the page's look and feel |
| [RESTAURANT_INTEGRATION_REPORT.md](RESTAURANT_INTEGRATION_REPORT.md), [FRONTEND_API_CONTRACT.md](FRONTEND_API_CONTRACT.md) | Restaurant integration report and the first frontend API notes (3 Dec) |
| [mock/](mock/), [research/](research/) | Sample API response and research queries |
