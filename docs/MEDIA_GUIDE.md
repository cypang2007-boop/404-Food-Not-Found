# Media guide — Member 2 enrichment (plan §13.5, decision D-8)

**Who may add images:** only the collectors (owner / team) after permission checks.
The backend never writes to `media/`; `menu_assets.txt` and `storefront_photos.txt`
manifests reference the files by **relative** path.

## Storage split
- **Shared drive (not in Git):** originals, raw menu photographs, PDFs, and the
  permission/verification evidence. Layout `raw/<restaurantId>/…`. Both collectors
  and the team lead need read access.
- **Git (`media/`, application-ready only):**
  - `media/menus/<restaurantId>/<menuVersion>/<pageIndex>.jpg`
  - `media/storefront/<restaurantId>.jpg`
  - plus the manifests `data/menu_assets.txt` and `data/storefront_photos.txt`.

## Compression targets
| Asset | Long edge | JPEG quality | Target size |
|---|---|---|---|
| Menu page | ≤ 1600 px | 70–80% | ≤ 200 KB |
| Storefront | ≤ 1200 px | 70–80% | ≤ 120 KB |

Prices must stay legible at 100% zoom — check before submitting an asset.
Proposed repository media cap: **50 MB** (about 55 outlets × 3 pages ≈ 40 MB)
until the team lead agrees otherwise.

## Manifest rules
- One `menu_assets.txt` row per page, ordered by `pageIndex`; `pageTotal` must match.
- `path` is **relative** (e.g. `menus/R01027/v1/1.jpg`), stays inside the
  configured `app.media-dir`, and never contains `..` or an absolute prefix.
- `permission` must be one of `OWNER_PERMISSION`, `TEAM_TAKEN_WITH_PERMISSION`,
  `LICENSED`, `LINK_ONLY`. **No image enters `media/` without a permission value
  that allows hosting**; anything else is stored as `displayMode=OFFICIAL_LINK`
  (link to the official source, nothing rehosted).
- Never rehost Google, Xiaohongshu, TikTok or delivery-app images.
- Storefront photos: landscape, sign and entrance visible, no identifiable faces
  or number plates (re-take or crop), one primary photo per outlet,
  `branchVerified` and `privacyChecked` both `true` before submission.
- Every row carries `checkedAt` and `checkedBy` (who collected/verified it).

## Serving
`config/MediaConfig.java` serves `/media/**` read-only from `app.media-dir`
(default `../media`). No write endpoint exists.

## Re-export safety
Dataset exporters **read** enrichment files and never write them; a test fails if
any exporter touches them. `restaurants.txt` keeps only the derived price columns,
recomputed at every export.
