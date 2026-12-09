# lego-data-service Runbook

This runbook describes the operational contract of `lego-data-service` for inventory
intake, local marketplace-listing drafts, readiness evaluation, pricing-plane handoff,
and outbound sync-request creation. It is intentionally focused on the service API and
the local database state. `lego-data-ingress` owns BrickLink pricing crawls, pricing
decisions, local price application, and calls to the BrickLink REST/AJAX APIs.

## 1. Service boundary and end-to-end flow

The service is the system-of-record API for the following flow:

```text
POST /api/v1/inventory
        |
        v
item_inventory + BrickLink catalog link (primary, or secondary for a wooden toy)
        |
        +--> correct inventory and promote sale intent to SELLABLE
        |
        v
POST /api/v1/marketplace-listings
        |
        v
local marketplace_listing DRAFT
        |
        +--> manual positive price
        |       |
        |       +--> readiness --> LISTING_CREATE sync request
        |
        +--> non-fixed, unitPrice = null
                |
                +--> lego-data-ingress Reprice
                        market_snapshot -> decision + guard
                        -> local price (APPLY mode) -> LISTING_CREATE sync request
                        -> BrickLink create -> local ACTIVE
```

Important boundaries:

- Intake creates inventory and accounting data. It does not create a marketplace listing
  and does not queue a BrickLink mutation.
- Inventory corrections and sale-intent changes update local state only.
- Listing-draft creation persists a local draft and BrickLink-specific draft details. It
  does not call BrickLink.
- The service creates durable `marketplace_listing_sync_request` rows. Ingress consumes
  those rows and performs the remote operation.
- A local `DRAFT` is not proof that a BrickLink listing exists. The local row becomes
  `ACTIVE` only after ingress creates the remote inventory and verifies the response.

## 2. Runtime and environment preflight

Before using a non-local environment, confirm:

1. The service is connected to the intended database and `item_inventory` rows are from
   that environment.
2. The BrickLink catalog row and the item-to-catalog link exist for the inventory item.
3. The database permits `marketplace_listing.unit_price` to be null. This is required
   for an unpriced, non-fixed draft to enter the Pricing Plane. Verify it before testing
   the algorithmic initial-price path:

   ```sql
   select table_name,
          column_name,
          is_nullable,
          column_type
   from information_schema.columns
   where table_schema = database()
     and table_name = 'marketplace_listing'
     and column_name = 'unit_price';
   ```

   The expected value of `is_nullable` is `YES`. A database migration/deployer change,
   not an API payload workaround, is the correct fix for a `Column 'unit_price' cannot
   be null` insert failure. Do not seed an artificial price just to satisfy an old
   `NOT NULL` schema.
4. In non-production, the bound ingress profile is configured for the intended
   BrickLink stockroom. The service defaults to stockroom `C` in sandbox/local
   configuration, but the active deployment and ingress configuration are authoritative.
5. The base URL and credentials point to the intended environment. The service itself
   does not need BrickLink REST credentials for the listing workflow; those are consumed
   by ingress.

`application-sandbox.yml` for this service identifies the environment as `sandbox`,
sets `production=false`, and uses stockroom `C` as the non-production default. These
settings protect the local draft contract; final remote safety is enforced by ingress.

## 3. Inventory intake API

### Endpoint

```http
POST /api/v1/inventory
Content-Type: application/json
```

The request creates one acquisition transaction and one `item_inventory` row per item.
The important item fields are:

```json
{
  "itemNumber": "<CATALOG_ITEM_KEY>",
  "description": "<optional local description>",
  "boxNumber": 1,
  "newOrUsed": "N",
  "completeness": "C",
  "sealed": false,
  "builtOnce": false,
  "itemConditionCode": "<condition code>",
  "boxConditionCode": "<condition code>",
  "instructionsConditionCode": "<condition code>",
  "transactionTypeCode": "<transaction type>",
  "costs": [
    {
      "costTypeCode": "PRICE",
      "amount": 1.00,
      "currencyCode": "USD",
      "notes": "<optional>"
    }
  ],
  "forSale": false,
  "quantity": 1,
  "active": true
}
```

**Which catalog entry identifies the item.** An item is identified by one catalog entry, of any catalog:
a BrickLink set, gear item or book, or an entry of LEGO's wooden toys catalog. `itemNumber` is that
entry's key. Without a catalog named it is looked up in BrickLink (`7750-1`). To record an item against
another catalog, name the catalog, or give the entry's id:

