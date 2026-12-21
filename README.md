# lego-data-service
Lego Data Operations API.

### Deploys to Kubernetes

REST Service over lego-data. The shared pipeline (lego-server-configuration
`k8s-service-pipeline.yml`) deploys it per environment:

| Environment | When | Namespace | URL | Database |
| --- | --- | --- | --- | --- |
| SANDBOX | push to `feature/**` | `services-sandbox` | https://lego-data-service.sandbox.internal.legohunter.io | `lego_sandbox` |
| DEV | merge into `develop` (`DEPLOY_DEV_ENABLED=true`, HOMELAB-57) | `services-dev` | https://lego-data-service.dev.internal.legohunter.io | `lego_dev` |
| PROD | release `develop` -> `main`, after approval | `services-prod` | https://lego-data-service.prod.internal.legohunter.io | `lego_prod` (HOMELAB-56) |

Each environment reads only its own Infisical environment through `services-<env>-external-secret`,
mounted at `/etc/.credentials`. This service imports only `database-configuration.yml`.

## Inventory Intake

`POST /api/v1/inventory` is the shared Direct REST Inventory Intake entry point for LEGO Item Acquisition workflows. Bruno/Postman, future Excel import, future UI flows, and future BrickLink order import should all map into this same acquisition service contract rather than introducing channel-specific create controllers.

Phase 1 behavior:

- Creates one acquisition `transactions` row.
- Requires at least one inventory item and one payment.
- Creates one `item_inventory` row per owned LEGO item.
- Creates the item's primary `item_inventory_external_catalog_item` link, to the catalog entry that identifies the item:
  - `itemNumber` alone names a BrickLink item, as it always has.
  - `itemTypeCode` (`S` set, `G` gear, `B` book) is the item type of `itemNumber`. It is optional, and needed only for a number that several item types share: BrickLink numbers each type on its own, so set `918-1` and gear item `918-1` are different items. Such a number without `itemTypeCode` is a 400 that lists the types; no type is preferred.
  - `catalogServiceCode` plus `itemNumber` names an entry of another catalog. For a wooden toy that is `"catalogServiceCode": "LEGO"` and the entry's key, for example `"itemNumber": "330-ferry-1957"`. The key is not the Product Number: a Product Number given as the key is refused, and the message lists the keys of the entries that carry that number.
  - `externalCatalogItemId` names the entry by its id instead, and excludes the other two fields.
  - Only `BRICKLINK` and `LEGO` entries can identify an owned item.
- For an item identified by another catalog, `secondaryBricklinkItemNumber` names BrickLink's item for the same toy. It becomes a secondary link. `secondaryBricklinkItemTypeCode` is its item type, under the same rule as `itemTypeCode`.
- Every item's catalog entries are checked before the first write. An unknown entry is a 400 and nothing is stored.
- `POST /api/v1/transactions`, the older intake path, records BrickLink items only, on purpose. It refuses a request that names another catalog, an `externalCatalogItemId` or a `secondaryBricklinkItemNumber`. It takes `itemTypeCode` under the same rule.
- Creates `transaction_item` rows.
- Creates `transaction_cost` rows for transaction-level fees only; transaction-level costs must not use `PRICE`.
- Creates `transaction_item_cost` rows for item-level costs; every transaction item must have one `PRICE` cost.
- Writes a price status, which says how good the price is, on the transaction item and on the inventory item
  alike, in the same database transaction. An item may name one in `priceStatusCode` (a code of the lookup
  table `price_status`, such as `ESTIMATED` or `ALLOCATED`); omitted means `TRANSACTION_PRICE`. `UNKNOWN` is
  refused, because it says that no price is stored and the intake requires one. The service does not write
  `item_inventory.purchase_price`: the price of an item it records is the `PRICE` cost of its transaction item.
- Creates `payment` rows.
- Returns the persisted transaction tree, including costs, payments, transaction items, item inventory, catalog links, and item-level costs where present.
- Explicitly defaults new acquisition inventory to `inventoryStateCode=AVAILABLE`, `saleIntentCode=KEEP`, and legacy `forSale=false`.
- Does not create marketplace listings and does not enqueue marketplace sync requests.

Compatibility:

