# Food storage reference (Android)

The food-entry dialog has a **Reference / 储存参考** button. Type the real food
name if a package has no usable label, including when an unknown barcode was
scanned. The app looks up exact normalized aliases in its bundled reviewed
snapshot, not a camera image, names on the internet, similarly spelled foods,
or a guessed manufacturer expiry. Full-width characters, case and whitespace
are normalized; substring/fuzzy matches are deliberately not used.

Choose the matching food condition (e.g., unopened/opened/raw/cooked) and
actual storage method/temperature. Results show the source government guidance,
min/max reference ranges and conservative suggested days, conditions and caveats.
Freezer quality references are not food safety guarantees. No reliable match
means manually enter the food and confirm its dates instead.

The manufacturer's actual label takes priority; records with a printed expiry
date cannot apply suggested days. Where no printed expiry is available, the user
must explicitly select a matching variant, confirm the known actual start date
and storage conditions, and press **Apply reference days**. The app changes only
the shelf-life duration (and fills the food name if blank), retains source
provenance in existing notes without overwriting user text, and never changes
either actual date. Same-day estimates are zero reference days, not a fabricated
date. The user should check the actual dates and inventory record before saving.

## Optional cloud catalog update

The backend publishes a versioned public **GET /v1/catalog** whole snapshot
with no query parameters. Android uses only the current verified family-sync
HTTPS origin, without credentials, name searches, photos, receipts, barcode
or member information. Refresh is an explicit button, not automatic tracking.
The request has no account-specific identifier; the server necessarily sees
normal network traffic. The client does not follow redirects. The origin is
provided by the family-sync layer, not a second server setting.

Snapshots are limited to 256 KiB of UTF-8 bytes, schema v1, a dated positive
revision, validated required fields, unique IDs, known storage methods,
integer ranges, conservative suggested minimum and HTTPS food-safety agency
source links. The parser is not a safety certification or content signature;
the source data must itself be curated and reviewed by the server maintainer.
Invalid data, a profile change, stale/reused versions with differing content,
HTTP failures and broken caches cannot replace the offline reference.

A private no-backup atomic cache is keyed by canonical HTTPS origin; connecting
or disconnecting a different server won't pick up another server's cached
reference. If no valid cache newer than the seed exists, use the local reviewed
snapshot in app/src/main/assets/food_catalog_v1.json. The canonical backend
snapshot and bundled seed must have exactly matching bytes. The release
reviewer should use the latest verified backend version if parallel branches
both contain this asset, and compare hashes.

## Integration contract (parallel branch merge)

- Call FoodCatalogRepository.bindOriginProvider { FamilySync.view.value.origin.takeIf { it.isNotBlank() } }
  from application initialization after FamilySync is ready; this getter only
  reads the active verified origin.
- Include FoodCatalogRefreshButton(configuredBaseUrl) in FamilySyncOption
  while connected, using that same origin.
- Use FoodCatalogSuggestionDialog(query, onDismiss, allowApply,
  onSelectedReference, startDateDisplay) in receipt review rows if desired.
  It returns a FoodCatalogEntry only upon explicit confirmation; the receipt
  editor should keep the reference advisory and require a manually confirmed
  actual date. Set allowApply=false or omit the callback for labeled records.