```json
{ "catalogServiceCode": "LEGO", "itemNumber": "330-ferry-1957", "secondaryBricklinkItemNumber": "330" }
```

```json
{ "externalCatalogItemId": 12345 }
```

- For a wooden toy, `itemNumber` is the entry's key, not its Product Number. Find the key with
  `GET /api/v1/items/lego-wooden-toys?productNumber=330` (or `?title=ferry`): Product Number 330 returns
  both the Ferry and a 1943 train, each with its own key.
- The named entry becomes the item's primary catalog link.
- `secondaryBricklinkItemNumber` is optional and only for an item identified by another catalog. It
  adds BrickLink's item for the same toy as a secondary link.
- The search result of each wooden entry carries `bricklinkCandidates`: the BrickLink items offered for
  it. `CONFIRMED` ones are pairs you confirmed; `NUMBER_RULE` ones are suggestions by number. Choose
  one and send its `bricklinkItemNumber` as `secondaryBricklinkItemNumber`. Nothing is linked for you.
- Two toys of the same kind are two items on one catalog entry: send two items with the same key.
- An unknown entry, catalog or BrickLink item is a 400 with the reason, and nothing is stored.
- A BrickLink number can belong to two item types: set `918-1` and gear item `918-1` are different items.
  Such a number is a 400 that lists the types. Add `"itemTypeCode": "S"` (`S` set, `G` gear, `B` book) to
  say which one, or `"secondaryBricklinkItemTypeCode"` for the secondary item. A number that one item type
  uses needs neither.
- A wooden toy is listed on BrickLink through its secondary BrickLink link: the draft, the pricing and
  the lot are made from that BrickLink item, never from the wooden toys entry.
- A wooden toy without a BrickLink link is not sold on BrickLink. Readiness reports
  `EXCLUDED_FROM_BRICKLINK` and nothing else, and a draft for it is refused, so nothing is priced or
  queued. This is not a fault to repair.

`POST /api/v1/transactions`, the older intake path, records BrickLink items only.

### A wooden toy LEGO's catalog does not list

Add a custom entry first, then take the item in against it.

1. Check that the catalog really has no entry: `GET /api/v1/items/lego-wooden-toys?productNumber=27` and
   `?title=locomotive`.
2. Add the entry. Choose a key in the style of LEGO's: number, toy and year in lower-case words joined by
   hyphens.

   ```bash
   curl -X POST "$SERVICE/api/v1/items/lego-wooden-toys" -H "Content-Type: application/json" -d '{
     "externalItemKey": "27-locomotive-1936",
     "productNumber": "27",
     "englishTitle": "Locomotive",
     "originalTitle": "Lokomotiv",
     "launchYearText": "1936"
   }'
   ```

   The answer carries the entry's `externalCatalogItemId`.
3. Take the item in with `"catalogServiceCode": "LEGO", "itemNumber": "27-locomotive-1936"`, or with the
   id, as for any other wooden toy.

- Correct a custom entry with `PUT /api/v1/items/lego-wooden-toys/{externalCatalogItemId}` and the same
  body. The request replaces every field, so send the ones that stay as well.
- A custom entry is never changed by a capture load. If LEGO later publishes the same toy, the two entries
  exist side by side; the load report lists LEGO's new entry, and moving the item to it is your decision.
- A key that another entry uses is a 409. One of LEGO's entries cannot be edited (409).

### Saying which BrickLink item a wooden toy is

BrickLink names most early wooden trains with invented keys (`pulltrain7`), so nothing finds them by
number. Confirm the pair once; it is then offered whenever the entry is looked up.

```bash
curl -X POST "$SERVICE/api/v1/items/lego-wooden-toys/bricklink-pairs" -H "Content-Type: application/json" -d '{
  "woodenToyKey": "335-high-speed-train-1945",
  "bricklinkItemNumber": "pulltrain7",
  "note": "Matched by eye"
}'
```

- Both sides are named by their own keys, so the same request works in SANDBOX, DEV and PROD.
- Pairs are many to many: entry 410 has `pulltrain` and `pulltrain11`; `pulltram` belongs to the three
  412 entries. Send one request per pair.
- `GET .../bricklink-pairs` lists every pair; `DELETE .../bricklink-pairs/{pairId}` removes one. Items
  already taken in keep their links either way.
- `GET .../{externalCatalogItemId}/bricklink-candidates` shows what is offered for one entry.
- A pair whose BrickLink item is later renumbered or removed stays and reads `bricklinkNoLongerListed`.
  The BrickLink catalog load report names it (see the lego-data-ingress runbook). Confirm the new item
  and remove the old pair.