- `transactionPlatformName` is the forward-looking request field.
- `platformName` is temporarily accepted for backwards compatibility.
- Requests are rejected if both fields are provided with different values.
- `transactionDate` and `paymentDate` are date-only values. `transactionDateTime` is accepted as a temporary JSON alias for inbound compatibility, but it must contain a date-only value.

Phase 2 read/search/correction behavior:

- `POST /api/v1/inventory/search` searches owned inventory using an optional `ItemInventorySearchCriteria` request body with filters for item number, description, box number, inventory state, sale intent, active flag, owned-item details, condition codes, transaction date range, limit, and offset. Each result includes the `itemInventory` row plus the set of transactions in which that inventory row appears. Each transaction context includes the `transactions` row, transaction-level costs, the matching `transaction_item`, and that transaction item's costs. Search responses intentionally exclude payment data.
  - `itemNumber` matches a catalog item's key (a BrickLink item number such as `7750-1`) or the Product Number of a LEGO wooden toys catalog entry. `catalogServiceCode` (`BRICKLINK`, `LEGO`) limits the match to one catalog, so `330` in BrickLink and Product Number `330` in the wooden toys catalog can be told apart; an unknown code is a 400. On its own it selects items that have a link in that catalog.
  - An item is returned with all of its catalog links, whichever one matched. `limit`, `offset` and `total` count items, not links.
- `GET /api/v1/items/number/{itemNumber}` returns the catalog item with that key. `catalogServiceCode` names the catalog; omitted means BrickLink. `itemTypeCode` names the item type; a number that several item types share is a 400 without it, and the message lists the types. A miss is a 200 with an empty body; an unknown catalog code is a 400.
- `GET /api/v1/items/lego-wooden-toys?productNumber=330&title=ferry` searches the wooden toys catalog by Product Number (full match, case ignored), by text in the English or original title, or both. One Product Number can return several entries, because LEGO reused numbers. Each entry carries its `externalItemKey` and `externalCatalogItemId`, either of which names it at intake, plus titles, years, its picture count and `bricklinkCandidates`, the BrickLink items offered for it (see the pairs below). `limit` defaults to 50 (maximum 200).
- Custom wooden toys catalog entries and pictures, under `/api/v1/items/lego-wooden-toys`:
  - `GET /{externalCatalogItemId}` returns one entry in full, with its pictures described but without their bytes, and with `bricklinkCandidates`.
  - `POST` adds a custom entry for a toy LEGO's catalog does not list (201). The body has `externalItemKey` (in the style of LEGO's keys, such as `27-locomotive-1936`), `productNumber`, a title (`englishTitle` or `originalTitle`) and optionally `alternateNumberText`, `launchYearText`, `exitYearText`, `averageSizeText`, `seriesText`, `notesOriginal`, `notesEnglish`. The entry is stored with `entrySource` `CUSTOM`, and a capture load never changes it. It is named at intake like any other entry.
  - `PUT /{externalCatalogItemId}` replaces the fields of a custom entry, its key included.
  - `GET /{externalCatalogItemId}/images` lists an entry's pictures; `GET /{externalCatalogItemId}/images/{imageId}` returns one picture's bytes.
  - `POST /{externalCatalogItemId}/images` adds a custom picture to any entry, LEGO's or custom, as a multipart form: `file`, `sourceNote` (required: who made or posted it, and where) and `sourceUrl` (optional). JPEG, PNG, GIF, BMP and WebP are accepted, up to `lego.wooden-toys.max-custom-picture-bytes` (20 MB).
  - `DELETE /{externalCatalogItemId}/images/{imageId}` removes a custom picture (204).
  - LEGO's own entries and pictures change only through a capture. Editing one of LEGO's entries, removing one of LEGO's pictures, a key that is already used, and a picture the entry already holds are each answered 409 with code `CATALOG_ENTRY_RULE`. An unknown entry or picture is a 404.
  - No picture is published anywhere: these requests are for the owner's own use.
