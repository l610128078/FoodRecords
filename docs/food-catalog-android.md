# Food storage reference (Android)

The food-entry dialog has a **Reference / 储存参考** button. Type the real food
name if a package has no usable label, including when an unknown barcode was
scanned. The app looks up exact normalized aliases in its bundled reviewed
snapshot, not a camera image, names on the internet, similarly spelled foods,
or a guessed manufacturer expiry. Full-width characters, case and whitespace
are normalized; substring/fuzzy matches are deliberately not used.

Choose the matching food condition (e.g., unopened/opened/raw/cooked) and
actual storage method/temperature. Results show the source government guidance,
min/max source ranges and conservative suggested days, conditions and caveats.
A date-only calendar reminder uses an earlier offset max(source suggested days − 1, 0):
a source 24-hour limit maps to same-day reminder, not tomorrow midnight, and same-day
(0) remains same-day. This does not assert safety through midnight. Freezer quality
references are not food safety guarantees. No reliable match
means manually enter the food and confirm its dates instead.

The manufacturer's actual label takes priority; records with a printed expiry
date cannot apply suggested days. Where no printed expiry is available, the user
must explicitly select a matching variant, confirm the known actual start date
and storage conditions, and press **Apply earlier reminder** using the reviewed bundled snapshot.
The app changes only the duration used for the earlier calendar reminder (and
fills the food name if blank), retains source min/max and offset provenance in
existing notes without overwriting user text, and never changes either actual
date. Both inventory-card styles visibly label a reference reminder, not a
package expiry. A real expiration date continues to take priority. The user
should check the actual dates and inventory record before saving.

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
A newer server-provided snapshot is explicitly marked **unverified, view-only**
and cannot be applied to the inventory, even after confirmation. The user can
switch back to the reviewed bundled snapshot to apply a reminder. A content
signature or separately pinning a reviewed future snapshot would be required
before permitting a remote update to become eligible for automatic application.
Invalid data, a profile change, stale/reused versions with differing content,
HTTP failures and broken caches cannot replace the offline reference.

A private no-backup atomic cache is keyed by canonical HTTPS origin; connecting
or disconnecting a different server won't pick up another server's cached
reference. The default and only applicable data is the local reviewed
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