- An item BrickLink no longer lists cannot be confirmed (409).

### Adding a picture from another source to an entry

Any entry can carry extra pictures, LEGO's entries included.

```bash
curl -X POST "$SERVICE/api/v1/items/lego-wooden-toys/12345/images" \
  -F "file=@ferry-box.jpg" \
  -F "sourceNote=Posted by a collector in a community group, 2026" \
  -F "sourceUrl=https://example.org/post/1"
```

- `sourceNote` is required: record who made or posted the picture, and where. `sourceUrl` is optional.
- The picture is stored byte for byte with `imageSource` `CUSTOM`, after the pictures the entry has.
  A capture load never moves or removes it.
- The same picture is not stored twice for one entry (409). A file over 20 MB is refused.
- List an entry's pictures with `GET .../{externalCatalogItemId}/images`; fetch one with
  `GET .../images/{imageId} --output picture.jpg`.
- Remove a picture you added with `DELETE .../images/{imageId}`. One of LEGO's pictures cannot be
  removed (409).
- Pictures belong to LEGO or to whoever made them. They stay inside the system and are never published.

The outer request also needs a transaction date, parties, a supported platform, at
least one item, item/transaction costs, and payments. `platformName` and
`transactionPlatformName` are accepted aliases; if both are supplied they must match.

Intake invariants are deliberately strict:

- `inventoryItems`, `payments`, and transaction `costs` are non-empty.
- Every physical item has quantity exactly `1`.
- New acquisition intake must use `forSale=false`; the service initializes sale intent
  to `KEEP`.
- Every item has exactly one `PRICE` cost. Transaction-level costs must not use
  `PRICE`.
- A transaction uses one currency, or two: USD and the other party's (HOMELAB-130).
- A payment gives `amount` (what was paid, in `currencyCode`) and, when it converts,
  `sellerAmount` (what that settled, in `sellerCurrencyCode`) or `exchangeRate` (units
  of the other currency per 1 USD, for example `1.3606` for "1 USD = 1.3606 CAD"). The
  service computes the one left out and stores both. A payment made and received in
  USD needs neither: rate `1` is stored. Each payment has its own rate (HOMELAB-185).
- Payments must balance the transaction and item costs. With two currencies both sides
  are compared in USD, with costs in the other currency converted at the effective
  rate of the payments (what they settled in the other currency divided by what that
  cost in USD), within one cent per converted line.
- The item's catalog entry must exist, in the catalog the request names (BrickLink when it names
  none). Intake creates the primary `item_inventory_external_catalog_item` link to it, and a secondary
  link when the request also names BrickLink's item for a toy identified by another catalog.

The normal persisted initial state is:

| Field | Initial value | Meaning |
| --- | --- | --- |
| `active` | `true` | The inventory row is operationally active. |
| `forSale` | `false` | Legacy acquisition flag; it is not the marketplace gate. |
| `inventoryStateCode` | `AVAILABLE` | The physical item is available unless corrected. |
| `saleIntentCode` | `KEEP` | Intake does not decide that the owner wants to sell. |
| BrickLink catalog link | Primary | Used by future listing/pricing workflows. |
| Marketplace listing | None | Intake has no remote side effect. |
| Sync request | None | Intake has no BrickLink mutation queue entry. |

Save every returned `itemInventoryId`; it is the identifier used by all later API calls.

## 4. Inventory inspection and correction APIs

```http
POST  /api/v1/inventory/search
GET   /api/v1/inventory/{itemInventoryId}
GET   /api/v1/inventory/uuid/{uuid}
PATCH /api/v1/inventory/{itemInventoryId}/details
PATCH /api/v1/inventory/{itemInventoryId}/state
PATCH /api/v1/inventory/{itemInventoryId}/sale-intent
PUT   /api/v1/inventory/{itemInventoryId}/catalog-links/{externalCatalogItemId}/primary
PUT   /api/v1/inventory/{itemInventoryId}/catalog-links/{externalCatalogItemId}/replacement
GET   /api/v1/inventory/{itemInventoryId}/marketplace-listings
GET   /api/v1/inventory/{itemInventoryId}/marketplace-readiness?marketplaceCode=BRICKLINK
```

**Catalog links.** An item has exactly one primary catalog link, which is its identity, and may have
secondary ones (a wooden toy identified by its wooden toys catalog entry can carry BrickLink's item for
the same toy as a secondary link). The database refuses a second primary link, and the service refuses a
change that would leave an item with none.