- Which BrickLink item a wooden toys entry is, under `/api/v1/items/lego-wooden-toys`:
  - `POST /bricklink-pairs` confirms a pair (201). The body has `woodenToyKey` (the entry's key), `bricklinkItemNumber`, optionally `bricklinkItemTypeCode` (gear, `G`, when omitted) and `note` (which version, or why). Both sides are named by their own keys, so the same request works in every environment. Pairs are many to many.
  - `GET /bricklink-pairs` lists every pair with both sides described and `bricklinkNoLongerListed`. `DELETE /bricklink-pairs/{pairId}` removes one (204); owned items keep their links.
  - `GET /{externalCatalogItemId}/bricklink-candidates` returns the BrickLink items offered for an entry. Confirmed pairs come first (`source` `CONFIRMED`, with the pair's id and note, and `noLongerListed` when BrickLink has dropped the item). After them comes what the number rule suggests (`source` `NUMBER_RULE`, with `yearAgrees`).
  - The number rule: a BrickLink gear item of category "Toy, Early" that BrickLink still lists, whose number equals the Product Number once BrickLink's `.` is read as LEGO's `/` (`210.1` is `210/1`). A Product Number that several entries share is suggested only for the entry whose launch year is BrickLink's year: BrickLink `330` is the Ferry of 1957 and is never offered for the 330 train. An item confirmed for another entry is not suggested.
  - A candidate is an offer. Nothing is linked from it: the owner names the BrickLink item at intake as `secondaryBricklinkItemNumber`.
  - A pair that already exists, or an item BrickLink no longer lists, is a 409 with code `CATALOG_ENTRY_RULE`. An unknown entry or BrickLink item is a 400; an unknown pair is a 404.
- `PUT /api/v1/inventory/{itemInventoryId}/catalog-links/{externalCatalogItemId}/primary` makes one of the item's existing catalog links its primary link; the link that was primary becomes secondary. An item has exactly one primary catalog link, of any catalog. A change that would leave an item with two, or with none, is answered 409 with code `CATALOG_LINK_RULE`.
- `PUT /api/v1/inventory/{itemInventoryId}/catalog-links/{externalCatalogItemId}/replacement` moves a secondary catalog link to another catalog item of the same catalog (body `{"externalCatalogItemId": <new>}`): the repair when BrickLink renumbered an item. Open listings that named the old catalog item follow. A catalog item BrickLink no longer lists carries `noLongerListed: true`; it is refused for a new link and blocks a new lot with `BRICKLINK_ITEM_NO_LONGER_LISTED`.
- `GET /api/v1/transactions/{transactionId}` returns the complete persisted acquisition transaction tree.
- `PATCH /api/v1/transactions/{transactionId}` updates transaction header fields such as date, parties, transaction platform, order id, and notes.
- `POST /api/v1/transactions/{transactionId}/costs`, `PUT /api/v1/transactions/{transactionId}/costs/{transactionCostId}`, and `DELETE /api/v1/transactions/{transactionId}/costs/{transactionCostId}` add, update, or delete one transaction-level cost row.
- `POST /api/v1/transactions/{transactionId}/payments`, `PUT /api/v1/transactions/{transactionId}/payments/{paymentId}`, and `DELETE /api/v1/transactions/{transactionId}/payments/{paymentId}` add, update, or delete one payment row.
- `GET /api/v1/parties` finds parties (sellers, buyers, the owner) by any mix of `name` (part of the first and last name), `email` (part of it), `transactionPlatformName` and `externalPartyId` (the party's user name on that platform). Matching ignores case. `limit` defaults to 50 and may be 1 to 200. With no filter it returns the first parties by id.
- `GET /api/v1/parties/{partyId}` returns one party with its external identities, or `404`.
- `POST /api/v1/parties` adds a party and answers `201` with it. `partyType` (`P` person or `C` company) and a first or last name are required; `externalIdentities` is optional. It answers `409` with code `DUPLICATE_PARTY`, one error per matching party, when an existing party has the same email, the same external identity or the same name. Only the name match can be overridden, with `?allowDuplicateName=true`.
- `PUT /api/v1/parties/{partyId}` replaces an existing party's fields and answers `200` with the party, or `404`. A field left out is cleared, except `partyType` (kept) and `externalIdentities` (not touched; when sent, it is the full set the party has afterwards, and an empty list removes them all). The same `409` duplicate rules apply against the other parties; the name is only checked when it changes.
- `PATCH /api/v1/transaction-items/{transactionItemId}` updates transaction-item correction fields. A
  `priceStatusCode` in the request is written on the transaction item and, when the item was acquired by it
  (its transaction type has a positive conversion factor), on the inventory item too. A sale line never
  changes the item's status.
- `POST /api/v1/transaction-items/{transactionItemId}/costs`, `PUT /api/v1/transaction-items/{transactionItemId}/costs/{transactionItemCostId}`, and `DELETE /api/v1/transaction-items/{transactionItemId}/costs/{transactionItemCostId}` add, update, or delete one item-level cost row.
- `PATCH /api/v1/inventory/{itemInventoryId}/details` updates owned-inventory details such as box, description, active flag, new/used, completeness, sealed, built-once, and condition codes.
- `PATCH /api/v1/inventory/{itemInventoryId}/state` updates `inventory_state_code` after validating the target state exists.
- `PATCH /api/v1/inventory/{itemInventoryId}/sale-intent` updates `sale_intent_code` and note after validating the target sale intent exists. This endpoint may set `UNDECIDED` for existing/legacy inventory rows; new acquisition intake still defaults to `KEEP`.

Phase 2 correction rules:

- Total payments must equal total transaction costs after every committed intake or correction.
- Total transaction costs include all transaction-level costs plus all transaction-item costs.
- A transaction uses one currency, or two: USD and the other party's (HOMELAB-130). Every cost's and payment's `currencyCode` and every payment's `sellerCurrencyCode` count; a third currency, or two without USD, is rejected.
- A payment says what was paid (`amount`, in `currencyCode`) and what that settled (`sellerAmount`, in `sellerCurrencyCode`). `exchangeRate` is the units of the other currency per 1 USD (PayPal's "1 USD = 1.3606 CAD" is `1.3606`). Both are stored (HOMELAB-185):
  - Made and received in USD: `exchangeRate` and `sellerAmount` may be left out. The service stores rate `1` and the amount as settled. Any other rate, or a different `sellerAmount`, is rejected.
  - Converted (the two currencies differ): give `sellerAmount` or `exchangeRate`. A card statement shows two amounts, so `"amount": 987.32, "sellerAmount": 7720.00` is the usual form, and the service computes the rate (stored with five decimals). With a rate only, the service computes `sellerAmount`. If both are given they must agree.
  - Made and received in another currency: `exchangeRate` is required (`1` when the whole transaction is in that currency).
- Each payment has its own rate. Payments made on different days are converted at different rates.
- A fee paid to a third party (a PayPal fee, a bank's foreign transaction fee) is a `FEE` cost plus a USD payment of the same transaction.
- With two currencies the payments-equal-costs check compares both sides in USD. Costs in the other currency are converted at the transaction's effective rate: everything the payments settled in the other currency, divided by what that cost in USD. One cent per converted line is allowed for rounding.
- Payments recorded before `sellerAmount` existed have none; for them the amount settled is `amount` x `exchangeRate`.
- Transaction-level costs must not use `PRICE`; `PRICE` belongs on each transaction item.
- Each transaction item must have exactly one item-level `PRICE` cost.
- Cost/payment corrections are intentionally row-scoped add/update/delete operations.
- Corrections do not create marketplace listings and do not enqueue marketplace sync requests.
- Missing resources return structured `404` responses; validation and business-rule failures return structured `400` responses. A request the database refuses (a NOT NULL, unique or foreign-key constraint) returns a structured `409` with code `DATA_INTEGRITY` instead of a `500`; the database's reason is logged, not returned (HOMELAB-35).

Phase 3/4 marketplace listing draft/readiness behavior:

- `POST /api/v1/marketplace-listings` creates a local marketplace listing draft for an existing `item_inventory` row.
- `GET /api/v1/marketplace-listings/{marketplaceListingId}` returns one local listing draft with marketplace-specific details and readiness.
- `PATCH /api/v1/marketplace-listings/{marketplaceListingId}` updates one local listing draft.
- `DELETE /api/v1/marketplace-listings/{marketplaceListingId}` marks one local listing draft `REMOVED`.
- `GET /api/v1/marketplace-listings/{marketplaceListingId}/sync-request-preview` previews whether a local BrickLink draft can create a durable `LISTING_CREATE` sync request.
- `POST /api/v1/marketplace-listings/{marketplaceListingId}/sync-requests` creates a pending local `LISTING_CREATE` sync request when readiness has no blockers.
- A refused draft creation, draft change or sync request answers `400` with `message` and a `blockers` array: one entry per failing check, each with `code`, `severity` and `message`, the same entries readiness and the preview report. Every failing check is reported at once and nothing is written. Readiness and the preview answer `200` with their `blockers`, because "not ready" is their answer, not an error.
- `GET /api/v1/marketplace-listings/{marketplaceListingId}/sync-requests` lists sync requests for one marketplace listing.
- `GET /api/v1/marketplace-listings/sync-requests/{marketplaceListingSyncRequestId}` returns one sync request.
- `PATCH /api/v1/marketplace-listings/sync-requests/{marketplaceListingSyncRequestId}/cancel` cancels a pending sync request.
- `GET /api/v1/inventory/{itemInventoryId}/marketplace-listings` returns all local listing drafts for one inventory row.
- `GET /api/v1/inventory/{itemInventoryId}/marketplace-readiness?marketplaceCode=BRICKLINK` evaluates whether one inventory row is ready for future marketplace sync.

Phase 3/4 marketplace rules:

- Phase 4 supports BrickLink local drafts and local `LISTING_CREATE` sync request rows only.
- Phase 4 does not call BrickLink or eBay APIs.
- Draft creation requires active inventory, `saleIntentCode=SELLABLE`, `inventoryStateCode=AVAILABLE`, and a BrickLink catalog link.
- Draft creation may omit `unitPrice`; an unpriced non-fixed `DRAFT` is eligible for Pricing Plane onboarding and reports `INITIAL_PRICE_PENDING` until Pricing Plane applies a positive initial price. Unpriced active or fixed listings report `MISSING_FIXED_UNIT_PRICE` and require a positive operator-supplied price before marketplace sync.
- A request may set `updateSaleIntentToSellable=true` to flip an existing inventory row to `SELLABLE` while creating the local draft.
- An inventory row may have only one open local draft per marketplace.
- BrickLink draft details (`bricklink`) are patched field by field: `PATCH` changes only the fields it sends and keeps the rest, so a field cannot be cleared by sending `null`. `isRetain` and `isStockRoom` default to `false` when neither the request nor the stored row sets them (the table requires both); non-production then forces stockroom as below. An edit keeps the remote safety status lego-data-ingress recorded for the BrickLink lot; `NOT_VERIFIED` is filled in only on a row that has no status yet (HOMELAB-35).
- `LISTING_CREATE` sync request creation requires a ready local draft, positive `unitPrice`, no existing remote BrickLink inventory id, and no active duplicate `PENDING` or `CLAIMED` `LISTING_CREATE` request.
- In non-production environments, BrickLink draft details are forced to stockroom-only using `lego.marketplace-listing-drafts.non-prod-bricklink-stockroom-id`.
- The BrickLink stockroom mapping is `sandbox=C`, `dev=B`. Stockroom `A` is reserved for PROD's own deliberately hidden lots; PROD drafts are not forced into a stockroom (HOMELAB-20).
- There is no code default. At startup `MarketplaceListingDraftStockroomValidator` runs the shared rules from lego-data (`BricklinkStockroomPolicy`, `LegoEnvironment`). The service refuses to start if the environment code is unknown or disagrees with `production`, or if a lower environment has no stockroom, has `A`, or has another environment's stockroom.
- The environment is declared once per profile as `lego.environment.code` / `production`; the draft settings read it (`${lego.environment.code}`), and `MarketplaceListingDraftStockroomValidator` refuses to start if they are overridden to disagree. At startup the lego-data starter (`EnvironmentDatabaseVerifier`) checks `lego.environment` against the connected schema (`SELECT DATABASE()`): `sandbox` must be on `lego_sandbox`, `dev` on `lego_dev`, `prod` on `lego_prod`, and `local` on anything except `lego_prod` (HOMELAB-19/34). The service also refuses to start while the database cannot be reached, because the environment can't be verified. With `lego.data.enabled=false` there is no data source and nothing to check.
- The default unprofiled/local stockroom is `C` unless overridden with `MARKETPLACE_LISTING_DRAFTS_NON_PROD_BRICKLINK_STOCKROOM_ID`.
- Missing `item_inventory_photos` for a `SELLABLE` inventory row is reported as a readiness warning, not a blocker.

BrickLink color semantics:

- SET catalog items use `colorId=0` (`Not Applicable`). A missing SET color is normalized to `0`; a nonzero SET
  color is rejected.
- GEAR and BOOK catalog items need no color: a missing `colorId` is normalized to `0`, and a positive one is
  kept. A wooden toy is listed from its BrickLink "Toy, Early" item, which is gear.
- The other BrickLink item types (parts, minifigures) require a positive `colorId` before a draft can become
  sync-ready.
- The service applies this policy on both draft create/update and readiness evaluation, using the shared
  `lego-data` `BricklinkInventoryColorPolicy`.

## Lower-environment seeding CLI (HOMELAB-40)

`com.vattima.lego.inventory.seed.SeedCli` fills SANDBOX or DEV with realistic items copied from legacy
PROD item data. It runs on a workstation, never in the cluster, and starts no Spring context.

```shell
JAR=target/lego-data-service-1.0.0-SNAPSHOT.jar
SEED="java -Dloader.main=com.vattima.lego.inventory.seed.SeedCli -cp $JAR org.springframework.boot.loader.launch.PropertiesLauncher"

# 1. Read legacy PROD (read-only option file you supply) into a reviewable manifest
$SEED export --legacy-defaults-file=PATH/TO/legacy-ro.cnf --out=manifest.json [--buckets=USED,SEALED,NEW] [--limit=50] [--source-keys=..] [--item-numbers=..]
# 2. Check, then create the items and drafts
$SEED import --target=sandbox --manifest=manifest.json --dry-run
$SEED import --target=sandbox --manifest=manifest.json
# 3. Follow the pricing plane until each lot is VERIFIED
$SEED status --target=sandbox --seed-run-id=UUID
# 4. Remove a run again: its BrickLink lots, then its local rows
$SEED teardown --target=sandbox --seed-run-id=UUID --dry-run
$SEED teardown --target=sandbox --seed-run-id=UUID [--wait-minutes=60] [--poll-seconds=60]   # or --all
```

- **What is copied:** item data only: catalog number, new/used, completeness, sealed, built once, box and
  instructions grades, and cost. Listing and lot columns (remarks, price, stockroom, lot id, order, internal
  comments, the legacy uuid and description) are never read. Selection: unsold `SET` rows with quantity 1.
  Sealed items get item condition `SL` and default grades box `E` / instructions `M`. Unsealed items need
  both grades, otherwise they are skipped and reported.
- **What import does:** one acquisition transaction per run (seller party 209, buyer party 0, test box
  900). Each item carries a `seedSource` (`LEGO_PROD_LEGACY` + legacy `bl_inventory_id`). Then an unpriced,
  non-fixed BrickLink draft is created with sale intent `SELLABLE`. The tool never sends
  `LISTING_CREATE`. The pricing plane applies the initial price and creates the stockroom lot.
- **Guards:**
  - Targets are `sandbox` and `dev` only; the service also refuses `seedSource` in PROD.
  - At most 50 new items per run.
  - A ceiling on seeded items per environment (`--environment-ceiling`, default 200).
  - Items missing from the target's BrickLink catalog are reported and not sent.
- **Re-runs:** import skips source items already seeded and creates any missing draft, so re-running a
  manifest is safe and completes a run that stopped part way.
- **Teardown:** only items with a seed-source row, never in PROD, and only through the service
  (`/api/v1/inventory/{id}/seed-teardown`). Per item:
  1. `prepare` cancels its PENDING sync requests, queues a `LISTING_DELETE` for each listing that holds a
     BrickLink lot, and ends listings that hold none, so the pricing plane stops creating lots for them.
  2. The ingress marketplace sync job deletes each lot. It refuses in PROD, and deletes only a stockroom lot
     in this environment's stockroom whose system remarks block names this environment, listing and item.
     It then reads the lot back and accepts only "not found".
  3. When the service reports no lot and no active request, the item's local rows are deleted: listings,
     pricing history, sync requests, catalog links, acquisition line and costs, seed source, the item, and
     the acquisition transaction once its last item is gone.

  Items that never got a lot go straight to step 3. An item with photos, orders, sales, shipments or an
  eBay listing is reported `BLOCKED` and left alone. A lot that survives three `LISTING_DELETE` requests,
  or anything still waiting at `--wait-minutes`, is reported `STUCK`; the command then exits 1, and running
  it again picks up where it stopped.