- Search by number in one catalog: `{"itemNumber": "330", "catalogServiceCode": "LEGO"}`. Without
  `catalogServiceCode` the number is matched in every catalog. Results carry all of an item's links.
- Change which link is primary: `PUT .../catalog-links/{externalCatalogItemId}/primary`. The link must
  already exist; the old primary link becomes secondary. A refusal is a 409 with code `CATALOG_LINK_RULE`.
- Move a secondary link to another catalog item of the same catalog:
  `PUT .../catalog-links/{externalCatalogItemId}/replacement` with body `{"externalCatalogItemId": <new>}`. This
  is the repair when BrickLink renumbered an item. The item's open listings that named the old catalog item name
  the new one afterwards; ended and removed listings keep the old one, and a draft keeps its title. Refused with
  409 `CATALOG_LINK_RULE` when the item has no such link, the link is the primary one, the item is already linked
  to the new catalog item, the new one belongs to another catalog, or the new one is itself no longer listed.
- A catalog item carries `noLongerListed`. `true` means its catalog renumbered or removed it: the newest catalog
  load of its item type did not carry it (see the BrickLink catalog reload in the lego-data-ingress runbook). It
  stays for the links that already point at it. Intake refuses it for a new link (400).

For the listing workflow, verify:

```text
active = true
inventoryStateCode = AVAILABLE
saleIntentCode = SELLABLE
newOrUsed = N or U
completeness = C or I
a BrickLink catalog link exists (primary, or secondary for a wooden toy)
```

Promote sale intent explicitly when possible:

```http
PATCH /api/v1/inventory/{itemInventoryId}/sale-intent
Content-Type: application/json

{
  "saleIntentCode": "SELLABLE",
  "saleIntentNote": "Approved for BrickLink listing"
}
```

`KEEP` and `UNDECIDED` are not listing-ready. Creating a draft can also promote the
item by sending `updateSaleIntentToSellable=true`, but an explicit preceding PATCH is
easier to audit.

Corrections do not create marketplace listings or sync requests. Changing a local
description, condition, cost, physical state, or sale intent does not call BrickLink.

## 5. Catalog-link verification

The draft API accepts a linked `externalCatalogItemId`, not an arbitrary catalog-table
primary key. To inspect the mapping for one or more inventory rows:

```sql
-- catalog_item_key is a BrickLink item number for a BrickLink entry (service BRICKLINK) and the entry
-- key for a wooden toys entry (service LEGO, item type W). catalog_unique_key is BrickLink's internal
-- id, or LEGO's id of the entry.
select iieci.item_inventory_id,
       iieci.external_catalog_item_id,
       iieci.is_primary,
       es.service_code as catalog,
       eci.external_item_key as catalog_item_key,
       eci.item_type_code,
       eci.external_unique_key as catalog_unique_key
from item_inventory_external_catalog_item iieci
join external_catalog_item eci
  on eci.external_catalog_item_id = iieci.external_catalog_item_id
join external_service es
  on es.external_service_id = eci.external_service_id
where iieci.item_inventory_id in (<item_inventory_id> )
  -- add "and es.service_code = 'BRICKLINK'" to see only the links a BrickLink draft can use
order by iieci.item_inventory_id, iieci.is_primary desc;
```

The service requires a BrickLink link for the requested draft. An explicit
`externalCatalogItemId` must belong to the inventory row and must be a BrickLink row;
when it is omitted, the service uses the primary BrickLink link, or else the item's only BrickLink
link (the secondary link of a wooden toy). An item with several BrickLink links and no primary one
needs the link named.

`external_unique_key` is BrickLink's internal `idItem`, not the user-facing item
number. A null internal key does not automatically mean that the item is unmappable:
the ingress pricing crawler can use BrickLink `searchproduct.ajax` to resolve the item
number and item type, then persist the hydrated internal key. Inspect the crawl work
item and ingress logs if lookup is ambiguous, has no match, or returns an HTTP error.

## 6. Create a local BrickLink marketplace draft

### Canonical algorithmic-pricing onboarding request

Use a null or omitted `unitPrice` only for a non-fixed local draft that should receive
its initial price from the Pricing Plane. The database must already allow null.

```http
POST /api/v1/marketplace-listings
Content-Type: application/json
```

```json
{
  "itemInventoryId": 18097,
  "marketplaceCode": "BRICKLINK",
  "externalCatalogItemId": 22988,
  "updateSaleIntentToSellable": false,
  "saleIntentNote": "Approved for BrickLink listing",
  "title": "Optional listing title",
  "description": "Optional buyer-facing description",
  "privateNotes": "Optional operator notes",
  "unitPrice": null,
  "currencyCode": "USD",
  "fixedPrice": false,
  "bricklink": {
    "colorId": 0,
    "bulk": 1,
    "isRetain": false,
    "isStockRoom": true,
    "stockRoomId": "C",
    "saleRate": 0,
    "remarks": "Optional human remarks"
  }
}
```

Use the real item and linked catalog IDs for the request. For BrickLink sets, gear and books,
`colorId=0` means that color does not apply; color-specific catalog items use the
appropriate positive color ID. The shared BrickLink color policy and the active
catalog item type are authoritative.

The service creates a `DRAFT` local listing. In a non-production environment it
normalizes the draft's stockroom details to the configured non-production stockroom and
marks the local remote-safety state as not yet verified.

### Manually priced or fixed-price request

If the operator already knows the price, send a positive value. `0` is invalid.

```json
{
  "itemInventoryId": 18097,
  "marketplaceCode": "BRICKLINK",
  "externalCatalogItemId": 22988,
  "unitPrice": 12.34,
  "currencyCode": "USD",
  "fixedPrice": true,
  "bricklink": {
    "colorId": 0,
    "bulk": 1,
    "isStockRoom": true,
    "stockRoomId": "C",
    "saleRate": 0,
    "remarks": "Optional human remarks"
  }
}
```

The create request requires `itemInventoryId`, `marketplaceCode`, and `currencyCode`.
`unitPrice` accepts null only because the request is being used for non-fixed Pricing
Plane onboarding.

A draft that cannot be created or changed is refused with a 400 and nothing is written.
The body names every failing check at once, one `blockers` entry per check, in the same
shape readiness and the sync preview use:

```json
{
  "message": "Marketplace listing draft was not created",
  "blockers": [
    {
      "code": "INVENTORY_NOT_SELLABLE",
      "severity": "BLOCKER",
      "message": "Inventory item must have saleIntentCode SELLABLE before creating a marketplace listing draft"
    },
    {
      "code": "INVALID_BRICKLINK_COLOR_ID",
      "severity": "BLOCKER",
      "message": "BrickLink SET inventory must use colorId 0 (Not Applicable)"
    }
  ]
}
```

A change to a draft (`PATCH`) answers the same way with the message
`Marketplace listing draft was not updated`.

| Code in a refused draft | Meaning |
|---|---|
| `UNSUPPORTED_MARKETPLACE` | Only `BRICKLINK` drafts are supported. |
| `EXCLUDED_FROM_BRICKLINK` | The item has no BrickLink catalog entry. Reported alone. |
| `AMBIGUOUS_BRICKLINK_CATALOG_LINK` | Several BrickLink links, none primary, and the request names none. |
| `BRICKLINK_CATALOG_LINK_NOT_FOUND` | The link the request names, or the draft's own link, is not a BrickLink link of the item. |
| `INVENTORY_INACTIVE`, `INVENTORY_NOT_SELLABLE`, `INVENTORY_NOT_AVAILABLE` | The item's state does not allow a draft. |
| `OPEN_MARKETPLACE_LISTING_ALREADY_EXISTS` | The item already has an open listing for the marketplace. |
| `BRICKLINK_DESCRIPTION_TOO_LONG` | The lot Description would exceed BrickLink's limit. |
| `BRICKLINK_ITEM_NO_LONGER_LISTED` | BrickLink renumbered or removed the draft's catalog item. |
| `MISSING_BRICKLINK_COLOR_ID`, `INVALID_BRICKLINK_COLOR_ID` | The color does not fit the item type. |

Readiness and the sync preview are questions, so they answer 200 and carry their
`blockers` in the body. A draft that was written also answers 200, with the blockers
that still stand before a lot can be created under `readiness`.

## 7. Draft read, update, and removal

```http
GET    /api/v1/marketplace-listings/{marketplaceListingId}
PATCH  /api/v1/marketplace-listings/{marketplaceListingId}
DELETE /api/v1/marketplace-listings/{marketplaceListingId}
```

The PATCH can update local title, description, private notes, price, currency, fixed
price, selected catalog link, and BrickLink draft details. A description-only update
can omit the `bricklink` object. If `bricklink` is supplied, send the complete current
writable BrickLink detail block; omitted nested fields can be overwritten with null.

For BrickLink human remarks, use `bricklink.remarks`. Do not copy or hand-author the
managed `[SYSTEM_BEGIN] ... [SYSTEM_END]` ownership block; ingress generates and
validates it during remote synchronization. `privateNotes` remain local operator notes
and are not sent to BrickLink.

Before the first remote create, PATCH changes are included in the `LISTING_CREATE`
payload. A draft's title defaults to the name of the BrickLink catalog item the draft is
made from when the create request gives none. For a wooden toy that is its secondary
BrickLink link.

After the listing has a BrickLink inventory ID, a PATCH that changes what its lot should
show as **Description** (the listing `description`, or else its `title`) queues a
`DESCRIPTION_UPDATE` sync request (HOMELAB-80; reason `LISTING_TEXT_CHANGED`). The
ingress marketplace sync worker then writes only the lot's Description and reads it back.
Nothing is queued when the edit leaves that text unchanged, or when a `PENDING`
`DESCRIPTION_UPDATE` already exists (it reads the listing when it runs, so it covers the
newer edit). Price, private notes and human remarks are still not copied by a PATCH; the
`PRICE_UPDATE` path updates price and preserves/repairs the managed system remarks. Do not
change an active listing back to `DRAFT` to force `LISTING_CREATE`.

## 8. Readiness contract and status names

Evaluate readiness before creating a sync request:

```http
GET /api/v1/inventory/{itemInventoryId}/marketplace-readiness?marketplaceCode=BRICKLINK
GET /api/v1/marketplace-listings/{marketplaceListingId}
```

The response contains the inventory, local listing, BrickLink draft details, blocker
list, warning list, and `readyForMarketplaceSync`.

Common blockers:

| Code | Meaning and action |
| --- | --- |
| `UNSUPPORTED_MARKETPLACE` | Only `BRICKLINK` is implemented in this workflow. |
| `INVENTORY_INACTIVE` | Set the item active after correcting its state. |
| `INVENTORY_NOT_SELLABLE` | Promote sale intent to `SELLABLE`. |
| `INVENTORY_NOT_AVAILABLE` | Correct the physical inventory state to `AVAILABLE`. |
| `EXCLUDED_FROM_BRICKLINK` | Nothing to fix: the item has no BrickLink catalog entry and is not sold on BrickLink. If BrickLink does list it, add the BrickLink item as a secondary link. |
| `AMBIGUOUS_BRICKLINK_CATALOG_LINK` | The item has several BrickLink links and none is primary; name one with `externalCatalogItemId`. |
| `BRICKLINK_ITEM_NO_LONGER_LISTED` | BrickLink renumbered or removed the item the link points at, and would refuse a new lot. Find the current BrickLink item and move the link to it with `PUT .../catalog-links/{externalCatalogItemId}/replacement`. For a lot already on BrickLink this is a warning, not a blocker. |
| `MISSING_MARKETPLACE_LISTING_DRAFT` | Create the local draft. |
| `INITIAL_PRICE_PENDING` | Non-fixed local `DRAFT` has no price; wait for Pricing Plane apply. |
| `MISSING_FIXED_UNIT_PRICE` | A null price is not valid for the current fixed/non-draft state. |
| `INVALID_UNIT_PRICE` | Price is zero or negative; supply a positive amount. |
| `MISSING_BRICKLINK_LISTING_DETAILS` | Add BrickLink details for a non-production draft. |
| `NON_PROD_BRICKLINK_STOCKROOM_REQUIRED` | Keep `isStockRoom=true`. |
| `NON_PROD_BRICKLINK_STOCKROOM_ID_REQUIRED` | Use the active non-production stockroom, normally `C` in sandbox. |
| `BRICKLINK_*_COLOR_*` | Use the color semantics required by the catalog item type. |
| `ACTIVE_SYNC_REQUEST_ALREADY_EXISTS` | Inspect the existing pending/claimed request before retrying. |
| `BRICKLINK_REMOTE_INVENTORY_ALREADY_EXISTS` | A create request is no longer valid; inspect the stored remote ID. |

Missing photos currently produce `MISSING_ITEM_INVENTORY_PHOTOS` as a warning, not a
sync blocker.

### Initial-price naming note

The implemented service blocker name is `INITIAL_PRICE_PENDING`. The proposed name
`INITIAL_FIXED_PRICE_PENDING` was discussed, but it is not the current code contract;
do not use that name in API clients or operational queries unless a future code change
renames it everywhere.

## 9. Sync preview and request APIs

```http
GET  /api/v1/marketplace-listings/{marketplaceListingId}/sync-request-preview
POST /api/v1/marketplace-listings/{marketplaceListingId}/sync-requests
GET  /api/v1/marketplace-listings/{marketplaceListingId}/sync-requests
GET  /api/v1/marketplace-listings/sync-requests/{marketplaceListingSyncRequestId}
PATCH /api/v1/marketplace-listings/sync-requests/{marketplaceListingSyncRequestId}/cancel
```

The preview must have no blockers before the POST. The POST body is optional; an empty
body or `{}` defaults to:

```json
{
  "syncRequestTypeCode": "LISTING_CREATE",
  "syncReasonCode": "MANUAL_LISTING_CREATE",
  "maxAttempts": 3
}
```

Only `LISTING_CREATE` is supported by the service endpoint. A single request addresses
one `marketplaceListingId`, and therefore one inventory item. There is no multi-item
variant of this POST; a client that wants a batch must enumerate listing IDs and inspect
each preview independently.

The service rejects a create request when:

- readiness has any blocker;
- the sync type is not `LISTING_CREATE`;
- a BrickLink remote inventory ID is already stored; or
- a pending/claimed create request already exists.

A rejected request answers 400 with the message
`Marketplace listing is not ready for LISTING_CREATE sync` and the same `blockers` list
the preview shows, one entry per blocker with its code and message. No request is stored.

Only `PENDING` requests can be cancelled. A blocked or failed request should be
investigated first; fixing the underlying data does not automatically reset that old
request.

## 10. Pricing Plane handoff

For a non-fixed draft created with `unitPrice=null`:

1. The service reports `INITIAL_PRICE_PENDING` and manual sync-request creation remains
   blocked.
2. The marketplace pricing crawler records the item's market in the shared
   `marketplace_pricing` schema (`market_snapshot` + `market_listing`).
3. Ingress's Reprice job decides a price from the latest matching `market_snapshot`,
   runs its guard and writes one `pricing_decision`, with the guard outcome in
   `guard_status_code` / `guard_reason_code`.
4. In `APPLY` mode a decision that passes the guard is `ACCEPTED`: Reprice writes
   `marketplace_listing.unit_price` and queues `LISTING_CREATE` with reason
   `INITIAL_PRICE_APPLIED`, in the same transaction. In `DRY_RUN` the decision stays
   `PROPOSED` and nothing changes.
5. Ingress marketplace sync creates the BrickLink inventory and, after a safe read-back,
   changes the local listing to `ACTIVE`.

If an operator prices the draft first, it is no longer an unpriced draft and Reprice
treats it as an ordinary priced listing.

For an already priced, active listing, an accepted decision queues a `PRICE_UPDATE`; the
local price changes only when BrickLink confirms it. For `fixedPrice=true`, the decision
is recorded as `SKIPPED` and does not replace the operator's price.

The old per-environment crawl, decision, apply-readiness and apply jobs, and their
tables (`pricing_crawl_work_item`, `pricing_snapshot`, `pricing_snapshot_listing`,
`pricing_apply_readiness`), were removed in HOMELAB-66/67 (deployer changeset 2.4.0).

## 11. Database checks for a stuck listing

Use a listing ID as the primary trace key. These checks are read-only.

```sql
select marketplace_listing_id,
       item_inventory_id,
       listing_status_code,
       unit_price,
       currency_code,
       fixed_price,
       external_catalog_item_id,
       external_listing_id
from marketplace_listing
where marketplace_listing_id = <marketplace_listing_id>;
```

```sql
select pricing_decision_id,
       marketplace_listing_id,
       market_snapshot_id,
       market_snapshot_captured_at,
       decision_status_code,
       reason_code,
       guard_status_code,
       guard_reason_code,
       computed_price,
       final_price,
       comparable_count,
       confidence,
       applied_at
from pricing_decision
where marketplace_listing_id = <marketplace_listing_id>
order by pricing_decision_id desc;
```

Interpret the states in order:

```text
no decision         = no current market snapshot yet, or a change is already in flight
FAILED decision     = no price could be decided (no snapshot, no comparables, missing item data)
BLOCKED decision    = the guard said no; guard_reason_code says why
PROPOSED decision   = the guard passed, but Reprice runs in DRY_RUN
ACCEPTED decision   = a sync request was queued
PENDING sync request = remote work is queued
SUCCEEDED sync request + ACTIVE listing = remote create/update completed and passed read-back safety
APPLIED decision    = the marketplace confirmed the price
```

For the outbound queue:

```sql
select marketplace_listing_sync_request_id,
       marketplace_listing_id,
       sync_request_type_code,
       sync_request_status_code,
       sync_reason_code,
       requested_unit_price,
       remote_inventory_id,
       environment_code,
       attempt_count,
       max_attempts,
       next_attempt_at,
       last_error_message
from marketplace_listing_sync_request
where marketplace_listing_id = <marketplace_listing_id>
order by marketplace_listing_sync_request_id desc;
```

## 12. Known failure modes and safe responses

| Symptom | Interpretation | Response |
| --- | --- | --- |
| Structured business error says the item has no BrickLink catalog link | The requested catalog ID is not linked to this item, or no primary link exists. | Query the mapping, repair it, then recreate/readiness-check the draft. |
| `Column 'unit_price' cannot be null` from `POST /marketplace-listings` | The runtime schema is still `NOT NULL`; this is not a valid reason to seed a fake price. | Apply the database migration/deployer change and verify `is_nullable=YES`. |
| `INITIAL_PRICE_PENDING` | Expected for a non-fixed unpriced local DRAFT. | Let ingress Reprice decide from a current market snapshot; in APPLY mode it sets the price and enqueues the create. |
| A market snapshot exists but the listing price is unchanged | Market data alone does not price anything. | Inspect the latest `pricing_decision` (status and guard reason), the Reprice mode, and the sync queue separately. |
| Body-less sync POST returned HTTP 500 in an older deployment | A null-safe logging defect could have happened after the database transaction committed. | Query the listing and sync-request row before retrying; do not blindly create a duplicate request. |
| Description/My Remarks PATCH appears successful but BrickLink is unchanged | Current PATCH is local-only for an `ACTIVE` listing. | Use it before first create if metadata must be included. An active-listing metadata sync type is not currently implemented. |
| POST is expected to handle several inventory IDs | The endpoint is one-listing-at-a-time. | Iterate one listing ID per preview/POST and enforce per-item safety. |
| Requests fail after about 10 seconds with `Connection is not available, request timed out` | The service cannot reach MySQL. Each caller waits at most `connection-timeout` (10 s) and callers do not queue behind each other (HOMELAB-10). | Check that the database host name resolves from the pod to `10.0.2.51` and that MySQL is up on rasppi5-01. The pool reconnects on its own when MySQL answers; no restart is needed. The service's readiness probe does not include the database, so the pod stays Ready meanwhile. |
| A statement fails with `Communications link failure` after 30 seconds | It ran longer than the MySQL driver's `socketTimeout` (30 s, `spring.datasource.hikari.data-source-properties` in `application-<env>.yml`). | Raise `socketTimeout` there if a legitimate statement needs longer. `DatabaseFailFastTest` holds the settings in place. |
| Local listing is DRAFT but a remote ID exists | A create retry would be unsafe or a previous create had an incomplete local update. | Inspect remote read-back/safety metadata and reconcile the stored remote ID first. |

## 13. Deployment and operational handoff

Sandbox deployment is triggered by a feature-branch push in the current workflow. After
service changes are merged:

1. Switch the repository to `develop` and pull `origin/develop`.
2. Run `mvn clean install` and resolve any test/build failure before deployment.
3. Update the sandbox redeploy branch from the latest `develop` and push it when a
   sandbox rollout is required.
4. Watch the GitHub Action through completion and verify the deployed service pod,
   readiness, and logs.

If a feature-branch push creates no action run, check the repository workflow trigger,
the GitHub Actions run list, and the ARC runner pod logs/labels/image pull status. A
runner scheduling or image-pull failure is infrastructure; it does not indicate that
the service API rejected the deployment.

For application verification, check `/actuator/health`, `/actuator/info`, and the
service logs after rollout. For an end-to-end listing test, use a disposable inventory
row and verify the database trace before and after each Pricing Plane stage.

## 14. Operational safety rules

- Do not turn a local draft into a remote listing by changing database rows manually.
- Do not seed a fake unit price to bypass the initial-price workflow.
- Do not retry a 500 from a body-less sync POST until the database has been checked.
- Do not create a second open listing for the same inventory item and marketplace.
- Do not hand-edit managed BrickLink system remarks.
- Treat sandbox/dev BrickLink writes as real account mutations even though stockroom-only
  guardrails make them non-public.
- Use current runtime configuration and source behavior as the authority if an older
  playbook or chat backup disagrees; update the documentation with the same change.
