# Firefly III API notes (verified for v6.7.15, API changes up to v6.7.25 reviewed)

Generated from source-code and docs research (tag v6.7.15) plus read-only probes of a live v6.7.15 server. Sections below are per topic; the reviewer corrections at the end OVERRIDE anything above them. The sections right below list what changed in v6.7.16 to v6.7.25 (newest first); the topic sections are corrected where it matters.

## Reconciliation through the API

Verified with writes against a disposable v6.7.18 instance (2026-12-16, while building the same feature of Lampyris web).

- `PUT /transactions/{id}` accepts `reconciled` per split, also on opening balances and on one split of a group (the other splits still have to be listed). A request that contains `reconciled` (other than `false`) for a reconciled split rejects a new amount, currency or account; without the key the edit goes through and the mark stays (see "Reconciled protection").
- `POST /transactions` with `type: "reconciliation"` works only with BOTH account ids: the asset account and its reconciliation account. With one of them missing it fails (422 or 500).
- The API cannot create a reconciliation account (`type` is rejected). Only the web interface creates it, with the first correction of the account; `GET /accounts?type=reconciliation` lists them. The name is "<account> reconciliation (CZK)" in the language of that moment and keeps the account's name of that moment.
- `GET /chart/account/overview` with `start` = `end` gives the balance at the end of that day, INCLUDING the account's virtual balance (code: `Steam`), which no bank statement has: subtract it.
- Since v6.7.22 the rule action `set_amount` leaves a reconciled split unchanged (it fails with `rules.is_reconciled`); other rule actions do not check the mark.
- `GET /accounts/{id}/transactions` works for a reconciliation account too (code: `ListController::transactions` takes any account), so its transactions say whose it is; the name is only the one of that moment.

## Changes in v6.7.24 and v6.7.25

Source: `git diff v6.7.23...v6.7.24` (76 commits, released 2026-12-25) and `git diff v6.7.24...v6.7.25` (61 commits, released 2026-12-29), read 2026-12-29, plus the release notes and a sparse clone of v6.7.25 to find the callers. Reviewed in code only; not probed against a live v6.7.24 or v6.7.25 server. No migration changed. **`GET /transactions` of v6.7.25 needs a client change** (made in the app on 2026-12-29); nothing else does.

- **`GET /transactions` without `type` lists nothing (v6.7.25).** The endpoint now validates with `Transaction\ShowRequest`; its `TransactionTypeApiRequest` sets the types to the literal `['all']` when `type` is missing, without `mapTransactionTypes`, and the collector looks for a transaction type named `all`, which does not exist: HTTP 200 with `data: []` and `total` 0. The release notes do not mention it, and `develop` still had the same code on 2026-12-29. **Always send `type`**: `type=default` is withdrawal + deposit + transfer on every version checked (v6.0.0, v6.1.0, v6.4.0, v6.7.15, v6.7.23 to v6.7.25). An unknown value gives 422 now instead of falling back to `all`.
  - The app sent no `type` for "all types": the overview, the transaction list, the history behind the outlook and regular payments, exports, the statement import, the AI tool and the watch would have been empty. So would the search for a transaction whose create lost its answer (`storedSince`), which then would have been stored a second time.
- **`GET /transactions` validates its dates (v6.7.25)** with `DateRangeRequest`, as `/accounts/{id}/transactions` does: `start` and `end` only together, `start` strictly before `end` (a single day gives 422, a reversed range too), both within 1970-01-03..2038-01-16. Before, one date alone, a single day and a reversed range all worked. The app asks for a single day with the day before it and drops that day again.
- **`GET /transactions`, other parameters (v6.7.25):** `page` and `limit` are validated 1..131337 (422 outside, no clamping). New optional `sort`: `id` or `date`, `-` prefix = desc; without it the order is unchanged (date, newest first). `active` is accepted and has no effect.
- **`GET /subscriptions` (= `/bills`), `sort` (v6.7.25):** new keys `last_paid_date`, `next_expected_match` and `repeat_freq`; `active` is gone (422, it was a 500 before); `amount` really sorts now (the sorted collection was thrown away). Without `sort` nothing changes. The app sends no `sort`.
- **New `GET /chart/account/expense` and `/chart/account/revenue` (v6.7.24):** a bare array with one bar per (account, currency) of the withdrawals or deposits from `start` to `end`: `label` (account name), `currency_*`, `primary_currency_*`, `entries: {"spent"|"earned": "…"}`, `pc_entries`, highest amount first. No account id. The app has the same numbers with ids from `/insight/expense/expense` and `/insight/income/revenue`.
- **Preferences:** the value of a preference stored encrypted is returned decrypted also when it is not a string (`SafeDecrypter::decryptValue`), and `name` is the normalized name (v6.7.25). The demo user of a server cannot read the Slack and Pushover keys. The app reads only `convert_to_primary`, a plain boolean: no change.
- **`POST /transactions`, empty meta fields (v6.7.24, issue 13542):** `TransactionJournalFactory::storeMeta` skips empty values before it asks the database; they were not stored before either, so the answer is the same.
- **Webhooks:** v6.7.24 on PostgreSQL fails after storing a transaction when webhooks are on (issue 13562, `having('attempts')`), fixed in v6.7.25. The transaction is stored although the answer is an error; the app treats a 5xx of a create as an unknown outcome and finds the stored one when saved again.
- **Search operators on account balances** (`AccountCollection::accountBalanceIs`, v6.7.24): a value that is not a number no longer ends in an error, the transaction just does not match.
- **Not used by the app:** `/chart/category/overview` keeps the original currency beside `pc_*` when converting, `/chart/budget/overview` names periods ("H1 2026") instead of dates (both v6.7.24).
- **Web only:** optional dashboard charts, the recurring transaction preview shifted by a day (issue 13530, `getXDailyOccurrences`; the API uses `getXOccurrencesSince`, unchanged), report account selector, order and group totals of accounts on the dashboard (issues 13570, 13575), MFA throttling and backup codes, login checks. The rule expression engine turns every date of a transaction into text (`RuleAction::sanitizeJournal`).
- **Dependencies:** laravel/framework 13.49.0, laravel/passport 13.15.0, guzzlehttp/guzzle 7.19.2 and others. Only the release notes of Laravel and Passport were read; nothing in them concerns Personal Access Tokens or the endpoints the app calls.

## Changes in v6.7.22 and v6.7.23

Source: `git diff v6.7.21...v6.7.22` (29 commits, released 2026-12-19) and `git diff v6.7.22...v6.7.23` (24 commits, released 2026-12-21), read 2026-12-21, plus the release notes and a sparse clone of v6.7.23 to find the callers. Reviewed in code only; not probed against a live v6.7.22 or v6.7.23 server. No API controller (the one change in `Autocomplete/AccountController` only names the arguments of `in_array`), request, transformer, enrichment, route or migration changed. None of the changes needs a client change; the demo mode follows the `set_amount` change.

- **Rule action `set_amount`** (issue 13485, `SetAmount`): a reconciled split keeps its amount; the action fails for it with the rule error `rules.is_reconciled` instead of changing the amount behind the reconciliation. This applies wherever rules run: `POST /rules/{id}/trigger`, `POST /rule-groups/{id}/trigger` and rules on store or update. The audit log entry `update_amount` is still written. The demo mode (`DemoRules`) now skips reconciled splits the same way.
- **Search operator `has_no_attachments`** (issue 13501, `AttachmentCollection::hasNoAttachments`, also `-has_attachments`): it now finds the transactions that have no attachment that is not deleted. Before it joined the attachment tables and missed some of them. Affects `GET /search/transactions` and the rule trigger `has_no_attachments`; the app sends this trigger only from the rule editor.
- **Repository `find()` with huge ids** (`Account`, `Bill`, `Budget`, `ObjectGroup`): the id is clamped to 0 to 2 147 483 647, so an out-of-range id is "not found" instead of a database error. The app sends only ids it got from the server.
- **Monthly overviews after a date change** (issue 13508, `JournalUpdateService`): moving a transaction to another day clears the cached period statistics of both days. Those statistics feed only the web period overviews (`PeriodOverview`), not the API.
- **OAuth device code grant turned off** (`Passport::$deviceCodeGrantEnabled = false`, security): the `oauth/device/*` flow is gone. Personal Access Tokens, which the app uses, are not affected.
- **Remote user guard**: a user found by e-mail must match the header exactly (accents). Only for installations behind an authenticating proxy; the API with a token is not affected.
- **Preferences:** the binder of `{preferenceList}` uses `Preference::normalizeName()` like the rest since v6.7.21; `currencyPreference` is looked up in lowercase. The app reads no preferences.
- **Web only:** uncategorised income counted twice in the default report (issue 13483, `Category\OperationsRepository::listIncome` skips the "no category" entry; all callers are web report and chart controllers, the API insight endpoints do not use it); bulk edit no longer fires "on create" rules (issue 13503, `BulkController`); subscription totals (issues 13481, 13496); object group name from the "create new" button (issue 13487); escaping of search terms, piggy bank names in the audit log and a sanitising fix in the rule expression engine (`RuleAction::getValue`).
- **Dependencies:** only the frontend `package-lock.json`.

## Changes in v6.7.21

Source: `git diff v6.7.20...v6.7.21` (20 commits, released 2026-12-17, read 2026-12-17) plus the release notes. Reviewed in code only; not probed against a live v6.7.21 server. The changed application code on the server is all about preference names (`Preference`, `Preferences`, `PreferencesController`, `PreferenceStoreRequest`); no other API controller or request and no transformer, enrichment, repository, route or migration changed. None of the changes needs a client change.

- **Preferences** (security fix, accented names got around the filter of protected preferences): every read, write and delete and the `{preferenceName}` route binder pass the name through `Preference::normalizeName()`, which removes every character except `A-Z a-z 0-9 _ - .` and then lowercases. So `POST /preferences` stores a name with other characters (accents, spaces, `:`, `/`) without them, and a preference stored earlier under such a name can no longer be read by it. The names the server itself uses (`frontpageAccounts`, `viewRange`, `listPageSize`, `convert_to_primary`, ...) contain none of these characters, so page sizes, chart defaults and `left-to-spend` do not change. The app reads and writes no preferences.
- **Web only:** the subscriptions page now converts the total of active subscriptions to the view range (issue 13470; before, a yearly subscription counted with its full amount every month). This is computed in the browser, not in the API. The app already normalises each subscription to one month, including `skip` (`Subscription.monthlyCost`). Other web changes: hiding charts on the dashboard, resetting the transaction form (issue 13465), a false split after "create another one" (issue 13467), cloning from search results (issue 13469).
- **Dependencies:** laravel/framework 13.48.0, guzzlehttp/guzzle 7.19.1, symfony/* 8.2.2 and others; laravel/passport did not change. Only the release notes of Laravel and Guzzle were read; nothing in them concerns the endpoints the app calls.

## Changes in v6.7.20

Source: `git diff v6.7.19...v6.7.20` (16 commits, released 2026-12-16, read 2026-12-16) plus the release notes. Reviewed in code only; not probed against a live v6.7.20 server. The only changed application code on the server is `PreferenceTransformer`; no API controller, request, enrichment, repository, route or migration changed. None of the changes needs a client change.

- **Preferences** (fix for issue 13455): the preference endpoints return `name` in lowercase (`PreferenceTransformer`), whatever case is stored. A client that compares names must use lowercase or ignore case. The app reads no preferences.
- **Dependencies:** laravel/framework 13.47.0, laravel/passport 13.14.0, firebase/php-jwt 7.3.1, guzzlehttp/guzzle 7.19.0 and others. In Passport only the refresh-token revocation check and the client identifier lookup changed, in php-jwt only the handling of unknown JWK key types; by the code, Personal Access Tokens should not be affected. The source changes of the other packages were not reviewed.
- **Web only:** date selection (issue 13455), input suggestions on iOS (issue 13411), clone and edit buttons.

## Changes in v6.7.19

Source: `git diff v6.7.18...v6.7.19` (28 commits, released 2026-12-15, read 2026-12-15) plus the release notes. Reviewed in code only; the user's live server still runs v6.7.18. No API controller, request, transformer, enrichment, repository, route or migration changed. None of the changes needs a client change.

- **Primary-currency amounts** (fix for issue 13448, `PrimaryAmountRecalculationService`): when the server recalculates `pc_*` amounts (after the primary currency changes or conversion is turned on), it now also recalculates transactions whose foreign currency is the primary currency. Before, those were left out and their `pc_amount` ended up cleared. Affects `pc_amount` / `pc_foreign_amount` in transaction responses and in `data/export/transactions` only with conversion on; field names and types are unchanged.
- **Web only:** forms post their return URL as `_from`, validated by `IsValidOriginUrl` (redirect after edit on all pages); the fixes for issues 13442 and 13445 (empty chart boxes, `getDate` error on every page in v6.7.18) are in the web controllers and views; the CSP `script-src` of the optional tracking script gets an `https://` prefix. API requests with a Personal Access Token are not affected.

## Changes in v6.7.18

Source: `git diff v6.7.17...v6.7.18` (74 commits, released 2026-12-14, read 2026-12-15) plus the release notes. Most of the 517 changed server files are a code-style reformat (multi-line calls joined, trailing commas) and removed debug logs; the files were compared after stripping whitespace, comments and log calls. Read-only probes (GET only, test user) against the user's live v6.7.18 server (`about`: PHP 8.6.0, driver `pgsql`): 29 requests, all 200 except the deliberate `object-groups?limit=0` (422); the 26 captured responses that `SampleResponsesParsingTest` knows parse without errors. Writes were not tested. None of the changes needs a client change.

- **`GET /summary/basic`, `left-to-spend-in-X`** (fix for issue 13419): the spending of each budget limit is now summed with the user's `convertToPrimary` setting instead of always with conversion. With conversion off (this user's server), a limit in a non-primary currency (e.g. EUR) subtracts its budget's EUR spending again; in v6.7.16 and v6.7.17 that spending was grouped under the primary currency, so the EUR entry showed the bare limit amount. Limits in the primary currency are unchanged. With conversion on, the v6.7.17 behaviour stays (per code, not observed): the spending of a non-primary limit is grouped under the primary currency, the lookup by the limit currency finds nothing and only the converted limit amount counts. Keys and fields are unchanged. The demo ledger (`DemoLedger`) computes per currency without conversion, so it already matches.
- **`GET /object-groups`** now validates with `Account\ShowRequest` (`PaginationRequest` + `DateRangeRequest` + `ActiveObjectRequest` + `DateRequest` + `AccountTypeApiRequest`). **`page` and `limit` must be numeric 1..131337, so `limit=0` gives 422** (observed live: "The limit must be at least 1."). Without `limit` the user's `listPageSize` applies. New optional parameter `contains=Account` lists only groups with at least one account (other values are ignored). Item shape, order (`order`, then `title`) and the `resetOrder()` side effect are unchanged; the query is scoped to the user group (`groupGet`). The app sends `page` and `limit=50`.
- **Autocomplete** (release note "Autocomplete endpoints now use user groups"): `/autocomplete/accounts`, `bills`, `budgets`, `categories`, `object-groups`, `piggy-banks`, `recurring`, `rules`, `rule-groups`, `tags` and `transactions` call new `groupSearch*` repository methods scoped to the user group instead of the user. Query splitting, filters, `active` handling, ordering, `limit` and the response shape are identical to the old methods (compared one by one). On a standard install every user has one group with the same data, so the results do not change.
- **Charts:** `chart/account/overview` and `chart/balance/balance` collect accounts with the group-scoped `groupGetAccountList` (same logic as before, including the `frontpageAccounts` fallback when no `accounts[]` are sent); `chart/budget/*` and `chart/category/*` use group-scoped repository methods too. Responses are unchanged.
- **Preferences** (issue 13420): every read (`Preferences::get`, `getForUser`, `getArrayForUser`, `beginsWith`, `findByName`) and the `Preference` model lowercase the name now. Since v6.7.16 names were saved lowercase but read in their original case, which on PostgreSQL (case-sensitive comparison, this user's server) made mixed-case preferences such as `frontpageAccounts`, `viewRange` and `listPageSize` fall back to defaults. The app reads no preferences, but server-side they drive `left-to-spend` (`viewRange`), the chart fallback (`frontpageAccounts`) and the default page size of lists without `limit`.
- **Internal:** `Steam::accountsBalancesOptimized` also drops `pc_balance` for accounts without transactions when conversion is off. No visible effect: the account transformer computes `pc_current_balance` separately (still `null` with conversion off) and autocomplete reads `pc_balance` only with conversion on.
- **Not used by the app:** `DELETE /data/destroy` with unused accounts now also covers revenue accounts in its type list; security fixes in the rule engine (reported by AssistSec) and in registration and validation (AWS Security); the host-header check of password reset moved to a shared `ValidatesHost` trait; a new web e-mail change flow (`ChangeEmailController`); web redirect and date-range fixes. API requests with a Personal Access Token are not affected. The Docker image runs PHP 8.6.

## Changes in v6.7.16 and v6.7.17

Source: `git diff v6.7.15...v6.7.17` (86 commits, read 2026-12-11) plus the release notes. Reviewed in code only; not yet probed against a live v6.7.17 server. None of the changes needs a client change.

- **`GET /summary/basic`, `left-to-spend-in-X`** (fix for issue 13329, annual budgets): the server now sums, for each budget limit overlapping the view-range period, `limit amount + spent of that budget in the limit's OWN period` (`start_date`..`end_date`, the limit's currency). Before, it subtracted the spending of ALL active budgets (with or without a limit) in the view-range period. Keys, fields and the `no_available_budgets` fallback are unchanged. `sub_title` = monetary_value / days from today to `end` (also negative when overspent). With `convert_to_primary` on, only the limit amount is converted, not the spent part (server-side quirk). In v6.7.16 and v6.7.17 a limit in a non-primary currency subtracted no spending at all, with or without conversion (issue 13419; fixed for conversion off in v6.7.18, see above).
- **`GET /subscriptions` (= `/bills`)** now uses `Bill\ShowRequest` = `PaginationRequest` (sort_class Bill) + `DateRangeRequest` + `DateRequest`. `start`, `end`, `page`, `limit` validate as before. New optional params: `sort` (comma-separated `id`, `order`, `name`, `active`, `amount`; `-` prefix = desc) and `filter[name]` (LIKE, max 50 chars) / `filter[object_group_id]` (`0` = no group). Without `sort` the order is unchanged and inactive subscriptions are still listed. **Per code, `sort=active` throws a FireflyException (500)**: `active` is allowed by the validator but `SubscriptionEnrichment::sortData` only handles `amount` besides the DB fields `id`, `name`, `order`. Optional `date` must fall within start..end.
- **`BillRepository::getBills()` defaults to active only now.** Affected: `/insight/expense/bill` without `bills[]`, `/currencies/{code}/bills` and `/data/export/bills` return only active subscriptions. `/subscriptions` and `/object-groups/{id}/bills` are not affected. The app uses none of the affected endpoints.
- **Accounts:** new attribute `is_payment_processor` (bool, expense/revenue accounts; meta `is_payment_processor`). Accepted by POST/PUT `/accounts` (`IsBoolean`). PUT without the field leaves it unchanged (`getAllData` takes only present keys). `DELETE /data/destroy` with unused accounts skips payment processors.
- **Preferences:** names are lowercased on set/delete and in the `{preferenceList}` binder; `GET /preferences/{name}` lowercases and saves the stored name. Fix for setting protected preferences with a different case. The app does not use server preferences.
- **Web only:** `AuthenticateSession` in the web middleware group, MFA and RemoteUserGuard fixes (issue 13399), registration error fix (issue 13402). API requests with a Personal Access Token are not affected.
- **Server runtime:** v6.7.17 is announced as the last release on PHP 8.5; later ones require PHP 8.6 (concerns the Docker image only).



---

# Firefly III v6.7.15 REST API: chart and insight endpoints (/api/v1/chart/*, /api/v1/insight/*)

# Chart and insight endpoints for Firefly III v6.7.15

**Where this comes from.** Most of this spec comes from reading the source code at tag `v6.7.15`. I also used the OpenAPI spec `firefly-iii-v6.7.8-v1.yaml`, which is the newest file in `api-docs/dist`. There is no 6.7.15 file. Where the spec and the code disagree, the code wins.

I checked the shapes against real responses in the local scratchpad samples:

- `chart_account_overview.json`, `chart_overview_1d.json`, `chart_overview_pref.json`
- `chart_balance.json`, `chart_budget.json`, `chart_category.json`
- `insight_expense_category.json`, `insight_expense_total.json`, `insight_income_total.json`, `insight_expense_budget.json`
- `preferences.json`, `accounts_asset.json`

**Facts about this user's server:**
- The `convert_to_primary` preference is `false`. All `pc_*` behaviour below is the "conversion off" variant unless noted.
- The primary currency is CZK (id "31").
- `frontpageAccounts` holds 9 account ids.
- The app timezone offset is +01:00 in winter and +02:00 in summer.

## 0. Common facts (all endpoints in this document)

- **Methods.** All endpoints are `GET` only and return **bare JSON arrays**. There is no `{data: ...}` wrapper and no pagination. Source: `routes/api.php` lines 127-170 and 232-305. The live samples are top-level lists.
- **Chart datasets are a bare list.** The chart response is a list of "dataset" objects; the spec calls it `ChartLine`, an array of `ChartDataSet`. Insight responses are lists of flat rows.
- **Monetary values are decimal strings**, e.g. `"-299484.280000000000"`, `"555433.68"` or `"0"`. Parse them as BigDecimal.
  - The only JSON numbers are `difference_float`, `in_float`, `out_float`, `yAxisID` and `*_decimal_places`.
  - `difference_float` can be integer-looking: the live sample has `-1360`, with no `.0`.
- **`entries` and `pc_entries` are PHP associative arrays.** A non-empty one is serialized as a JSON object `{}`. An empty one is serialized as a JSON **array `[]`**.
  - Confirmed live: in `/chart/account/overview` every dataset has `"pc_entries": []`, because `convert_to_primary` is false. Source: `Chart/AccountController.php` L137, where it is initialised to `[]` and only filled when `convertToPrimary`.
  - `entries` is never empty in practice for these endpoints. Still, deserialize **both** `entries` and `pc_entries` with a tolerant serializer that accepts `[]` and `{}`.
  - Map keys are ISO-8601 datetimes for line charts, or fixed words for bar charts.
- **Array query params must use PHP bracket syntax:** `accounts[]=1&accounts[]=8`.
  - Retrofit `@Query("accounts[]") ids: List<Long>` produces repeated `accounts%5B%5D=` params, which PHP decodes. This is standard PHP and was not tested live.
  - Chart endpoints: `accounts=1,8` as a plain string **fails validation with 422**. Source: `ChartRequest` rule `'accounts' => ['nullable','array']`.
  - Insight endpoints: the same string is **silently ignored**, so you get no filter and all accounts. Source: `GenericRequest::parseAccounts` only handles `is_array`.
- **Date params.** Send `start` and `end` as `YYYY-MM-DD`. They are parsed in the app timezone, then `start` is moved to 00:00:00 and `end` to 23:59:59. Both days are inclusive.
- **Datetimes in responses** are ATOM strings with the app-timezone offset, e.g. `"2026-11-10T00:00:00+01:00"` and `"2026-12-10T23:59:59+01:00"`.
  - The offset changes across DST: the balance sample shows `+02:00` for July and `+01:00` for December.
  - For daily keys, take `LocalDate` from the first 10 characters rather than comparing instants.
- **Conversion to the primary currency.** Each endpoint checks `convertToPrimary`. It is true only if the user preference `convert_to_primary` is true **and** exchange rates are enabled. Source: `app/Support/Amount.php` `convertToPrimary()` L115-140.

## 1. `GET /api/v1/chart/account/overview`

**Source:** `app/Api/V1/Controllers/Chart/AccountController.php` (`overview`, `renderAccountData`), `app/Api/V1/Requests/Chart/ChartRequest.php`, `app/Support/Http/Api/CollectsAccountsFromFilter.php`, and `app/Support/Steam.php` (`finalAccountBalanceInRange` L444-582, `accountsBalancesOptimized` L72-179).

### Query params (ChartRequest L46-71)

| param | required | values | notes |
|---|---|---|---|
| `start` | yes | date | Must be `after:1970-01-02`, `before:2038-01-17` and `before_or_equal:end`, so start == end is allowed. |
| `end` | yes | date | Must be `after_or_equal:start`. |
| `period` | no | `1D`,`1W`,`1M`,`3M`,`6M`,`1Y` (config `firefly.valid_view_ranges`, `config/firefly.php` L257) | **Default `1M`.** `getParameters` uses `convertString('period','1M')`; the controller's `?? '1D'` never fires. Any other value returns 422. |
| `preselected` | no | **only `all`, `assets`, `liabilities`** (config `firefly.preselected_accounts`, L917) | The spec lists `empty` in the enum, but the code validates `in:all,assets,liabilities`, so `preselected=empty` gives **422**. To get "no preselection", omit the param; internally it then defaults to `'empty'`. |
| `accounts[]` | no | account ids | Each id must exist (`exists:accounts,id`). Ids not owned by the user are skipped silently. **Account types are not filtered** (the spec says they are). |

### Which accounts are included (CollectsAccountsFromFilter::getAccountList)

1. If `preselected` is present, it **overrides** `accounts[]`:
   - `all` gives Asset, Default, Loan, Debt and Mortgage accounts.
   - `assets` gives Asset and Default accounts.
   - `liabilities` gives Loan, Debt and Mortgage accounts.
   - All three use `getAccountsByType` without an active filter, so **inactive accounts are included**.
2. If there is no `preselected` and `accounts[]` is non-empty, exactly those accounts are used, **in request order**.
3. If there is no `preselected` and no `accounts[]`, the user preference **`frontpageAccounts`** is used.
   - If that preference is empty or missing, all asset accounts are used, and that list is **saved** as the preference. This GET has a write side effect.
   - Order: `accounts.order` ASC, then `active` DESC, then `name` ASC (`AccountRepository::getAccountsById`).
   - Confirmed live: 9 datasets equal the 9 ids in `frontpageAccounts`.

### Response: array of datasets, one per account (no account id inside)

| field | JSON type | notes |
|---|---|---|
| `label` | string | Account name. **There is no account id.** Match by request order (when `accounts[]` is given, but skipped ids shift the indexes) or by name. |
| `currency_id` | string | Account currency, falling back to primary. |
| `currency_name`, `currency_code`, `currency_symbol` | string | |
| `currency_decimal_places` | int | |
| `primary_currency_id` | string | |
| `primary_currency_code`, `primary_currency_symbol` | string | **Only present when convertToPrimary is on.** |
| `primary_currency_decimal_places` | int | **Only present when convertToPrimary is on.** |
| `date`, `start_date` | string (ATOM) | `start` at 00:00. |
| `end_date` | string (ATOM) | `end` at 23:59:59. |
| `type` | string | Always `"line"`. |
| `yAxisID` | int | Always 0. |
| `period` | string | The period actually used, e.g. `"1M"`. |
| `entries` | object `{ATOM datetime: decimal string}` | Values are the **account balance** (signed), unrounded with 12 decimals, e.g. `"510.300000000000"`. Includes the account's virtual balance. |
| `pc_entries` | `[]` when conversion is off; otherwise object with the same keys | Values are converted to primary at the rate of that date. |

`primary_currency_name` is never sent by this endpoint.

### Point semantics (answers to the specific questions)

- **Each value is the balance at the END of the labelled day**, including every transaction dated that day.
  - How the code does it: the start balance is taken strictly before `start` (`accountsBalancesOptimized(..., inclusive:false)`). Then each day that has transactions stores the cumulative balance after that day's sum. The controller takes the latest range entry whose date is ≤ the label date (L155-166).
  - Live proof: for the account whose 2026-12-10 reconciliation is -575.82, the series shows 874.17 through 12-09 and **298.35 at the 12-10 label**.
  - Live proof: the last point of every one of the 9 datasets equals that account's `current_balance` from `/api/v1/accounts`.
- **Points are samples, not aggregates.** Labels are generated from `start`, adding `period` while `label <= end 23:59:59`.
  - The **end date is only included if a step lands on it.**
  - Example: `1W` from 2026-11-10 to 2026-12-10 gives 11-10, 11-17, 11-24, 12-01 and 12-08, so the last point is not 12-10.
- **Number of points:**
  - `1D`: (end - start in days) + 1. **For start=2026-11-10 and end=2026-12-10 that is 31 points** (confirmed live, `chart_overview_1d.json`).
  - `1M` over the same range: 2 points, 11-10 and 12-10 (confirmed live).
- **How periods step:**
  - `1D` uses `addDays`, `1W` uses `addWeeks`, `1Y` uses `addYearsNoOverflow`.
  - `1M`, `3M` and `6M` use `addMonthsNoOverflow`, applied cumulatively, so month-end dates drift: 01-31 then 02-28 then 03-28. Source: `app/Support/Navigation.php` `addPeriod` L49-87 and `app/Support/Calendar/Periodicity/Monthly.php`.
- **Signs.** These are raw balances. Asset accounts are normally positive. The live sample also shows negative running balances for some asset accounts; that comes from the data, not from the code.
- **Recommendation for a dashboard line chart:** use `period=1D` and `preselected` omitted (or `accounts[]`). Treat the key's date part as a `LocalDate`.

## 2. `GET /api/v1/chart/balance/balance`

**Source:** `app/Api/V1/Controllers/Chart/BalanceController.php` and `app/Support/Http/Api/AccountBalanceGrouped.php`.

**Params:** identical to section 1 (same `ChartRequest`): `start`, `end`, `period` (default `1M`), `preselected` (`all`/`assets`/`liabilities`, never `empty`), `accounts[]`. The account selection logic is the same, including the `frontpageAccounts` fallback.

### What it computes

- It takes every Withdrawal, Deposit, Reconciliation and Transfer in [start, end] where **exactly one side** is in the selected account set (`setXorAccounts`). Internal transfers between two selected accounts are excluded.
- Each journal is classified (`getDataKey`, L227):
  - It is `earned` if it is a Deposit, or a Transfer or Reconciliation whose **destination** is in the set.
  - Everything else is `spent`.
- So "earned" and "spent" are the **net cash flow of the selected accounts**, not pure income and expense. Reconciliations and cross-set transfers are included.
  - The live December `earned` value (555433.68) is mostly reconciliations dated 2026-12-10.
- **Signs:**
  - `earned` values are positive (`Steam::positive`).
  - `spent` values are **negative** (`Steam::negative`, L272).
  - Confirmed live: `spent` entries look like `"-48160.00"`.

### Response

The response has 2 datasets per currency, **always `earned` first, then `spent`**. The primary currency is always pre-seeded, so you get at least 2 datasets even when there are no journals.

Dataset fields:

- `label` (string): `"earned"` or `"spent"`. This label is not localised.
- `currency_id` (string)
- `currency_symbol`, `currency_code` (string)
- `currency_decimal_places` (int)
- `primary_currency_id` (string)
- `primary_currency_symbol`, `primary_currency_code` (string)
- `primary_currency_decimal_places` (int)
- `date`, `start_date`, `end_date` (ATOM strings)
- `yAxisID` (int, 0)
- `type` (string, `"line"`)
- `period` (string)
- `entries`: object `{ATOM: string}`. Values are **rounded to the currency's decimal places**, e.g. `"-77476.60"`, with `"0"` for empty buckets.
- `pc_entries`: object, **always filled, even when conversion is off**. In the live sample it equals `entries` because CZK is the primary currency.

There is **no `currency_name` and no `primary_currency_name`**.

### Bucketing gotchas

- Labels step from `start` by `period`, as in section 1. Journals, however, are bucketed by `date->format(preferredCarbonFormatByPeriod(period))` (`Navigation.php` L567-577):

  | period | bucket format |
  |---|---|
  | `1D` | `Y-m-d` |
  | `1W` | `\WW,Y` |
  | `1M` | `Y-m` |
  | `3M` and `6M` | `\QQ,Y` |
  | `1Y` | `Y` |

- With `1M`, make `start` the 1st of a month. Otherwise each label (e.g. 07-15) shows the calendar-month bucket.
- With `3M` or `6M`, the format `\QQ,Y` has no quarter token, because PHP `date()` has no `Q`. Every date in a year maps to `"QQ,<year>"`, so **every label in the same year gets the full-year total.** Do not use `3M` or `6M`; aggregate `1M` on the client instead.
- With `1W`, the bucket is an ISO week, and the year part uses `Y`, not `o`, so weeks can collide around New Year.
- Live sample: `start=2026-07-01`, `end=2026-12-31`, `period=1M` gives 6 monthly keys `2026-07-01T00:00:00+02:00` … `2026-12-01T00:00:00+01:00`.

## 3. `GET /api/v1/chart/budget/overview`

**Source:** `app/Api/V1/Controllers/Chart/BudgetController.php` (`overview` and `processBudget`), `app/Api/V1/Requests/DateRangeRequest.php`, `app/Repositories/Budget/OperationsRepository.php` (`listExpenses` L183-272) and `app/Repositories/Budget/BudgetLimitRepository.php` (`getBudgetLimits` L246-291).

### Params (DateRangeRequest)

- `start` and `end` are dates.
- The rule is **`start` strictly `before:end`**, so **start == end (a single day) returns 422**.
- The validator treats both as optional, but the controller needs them. Always send both; omitting them probably causes a 500 (see UNVERIFIED).

### What it computes

- It loops over **active budgets only**.
- For each budget it sums Withdrawals with that budget in [start, end], grouped per currency.
- **A budget with no spending in the range produces NO dataset**, even if it has a limit. If nothing was spent in any budget, the response is `[]` (live sample `chart_budget.json`).

### Dataset fields

One dataset per (budget, currency):

- `label` (string): the budget name. **There is no budget id.**
- `currency_id` (string)
- `currency_name`, `currency_code` (string)
- `currency_decimal_places` (int)
- `primary_currency_id` (string)
- `primary_currency_name`, `primary_currency_code`, `primary_currency_symbol` (string)
- `primary_currency_decimal_places` (int)
- `period`: **null**
- `date`, `start_date`: ATOM of start
- `end_date`: ATOM of end
- `yAxisID` (int, 0)
- `type` (string, `"bar"`)
- `entries`: `{"budgeted": str, "spent": str, "left": str, "overspent": str}`
- `pc_entries`: the same 4 keys. **All `"0"` when conversion is off.**

There is **no `currency_symbol`**.

### Signs and values

- `spent` is **negative**. `listExpenses` applies `Steam::negative`, and the sum has 12 decimals.
- `budgeted` is the positive limit amount string, or `"0"` when there is no limit.
- `left` = max(budgeted - |spent|, 0).
- `overspent` = max(|spent| - budgeted, 0).
- When there is no limit, `left` and `overspent` both stay `"0"`.

### Gotcha: which limit counts

- `budgeted` comes from **one** limit: the last matching-currency limit in a list ordered by `start_date` DESC, which is the **oldest** overlapping limit.
- So query exactly one budget period, e.g. the calendar month that matches your monthly limits.
- With conversion on, `budgeted` becomes the converted sum of all overlapping limits, which is inconsistent.

### Sibling endpoint

`GET /api/v1/chart/budget/overview-with-limits` takes the same `start` and `end`, both mandatory and with start strictly before end.

- It returns one dataset per (limit, currency), plus a `"<budget> <spent outside...>"` dataset for spending outside the limits.
- Labels include localized dates.
- `date`, `start_date` and `end_date` of limit rows are serialized Carbon objects, not ATOM strings (UNVERIFIED format).
- The "outside" row has `end_date` == `start_date` because of a bug.

Prefer `overview`, and combine it with `/api/v1/budgets` and `/api/v1/budget-limits` for a progress UI.

## 4. `GET /api/v1/chart/category/overview`

**Source:** `app/Api/V1/Controllers/Chart/CategoryController.php` and `DateRangeRequest`.

**Params:** `start` and `end`, with **start strictly before end**. Same rule as section 3.

### What it computes

- It takes Withdrawals and Deposits in the range where exactly one side is an Asset, Debt, Loan or Mortgage account (XOR). Transfers are excluded.
- Results are grouped by (category name, currency).
- Journals with no category go into a pseudo-dataset labelled **`trans('firefly.no_category')`**. This label is **localized to the user's language**; the live sample shows `"(žádná kategorie)"`. It has no id, so do not match it by an English string.

### Dataset fields

- `label` (string): the category name. **There is no category id.**
- `currency_id` (string)
- `currency_name`, `currency_code`, `currency_symbol` (string)
- `currency_decimal_places` (int)
- `primary_currency_id` (string)
- `primary_currency_name`, `primary_currency_code`, `primary_currency_symbol` (string)
- `primary_currency_decimal_places` (int)
- `period`: **null**
- `start_date`, `end_date` (ATOM)
- `yAxisID` (int, 0)
- `type` (string, `"bar"`)
- `entries`: `{"spent": str, "earned": str}`
- `pc_entries`: `{"spent": str, "earned": str}`. **Only filled when conversion is on**; otherwise `"0"`, as in the live sample.

There is **no `date` key**.

### Signs and order

- **`spent` is POSITIVE** (`Steam::positive`, L121), unlike the insight endpoints. `earned` is positive too.
- Live: `"spent":"3462.000000000000"`.
- Datasets are sorted by (spent + earned) descending.
- Cross-check from the live samples: the December category spent values are 3462 and 1360. Their sum, 4822, equals `-insight/expense/total` (-4822).

## 5. Insight endpoints (`/api/v1/insight/{expense|income|transfer}/...`)

**Source:** `routes/api.php` L232-305, `app/Api/V1/Controllers/Insight/**`, `app/Api/V1/Requests/Insight/GenericRequest.php`, `app/Repositories/Account/OperationsRepository.php`, `app/Repositories/Category/OperationsRepository.php`, `app/Repositories/Category/NoCategoryRepository.php`, `app/Repositories/Budget/{OperationsRepository,NoBudgetRepository}.php` and `app/Support/Report/Summarizer/TransactionSummarizer.php`.

### Common params (GenericRequest)

- `start` and `end` are **required** dates, with `end after_or_equal:start`, so a single day is allowed. Missing values return 422.
- Optional array filters, all as `name[]=id`:
  - `accounts[]`: for "asset" filtering, Asset, Loan, Debt and Mortgage ids count. Expense ids count only for `expense/expense`, revenue ids only for `income/revenue`. Other ids are ignored.
  - `categories[]`, `budgets[]`, `tags[]`
  - `bills[]`, which is also what `/subscription` uses.
- When a filter is empty or missing, there is no restriction. The defaults are: all categories, **active** budgets, all bills, all tags.

### Row shapes

**InsightGroupEntry**

```json
{"id":"156","name":"...","difference":"-1360.000000000000","difference_float":-1360,"currency_id":"31","currency_code":"CZK"}
```

**InsightTotalEntry**

```json
{"difference":"-4822.000000000000","difference_float":-4822,"currency_id":"31","currency_code":"CZK"}
```

There is no id or name.

**InsightTransferEntry**

```json
{"id":"1","name":"...","difference":str,"difference_float":num,"in":str,"in_float":num,"out":str,"out_float":num,"currency_id":str,"currency_code":str}
```

All `id` and `currency_id` values are strings.

The top level is always a JSON array; `[]` means no data. Live: `insight_income_total.json` and `insight_expense_budget.json` are both `[]`.

There is one row per (object, currency). Rows are **not sorted by amount**, so sort them on the client. Objects with zero activity are omitted.

### Endpoint table

**Expense endpoints** (Withdrawals; **all `difference` values ≤ 0**, i.e. negative):

| path | extra filters | row type | grouping |
|---|---|---|---|
| `/insight/expense/expense` | `accounts[]` (asset or liability ids filter the source side; expense-account ids filter the destination side) | Group | by destination expense account |
| `/insight/expense/asset` | `accounts[]` | Group | by source asset or liability account |
| `/insight/expense/total` | `accounts[]` (source filter) | Total | per currency (live: -4822) |
| `/insight/expense/category` | `accounts[]`, `categories[]` | Group | by category (live: `{"id":"156", ..., "difference":"-1360..."}`) |
| `/insight/expense/no-category` | `accounts[]` | Total | |
| `/insight/expense/budget` | `accounts[]`, `budgets[]` (default: active budgets) | Group | by budget; ignores conversion (always per currency) |
| `/insight/expense/no-budget` | `accounts[]` | Total | |
| `/insight/expense/bill` and `/insight/expense/subscription` (alias) | `accounts[]`, `bills[]` | Group | by subscription/bill |
| `/insight/expense/no-bill` and `/insight/expense/no-subscription` | `accounts[]` | Total | |
| `/insight/expense/tag` | `accounts[]`, `tags[]` | Group | by tag; a journal with N tags counts N times; foreign-currency rows have **no `id`/`name`** |
| `/insight/expense/no-tag` | `accounts[]` | Total | |

**Income endpoints** (Deposits; **all `difference` values ≥ 0**):

| path | extra filters | row type | grouping |
|---|---|---|---|
| `/insight/income/revenue` | `accounts[]` (asset ids filter the destination side; revenue ids filter the source side) | Group | by source revenue account |
| `/insight/income/asset` | `accounts[]` | Group | by destination asset account |
| `/insight/income/total` | `accounts[]` (destination filter) | Total | |
| `/insight/income/category` | `accounts[]`, `categories[]` | Group | by category |
| `/insight/income/no-category` | `accounts[]` | Total | |
| `/insight/income/tag` | `accounts[]`, `tags[]` | Group | by tag |
| `/insight/income/no-tag` | `accounts[]` | Total | |

**Transfer endpoints:**

| path | filters | row type | sign and notes |
|---|---|---|---|
| `/insight/transfer/asset` | `accounts[]` | **TransferEntry** | One row per (account, currency): `in` ≥ 0, `out` ≤ 0, `difference` = in + out. The counterpart account also gets a row, even if it is not in the filter. |
| `/insight/transfer/category` | `accounts[]`, `categories[]` | Group | positive |
| `/insight/transfer/no-category` | `accounts[]` | Total | positive |
| `/insight/transfer/tag` | `accounts[]`, `tags[]` | Group | positive; filter = destination accounts |
| `/insight/transfer/no-tag` | `accounts[]` | Total | positive; filter = destination accounts |
| `/insight/transfer/total` | `accounts[]` | Total | positive; counts transfers **into** the given accounts |

**Endpoints that do NOT exist in v6.7.15:** `/insight/income/budget`, `/insight/income/bill`, `/insight/transfer/revenue`, and any `/chart/*` other than `account/overview`, `balance/balance`, `budget/overview`, `budget/overview-with-limits` and `category/overview`.

**Foreign amounts:** with the conversion off a payment with a foreign amount has two rows in the group breakdowns and in `no-category` / `no-budget`: its amount and its foreign amount, each in its own currency. The totals, `expense/budget`, the budgets and the list of categories have it once. The app takes the foreign amounts out again (`ForeignAmounts.kt`): when the rows are in more than one currency it searches for `type:... foreign_amount_more:0 date_after:START date_before:END` (both days included). Rows by tag cannot be repaired so, their foreign rows have no id and a wrong amount; they are dropped.

**Effect of `convertToPrimary`:** it is off for this user. When it is on, insight sums use `pc_amount` (or `foreign_amount` when that is in the primary currency) and are folded into the primary-currency row. The exception is `expense/budget`, which never converts.

## 6. Kotlin/kotlinx implementation notes

```kotlin
val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

// Accepts {} or [] and stringifies number primitives.
// Without stringifying, unquoted numbers make the String decoder throw in non-lenient mode.
object PhpStringMapSerializer : JsonTransformingSerializer<Map<String, String>>(
    MapSerializer(String.serializer(), String.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonObject(emptyMap())   // PHP empty array
        is JsonObject -> JsonObject(element.mapValues { (_, v) ->
            if (v is JsonPrimitive) JsonPrimitive(v.content) else v })
        else -> JsonObject(emptyMap())
    }
}

@Serializable data class ChartDataSet(
    val label: String,
    @SerialName("currency_id") val currencyId: String,
    @SerialName("currency_name") val currencyName: String? = null,      // absent: balance chart
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("currency_symbol") val currencySymbol: String? = null,  // absent: budget chart
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int = 2,
    @SerialName("primary_currency_id") val primaryCurrencyId: String? = null,
    @SerialName("primary_currency_name") val primaryCurrencyName: String? = null,
    @SerialName("primary_currency_code") val primaryCurrencyCode: String? = null,   // absent: account overview when conversion is off
    @SerialName("primary_currency_symbol") val primaryCurrencySymbol: String? = null,
    @SerialName("primary_currency_decimal_places") val primaryCurrencyDecimalPlaces: Int? = null,
    val date: String? = null,                                            // absent: category chart
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val type: String? = null,                                            // "line" | "bar"
    @SerialName("yAxisID") val yAxisId: Int = 0,
    val period: String? = null,                                          // null for budget/category charts
    @Serializable(with = PhpStringMapSerializer::class) val entries: Map<String, String> = emptyMap(),
    @Serializable(with = PhpStringMapSerializer::class) @SerialName("pc_entries") val pcEntries: Map<String, String> = emptyMap(),
)

@Serializable data class InsightEntry(
    val id: String? = null, val name: String? = null,
    val difference: String, @SerialName("difference_float") val differenceFloat: Double? = null,
    val `in`: String? = null, @SerialName("in_float") val inFloat: Double? = null,
    val out: String? = null, @SerialName("out_float") val outFloat: Double? = null,
    @SerialName("currency_id") val currencyId: String, @SerialName("currency_code") val currencyCode: String,
)

interface ChartApi {
  @GET("api/v1/chart/account/overview") suspend fun accountOverview(
      @Query("start") start: String, @Query("end") end: String,
      @Query("period") period: String? = null,            // 1D|1W|1M|3M|6M|1Y, default 1M
      @Query("preselected") preselected: String? = null,  // all|assets|liabilities ONLY
      @Query("accounts[]") accounts: List<Long>? = null): List<ChartDataSet>
  @GET("api/v1/chart/balance/balance") suspend fun balance(/* same params */): List<ChartDataSet>
  @GET("api/v1/chart/budget/overview") suspend fun budgetOverview(@Query("start") s: String, @Query("end") e: String): List<ChartDataSet>     // s < e strictly
  @GET("api/v1/chart/category/overview") suspend fun categoryOverview(@Query("start") s: String, @Query("end") e: String): List<ChartDataSet> // s < e strictly
  @GET("api/v1/insight/{kind}/{group}") suspend fun insight(
      @Path("kind") kind: String, @Path("group") group: String,
      @Query("start") s: String, @Query("end") e: String,
      @Query("accounts[]") accounts: List<Long>? = null,
      @Query("categories[]") categories: List<Long>? = null,
      @Query("budgets[]") budgets: List<Long>? = null,
      @Query("tags[]") tags: List<Long>? = null,
      @Query("bills[]") bills: List<Long>? = null): List<InsightEntry>
}
```

**Parsing rules:**
- Parse values with `BigDecimal(value)`.
- Parse chart keys with `LocalDate.parse(key.substring(0, 10))` for daily data, or with `OffsetDateTime.parse(key)`.

**UI recommendations:**
- **Balance line chart:** use `chart/account/overview` with `period=1D` over 30 days (31 points) and pass `accounts[]` explicitly to control order. A net-worth line is the client-side sum per key.
- **Monthly income vs expense bars:** use `chart/balance/balance` with `period=1M` and `start` on the 1st. Plot `earned` and `abs(spent)`. Be aware that transfers and reconciliations across the selected set are included. For "true" income and expense use `insight/income/total` and `insight/expense/total` per month.
- **Spending by category (donut):** use `insight/expense/category` (negative, has ids) plus `insight/expense/no-category`, or `chart/category/overview` (positive, no ids, localized no-category label).
- **Budget progress:** use `chart/budget/overview` for the exact budget-limit period, merged with the full budget list, because budgets with no spending are missing from the chart response.


### Gotchas
- pc_entries in /chart/account/overview is serialized as [] (JSON array) when convert_to_primary is off (confirmed live on user's server); entries/pc_entries must be deserialized with a serializer that accepts both [] and {}.
- preselected=empty is REJECTED with 422 at v6.7.15 (validator allows only all|assets|liabilities) although the OpenAPI spec lists 'empty' - omit the param instead.
- Default period for chart/account/overview and chart/balance/balance is 1M (ChartRequest default), not 1D.
- chart/account/overview values are END-OF-DAY balances (include all transactions dated that day); last point equals current_balance (verified live for all 9 accounts).
- period=1D from 2026-11-10 to 2026-12-10 returns 31 points (days inclusive); 1M over same range returns 2 points; end date is only included if a period step lands on it (1W would stop at 12-08).
- Months advance with addMonthsNoOverflow cumulatively (Jan 31 -> Feb 28 -> Mar 28 drift).
- Chart datasets carry no account/budget/category id - only 'label' (name). Category 'no category' label is localized (e.g. '(žádná kategorie)').
- Without accounts[]/preselected, account overview & balance chart use the frontpageAccounts preference; if empty, all asset accounts are used AND saved as the preference (side effect on GET).
- preselected=all/assets/liabilities includes inactive accounts.
- accounts must be sent as accounts[]=1&accounts[]=2; comma string -> 422 on chart endpoints, silently ignored (=no filter) on insight endpoints.
- chart/balance/balance: label 'earned' (positive) always before 'spent' (negative); includes cross-set transfers and reconciliations (XOR account filter), so it is net cash flow, not pure income/expense.
- chart/balance/balance with period 3M or 6M buckets by '\QQ,Y' which PHP renders as literal 'QQ,<year>' -> every label in a year gets the full-year total; use 1M and aggregate client-side.
- chart/balance/balance values are rounded to currency decimals ('-77476.60'), account overview values have 12 decimals ('510.300000000000').
- chart/budget/overview and chart/category/overview require start strictly before end (same-day -> 422).
- chart/budget/overview returns datasets only for ACTIVE budgets with spending in range ([] if none); spent negative, budgeted from ONE overlapping limit (the oldest, due to start_date DESC ordering) - query exactly one limit period.
- chart/budget/overview has no currency_symbol; chart/category/overview has no 'date'; balance chart has no currency_name; account overview has primary_currency_code/symbol/decimal_places only when conversion is on.
- chart/category/overview 'spent' is POSITIVE while all insight/expense/* differences are NEGATIVE; income/* and transfer totals are positive; transfer/asset has in>=0, out<=0, difference=in+out.
- Insight rows are per (object, currency), unsorted, omit zero-activity objects; *_float fields are JSON numbers that may be integer-looking (-1360).
- insight/expense/tag and income/tag foreign-currency rows lack id/name; journals with several tags are counted under each tag.
- Response datetimes carry the server tz offset which changes with DST (+02:00 summer, +01:00 winter); use the first 10 chars as LocalDate for daily keys.
- Endpoints that do not exist: /insight/income/budget, /insight/income/bill, /insight/transfer/revenue.

### Unverified
- 3M/6M bucket collapse in chart/balance/balance ('\QQ,Y' format) is derived from code reading + PHP date() semantics; not observed on the live server.
- Behaviour of chart/budget/overview and chart/category/overview when start/end are omitted (validator allows it, controller requires Carbon) - probably HTTP 500, not tested.
- Shapes with convert_to_primary=true (pc_entries filled, extra primary_* keys in account overview, conversion folding in insights) are code-derived only; the user's preference is false.
- chart/budget/overview-with-limits date/start_date/end_date for limit rows are serialized Carbon objects (likely UTC ISO with microseconds, e.g. '...T23:00:00.000000Z'), not ATOM - code-derived, not tested.
- That Retrofit's percent-encoded 'accounts%5B%5D' keys are accepted is standard PHP query parsing but was not tested against this server.
- Chart endpoints do not filter accounts[] by account type (OpenAPI says other types are dropped) - code-derived.
- Inactive accounts included with preselected=all/assets/liabilities - code-derived.
- 1W ISO-week/year-boundary bucket collision in balance chart - code-derived.
- Liability balances in chart/account/overview have the sign of the net worth (a debt is negative): checked on a live server v6.7.23 by Lampyris web, the balances of the accounts in the net worth move as it does. The virtual balance is in every point of the chart and in no net worth, so only the changes are the same.
- Cache invalidation of Steam::finalAccountBalanceInRange (CacheProperties) after new transactions was not checked.
- docs.firefly-iii.org was not consulted for these endpoints (it delegates API reference to api-docs); the newest published OpenAPI file is v6.7.8, not v6.7.15.
- The jump in sample values on 2026-12-10 is attributed to transactions dated that day (one reconciliation confirmed in search_tx.json); the other accounts' 12-10 transactions were not individually checked.

### Sources
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/api.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Chart/AccountController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Chart/BalanceController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Chart/BudgetController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Chart/CategoryController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Chart/ChartRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/DateRangeRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Date/MandatoryDateRangeRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Insight/GenericRequest.php
- https://github.com/firefly-iii/firefly-iii/tree/v6.7.15/app/Api/V1/Controllers/Insight
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Http/Api/CollectsAccountsFromFilter.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Http/Api/CleansChartData.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Http/Api/AccountBalanceGrouped.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Steam.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Navigation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Calendar/Periodicity/Monthly.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Amount.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/firefly.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Helpers/Collector/Extensions/AccountCollection.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Account/AccountRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Account/OperationsRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Budget/OperationsRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Budget/BudgetLimitRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Category/OperationsRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Category/NoCategoryRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Report/Summarizer/TransactionSummarizer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/BudgetLimit.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/changelog.md
- https://github.com/firefly-iii/api-docs/blob/main/dist/firefly-iii-v6.7.8-v1.yaml
- Local live samples (read-only): C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/chart_account_overview.json, chart_overview_1d.json, chart_overview_pref.json, chart_balance.json, chart_budget.json, chart_category.json, insight_expense_category.json, insight_expense_total.json, insight_income_total.json, insight_expense_budget.json, preferences.json, accounts_asset.json, search_tx.json


---

# Firefly III v6.7.15 – transaction WRITE API (POST/GET/PUT/DELETE /api/v1/transactions) for a Kotlin/Retrofit client

# Firefly III v6.7.15: transaction write API (implementer spec)

The server runs v6.7.15 (`about.json`: `version` and `api_version` are `6.7.15`, `driver` is `pgsql`).

`SRC:` stands for `https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/`. All behaviour below comes from source code at that tag unless it is marked **UNVERIFIED**. The OpenAPI file used is `api-docs/dist/firefly-iii-v6.7.8-v1.yaml`, because the api-docs repo has no 6.7.15 file.

---

## 0. Common HTTP rules (apply to every call below)

| Item | Requirement | Source |
|---|---|---|
| Base URL | `{base}/api/v1/...` | SRC:routes/api.php |
| Auth | `Authorization: Bearer <Personal Access Token>`. The `api` middleware group is `AcceptHeaders`, `auth:api`, `Binder`, `CatchBlockedUsers`. | SRC:bootstrap/app.php |
| **Accept** | **Always send `Accept: application/json`** (`application/vnd.api+json` also works). Without a JSON Accept header, `$request->expectsJson()` is false. Validation errors then become **302 redirects** and 404s become HTML. OkHttp/Retrofit do NOT add an Accept header, so add it in an interceptor. The docs say: "Make sure you have a header `Accept: application/json`". | SRC:app/Exceptions/Handler.php; firefly-iii/docs how-to/firefly-iii/features/api.md |
| Bad Accept (e.g. only `text/html`) | 406 `{"message":"Accept header \"...\" is not something this server can provide.","exception":"BadHttpHeaderException"}` | SRC:app/Http/Middleware/AcceptHeaders.php; SRC:app/Exceptions/BadHttpHeaderException.php (default `statusCode = 406`) |
| Content-Type on POST/PUT | Must be `application/json` (or `application/vnd.api+json`, `application/x-www-form-urlencoded`, `application/octet-stream`). Anything after `;` is ignored, so `application/json; charset=UTF-8` is fine. A missing header gives 415 `"Content-Type header cannot be empty."`; a wrong type gives 415 `"Content-Type cannot be \"x\""`. Body shape is `{message, exception:"BadHttpHeaderException"}`. | SRC:app/Http/Middleware/AcceptHeaders.php |
| `X-Trace-Id` (optional) | Must be a UUID. Otherwise 400 `{"message":"Bad X-Trace-Id header.","exception":"HttpException"}`. | AcceptHeaders.php + Handler.php |
| Success Content-Type | `application/vnd.api+json` (`Controller::CONTENT_TYPE`). The Retrofit kotlinx converter parses it regardless. For Ktor, register this content type. | SRC:app/Api/V1/Controllers/Controller.php |
| Global input normalisation | `TrimStrings` and `ConvertEmptyStringsToNull` run on every request, including JSON bodies. Every `""` arrives at the server as `null`. | SRC:bootstrap/app.php |
| Message language | After auth, the base controller calls `app()->setLocale(<user language>)` and then validation runs. 422 message texts are therefore probably in the user's UI language (Czech here). **UNVERIFIED, not observed live.** Parse error **keys**, not message text. | SRC:app/Api/V1/Controllers/Controller.php |

## 1. Endpoints

| Method | Path | Success | Response body | Source |
|---|---|---|---|---|
| POST | `/api/v1/transactions` | **200** (not 201) | `TransactionSingle` | `StoreController::store` uses `response()->json(...)` with no status. OpenAPI also says 200. |
| GET | `/api/v1/transactions/{id}` | 200 | `TransactionSingle` | `ShowController::show` |
| PUT | `/api/v1/transactions/{id}` | 200 | `TransactionSingle` | `UpdateController::update` |
| DELETE | `/api/v1/transactions/{id}` | **204**, empty body | none | `DestroyController::destroy` uses `response()->json([], 204)` |
| GET | `/api/v1/transaction-journals/{journalId}` | 200 | `TransactionSingle` of the **parent group** | `ShowController::showJournal` |
| DELETE | `/api/v1/transaction-journals/{journalId}` | 204 | none | `DestroyController::destroyJournal` (deletes one split) |

- `{id}` is the **transaction group id**: `data.id` in responses and `/transactions/<id>` in links. It is NOT `transaction_journal_id`. Source: SRC:routes/api.php (`{transactionGroup}`), SRC:config/bindables.php (`transactionGroup` maps to `TransactionGroup`).
- Binding is done by `TransactionGroup::routeBinder`. It clamps the id to 0..2147483646 and loads it only from the authenticated user's groups.
  - Unknown id, another user's id or a non-numeric id gives **404** `{"message":"Resource not found","exception":"NotFoundHttpException"}`.
  - If the caller is unauthenticated, it gives `AuthenticationException` (401).
  - Source: SRC:app/Models/TransactionGroup.php, SRC:app/Exceptions/Handler.php.
- GET/DELETE take no query parameters. Only `POST /transactions` resolves an optional `user_group_id` (administration). Without it the user's current administration is used. Source: SRC:app/Support/Http/Api/ValidatesUserGroupTrait.php.

## 2. POST /api/v1/transactions: request body

Sources: SRC:app/Api/V1/Requests/Models/Transaction/StoreRequest.php (`rules()`, `withValidator()`, `getAll()`), SRC:app/Validation/{TransactionValidation,GroupValidation,CurrencyValidation}.php.

### 2.1 Top-level fields

| Field | JSON type | Required | Default | Rules and behaviour |
|---|---|---|---|---|
| `transactions` | array of split objects | yes, at least 1 | none | Must be a JSON **array**. An object/map gives 422 `transactions.0.description` "Need at least one transaction." An empty array gives the same error. |
| `group_title` | string \| null | **required (non-empty) when `transactions.length > 1`** | null | 1..1000 chars. If there is more than one split without a title: 422 key `group_title` ("A group title is mandatory when there is more than one transaction."). For a single split, the stored title is null when empty. |
| `error_if_duplicate_hash` | bool | no | **false** | See §2.5. |
| `apply_rules` | bool | no | **true** | The code uses `$this->boolean('apply_rules', true)`. The OpenAPI example shows `false`, but the code default is true. |
| `fire_webhooks` | bool | no | true | |
| `batch_submission` | bool | no | false | Not in the OpenAPI spec. When true, journals are stored `completed=false`. **Do not send.** |

Accepted boolean values (`IsBoolean`): `true`/`false`, `0`/`1`, `"0"`, `"1"`, `"true"`, `"false"`, `"on"`, `"off"`, `"yes"`, `"no"`, `"y"`, `"n"`. Source: SRC:app/Rules/IsBoolean.php.

### 2.2 Per-split fields (`transactions[i]`)

| Field | Send as | Required | Validation (v6.7.15) | Server behaviour |
|---|---|---|---|---|
| `type` | string | **yes** | `in:withdrawal,deposit,transfer,opening-balance,reconciliation`. Lowercase and case-sensitive. | All splits must have the same type, otherwise 422 `transactions.0.type` "All splits must be of the same type." The OpenAPI enum says `opening balance` (with a space), but validation needs `opening-balance`. A client app needs only the first three. |
| `date` | string | **yes** | `IsDateOrTime`. A 10-char string is parsed as `Y-m-d`. Anything else goes through `Carbon::parse`. Year must be ≥ 1970. Error: `validation.date_or_time`. | Parsed with `new Carbon($s, app.timezone)` and stored in server TZ (or UTC if the admin "utc" setting is on). Send either `"2026-12-10"` (becomes 00:00 server time) or ISO 8601 with offset, e.g. `"2026-12-10T14:35:00+01:00"`. |
| `amount` | **string** | **yes** | `IsValidPositiveAmount`: non-empty, PHP `is_numeric` (dot decimal; no comma, spaces or thousands separators), no `E`/`e` notation, **> 0**, **< 10019092020**. | Always positive. Direction comes from `type`. A JSON number is accepted but cast with `(string)` (floats risk precision issues or `1.0E+20`). **Use `BigDecimal.toPlainString()`. Never use `String.format` with the cs locale, which produces a comma.** |
| `description` | string | effectively yes | nullable, 1..1000 per split | At least one split must have a non-empty description, else 422 `transactions.0.description`. An empty split description is stored as `(empty description)`. The OpenAPI spec lists it as required. |
| `order` | int | no | numeric, 0..16777216, nullable | Default 0. |
| `currency_id` | string or int | no | numeric, `exists:transaction_currencies,id` | Optional. The account's currency **overrides** it: the source account for withdrawal/transfer, the destination account for deposit. Falls back to the administration primary currency (CZK). Source: SRC:app/Factory/TransactionJournalFactory.php (`getCurrencyByAccount`, `getCurrency`). **POST only:** on PUT the account decides nothing, see §4.4. |
| `currency_code` | string | no | 3..51 chars, `exists:transaction_currencies,code` | Same as above. |
| `foreign_amount` | string | no | nullable, `IsValidZeroOrMoreAmount` (≥ 0) | `""` or null means "no foreign amount". If > 0, `foreign_currency_id` or `foreign_currency_code` **must be present**, else 422 `transactions.N.foreign_amount` (`require_currency_info`). |
| `foreign_currency_id` / `foreign_currency_code` | string or int / string | no | must exist | A foreign currency with a non-null value but no `foreign_amount` gives 422 on all three keys (`require_currency_amount`). If it equals the main currency it is silently dropped. |
| `source_id` | string or int | see §3 | numeric, nullable, `BelongsUser` (0 is allowed) | |
| `source_name` | string | see §3 | 1..255 | Exact-name lookup. |
| `source_iban` / `source_number` / `source_bic` | string | no | `iban` / free text / `bic` | Lookup keys, also used when auto-creating accounts. |
| `destination_id` / `destination_name` / `destination_iban` / `destination_number` / `destination_bic` | as for source | see §3 | same rules | |
| `budget_id` | string or int | no | `mustExist:budgets,id` + `BelongsUser`. null and 0 pass. | **Applied only to withdrawals.** For other types the budget is silently removed (`storeBudget` syncs `[]`). |
| `budget_name` | string | no | `BelongsUser`: exactly one budget must have this exact (trimmed) name, else 422 `belongs_user` | Never auto-created. Lookup is `whereLike('%name%')` (case-insensitive partial match, first hit), which can differ from the exact-name validation. **Prefer `budget_id`.** Source: SRC:app/Repositories/Budget/BudgetRepository.php. |
| `category_id` | string or int | no | `mustExist:categories,id` + `BelongsUser`, nullable. **`0` fails with 422 `belongs_user`** because there is no zero exemption for categories. Send null or omit. | |
| `category_name` | string | no | 1..255 | **Auto-created** if unknown. The match is exact `=`, which is **case-sensitive on PostgreSQL**. Source: SRC:app/Repositories/Category/CategoryRepository.php (`findCategory`, `findByName`). |
| `bill_id` / `bill_name` | string or int / string | no | id: numeric, exists, belongs to the user (0 ok). name: must match exactly one of the user's bills. | Stored **only for withdrawals** (`$billId` is null otherwise). **There is no `subscription_id` / `subscription_name` input in v6.7.15.** Those keys are not in the rules or in `getAll()`, so they are silently ignored. Use `bill_*`. |
| `piggy_bank_id` / `piggy_bank_name` | int or string / string | no | must exist and be linked to the user's account. **`0` fails with 422.** | **POST only**, ignored by PUT. Creates a piggy-bank event. The amount is computed by `PiggyBankRepository::getExactAmount` (intended for transfers; details UNVERIFIED). |
| `tags` | array of strings | no | array ≤ 255 items, each ≤ 255 chars | Tags are auto-created (exact match). A comma-separated string is also exploded, but do not rely on that. |
| `notes` | string | no | 1..32768, nullable | Newlines are kept. |
| `reconciled` | bool | no | `IsBoolean` | Sets the reconciled flag on both legs. Default false. |
| `internal_reference`, `external_id`, `bunq_payment_id`, `recurrence_id`, `sepa_cc`, `sepa_ct_op`, `sepa_ct_id`, `sepa_db`, `sepa_country`, `sepa_ep`, `sepa_ci`, `sepa_batch_id` | string | no | 1..255, nullable | Stored as journal meta. |
| `external_url` | string | no | `url:<allowed protocols>`, ≤ 255 | |
| `interest_date`, `book_date`, `process_date`, `due_date`, `payment_date`, `invoice_date` | string | no | Laravel `date`, **after 1970-01-02 and before 2038-01-17** | |
| `latitude`, `longitude`, `zoom_level` | number, number, int | no | `Location::requestRules` | A location is stored only if all three are non-null. |

### 2.3 Cross-field validation order (`withValidator`)

1. `validateTransactionArray`
2. `validateOneTransaction`
3. `validateDescriptions`
4. `validateTransactionTypes`
5. `validateForeignCurrencyInformation`
6. `validateAccountInformation` (§3)
7. `validateEqualAccounts` (§3.3)
8. `validateGroupDescription`

Most steps return early if earlier rules already produced errors, so the user sees errors in "waves".

### 2.4 Effects of a successful POST

- One transaction **group**, with one **journal** per split. Each journal has 2 transactions (legs).
- Rules (trigger "store-journal") run when `apply_rules` is true.
- Webhooks fire when `fire_webhooks` is true.
- The response is re-read after the events are dispatched. It probably reflects rule changes, assuming listeners run synchronously (**UNVERIFIED**).
- If a rule deletes the new transaction, the controller throws `HttpException(410, "200032: Cannot find transaction. Possibly, a rule deleted this transaction after its creation.")`.
  - `Handler` has no 410 branch, so the client sees **500** `{"message":"Internal Firefly III Exception: 200032: ...","exception":"UndisclosedException"}`.
  - Source: SRC:app/Api/V1/Controllers/Models/Transaction/StoreController.php and Handler.php.

### 2.5 Duplicate detection (`error_if_duplicate_hash`)

- For every split the server computes `import_hash_v2 = sha256(json_encode(normalised split array))`. The array is the `getAll()` output and includes date, amount, description, account fields, `external_id`, and so on. It excludes `original_source` and `batch_submission`. The hash is always stored as journal meta, even when the flag is off.
- When the flag is true and the hash already exists for this user, the response is **422**:
  ```json
  {"message":"Duplicate of transaction #<groupId>.","errors":{"transactions.0.description":["Duplicate of transaction #<groupId>."]}}
  ```
  The text comes from `sprintf` and is not translated. The group id can be parsed with `#(\d+)`.
- The lookup uses `TransactionJournalMeta::withTrashed()` with a raw `leftJoin` on `transaction_journals` and no `deleted_at` filter. So soft-deleted transactions also count as duplicates (verified on v6.7.23): the group in the 422 can answer 404.
- The hash is that of the request, not of the stored transaction (verified on v6.7.23): it still matches after a rule or the user has edited the transaction. It does not match when the payee goes by `destination_id` instead of `destination_name`, or the amount is written `85.00` instead of `85`; another time zone offset of the same moment does not matter. So a repeated request has to be the very same one.
- **The 422 names the OLDEST transaction with that hash**, not necessarily the lost one: the second of two equal tickets of one day has the same hash as the first. The app therefore compares `created_at` of the named group with the time of the first attempt (server clock from the `Date` header, 1 minute of tolerance). An older one, one that is deleted, one with another number of splits (the hash is per split) or one whose own answer did come is not the result: the app looks through the transactions around that day for one stored since then with the same date, amounts and accounts, and creates the transaction anew (`error_if_duplicate_hash: false`) when there is none.
- **In the app** (`FireflyRepository.createTransaction(draft, earlier, onSend)`): what is about to be sent is handed over as a `CreateAttempt` (server, time, exact body) before it leaves. The transaction editor keeps it with what was entered, also in its saved state, so the promise "saved again without changes, no duplicate will be created" holds after other transactions, after the end of the process and when the new payee has got an id meanwhile. A changed form is a new transaction. Callers that keep nothing (statement import, receipts, reconciliation) check the stored transactions by themselves; for them the repository remembers only the last unanswered create.
- Source: SRC:app/Factory/TransactionJournalFactory.php (`hashArray`, `errorIfDuplicate`), SRC:app/Rules/IsDuplicateTransaction.php.

## 3. Source and destination rules

Sources:
- `config/firefly.php` keys `source_dests`, `expected_source_types` and `dynamic_creation_allowed`
- SRC:app/Validation/AccountValidator.php and `app/Validation/Account/{Withdrawal,Deposit,Transfer}Validation.php`
- SRC:app/Services/Internal/Support/JournalServiceTrait.php (`getAccount`, `createAccount`, `getCashAccount`)
- SRC:app/Repositories/Account/AccountRepository.php

Account type strings, as they appear in responses (`source_type` / `destination_type`): `Asset account`, `Expense account`, `Revenue account`, `Cash account`, `Loan`, `Debt`, `Mortgage`, `Initial balance account`, `Reconciliation account`, `Liability credit account`. Source: SRC:app/Enums/AccountTypeEnum.php.

### 3.1 Allowed combinations (`source_dests`)

| type | source must be (existing) | allowed destination types for that source |
|---|---|---|
| withdrawal | Asset, Loan, Debt, Mortgage | Asset → Expense, Loan, Debt, Mortgage, Cash. Loan/Debt/Mortgage → Expense, Cash. |
| deposit | Revenue, Cash, Loan, Debt, Mortgage | Revenue/Cash → Asset, Loan, Debt, Mortgage. Loan/Debt/Mortgage → Asset. |
| transfer | Asset, Loan, Debt, Mortgage | Asset → **Asset only**. Loan/Debt/Mortgage → Loan, Debt, Mortgage. |

- Paying off a liability from an asset account is a **withdrawal** (Asset → Loan/Debt/Mortgage). Borrowing is a **deposit** (liability → Asset).
- A transfer Asset → Loan gives 422.
- A transfer with the same source and destination gives 422 "Source and destination are the same." on `transactions.N.destination_id` and `destination_name`.

### 3.2 Lookup and auto-creation (factory `getAccount`)

- Lookup order: `*_id` → `*_iban` → `*_number` → `*_name`.
- Name lookup uses `accounts.name = ?`, which is **exact and case-sensitive on PostgreSQL**. It first tries the preferred (first) expected type, then any expected type.
- Only Expense, Revenue, Initial balance, Reconciliation and Liability credit accounts can be created automatically (`dynamic_creation_allowed`).

| type | side | only `*_name` given and not found | nothing given |
|---|---|---|---|
| withdrawal | source | 422 `transactions.N.source_id` + `.source_name` (`withdrawal_source_bad_data`). Asset accounts are never created. | 422 (`withdrawal_source_need_data`) |
| withdrawal | destination | **New Expense account is created with that name.** The name is first matched against Loan, then Loan/Debt/Mortgage/Expense/Cash. | **"Cash account"** (type Cash) is used |
| deposit | source | **New Revenue account is created.** | **Cash account** |
| deposit | destination | 422 (`deposit_dest_bad_data`) | 422 (`deposit_dest_need_data`) |
| transfer | both | 422 (`transfer_*_bad_data`) | 422 (`transfer_*_need_data`) |

More validator behaviour:

- `destination_id` of a withdrawal that points to an account of the wrong type (e.g. Asset or Revenue) gives 422 `withdrawal_dest_bad_data`.
- `source_id` of a deposit with the wrong type gives 422.
- A withdrawal `destination_iban` that belongs to an asset or liability account gives 422 `withdrawal_dest_iban_exists`.
- A deposit `source_iban` that belongs to an asset or liability account gives 422 `deposit_src_iban_exists`.
- Explicit `"source_id": null` becomes `0` in the validator (`(int)` cast) and is harmless. **Prefer omitting keys.**
- Errors for a bad source are added to both `transactions.N.source_id` and `transactions.N.source_name`. Destination errors go to `destination_id` and `destination_name`.

### 3.3 Split constraints (POST, 2 or more splits)

- Withdrawal splits must share the same source (compared as `"<source_id>-<source_name>"`).
- Deposit splits must share the same destination.
- Transfer splits must share both source and destination.
- Error: 422 `transactions.0.source_id` and/or `transactions.0.destination_id` "All accounts in this field must be equal."
- Send the **same representation** (same id, or same name) in every split.

### 3.4 Foreign-currency sanity check (asset/liability on both sides)

This applies when both accounts are Asset or Liability and their currencies differ (e.g. a CZK → EUR transfer):
- `foreign_amount` (> 0) plus `foreign_currency_*` equal to the **destination** currency are required.
- `amount` is in the source currency. So a deposit from a EUR loan to a CZK account takes only EUR as the amount and CZK as the foreign one; the other way round gives 422 (tried on v6.7.23).
- Missing foreign data gives 422 `transactions.N.foreign_amount` (`require_foreign_currency`).
- A wrong foreign currency gives 422 (`require_foreign_dest`, or `require_foreign_src` for deposits).
- For a normal withdrawal to an Expense account the foreign data is optional. Example: paying EUR from a CZK account means `amount` is CZK, `foreign_amount` is EUR and `foreign_currency_code` is `"EUR"`.
- Source: `TransactionValidation::sanityCheckForeignCurrency`.

## 4. PUT /api/v1/transactions/{id}: update semantics

Sources:
- SRC:app/Api/V1/Requests/Models/Transaction/UpdateRequest.php
- SRC:app/Validation/GroupValidation.php
- SRC:app/Services/Internal/Update/GroupUpdateService.php
- SRC:app/Services/Internal/Update/JournalUpdateService.php
- docs: firefly-iii/docs `references/firefly-iii/api/specials.md`

### 4.1 Body

- Every field is **optional**. The update is **partial**: only keys present in the JSON change anything (`array_key_exists`).
- Top-level fields:
  - `group_title`: if the key is present, the title is set to it.
  - `apply_rules`: default true. Runs "update-journal" rules.
  - `fire_webhooks`: default true.
  - `batch_submission`: do not send.
  - `error_if_duplicate_hash` is **not supported** on PUT.
- `transactions[i]` accepts the same fields as POST, plus `transaction_journal_id` (string or int, numeric, `BelongsUser`; 0 is allowed).
- **Not accepted on PUT (silently dropped):** `piggy_bank_id`, `piggy_bank_name`. The source/destination iban/number/bic fields are passed through but not validated by rules.

### 4.2 How splits are matched (`GroupUpdateService::update`)

1. If `transactions` is missing or empty, only `group_title` is updated (if sent).
2. If the request has **exactly 1 split and the group has exactly 1 journal**, that journal is updated. `transaction_journal_id` is not needed.
3. Otherwise each item is handled like this:
   - `transaction_journal_id` matches a journal of this group: that journal is partially updated. An item containing **only** `{"transaction_journal_id": X}` keeps the split unchanged.
   - `transaction_journal_id` is missing, 0, or unknown to the group: a **new split is created** from the item. `type` is copied from another journal if omitted. The item needs full data: date, amount, description, accounts.
   - **Every existing journal not referenced by id is DELETED** (soft delete).
   - Consequence: sending 1 item without an id for a 2-split group creates 1 new split and deletes both old ones.
   - The docs warn the same way: "If you do not submit a split, not even its ID, the split will be deleted."
4. If a new split fails account validation inside the factory, it is **silently skipped**: `createJournal` returns null and the response is still 200. If its amount is missing, the factory throws and the response is **500** (`Internal Firefly III Exception: Could not create new transaction journal: ...`).
   - Always compare the split count in the response with what was sent.
   - Since v6.7.12, if nothing was updated or created, nothing is deleted (fix for issue #13195). Atomicity across splits is **UNVERIFIED**: no DB transaction was found in `GroupUpdateService`.

### 4.3 PUT validation

- **2 or more items:** every `transaction_journal_id` must be absent, 0, or belong to this group. Otherwise 422 is added under the odd key **`transactions.N.source_name`** with "Each split must have transaction_journal_id (either valid ID or 0)."
- **2 or more items:** `group_title` must be **in the request body and non-empty**, even if the group already has a title. Otherwise 422 `group_title`. The code reads `$validator->getData()['group_title'] ?? ''`.
  - The docs example on specials.md (two items, no `group_title`) contradicts this.
  - **Always send `group_title` when sending 2 or more items.**
- **Types must be equal.** An item without `type` uses the original type of its referenced journal. Error: 422 `transactions.0.type`.
- **Equal accounts** (withdrawal: same source; deposit: same destination; transfer: same source or same destination) are checked **only when exactly 2 items** are sent. Omitted account fields fall back to the stored ones.
- **Account fields** are validated only if `source_*` or `destination_*` keys are present. The type used is `transactions[i].type`, falling back to the group's current type.
- **Changing type:** send `type` together with source and destination valid for the new type. Otherwise 422 includes `transactions.N.type` "If you change the type of the transaction, make sure the correct source/destination accounts are set."
- **Reconciled protection** (`preventUpdateReconciled`) applies when the group contains reconciled legs **and** the item contains `reconciled` with a value that is not exactly `false`.
  - In that case any of these keys gives 422 `transactions.N.<field>` "This transaction is already reconciled, you cannot change the \":field\"": `amount`, `foreign_amount`, `currency_id`, `currency_code`, `foreign_currency_id`, `foreign_currency_code`, `source_id`, `source_name`, `source_number`, `source_iban`, `destination_id`, `destination_name`, `destination_number`, `destination_iban`.
  - A missing `reconciled` key counts as false, so the check is skipped. **Do not echo `reconciled: true` back when editing amounts or accounts.** Send `reconciled: false` to un-reconcile.

- **A write without an answer** (timeout, broken connection, 5xx) or a 404 on PUT/DELETE may have changed something: the app emits a change so that the lists load again.
- **Dates:** a date with an offset is converted to the server's `app.timezone`; a plain `yyyy-MM-dd` (accepted on POST and PUT) is midnight of the server. The app sends a plain date for a transaction that has no time (`SplitDraft.dateOnly`), so the day never shifts.

### 4.4 Clearing and changing values on PUT

`destination_name: ""` on a withdrawal and `source_name: ""` on a deposit (without the id) move the split to the cash account: that is how the app removes a payee. An omitted name leaves the payee alone.

Server-side `""` becomes null, and an explicit key with null or `""` means "set empty":

| What | Send | Effect |
|---|---|---|
| category | `"category_name": ""` (or `"category_id": null`). **Never `0`.** | Category removed. |
| budget | `"budget_name": ""` or `"budget_id": null` | Budget removed. Budgets are also always removed for transfers. |
| bill/subscription | `"bill_id": null` / `"bill_name": ""` | Removed. Withdrawals only. **A deleted subscription stays in its payments**: `GET` still returns its `bill_id` and `bill_name`, but sent back (PUT or POST) it gives 422 on `transactions.N.bill_id`, and nothing of the edit is stored (verified on v6.7.23). The app sends the link only when it changes, and a copy of such a payment has none. |
| notes | `"notes": ""` | Note deleted. |
| tags | `"tags": []` | All tags removed. `"tags": null` leaves tags unchanged. |
| currency of the amount | `"currency_code": "EUR"` | Changed. **Without it the stored one stays, also when the account changes to one in another currency** (v6.7.15 and v6.7.23, `updateCurrency`). It changes the currency of **both** legs, so a liability in another currency would no longer count its payment. The app sends it only for a split that moves to an own account in another currency (`SplitDraft.movedFrom`); the other splits may be stored in a currency of their own. |
| foreign amount | `"foreign_amount": "0"` | Removed. **Not when the foreign currency equals the (new) main one:** `updateForeignAmount` returns before it clears. It takes the stored foreign currency unless another is sent, so for a split that changes to its foreign currency the app sends the currency the split leaves as `foreign_currency_code`. |
| location | `latitude`, `longitude`, `zoom_level` all null | Location deleted. |
| description, date, order | `""` | **Ignored.** These cannot be cleared. |
| reconciled | `true` / `false` | Updates both legs. |
| amount | positive string | Rewrites both legs (`-amount` / `+amount`). |

## 5. DELETE

- `DELETE /api/v1/transactions/{id}` returns 204 with no body.
  - All journals and the group are **soft-deleted** (`SoftDeletes` on `TransactionGroup` and `TransactionJournal`).
  - The `DestroyedSingleTransactionGroup` event is fired, and webhook sending is triggered.
  - The 204 body is empty (Symfony strips it), so use `Response<Unit>` in Retrofit.
  - Source: SRC:app/Services/Internal/Destroy/TransactionGroupDestroyService.php.
- `DELETE /api/v1/transaction-journals/{journalId}` returns 204 and soft-deletes one split.
  - `JournalDestroyService` counts the group's journals *before* deleting. Deleting the last split therefore probably leaves an empty group (**UNVERIFIED**).
  - Use this endpoint only when the group has 2 or more splits. To delete a whole transaction, use DELETE `/transactions/{id}`.
  - Source: SRC:app/Services/Internal/Destroy/JournalDestroyService.php.

## 6. Response: `TransactionSingle` (POST, PUT, GET)

```json
{
  "data": {
    "type": "transactions",
    "id": "641",
    "attributes": {
      "created_at": "2026-12-10T14:35:00+01:00",
      "updated_at": "...",
      "user": "1",
      "user_group": "1",
      "group_title": null,
      "transactions": [ { /* split, see table */ } ]
    },
    "links": { "0": { "rel": "self", "uri": "/transactions/641" }, "self": "{base}/api/v1/transactions/641" }
  }
}
```

- `data.links` mixes a key `"0"` holding an object with `"self"` holding a string (confirmed in the live list sample). Model it as `JsonObject`, or ignore it.
- `attributes.user_group` is not in the OpenAPI spec.
- Source: SRC:app/Transformers/TransactionGroupTransformer.php (`transform`, `transformTransaction`), plus the live sample `transactions.json` (same transformer).

Split fields (JSON types confirmed in the live sample unless marked otherwise):

| Field | Type |
|---|---|
| `transaction_journal_id`, `user` | **string** |
| `type` | string, **lowercase with spaces**: `withdrawal`, `deposit`, `transfer`, `opening balance`, `reconciliation`, `liability credit` |
| `date` | string, ISO 8601 with offset (`toAtomString`) |
| `order` | int |
| `object_has_currency_setting` | bool |
| `currency_id` | **string** |
| `currency_code`, `currency_name`, `currency_symbol` | string |
| `currency_decimal_places` | int |
| `foreign_currency_id` | string \| null |
| `foreign_currency_code`, `foreign_currency_name`, `foreign_currency_symbol` | string \| null |
| `foreign_currency_decimal_places` | int \| null (int when non-null is **UNVERIFIED**) |
| `primary_currency_id` | string |
| `primary_currency_code`, `primary_currency_name`, `primary_currency_symbol` | string |
| `primary_currency_decimal_places` | int |
| `amount` | **string, always positive, raw DB scale with 12 decimals** (e.g. `"123.450000000000"`). Round using `currency_decimal_places`. |
| `pc_amount` | string \| null |
| `foreign_amount` | string \| null |
| `pc_foreign_amount` | always null |
| `source_balance_after`, `destination_balance_after` | string \| null (can be negative, 12 decimals) |
| `pc_source_balance_after`, `pc_destination_balance_after` | always null |
| `source_balance_dirty`, `destination_balance_dirty` | bool |
| `description` | string |
| `source_id`, `destination_id` | **string** |
| `source_name`, `destination_name` | string |
| `source_iban`, `destination_iban` | string \| null |
| `source_type`, `destination_type` | string (account type strings from §3) |
| `budget_id`, `category_id`, `bill_id`, `subscription_id` | string \| null |
| `budget_name`, `category_name`, `bill_name`, `subscription_name` | string \| null. `subscription_*` duplicates `bill_*`. |
| `reconciled` | bool |
| `notes` | string \| null |
| `tags` | array of string |
| `internal_reference`, `external_id`, `original_source`, `recurrence_id`, `external_url`, `import_hash_v2` | string \| null |
| `recurrence_total`, `recurrence_count` | int \| null |
| `sepa_*` | string \| null |
| `interest_date` … `invoice_date` | string \| null (W3C) |
| `latitude`, `longitude` | number \| null (**UNVERIFIED when non-null**, always null in the sample) |
| `zoom_level` | int \| null |
| `has_attachments` | bool |

`import_hash_v2`, `currency_name`, `foreign_currency_name` and `primary_currency_name` are present in the response even though some are missing from the OpenAPI `TransactionSplit` schema. Use `ignoreUnknownKeys = true`.

## 7. Error responses

| Status | When | Body |
|---|---|---|
| **422** (Laravel FormRequest) | Validation failure | `{"message":"<first error>[ (and N more errors)]","errors":{"transactions.0.amount":["..."],"transactions.0.source_id":["..."],"group_title":["..."]}}`. Keys are dotted paths: `transactions.<index>.<field>`, or `group_title`. Values are **arrays of strings**. |
| **422** (duplicate) | `error_if_duplicate_hash` hit | `errors.transactions.0.description = ["Duplicate of transaction #N."]` |
| **422** (store failed internally) | `FireflyException` during store, e.g. "Created zero transaction journals." when the factory's account re-validation fails | `errors.transactions.0.description = ["Internal exception: <text>"]` |
| **422** (Firefly variant) | `FireflyIII\Exceptions\ValidationException` or Brick `NumberFormatException` | `{"message":"Validation exception: <text>","errors":{"field":"Field is invalid"}}`. **The `errors` value here is a STRING, not an array.** |
| 401 | Missing or invalid token | `{"message":"Unauthenticated.","exception":"AuthenticationException"}` |
| 401 (not 403) | `AuthorizationException`, e.g. FormRequest `authorize()` false or no role in the administration | `{"message":"<text>","exception":"AuthorizationException"}` |
| 404 | Unknown or foreign id | `{"message":"Resource not found","exception":"NotFoundHttpException"}` |
| 400 | `BadRequestHttpException` (e.g. bad `X-Trace-Id`) | `{"message":"...","exception":"HttpException"}` |
| 405 | Wrong method (e.g. PATCH) | same shape as 500 |
| 406 / 415 | Accept / Content-Type problems (§0) | `{"message":"...","exception":"BadHttpHeaderException"}` |
| 500 | Any other exception (incl. the 410 "rule deleted it" case and PUT new-split failures) | `{"message":"Internal Firefly III Exception: <text>","exception":"UndisclosedException"}`. With `APP_DEBUG=true` the body is `{message, exception:<FQCN>, line, file, trace}`. |

Error parser: `message: String`, plus `errors: Map<String, JsonElement>`, where each value is a `JsonArray` of strings **or** a `JsonPrimitive` string. Map each key `transactions.(\d+).(\w+)` to split index and field in the form.

Sources: SRC:app/Exceptions/Handler.php, SRC:app/Api/V1/Controllers/Models/Transaction/StoreController.php, OpenAPI v6.7.8 (`ValidationErrorResponse`, `UnauthenticatedResponse`, `NotFoundResponse`, `BadRequestResponse`, `InternalExceptionResponse`).

Useful English message keys (from SRC:resources/lang/en_US/validation.php):
- `group_title_mandatory`
- `need_id_in_edit`
- `at_least_one_transaction`
- `transaction_types_equal`
- `all_accounts_equal`
- `belongs_user`
- `date_or_time`
- `more_than_zero`
- `reconciled_forbidden_field`
- `require_foreign_currency`
- `require_currency_info`
- `require_currency_amount`
- `withdrawal_source_bad_data`
- `withdrawal_dest_bad_data`
- `deposit_dest_bad_data`
- `transfer_*_bad_data` / `transfer_*_need_data`
- `transaction_type_changed`

## 8. Example payloads

Withdrawal; the expense account is auto-created if unknown:
```json
{"error_if_duplicate_hash":true,"apply_rules":true,"fire_webhooks":true,
 "transactions":[{"type":"withdrawal","date":"2026-12-10T14:35:00+01:00","amount":"450.00",
  "description":"Nákup","source_id":"12","destination_name":"Rohlik.cz",
  "category_id":"7","budget_id":"3","tags":["mobil"],"notes":"..."}]}
```

Deposit; the revenue account is auto-created if unknown, and an omitted source means "Cash account":
```json
{"transactions":[{"type":"deposit","date":"2026-12-10","amount":"25000","description":"Výplata",
  "source_name":"Zaměstnavatel","destination_id":"12"}]}
```

Transfer; both sides must be existing asset accounts:
```json
{"transactions":[{"type":"transfer","date":"2026-12-10","amount":"5000","description":"Převod",
  "source_id":"12","destination_id":"15"}]}
```

Split withdrawal; `group_title` is required and the source is identical in every split:
```json
{"group_title":"Nákup Albert","transactions":[
 {"type":"withdrawal","date":"2026-12-10","amount":"300","description":"Jídlo","source_id":"12","destination_name":"Albert","budget_id":"3"},
 {"type":"withdrawal","date":"2026-12-10","amount":"150","description":"Drogerie","source_id":"12","destination_name":"Albert","category_name":"Domácnost"}]}
```

PUT on a single-split group (change the amount and clear the category):
```json
{"transactions":[{"amount":"460.00","category_name":""}]}
```

PUT on a 2-split group (edit one split, keep the other):
```json
{"group_title":"Nákup Albert","transactions":[
 {"transaction_journal_id":"1222","amount":"320"},
 {"transaction_journal_id":"1333"}]}
```

## 9. Kotlin implementation notes

```kotlin
val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false; isLenient = true }
// Interceptor: Accept: application/json ; Authorization: Bearer <PAT>
@Serializable data class TxStore(
  @SerialName("error_if_duplicate_hash") val errorIfDuplicateHash: Boolean? = null,
  @SerialName("apply_rules") val applyRules: Boolean? = null,
  @SerialName("fire_webhooks") val fireWebhooks: Boolean? = null,
  @SerialName("group_title") val groupTitle: String? = null,
  val transactions: List<TxSplitWrite>)
@Serializable data class TxSplitWrite(
  @SerialName("transaction_journal_id") val journalId: String? = null, // PUT only
  val type: String? = null,            // "withdrawal" | "deposit" | "transfer"
  val date: String? = null,            // "yyyy-MM-dd" or OffsetDateTime ISO-8601
  val amount: String? = null,          // BigDecimal.toPlainString(), > 0
  val description: String? = null,
  @SerialName("source_id") val sourceId: String? = null,
  @SerialName("source_name") val sourceName: String? = null,
  @SerialName("destination_id") val destinationId: String? = null,
  @SerialName("destination_name") val destinationName: String? = null,
  @SerialName("category_id") val categoryId: String? = null,
  @SerialName("category_name") val categoryName: String? = null,
  @SerialName("budget_id") val budgetId: String? = null,
  @SerialName("bill_id") val billId: String? = null,
  @SerialName("piggy_bank_id") val piggyBankId: Int? = null, // POST only
  val tags: List<String>? = null,
  val notes: String? = null,
  @SerialName("currency_code") val currencyCode: String? = null,
  @SerialName("foreign_amount") val foreignAmount: String? = null,
  @SerialName("foreign_currency_code") val foreignCurrencyCode: String? = null,
  val reconciled: Boolean? = null,
  @SerialName("external_id") val externalId: String? = null,
  val order: Int? = null)
interface FireflyTxApi {
  @POST("api/v1/transactions") suspend fun store(@Body b: TxStore): Response<TransactionSingle>
  @GET("api/v1/transactions/{id}") suspend fun get(@Path("id") groupId: String): Response<TransactionSingle>
  @PUT("api/v1/transactions/{id}") suspend fun update(@Path("id") groupId: String, @Body b: TxStore): Response<TransactionSingle>
  @DELETE("api/v1/transactions/{id}") suspend fun delete(@Path("id") groupId: String): Response<Unit>
}
```

- With `explicitNulls = false`, null means "omitted", which on PUT means "unchanged". To clear a value send `""` (the server turns it into null) or `emptyList()` for tags.
- Response amounts: keep them as `String` and convert to `BigDecimal`. Ids are `String`.
- Non-idempotent POST:
  - Generate the payload once (fixed timestamp, plus optionally a client UUID in `external_id`) and persist it.
  - Retry the exact same JSON with `error_if_duplicate_hash: true`.
  - Treat 422 "Duplicate of transaction #N" as success and GET `/transactions/N`, unless N is older than the first attempt (see §2.5).
  - Treat a POST 500 as "maybe created". It can happen after creation when a rule deleted the transaction.
  - Tested live on v6.7.23 (`LiveServerWriteTest`), how the app does it is in §2.5.


### Gotchas
- Accept: application/json must be sent explicitly (OkHttp/Retrofit add none). Without it, 422 validation errors become 302 redirects and 404/401 errors become HTML or redirects (Handler::render uses expectsJson; the docs confirm this).
- POST /api/v1/transactions returns 200, not 201. DELETE returns 204 with an empty body.
- The path {id} is the transaction GROUP id (data.id), not transaction_journal_id. GET /api/v1/transaction-journals/{journalId} returns the parent group.
- amount must be a positive decimal string with a dot (is_numeric). Comma decimals (cs locale), exponent notation, 0, negative values and values >= 10019092020 give 422. Use BigDecimal.toPlainString().
- Response amounts are strings with raw 12-decimal DB scale (e.g. "123.450000000000"). Format them using currency_decimal_places.
- Ids in responses are strings (transaction_journal_id, source_id, currency_id, budget_id, category_id, bill_id, user, user_group). order and *_decimal_places are ints.
- data.links in responses is an object mixing a "0" key (object {rel, uri}) and a "self" key (string). Model it as JsonObject or ignore it.
- group_title is required (non-empty) whenever the request contains more than one split, on POST and also on PUT, even if the group already has a title. The official docs' PUT example omits it, which contradicts the code.
- PUT with splits: every existing split not referenced by transaction_journal_id is DELETED. An item without an id (or with an id from another group) creates a NEW split. Sending 1 item without an id to a 2-split group replaces both splits.
- PUT single-split shortcut: with exactly 1 item and exactly 1 journal in the group, transaction_journal_id is not needed.
- Wrong transaction_journal_id on PUT gives 422 under the odd key transactions.N.source_name (message need_id_in_edit).
- New splits created via PUT that fail account validation are silently skipped and the response is still 200. A missing amount gives 500. Verify the split count in the response.
- There is no subscription_id/subscription_name INPUT in v6.7.15 (silently ignored). Use bill_id/bill_name. The response has both bill_* and subscription_* with identical values.
- bill_id and budget_id take effect only on withdrawals. The budget is silently removed for deposits and transfers.
- piggy_bank_id/piggy_bank_name work only on POST. PUT drops them silently.
- category_id: 0 and piggy_bank_id: 0 give 422 belongs_user (unlike budget/bill/account ids, where 0 is tolerated). Omit them or send null.
- budget_name is validated by exact name but looked up with case-insensitive LIKE %name% (first match), so it can attach the wrong budget. Prefer budget_id.
- Account and category name matching is exact and case-sensitive on PostgreSQL. A different casing of destination_name auto-creates a new Expense account; of category_name, a new category; of tags, new tags.
- Withdrawal with an unknown destination_name auto-creates an Expense account. Deposit with an unknown source_name auto-creates a Revenue account. No counterpart at all maps to the special 'Cash account'. Asset accounts are never auto-created (transfer and withdrawal sources must exist).
- Transfer Asset to Loan/Debt/Mortgage is invalid (422). Paying a liability is a withdrawal; borrowing is a deposit.
- Transfers between accounts with different currencies require foreign_amount plus foreign_currency_* equal to the destination account's currency, else 422 on transactions.N.foreign_amount.
- On POST a submitted currency_id/currency_code is overridden by the account's currency (source for withdrawal/transfer, destination for deposit). On PUT it is the only thing that changes the currency (JournalUpdateService::updateCurrency returns without it): a split moved to an account in another currency keeps its old one. Send currency_code with such a split and only with it: sent with every split it would change the ones stored in another currency than the first (§4.4).
- Reconciled protection on PUT triggers only if the item contains reconciled with a value that is not exactly false. Do not echo reconciled:true back together with amount, currency or account fields.
- ConvertEmptyStringsToNull is global: any "" becomes null server-side. On PUT, use "" (or [] for tags) to clear category, budget, notes or bill. tags:null leaves tags unchanged. description, date and order cannot be cleared.
- error_if_duplicate_hash defaults to false, so retries create duplicates. The hash covers the whole normalized split including the date and time. The duplicate message 'Duplicate of transaction #N.' is untranslated and parseable.
- apply_rules defaults to TRUE in code (the OpenAPI example shows false). Rules may modify the stored transaction. If a rule deletes it, POST returns 500 (an internal 410 mapped to 500) even though it was created.
- AuthorizationException is mapped to 401 (not 403) with exception 'AuthorizationException'.
- The 422 body has two shapes: the Laravel shape with errors values as arrays of strings, and the Firefly 'Validation exception:' shape where errors = {"field":"Field is invalid"} (a string value). Parse errors as Map<String, JsonElement>.
- Validation messages are likely localized into the user's Firefly language (Czech). Rely on error keys (transactions.N.field), not on message text.
- POST/PUT without a Content-Type header gives 415. A non-UUID X-Trace-Id gives 400.
- Meta date fields (interest_date, book_date, process_date, due_date, payment_date, invoice_date) must be between 1970-01-02 and 2038-01-17. The main date only needs year >= 1970.
- Split validation on POST compares sources/destinations as the string '<id>-<name>'. Use the same representation (all ids or all names) in every split.
- The OpenAPI TransactionTypeProperty enum says 'opening balance', but StoreRequest only accepts 'opening-balance'. Response types are lowercase with a space ('opening balance', 'liability credit').

### Unverified
- Validation messages are translated into the user's language (derived from the order of controller middleware and FormRequest resolution; not observed live).
- Rule and webhook listeners run synchronously, so the POST/PUT response reflects rule modifications.
- JSON type of latitude/longitude and foreign_currency_decimal_places when non-null (always null in the live sample).
- DELETE /api/v1/transaction-journals/{id} on the last split probably leaves an empty transaction group (JournalDestroyService counts journals before deleting).
- Piggy bank event amount semantics (PiggyBankRepository::getExactAmount not traced).
- Atomicity of a multi-split PUT when one split fails midway (no DB transaction seen in GroupUpdateService).
- Exact Laravel 422 summary format ' (and N more errors)' and the empty 204 body are framework behaviour, not inspected in vendor code at this tag.
- The docs.firefly-iii.org specials page example (PUT with 2 splits without group_title) contradicts code, which requires group_title. The code behaviour was not confirmed against a live server (no live requests allowed).
- OpenAPI comparison was done against api-docs v6.7.8 (no 6.7.15 yaml exists in the api-docs repo).
- Recommendation to use external_id/internal_reference as a client UUID for idempotent retries is a design suggestion derived from the hash code, not tested.

### Sources
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/api.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Transaction/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Transaction/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/TransactionValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/GroupValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/CurrencyValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/AccountValidator.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/Account/WithdrawalValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/Account/DepositValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/Account/TransferValidation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/bindables.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/TransactionGroup.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/StoreController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/UpdateController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/DestroyController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Http/Middleware/AcceptHeaders.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/bootstrap/app.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/Handler.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/BadHttpHeaderException.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Http/Api/ValidatesUserGroupTrait.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Request/ChecksLogin.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsDateOrTime.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsValidPositiveAmount.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsValidZeroOrMoreAmount.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsBoolean.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/BelongsUser.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsDuplicateTransaction.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/FireflyValidator.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Validation/ValidatesAmountsTrait.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/TransactionGroupFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/TransactionJournalFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/CategoryFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/PiggyBankEventFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/TagFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Services/Internal/Support/JournalServiceTrait.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Services/Internal/Update/GroupUpdateService.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Services/Internal/Update/JournalUpdateService.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Services/Internal/Destroy/TransactionGroupDestroyService.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Services/Internal/Destroy/JournalDestroyService.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/TransactionGroup/TransactionGroupRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Account/AccountRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Budget/BudgetRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Category/CategoryRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/TransactionType/TransactionTypeRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/TransactionGroupTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Enums/AccountTypeEnum.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Enums/TransactionTypeEnum.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/resources/lang/en_US/validation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/changelog.md
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/api/specials.md (source of https://docs.firefly-iii.org/references/firefly-iii/api/specials/, which returned 403 to WebFetch)
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/features/api.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/api/index.md
- Local live samples (shape only): C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/transactions.json, about.json


---

# Firefly III v6.7.15 READ endpoints for dashboard and lists: /about, /about/user, /accounts, /accounts/{id}, /accounts/{id}/transactions, /transactions, /search/transactions, /summary/basic, /currencies, /currencies/primary, and pc_* semantics

# Firefly III v6.7.15: READ endpoints for the Android dashboard and lists

**What this is based on.** The main source is the PHP code at tag `v6.7.15` (`https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/...`). I also used:
- the OpenAPI spec `api-docs/dist/firefly-iii-v6.7.8-v1.yaml`. There is no 6.7.15 file; 6.7.8 is the newest 6.7.x spec.
- docs.firefly-iii.org
- the read-only JSON samples captured from the user's live 6.7.15 server (`scratchpad/api/*.json`).

**How each claim is tagged.** `[code]` = verified in the source at the tag. `[sample]` = confirmed in a live sample. `[spec]` = the OpenAPI spec says so. `[docs]` = docs.firefly-iii.org. **UNVERIFIED** = could not be confirmed.

**Code wins over spec and docs.** Wherever the spec or docs disagree with the code, the spec below follows the code and points out the conflict.

---

## 0. Common conventions (all endpoints below)

### Base URL and headers
- Base URL: `{host}/api/v1`.
- Headers to send:
  - `Authorization: Bearer <PAT or OAuth access token>` [docs how-to/firefly-iii/features/api]
  - `Accept: application/vnd.api+json`. Sending `application/json` also works.
  - Optional: `X-Trace-Id: <uuid>` [spec].

### What the `Accept` header controls
- If `Accept` explicitly excludes both `application/json` and `application/vnd.api+json`, the server returns **406** with `{"message": "...", "exception": "BadHttpHeaderException"}` [code Controller.php, Exceptions/BadHttpHeaderException.php].
- Errors come back as JSON only when the request "expects JSON", i.e. its `Accept` header contains `json`. Without that, a 401 can come back as HTML or a redirect [code Exceptions/Handler.php]. **Always send the `Accept` header.**

### Response Content-Type
- JSON:API endpoints: `application/vnd.api+json`.
- `/about` and `/summary/basic`: `application/json` [code].
- Retrofit with the kotlinx converter ignores the response content type, so both work.

### Error shapes [code Handler.php] [sample]
| Status | Body |
|---|---|
| 404 | `{"message":"Resource not found","exception":"NotFoundHttpException"}` [sample currencies_native.json] |
| 401 | `{"message":"Unauthenticated.","exception":"AuthenticationException"}`. The message text is Laravel's (UNVERIFIED wording). |
| 422 (validation) | Standard Laravel `{"message":"...","errors":{"field":["msg",...]}}`. This is the parent handler; exact text UNVERIFIED. |
| 500 | `{"message":"...","exception":"..."}` |

### JSON:API envelope (via the Fractal `JsonApiSerializer`)

**Single resource:**
```json
{
  "data": {
    "type": "accounts",
    "id": "12",
    "attributes": { ... },
    "links": {
      "0": { "rel": "self", "uri": "/accounts/12" },
      "self": "https://host/api/v1/accounts/12"
    }
  }
}
```
- `id` is always a **JSON string**, even when the transformer emits an int [sample].
- `data.links` is an **object** with keys `"self"` (a string) and `"0"` (an object `{rel, uri}`). It is not an array [sample]. Model it as `JsonObject?` or skip it.

**Collection:**
```json
{
  "data": [ ... ],
  "meta": {
    "pagination": {
      "total": 0,
      "count": 0,
      "per_page": 50,
      "current_page": 1,
      "total_pages": 1
    }
  },
  "links": {
    "self": "...",
    "first": "...",
    "prev": "...",
    "next": "...",
    "last": "..."
  }
}
```
- All `meta.pagination` values are ints [sample].
- In `links`, `prev` and `next` are present only when they apply [sample]. An empty list gives `"data": []` [sample accounts_liab.json].

### Pagination rules
- `page`: 1-based. Values are clamped to `1..65536` [code Controller::getParameters].
- `limit`: per-page size.
  - The default is the user preference `listPageSize` (50 on this server) [code] [sample preferences].
  - Endpoints that use the legacy parameter bag (`/currencies`, up to v6.7.24 also `/transactions`) silently clamp `limit` to `1..65536`.
  - Endpoints that use `PaginationRequest` (`/accounts`, `/accounts/{id}/transactions`, `/search/transactions`) validate `limit` and `page` as `numeric|min:1|max:131337`. A violation gives **422** [code Requests/PaginationRequest.php].
  - Recommended: `limit` ≤ 200.
- **Do not follow `links.next` blindly.** It is built from the server's own scheme and host (it can be an internal `http://` URL behind a proxy) and it **drops filter params** [code `buildParams()`]:
  - `/accounts` links keep `limit`, `start`, `end`, `date` but **drop `type`, `active`, `sort`** [sample: `accounts?limit=50&page=1` for a `type=asset` call].
  - `/search/transactions` links use `?search=<q>`, but the endpoint reads **`query`**, and they drop `limit` [code Search/TransactionController.php] [sample].
- **Correct approach:** rebuild the request yourself with the same params and `page = current_page + 1` while `current_page < total_pages`.

### Dates and amounts
- **Date params:** send `YYYY-MM-DD`. Validated endpoints require dates after `1970-01-02` and before `2038-01-17` [code DateRangeRequest, SameDateRangeRequest, DateRequest].
- **Datetimes in responses:** ISO-8601 with offset, e.g. `2026-12-10T00:00:00+01:00` [sample]. Parse with `OffsetDateTime`.
- **Amounts are decimal strings.** Parse them with `BigDecimal`, never `Double`. The number of decimals varies:
  - Transaction `amount`: 12 decimals, e.g. `"123.450000000000"` [sample].
  - Account `current_balance`: rounded to the currency's decimals, e.g. `"123.45"` [sample].
  - `virtual_balance`: can be `"0"` or `"0.00"` [sample].
  - Summary `monetary_value`: up to 12 decimals or `"0"` [sample].
- The OpenAPI spec types the summary `monetary_value` as a **number**, but the server returns a **string** [spec vs sample]. Use a serializer that accepts either.

---

## 1. `pc_*` fields (primary-currency converted) vs plain fields

`pc_` = "converted to **p**rimary **c**urrency". The plain fields are always in the object's own currency (`currency_*` fields). `primary_currency_*` fields describe the administration's primary currency (CZK here) [docs references/firefly-iii/api].

### When conversion is active
`convertToPrimary = (user preference "convert_to_primary" == true) AND (app config "enable_exchange_rates" == true)` [code Support/Amount.php::convertToPrimary].
- Read the preference with `GET /api/v1/preferences/convert_to_primary` [code routes]. It is `false` on this server [sample preferences.json].
- Read the config with `GET /api/v1/configuration/configuration.enable_exchange_rates` [code Binder/DynamicConfigKey]. Any user may read both.
- Shapes, by the source of v6.7.23 (not seen live): `{"data":{"type":"preferences","id":"9","attributes":{"name":"convert_to_primary","data":true}}}`, 404 when the user has never had it; `{"data":{"title":"configuration.enable_exchange_rates","value":true,"editable":true}}`.
- The app asks both (`PrimaryConversion`, once in 10 minutes) and uses the `pc_*` sums only when both are on. The fields themselves cannot tell: `pc_spent` and `pc_earned` of budgets and categories are filled with the conversion off too, with old amounts and zeros.
- With it on, `/insight/expense/budget`, `/insight/income/no-category` and the rows by tag stay in the original currencies, unlike the totals and the other breakdowns. So the app takes the spending by budget from `pc_spent` of `/budgets` and the income without a category as the total less that of the categories. `/summary/basic` converts the sum of a currency at the rate of the first day; income and expenses are taken from the insight totals, which convert every payment by its own day. What is held against a budget limit is never converted: it is what was spent from the budget in the period of the limit.

### Per object type (as implemented in 6.7.15)
| Object | `pc_*` behavior |
|---|---|
| **Account** (`pc_current_balance`, `pc_opening_balance`, `pc_virtual_balance`, `pc_debt_amount`, `pc_balance_difference`) | Conversion off: **all `pc_*` are `null`**, even when the account currency equals the primary currency [code AccountEnrichment] [sample: CZK accounts with pc_* null]. Conversion on and account currency == primary: `pc_*` equals the plain value. Conversion on and different currency: converted with ExchangeRateConverter at `date` (or now). |
| **Transaction split `pc_amount`** | Split currency == primary currency: **`pc_amount` equals `amount`, whatever the setting** [code TransactionGroupTransformer::transformTransaction] [sample: convert_to_primary=false yet pc_amount == amount]. Otherwise `pc_amount` = stored `transactions.native_amount` of the source leg, made positive. It can be null if never computed (UNVERIFIED in live data). |
| **Transaction split `pc_foreign_amount`, `pc_source_balance_after`, `pc_destination_balance_after`** | **Always `null`**. They are hard-coded in 6.7.15 [code]. |
| **`/summary/basic`** | Has no `pc_*` fields. With conversion on, all per-currency sums collapse into the primary currency's keys (`*-in-CZK`). With it off, there is one key set per currency [code BasicController]. |

**Docs vs code.** The docs say "If the user does NOT enable convert to primary, all `pc_*` attributes will be null." That holds for accounts, but **not** for transaction `pc_amount` in the primary currency.

**UI rule:**
1. Display plain value + `currency_code`.
2. If you need one total across currencies, use `pc_*` when it is non-null.
3. Otherwise group the totals per currency.

---

## 2. `GET /api/v1/about`
- **Params:** none.
- **Response:** plain JSON, **not** JSON:API (no `type`, `id`, `attributes`) [code System/AboutController.php] [sample].
```json
{
  "data": {
    "version": "6.7.15",
    "api_version": "6.7.15",
    "php_version": "8.x.y",
    "os": "Linux",
    "driver": "pgsql"
  }
}
```
- All five fields are strings. `api_version` always equals `version` [code].
- `driver` is `mysql`, `pgsql` or `sqlite`.
- Use it for the minimum-version gate: require ≥ 6.3.0, which introduced `pc_*` and `primary_*` and removed `native_*`/`default_*` [changelog 6.3.0].

## 3. `GET /api/v1/about/user`
- **Response:** `{"data":{"type":"users","id":"1","attributes":{...},"links":{...}}}` [code Transformers/UserTransformer.php] [sample]
- **Attributes:**
  - `created_at`, `updated_at`: string.
  - `email`: string.
  - `blocked`: bool.
  - `blocked_code`: string|null.
  - `role`: string|null. This is the site role name; `"owner"` = admin [sample]. Other values UNVERIFIED.

## 4. Currencies

### `GET /api/v1/currencies/primary`
Returns the primary currency of the user's administration [code TransactionCurrency/ShowController::showPrimary] [sample].
```json
{
  "data": {
    "type": "currencies",
    "id": "31",
    "attributes": {
      "created_at": "...",
      "updated_at": "...",
      "native": true,
      "default": true,
      "primary": true,
      "enabled": true,
      "name": "Czech koruna",
      "code": "CZK",
      "symbol": "Kč",
      "decimal_places": 2
    },
    "links": { ... }
  }
}
```

### What replaced what
- **`/currencies/default`** still exists in 6.7.15 as an **alias** of `showPrimary` [code routes/api.php] [spec] [sample: identical body].
- **`/currencies/native` does not exist.** It is matched by `{currency_code}` and returns **404** [sample].
- The 6.3.0 changelog says: "Renamed all instances of 'default' and 'native' currency to 'primary'" and "Removed any API field called `default_*` or `native_*`". Even so, `CurrencyTransformer` still emits the booleans `native` and `default` as duplicates of `primary` [code]. The spec lists only `primary` and `enabled` [spec CurrencyProperties]. **Read `primary` only.**
- Write counterpart (other topic): `POST /currencies/{code}/primary` [code routes].

### `GET /api/v1/currencies`
- **Params:** `page`, `limit` (legacy bag, clamped).
- **Content:**
  - Returns **every currency in the database**, enabled and disabled, sorted by `code` ASC [code CurrencyRepository::getAll].
  - Per item: `enabled` = enabled for this administration, `primary` = is the primary currency.
  - There is no server-side `enabled` filter, so filter client-side.
  - The list easily exceeds 50 entries, so paginate or use `limit=200`.
- **Item attributes:** same as above.
  - `decimal_places`: int.
  - `native`, `default`, `primary`, `enabled`: bool.

## 5. `GET /api/v1/accounts`

**Validation class:** `Requests/Models/Account/ShowRequest`, which combines PaginationRequest(sort_class=Account), DateRangeRequest, ActiveObjectRequest, DateRequest and AccountTypeApiRequest [code].

### Query params
| Param | Type | Rules / effect |
|---|---|---|
| `type` | string | Must be **exactly one** key of `AccountFilter::$types`; the rule is `in:` [code AccountTypeApiRequest]. **Comma lists are rejected (422)**, although `mapAccountTypes` would split them. **Default `all`** = Default, Cash, Asset, Expense, Revenue, Initial balance, Beneficiary, Import, Reconciliation, Loan, Debt and Mortgage accounts. This includes system accounts and excludes Credit card and Liability credit types. **Always send `type`.** See the full list of accepted values below. |
| `active` | bool | Values `true`/`false`/`1`/`0`/`yes`/`no`/`on`/`off`/`y`/`n` [code Rules/IsBoolean]. Omitted = both. |
| `date` | YYYY-MM-DD | `current_balance` is computed **as of the end of that day**, inclusive. Without it, the balance is "now", so **future-dated transactions are excluded** [code AccountEnrichment::getDate, Steam::accountsBalancesOptimized `journal.date <= date`]. If `start` and `end` are also given, `date` must lie between them, otherwise 422 [code DateRequest]. |
| `start`, `end` | YYYY-MM-DD | `required_with` each other. **`start` must be strictly before `end`** (`before:end`), so the same day gives **422** [code DateRangeRequest] [spec: "Can not be the same as start"]. Their only effect is to fill `balance_difference` / `pc_balance_difference` (balance at end minus balance at start). Otherwise those fields are null. |
| `page`, `limit` | int | Validated 1..131337; out of range gives 422. Default limit = listPageSize. |
| `sort` | string | Comma list; prefix `-` for desc. Allowed values: `id, order, name, iban, account_number, account_number_and_iban, liability_direction, liability_interest, active, role, last_activity, account_type_id, current_balance, pc_current_balance, debt_amount, pc_debt_amount, balance_difference, pc_balance_difference` [code config/firefly.php allowed_sort_parameters]. **Do not use** `opening_balance`, `virtual_balance` or their `pc_` variants: they pass config but `AccountEnrichment::sortData` throws, which should give a 500 (derived from code, not tested). |
| `filter` | | Exists (`IsValidFilterInstruction`). Format UNVERIFIED; do not use. |

**Accepted `type` values** [code AccountFilter]:
- `all`, `normal`, `asset`, `cash`, `expense`, `revenue`, `special`, `hidden`, `liability`, `liabilities`
- Exact enum names: `Default account`, `Cash account`, `Asset account`, `Expense account`, `Revenue account`, `Initial balance account`, `Beneficiary account`, `Import account`, `Reconciliation account`, `Loan`, `Mortgage`, `Debt`, `Credit card`, `Liability credit account`
- Lowercase aliases: `default account`, `cash account`, `asset account`, `expense account`, `revenue account`, `initial balance account`, `reconciliation`, `loan`, `mortgage`, `debt`, `credit card`, `credit-card`, `creditcard`, `cc`

**What the main `type` values map to** [code AccountFilter]:
| `type` | Account types returned |
|---|---|
| `asset` | Default account, Asset account |
| `expense` | Expense account, Beneficiary account |
| `revenue` | Revenue account |
| `cash` | Cash account |
| `liability` / `liabilities` | Debt, Loan, Mortgage, Credit card (identical lists) |
| `normal` | Asset, Expense, Revenue, Loan, Debt, Mortgage |
| `special` | Cash, Initial balance, Import, Reconciliation |
| `hidden` | Initial balance, Import, Reconciliation |

The spec's `AccountTypeFilter` enum omits `normal`, `Credit card` and the lowercase aliases [spec].

**Default ordering** (no `sort`): if the types include Asset, Loan, Debt or Mortgage, `order` ASC first; then `active` DESC, `name` ASC, `account_type_id` ASC, `id` ASC [code AccountRepository::getAccountsByType].

### Account object (`data[].attributes`) [code Transformers/AccountTransformer.php + AccountEnrichment] [sample]
| Field | JSON type | Notes |
|---|---|---|
| `created_at`, `updated_at` | string | ISO-8601 |
| `active` | bool | |
| `order` | int\|null | **null unless the type is asset or liabilities** |
| `name` | string | |
| `type` | string | Short lowercase type: `asset`, `expense` (also Beneficiary), `revenue`, `cash`, `liabilities` (Loan, Debt, Mortgage, Credit card), `initial-balance`, `reconciliation`, `import` [code config firefly.shortNamesByFullName]. Liability-credit accounts get `""` (edge case). |
| `account_role` | string\|null | Asset only: `defaultAsset`, `sharedAsset`, `savingAsset`, `ccAsset`, `cashWalletAsset` |
| `object_group_id` | string\|null | |
| `object_group_order` | int\|null | |
| `object_group_title` | string\|null | |
| `object_has_currency_setting` | bool | If false, `currency_*` falls back to the primary currency [sample: expense account] |
| `currency_id` | string | |
| `currency_name`, `currency_code`, `currency_symbol` | string | |
| `currency_decimal_places` | int | |
| `primary_currency_id` | string | |
| `primary_currency_name`, `primary_currency_code`, `primary_currency_symbol` | string | |
| `primary_currency_decimal_places` | int | |
| `current_balance` | string | In the account currency, rounded to its decimals. Includes `virtual_balance` [code Steam]. With conversion to the primary currency on it leaves it out for an account in another currency, and `pc_current_balance` is that number converted [code v6.7.23, Steam::accountsBalancesOptimized]. Expense accounts are positive (total spent there) [sample]; revenue accounts are expected to be negative (UNVERIFIED in sample). |
| `pc_current_balance` | string\|null | See §1 |
| `opening_balance` | string\|null | null if the account has no opening-balance transaction |
| `pc_opening_balance` | string\|null | |
| `virtual_balance` | string | `"0"` or `"0.00"` |
| `pc_virtual_balance` | string\|null | |
| `debt_amount` | string\|null | Liabilities (meta `current_debt`) |
| `pc_debt_amount` | string\|null | |
| `balance_difference` | string\|null | Only when `start` and `end` are given |
| `pc_balance_difference` | string\|null | |
| `current_balance_date` | string | Echo of `date` (end of day) or of "now" |
| `notes` | string\|null | |
| `monthly_payment_date` | string\|null | ISO; ccAsset only (can be null even for ccAsset [sample]) |
| `credit_card_type` | string\|null | `monthlyFull`; ccAsset only |
| `account_number`, `iban`, `bic` | string\|null | |
| `opening_balance_date` | string\|null | ISO; only for type asset/liabilities |
| `liability_type` | string\|null | `loan`, `debt`, `mortgage`, `creditcard` |
| `liability_direction` | string\|null | `credit`, `debit` |
| `interest` | string\|null | Liabilities |
| `interest_period` | string\|null | `daily`, `weekly`, `monthly`, `quarterly`, `half-year`, `yearly` |
| `include_net_worth` | bool | **`false` also when the account has no value at all**, as those made by the first-run wizard (`CreateStuff`). Such an account counts: the net worth of `/summary/basic` and the web form take a missing value for yes. Only `GET /data/export/accounts` tells them apart: `in_net_worth` is empty for a missing value and `0` for an account left out (`data/repository/NetWorthFlags`). The export goes through every account of every type and can take many seconds, so the app reads it in the background: the first lists wait 1.5 s for it, and the screens load again when a late answer changes them. |
| `is_payment_processor` | bool | Since v6.7.16 (meta `is_payment_processor`, meant for expense/revenue accounts); `false` when unset |
| `longitude`, `latitude` | number\|null | |
| `zoom_level` | int\|null | |
| `last_activity` | string\|null | Date of the latest transaction |

**Spec vs code on nullability.** The spec marks `opening_balance`, `pc_opening_balance`, `pc_virtual_balance` and `balance_difference` as non-nullable, but the code returns null for them. Make **every `pc_*` and every balance field except `current_balance` and `virtual_balance` nullable**.

## 6. `GET /api/v1/accounts/{id}`
- **Path:** `id`, numeric string.
- **Params:** `date`, `start`, `end`, with the same rules and effects as in §5 [code ShowController::show] [spec].
- **Response:** single-resource envelope with the same account attributes.
- An account owned by another user, or a missing one, gives 404.

## 7. `GET /api/v1/accounts/{id}/transactions`

**Validation class:** `Requests/Generic/PaginationDateRangeRequest`, which combines DateRangeRequest, `ObjectTypeApiRequest(object_type=Transaction)` and `PaginationRequest(sort_class=Transaction)` [code].

| Param | Rules / effect |
|---|---|
| `start`, `end` | YYYY-MM-DD. `required_with` each other. **`start` must be strictly before `end`, so the same day gives 422** [code DateRangeRequest]. Inclusive whole days: `>= start 00:00:00`, `<= end 23:59:59` [code TimeCollection::setStart/setEnd]. |
| **`types`** (plural) | **In 6.7.15 this endpoint reads `types`, NOT `type`** [code ObjectTypeApiRequest: `convertString('types','all')`]. A comma list is allowed. Each element must be a key of `TransactionFilter::$transactionTypes`, otherwise 422 [code Rules/TransactionType/IsValidTransactionTypeList]. **When `types` is absent the default is `all`**, which includes `Opening balance` and `Reconciliation`. |
| `type` | **Ignored in 6.7.15**, although the spec documents `type` [spec]. History: issue #11822 / PR #11825 fixed this in 6.5.x; the 6.7.15 request class reads `types` again. **Recommendation:** send both `types=X&type=X`. |
| `page`, `limit` | Validated 1..131337. |

- **Response:** the same TransactionGroup collection as §8.
- Groups are expected to contain only the splits that touch this account (the collector filters journals). **UNVERIFIED.** For a full group, call `GET /transactions/{groupId}`.

## 8. `GET /api/v1/transactions`
Up to v6.7.24 this endpoint uses the legacy parameter bag and does **no validation** [code Transaction/ShowController::index]. **Since v6.7.25 it validates** (`Transaction\ShowRequest`); the differences are in the table.

| Param | Effect |
|---|---|
| `type` | Comma list allowed; case-sensitive keys. **Default `default`** = withdrawal + deposit + transfer. An **unknown value silently becomes `all`** (adds opening balance and reconciliation) [code TransactionFilter::mapTransactionTypes]. **Since v6.7.25 a missing `type` lists NOTHING and an unknown value gives 422: always send `type`** [code TransactionTypeApiRequest]. See the full list of keys below. |
| `start`, `end` | Parsed leniently with `Carbon::parse`. **An invalid date is silently ignored, giving no filter.** Either one may be given alone. Inclusive whole days. A reversed range is swapped [code TimeCollection::setRange]. **Since v6.7.25 as in §7:** only together, `start` strictly before `end`, otherwise 422 [code DateRangeRequest]. |
| `page`, `limit` | Clamped to 1..65536, since v6.7.25 validated 1..131337. Default limit = listPageSize. |
| `sort` | Since v6.7.25: `id` or `date`, `-` prefix = desc. |

**`type` keys** [code TransactionFilter]:
| Key | Transaction types |
|---|---|
| `all` | Withdrawal, Deposit, Transfer, Opening balance, Reconciliation |
| `default` | Withdrawal, Deposit, Transfer |
| `withdrawal` / `withdrawals` / `expense` / `expenses` / `Withdrawal` | Withdrawal |
| `deposit` / `deposits` / `income` / `Deposit` | Deposit |
| `transfer` / `transfers` / `Transfer` | Transfer |
| `opening_balance` / `Opening balance` | Opening balance |
| `reconciliation` / `reconciliations` / `Reconciliation` | Reconciliation |
| `special` / `specials` | Opening balance + Reconciliation |

**Ordering:** journal `date` DESC, `order` ASC, `id` DESC, `description` DESC, amount DESC [code GroupCollector].

### Pagination caveat [code GroupCollector::getGroups; not observed live]
`total` and the page slice are computed over **journal rows (splits)**, before the rows are grouped. As a result, with split transactions:
- `meta.pagination.total` counts splits, not groups.
- A page can contain fewer than `limit` groups.
- One group can straddle two pages, appearing on both with partial splits.

**What the client must do:**
- Deduplicate by `data[].id`.
- Fetch `GET /api/v1/transactions/{id}` for the full group.

Related reads:
- `GET /api/v1/transactions/{groupId}`: single group [code routes].
- `GET /api/v1/transaction-journals/{journalId}`: returns the parent group.

### TransactionGroup item (`data[]`) [code Transformers/TransactionGroupTransformer.php + TransactionGroupEnrichment] [sample]
- `type`: `"transactions"`.
- `id`: string = **group id**.
- `attributes`:
  - `created_at`, `updated_at`: string.
  - `user`: string.
  - `user_group`: string.
  - `group_title`: string|null. Null for single-split groups; set for split groups.
  - `transactions`: array of splits (the journals).

**Split fields** (`attributes.transactions[]`):
| Field | JSON type | Notes |
|---|---|---|
| `user` | string | |
| `transaction_journal_id` | string | Split/journal id, needed for updates |
| `type` | string | Lowercase: `withdrawal`, `deposit`, `transfer`, `opening balance` (**with a space**), `reconciliation`, `liability credit` [code + TransactionTypeEnum]. The spec enum lacks `liability credit`. |
| `date` | string | ISO-8601 with offset |
| `order` | int | |
| `object_has_currency_setting` | bool | Always true |
| `currency_id` | string | |
| `currency_code`, `currency_name`, `currency_symbol` | string | |
| `currency_decimal_places` | int | |
| `foreign_currency_id` | string\|null | |
| `foreign_currency_code`, `foreign_currency_name`, `foreign_currency_symbol` | string\|null | |
| `foreign_currency_decimal_places` | int\|null | |
| `primary_currency_id` | string | |
| `primary_currency_code`, `primary_currency_name`, `primary_currency_symbol` | string | |
| `primary_currency_decimal_places` | int | |
| `amount` | string | **Always positive**, 12 decimals. The direction comes from `type` and source/destination. |
| `pc_amount` | string\|null | See §1 |
| `foreign_amount` | string\|null | Positive; null when 0 or empty |
| `pc_foreign_amount` | null | Always null in 6.7.15 |
| `source_balance_after`, `destination_balance_after` | string\|null | Running balance of that account after this transaction. Can be null [sample: reconciliation]. |
| `pc_source_balance_after`, `pc_destination_balance_after` | null | Always null |
| `source_balance_dirty`, `destination_balance_dirty` | bool | If true, the running balance is stale; don't display it |
| `description` | string | |
| `source_id`, `destination_id` | string | |
| `source_name`, `destination_name` | string | |
| `source_iban`, `destination_iban` | string\|null | |
| `source_type`, `destination_type` | string | **Full** type names: `Asset account`, `Expense account`, `Revenue account`, `Cash account`, `Initial balance account`, `Reconciliation account`, `Loan`, `Debt`, `Mortgage`, … [sample] |
| `budget_id`, `category_id` | string\|null | |
| `budget_name`, `category_name` | string\|null | |
| `bill_id` / `subscription_id` | string\|null | Identical values (legacy and new name) |
| `bill_name` / `subscription_name` | string\|null | Identical values |
| `reconciled` | bool | |
| `notes` | string\|null | |
| `tags` | array of string | Tag names; `[]` when none |
| `internal_reference`, `external_id`, `original_source`, `recurrence_id`, `external_url`, `import_hash_v2` | string\|null | |
| `recurrence_total`, `recurrence_count` | int\|null | |
| `sepa_cc`, `sepa_ct_op`, `sepa_ct_id`, `sepa_db`, `sepa_country`, `sepa_ep`, `sepa_ci`, `sepa_batch_id` | string\|null | |
| `interest_date`, `book_date`, `process_date`, `due_date`, `payment_date`, `invoice_date` | string\|null | ISO |
| `longitude`, `latitude` | number\|null | |
| `zoom_level` | int\|null | |
| `has_attachments` | bool | |

**List display:**
- Title = `group_title ?: transactions[0].description`.
- Amount = sum of the splits' `amount` per `currency_code`.
- Sign/colour by type: withdrawal = −, deposit = +, transfer = neutral.
- On an account screen, compare `source_id` / `destination_id` with the account id.

## 9. `GET /api/v1/search/transactions`

**Validation class:** `TransactionSearchRequest`, which combines `PaginationRequest(sort_class=TransactionJournal)` and `SearchQueryRequest` [code].

### Params
| Param | Rules / effect |
|---|---|
| **`query`** | The search string. Rule: `min:0|max:500`, not required in code (the spec says required). **An empty or missing query returns an empty page** (`total` 0, `per_page` 5) [code OperatorQuerySearch::searchTransactions]. An unparsable query throws a FireflyException, which gives 500 [code]. |
| `page`, `limit` | Validated 1..131337. Default limit = listPageSize. |

- **Response:** the same TransactionGroup collection as §8.
- It is **not type-filtered**: results include reconciliations and opening balances unless the query contains a `type:` operator [sample: a reconciliation in the results].
- Pagination links use `?search=` and are unusable (§0).

### Query syntax [docs references/firefly-iii/search] [code config/search.php]
**Basics:**
- Plain words search the description.
- Use `"quoted phrase"` for spaces.
- Operators look like `op:value` or `op:"value with spaces"`.
- Prefix `-` to negate.
- **All terms are ANDed; there is no OR** [docs].

**Common operators** (aliases in parentheses):
| Group | Operators |
|---|---|
| Type | `transaction_type` (`type`): `withdrawal`, `deposit`, `transfer` |
| Amount | `amount_is` (`amount`, `amount_exactly`), `amount_more` (`more`), `amount_less` (`less`), `foreign_amount*`, `currency_is:CZK`, `foreign_currency_is` |
| Date | `date_on` (`on`), `date_before` (`before`), `date_after` (`after`) |
| Account | `account_id`, `source_account_id`, `destination_account_id`, `account_is`, `account_contains`, `source_account_is`, `destination_account_is`, `account_nr_*`, `account_is_cash:true` |
| Category, budget, tag, subscription | `category_is` / `_contains`, `budget_is`, `tag_is` (`tag`), `subscription_is` (alias of `bill_is`), `has_any_category:true`, `has_no_category:true`, `has_any_budget`, `has_any_tag`, `has_attachments`, `has_no_attachments` (reliable since v6.7.23) |
| Text | `description_contains`, `description_is`, `notes_contain`, `external_id_is`, `internal_reference_is`, `id` (transaction groups) and `journal_id` (splits), both also as a list `id:12,15` [code OperatorQuerySearch v6.7.23] |

**Date semantics:**
- `date_before` / `date_after` are **inclusive** (`<= D 23:59:59`, `>= D 00:00:00`) [code TimeCollection::setBefore/setAfter].
- Values can be `YYYY-MM-DD`, keywords like `today` or `start of this month`, or relative values like `"-1y -6m"` [docs].

**Example:** `query=type:withdrawal category_is:"Groceries" date_after:2026-12-01 date_before:2026-12-31` (URL-encode it).

### Related: `GET /api/v1/search/transactions/count`
- **Params:** `external_identifier`, `internal_reference`, `notes`, `description`, `include_deleted`.
- **Response:** `{"count": int}` [code] [spec].
- Useful for duplicate checks before writing.

## 10. `GET /api/v1/summary/basic`

**Validation class:** `BasicRequest`, which combines `SameDateRangeRequest(required)` and `CurrencyCodeRequest` [code].

### Params
| Param | Rules / effect |
|---|---|
| `start`, `end` | **Required**, YYYY-MM-DD. **`start <= end`** (same day allowed: `before_or_equal`). Range 1970-01-02..2038-01-17. |
| **`code`** | Optional currency filter. The **code reads `code`** (rule `exists:transaction_currencies,code`; an unknown code gives 422). **The spec documents `currency_code`, which the 6.7.15 code ignores.** Recommendation: send no filter and filter client-side by `currency_code` or the key suffix. |

### Response
- A plain JSON **object keyed by dynamic key names**. It is not JSON:API (no `data` wrapper) [code] [sample].
- **If the filter leaves nothing, PHP serializes the empty array as `[]`, not `{}`.** In practice this only happens with `code` set to a currency that has no entries, but the parser must accept both.

**Keys:** `X` is a currency code, e.g. `CZK`.
| Key | Meaning [code BasicController] | Sign (observed / derived) |
|---|---|---|
| `balance-in-X` | **Cash flow in [start, end]**: earned + spent. It is **not** an account balance. `sub_title` = "spent + earned", formatted. | Signed |
| `spent-in-X` | Sum of withdrawals in the range | ≤ 0 (negative) [sample] |
| `earned-in-X` | Sum of deposits in the range | ≥ 0 |
| `bills-paid-in-X` | Subscriptions paid in the range | Positive [sample] |
| `bills-unpaid-in-X` | Subscriptions still expected in the range | Negative [sample] |
| `left-to-spend-in-X` | Budget limits minus budgeted spending. The limits are those overlapping the **user's view-range period that contains `start`** (preference `viewRange`, e.g. `1M` = calendar month of `start`; not exactly start..end). Since v6.7.16 each limit's spending is taken for the limit's own period and budget, so only budgets with a limit count. Since v6.7.18 a limit in a non-primary currency subtracts its spending again when conversion is off. `sub_title` = per-day amount left, counted from today to `end`. **The app does not show it** (with a yearly view range it is of the whole year), it counts it from the budgets (`leftToSpend` in `ui/budgets`). | Positive, or negative when overspent |
| `net-worth-in-X` | Balance **at `end`** of active Asset/Default/Loan/Mortgage/Debt accounts with `include_net_worth` true or unset | Signed |

**Which keys are present:**
- Present at least for the primary currency (zero-valued fallbacks): `balance`, `spent`, `earned`, `bills-paid`, `bills-unpaid`, `net-worth`.
- **`left-to-spend-in-X` may be missing.** It appears only when budget limits or expenses exist.
- If no budget limits exist, `left-to-spend-in-X` falls back to "spent in [start, end]" with `no_available_budgets: true` and a translated title "Spent".
- With multiple currencies (conversion off) you get one key set per currency. With conversion on, everything collapses to the primary currency.
- `net-worth` entries with a zero balance are omitted.

**Entry fields:**
| Field | JSON type | Notes |
|---|---|---|
| `key` | string | Same as the map key |
| `title` | string | **Translated** into the user's language (Czech here); display only |
| `monetary_value` | **string in practice** | e.g. `"-1234.500000000000"` or `"0"`. The spec says number, so accept both. |
| `currency_id` | string | |
| `currency_code`, `currency_symbol` | string | |
| `currency_decimal_places` | int | |
| `value_parsed` | string | Locale-formatted with NBSP (` `); **don't parse it** |
| `sub_title` | string | Formatted; can be `""` |
| `no_available_budgets` | bool | **Only on `left-to-spend-*`** |

**Example** (illustrative numbers):
```json
{
  "balance-in-CZK": {
    "key": "balance-in-CZK",
    "title": "…",
    "monetary_value": "-1000.000000000000",
    "currency_id": "31",
    "currency_code": "CZK",
    "currency_symbol": "Kč",
    "currency_decimal_places": 2,
    "value_parsed": "-1 000,00 Kč",
    "sub_title": "-1 000,00 Kč + 0,00 Kč"
  },
  "left-to-spend-in-CZK": {
    "key": "left-to-spend-in-CZK",
    "title": "…",
    "no_available_budgets": false,
    "monetary_value": "5000.000000000000",
    "currency_id": "31",
    "currency_code": "CZK",
    "currency_symbol": "Kč",
    "currency_decimal_places": 2,
    "value_parsed": "…",
    "sub_title": "…"
  }
}
```

---

## 11. Kotlin / kotlinx.serialization recommendations

### `Json` configuration
`Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }`
- Ignore `links` objects, or type them as `JsonObject?`.
- All ids are `String`.
- All amounts are `String` and are converted to `BigDecimal` in the mapper.

### Flexible decimal serializer
Write a `FlexibleDecimalSerializer` (`KSerializer<String>`) that decodes a `JsonPrimitive` whether it is a string or a number (`(decoder as JsonDecoder).decodeJsonElement().jsonPrimitive.content`). Use it for `monetary_value`, and defensively for every amount or balance field.

### Summary response
Declare the Retrofit return type as `JsonElement`:
```kotlin
val map = if (el is JsonObject) el.mapValues { json.decodeFromJsonElement<SummaryEntry>(it.value) } else emptyMap()
```
Then pick entries with `key.startsWith("net-worth-in-")` etc. and match the currency via `currency_code`.

### Models
- `PagedResponse<T>(val data: List<Resource<T>>, val meta: Meta)`, where `Meta(val pagination: Pagination)`.
- `Resource<T>(val type: String, val id: String, val attributes: T)`.
- `SingleResponse<T>(val data: Resource<T>)`.
- `About(val data: AboutData)` is not wrapped in `Resource`.
- Make every field nullable that is marked `|null` above, and make all `pc_*` fields nullable.

### Pagination helper
Loop `page = 1..` with the **same query map** until `meta.pagination.current_page >= total_pages`. Deduplicate transaction groups by id.

## 12. Suggested dashboard call plan (read-only)
1. **Version gate:** `GET /about`. Require `version` ≥ 6.3.0.
2. **Primary currency:** `GET /currencies/primary`. On 404 (very old servers), fall back to `/currencies/default`.
3. **Asset balances:** `GET /accounts?type=asset&active=true&limit=200`.
   - Group by `account_role`.
   - Charts: `current_balance` per account (BigDecimal).
   - Per-month change: `start`/`end` (start < end) gives `balance_difference`.
4. **Liabilities:** `GET /accounts?type=liabilities&active=true`.
5. **KPI tiles:** `GET /summary/basic?start=YYYY-MM-01&end=YYYY-MM-<last>`. Show net worth, spent, earned, left-to-spend and bills unpaid for the primary currency.
6. **Recent activity:** `GET /transactions?type=default&limit=20&page=1`. Optionally add `start`/`end`.
7. **Account detail:** `GET /accounts/{id}` and `GET /accounts/{id}/transactions?types=default&type=default&start=…&end=…&limit=50`.
8. **Search screen:** `GET /search/transactions?query=<urlencoded>&limit=50&page=n`.


### Gotchas
- GET /accounts/{id}/transactions reads the query param `types` (plural) in v6.7.15 (ObjectTypeApiRequest). `type` is ignored even though the OpenAPI spec documents `type`. Without `types` the default is `all`, which includes Opening balance and Reconciliation. Send both `types=X&type=X`.
- GET /summary/basic filters by query param `code`, not `currency_code` as the spec says. `currency_code` is ignored, and an unknown `code` gives 422. Filter client-side instead.
- GET /search/transactions takes the search string in `query`. The returned `links.self` and `links.next` use `?search=...` and drop `limit`. Following them sends an empty query, which returns an empty page (per_page 5). Build page URLs yourself.
- Pagination links on /accounts drop `type`, `active` and `sort`, because buildParams only re-emits the legacy bag (limit, start, end, date). Links also use the server's own scheme and host. Never follow links.next; re-issue the request with page+1.
- Summary `monetary_value` is a JSON string (e.g. "-4822.000000000000" or "0"), but the OpenAPI spec says number. Use a string-or-number serializer and BigDecimal.
- /summary/basic returns a top-level JSON object keyed by dynamic names (`balance-in-CZK`, ...), not JSON:API. If the filter leaves nothing, PHP emits `[]` instead of `{}`, so decode as JsonElement first.
- `balance-in-X` in the summary is the cash flow (earned + spent) over the range, not an account balance. Net worth is `net-worth-in-X`, computed at `end`.
- `left-to-spend-in-X` can be missing. It is computed for the user's viewRange period that contains `start`, not strictly start..end (since v6.7.16: limit amount + spending in each limit's own period). If no budget limits exist it carries `no_available_budgets: true` and holds plain 'spent'. `no_available_budgets` exists only on this key.
- Summary sign conventions: spent is negative, earned positive, bills-paid positive (observed), bills-unpaid negative (observed). `title`, `value_parsed` and `sub_title` are translated or locale-formatted with NBSP; never parse them.
- /accounts and /accounts/{id}/transactions use DateRangeRequest, which requires start strictly before end (same day gives 422) and requires start and end together. /summary/basic allows start == end. /transactions does not validate dates up to v6.7.24 (invalid dates are silently ignored, so no filter is applied); since v6.7.25 it uses DateRangeRequest too.
- /accounts without `type` defaults to `all`, which includes system accounts (Initial balance, Reconciliation, Import, Cash, Beneficiary) and excludes Credit card. Always pass `type=asset` or `type=liabilities`. Comma-separated account types are rejected by the `in:` rule.
- /transactions without `type` uses `default` (withdrawal + deposit + transfer) up to v6.7.24 and lists NOTHING since v6.7.25, so always send `type`. An unknown `type` value silently falls back to `all`, which includes opening balance and reconciliation; since v6.7.25 it gives 422.
- Account `current_balance` is computed at now() by default, which excludes future-dated transactions. Pass `date=YYYY-MM-DD` to get the balance at the end of that day. The balance includes virtual_balance.
- Account `pc_*` fields are null whenever the user preference convert_to_primary is off (as on this server), even for CZK accounts. Transaction `pc_amount` is non-null and equal to `amount` for primary-currency splits regardless of that setting. pc_foreign_amount, pc_source_balance_after and pc_destination_balance_after are always null in 6.7.15.
- The OpenAPI spec marks opening_balance, pc_opening_balance, pc_virtual_balance and balance_difference as non-nullable, but they are null in practice (no opening-balance transaction, or no start/end). Make them nullable.
- Account `order` is null for non-asset and non-liability accounts. account_role, credit_card_type and monthly_payment_date are only set for asset (ccAsset) accounts. `type` in the response is the short lowercase form (asset/expense/revenue/cash/liabilities/initial-balance/reconciliation/import), while split `source_type` and `destination_type` use the full names ('Asset account', 'Expense account', 'Cash account', 'Reconciliation account', ...).
- Split `type` values are lowercase and include 'opening balance' (with a space) and possibly 'liability credit'. Split `amount` is always positive with 12 decimals; the direction comes from type and source/destination.
- Transaction list pagination counts and slices journal rows (splits) before grouping. meta.pagination.total counts splits, a page can have fewer than `limit` groups, and a split group can straddle two pages. Deduplicate by group id and use GET /transactions/{id} for the full group.
- *_balance_after can be null, and *_balance_dirty=true means the running balance is stale. Don't show balance_after in those cases.
- `data[].links` (and `data.links` on single resources) is a JSON object with keys "self" (string) and "0" ({rel, uri}), not an array. Use ignoreUnknownKeys or JsonObject.
- /about is not JSON:API: `{data:{version, api_version, php_version, os, driver}}` with no type, id or attributes.
- /currencies/native returns 404 in 6.7.15. /currencies/default still works as an alias of /currencies/primary. The currency object still contains legacy booleans `native` and `default`, which duplicate `primary`; use `primary`. GET /currencies returns ALL currencies (including disabled ones, sorted by code) with an `enabled` flag; there is no server-side filter.
- Send an `Accept` header containing json on every request. Without it, error responses may be HTML or redirects instead of JSON. An Accept header that excludes json gives 406 BadHttpHeaderException.
- `limit` and `page` on PaginationRequest endpoints (/accounts, /accounts/{id}/transactions, /search/transactions) are validated 1..131337, and out-of-range values give 422. The legacy endpoints (/currencies, up to v6.7.24 also /transactions) silently clamp to 1..65536. The default page size is the user preference listPageSize (50 here).
- Account sort by opening_balance, virtual_balance or their pc_ variants is allowed by config, but AccountEnrichment::sortData throws for them, which is expected to give a 500. Only sort by order, name, current_balance or last_activity.
- Search results are not type-filtered: reconciliations and opening balances appear unless the query has `type:`. Search terms are ANDed only (no OR). date_before and date_after are inclusive. An empty query returns an empty result.

### Unverified
- Behavior of `types` vs `type` on /accounts/{id}/transactions is derived from v6.7.15 source only. It was not tested live, because no requests to the live server were allowed and the provided samples do not include this endpoint.
- That `code` (not `currency_code`) filters /summary/basic, and that an empty filter result is serialized as `[]`, is derived from source only. No sample with a currency filter exists.
- That following search `links.next` (which uses `search=`) returns an empty page is derived from source only. The sample shows the `search=` links, but the follow-up request was not made.
- Split-straddling pagination on /transactions (total counts journals, a group can span pages) is derived from GroupCollector::getGroups. Not observed live: the samples contain only single-split groups.
- Whether /accounts/{id}/transactions groups contain only the splits touching that account. Inferred from the collector filtering journals; not verified.
- The 500 on account sort by opening_balance or virtual_balance is inferred from AccountEnrichment::sortData throwing. Not tested.
- Exact 422 and 401 body texts (Laravel defaults) were not verified. The 404 body is verified from a sample.
- pc_amount for non-primary-currency splits (taken from transactions.native_amount) can be null or populated depending on whether native amounts were computed. Not observed: the sample data is CZK only.
- Revenue-account current_balance sign (expected negative) and liability current_balance and debt_amount signs: no revenue or liability samples were available (the liabilities list is empty).
- Response shapes of GET /api/v1/preferences/convert_to_primary and GET /api/v1/configuration/configuration.enable_exchange_rates (single-item endpoints) were not inspected.
- User `role` values other than 'owner' (e.g. 'demo') were not verified in source.
- OpenAPI comparison was made against firefly-iii-v6.7.8-v1.yaml, the newest 6.7.x spec in api-docs/dist. No 6.7.15 spec file exists.
- The `filter` query param format for /accounts (IsValidFilterInstruction) was not checked.
- Source file app/Transformers/AccountTransformer.php (v6.7.15) contains a code comment addressed to LLMs claiming asset and liability accounts 'are incapable of having an opening balance'. It was treated as data, not as an instruction. The actual code returns opening_balance_date for asset and liabilities accounts, and the live sample shows 7 of 9 asset accounts with an opening_balance_date, so the spec follows the code and the sample.

### Sources
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/api.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/System/AboutController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/UserTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Account/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Account/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Account/ShowRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Account/AccountTypeApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/AggregateFormRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/PaginationRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/DateRangeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/SameDateRangeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/DateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/PaginationDateRangeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/ActiveObjectRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/TransactionType/IsValidTransactionTypeList.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsBoolean.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Http/Api/AccountFilter.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Http/Api/TransactionFilter.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/AccountEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/TransactionGroupEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/AccountTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/TransactionGroupTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/CurrencyTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Search/TransactionController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Search/TransactionSearchRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Search/SearchQueryRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Search/OperatorQuerySearch.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/search.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Summary/BasicController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Summary/BasicRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/TransactionCurrency/CurrencyCodeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/TransactionCurrency/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Currency/CurrencyRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/TransactionCurrency.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Amount.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Steam.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Helpers/Collector/GroupCollector.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Helpers/Collector/Extensions/TimeCollection.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Account/AccountRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/User/UserRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Enums/AccountTypeEnum.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Enums/TransactionTypeEnum.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/Handler.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/BadHttpHeaderException.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Binder/DynamicConfigKey.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/cer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/changelog.md
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://docs.firefly-iii.org/references/firefly-iii/api/ (source: https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/api/index.md)
- https://docs.firefly-iii.org/references/firefly-iii/search/ (source: https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/search.md)
- https://docs.firefly-iii.org/how-to/firefly-iii/features/api/ (source: https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/features/api.md)
- https://github.com/firefly-iii/firefly-iii/issues/11822 (secondary: account transaction type filtering)
- https://github.com/firefly-iii/firefly-iii/pull/11825 (secondary)
- Local live samples (read-only, v6.7.15): C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/{about,about_user,accounts_asset,accounts_expense,accounts_liab,transactions,search_tx,summary_basic,currencies_primary,currencies_default,currencies_native,preferences}.json


---

# Budgets, budget limits, available budgets, categories, piggy banks, subscriptions (bills), tags and autocomplete endpoints in Firefly III v6.7.15

# Firefly III v6.7.15: budgets, categories, piggy banks, subscriptions, tags and autocomplete (Android client spec)

**Ground truth:** source code at tag `v6.7.15`. All `SRC:` paths below are relative to `https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/`.
**Cross-checks:**
- OpenAPI `dist/firefly-iii-v6.7.8-v1.yaml`. This is the newest 6.7.x spec in `github.com/firefly-iii/api-docs`. There is no 6.7.15 file.
- The read-only samples captured from the user's server (`about.json`, which reports `version` and `api_version` 6.7.15 and `driver` pgsql).

Where the spec and the code disagree, **the code wins**. Every such case is listed in section 10.

---
## 0. Common conventions (apply to every endpoint below)

| Item | Rule | Source |
|---|---|---|
| Accept header | Send `Accept: application/json`. Allowed values are `application/json` and `application/vnd.api+json`. Any other value raises `BadHttpHeaderException`. | SRC `app/Api/V1/Controllers/Controller.php` |
| Response content type | JSON:API endpoints return `application/vnd.api+json`. Autocomplete endpoints return plain `application/json` with `Cache-Control: no-store`. | Controller.php, `app/Providers/AppServiceProvider.php` (`Response::macro('api')`) |
| Envelope (model endpoints) | `{ data: [ {type, id, attributes{…}, links{…}, relationships?} ], meta: {pagination:{total,count,per_page,current_page,total_pages}}, links:{self,first,last,next?,prev?}, included?: [...] }`. The single-item form is `{data:{…}}`. | samples |
| `id` | The top-level `data[].id` is always a JSON **string**. Some transformers emit an int `id` internally (Category, Bill, Tag), but the serializer outputs a string. | samples |
| `data[].links` | This is an **object with a numeric key**: `{"0":{"rel":"self","uri":"/budgets/2"},"self":"http://…/api/v1/budgets/2"}`. Don't model it, or model it as a `JsonObject`. | samples, `links` key in every Transformer |
| Pagination params | `page` (≥1) and `limit`. `limit` defaults to the user preference `listPageSize` (50 in the samples). The legacy parser clamps it to 1..65536. `PaginationRequest` allows max 131337. Use `meta.pagination` to page. | Controller.php `getParameters()`, `app/Api/V1/Requests/PaginationRequest.php` |
| Date query params | `start`, `end` and `date` use the format `YYYY-MM-DD` and are parsed in the server timezone. Ranges are **inclusive**. The transaction collector uses `start 00:00:00` through `end 23:59:59`. | SRC `app/Helpers/Collector/Extensions/TimeCollection.php` (`setRange`, `setEnd`) |
| Validated date ranges | Endpoints that use `DateRangeRequest` apply these rules: `start` and `end` are optional, but each one is `required_with` the other. `start` must be **strictly `before:end`**, so `start == end` returns 422. Both must fall between 1970-01-02 and 2038-01-17. For a single day, send `end = start + 1 day`. | SRC `app/Api/V1/Requests/DateRangeRequest.php` |
| Amounts | Always a JSON **string**, for example `"123.45"`. Most are rounded to the currency's decimals. `left_to_save` and `pc_left_to_save` are **not** rounded, because `bcscale(12)` gives values like `"300.000000000000"`. Parse with `BigDecimal`. | SRC `bootstrap/app.php` (`bcscale(12)`), PiggyBankEnrichment |
| `pc_*` fields | These are primary-currency conversions. The docs say they are `null` when "convert to primary" is off, but the code does not follow this everywhere (see section 10). On this server convert-to-primary is OFF: `pc_auto_budget_amount`, `pc_amount_min` and `pc_amount` are null. Categories still return a populated `pc_spent`. **Ignore `pc_*` and use the plain fields**, since all objects are in CZK. | samples, docs `references/firefly-iii/api/index.md` (GitHub firefly-iii/docs) |
| Empty collections | Empty lists are always `[]`. All lists covered here (`spent`, `paid_dates`, `pay_dates`, `accounts`, autocomplete) are JSON arrays (PHP `array_values`). | code |
| Status codes | POST returns **200** (not 201) with the stored object. DELETE returns **204** with an empty body. Validation errors return 422 with `{message, errors:{field:[...]}}`. | SRC `Models/*/StoreController.php`, `DestroyController.php` |

**Sum entry ("spent" item) shape** = `{sum: string (NEGATIVE for spent, positive for earned/transferred), currency_id: NUMBER|STRING, currency_name: string, currency_symbol: string, currency_code: string, currency_decimal_places: int}`.
SRC `app/Support/Report/Summarizer/TransactionSummarizer.php` (`groupByCurrencyId`: `'currency_id' => (int)`).

- `currency_id` is an **int** in budget `spent`, category `spent`/`earned`/`transferred` and available-budget `spent_*` (confirmed by the samples).
- `currency_id` is a **string** in budget-limit `spent`/`pc_spent`. `BudgetLimitEnrichment::stringifyIds()` converts it; see changelog Issue 13116 in v6.7.12.
- Use a lenient serializer that accepts both.

---
## 1. Budgets

### GET /api/v1/budgets
SRC `routes/api.php` (`Budget\ShowController@index`), `app/Api/V1/Controllers/Models/Budget/ShowController.php`

- **Query:** `start`, `end` (YYYY-MM-DD, **not validated**: an unparseable value is silently ignored), `page`, `limit`.
- **Results:** all budgets, **including inactive ones**, ordered by `order` ASC then `name` ASC. SRC `app/Repositories/Budget/BudgetRepository.php::getBudgets`.
- **`spent` and `pc_spent`:** these are `null` unless BOTH `start` and `end` are given. With both, each is an array of sum entries covering **withdrawals only** in [start, end], grouped by currency, with negative sums. SRC `app/Support/JsonApi/Enrichments/BudgetEnrichment.php::collectExpenses`, `app/Repositories/Budget/OperationsRepository.php`.

`type` = `"budgets"`. Attributes (SRC `app/Transformers/BudgetTransformer.php`, matched against the sample):

| field | JSON type |
|---|---|
| created_at, updated_at | string (ATOM, `+01:00` offset) |
| active | bool |
| name | string |
| order | int |
| notes | string\|null |
| auto_budget_type | `"reset"`\|`"rollover"`\|`"adjusted"`\|null |
| auto_budget_period | string\|null (`daily`, `weekly`, `monthly`, `quarterly`, `half_year`, `yearly`; sample: `monthly`) |
| auto_budget_amount | string\|null; its currency is the budget's `currency_*` (null without an auto-budget) |
| pc_auto_budget_amount | string\|null |
| object_group_id | string\|null |
| object_group_order | int\|null |
| object_group_title | string\|null |
| object_has_currency_setting | bool. True **only if an auto-budget exists**, because the currency comes from the auto-budget. |
| currency_id | string\|null |
| currency_code, currency_name, currency_symbol | string\|null |
| currency_decimal_places | int\|null |
| primary_currency_id | string |
| primary_currency_name, primary_currency_code, primary_currency_symbol | string |
| primary_currency_decimal_places | int |
| spent, pc_spent | array<SumEntry(currency_id:int)>\|**null** |

- **GET /api/v1/budgets/{id}?start&end:** same shape, single item.
- **GET /api/v1/budgets/{id}/transactions:** `type` (singular, comma-separated; see below), `start`, `end`, `page`, `limit`. Returns the standard transaction-group list.
  - `type` values (SRC `app/Support/Http/Api/TransactionFilter.php`): `all`, `withdrawal(s)`, `expense(s)`, `deposit(s)`, `income`, `transfer(s)`, `opening_balance`, `reconciliation(s)`, `special(s)`, `default`, plus the enum names `Withdrawal`, `Deposit`, `Transfer`, `Opening balance`, `Reconciliation`.
  - The default is `default`, which means withdrawals, deposits and transfers.
  - An unknown value falls back to `all`, with no error.
  - SRC `app/Api/V1/Controllers/Models/Budget/ListController.php`.
- **GET /api/v1/budgets/transactions-without-budget:** also exists (routes/api.php). Parameters are presumably like the above (UNVERIFIED details).

**POST /api/v1/budgets** body (SRC `app/Api/V1/Requests/Models/Budget/StoreRequest.php`):

| field | rule |
|---|---|
| name | required, ≤255, unique |
| active | bool |
| notes | |
| auto_budget_type | `reset`\|`rollover`\|`adjusted`\|`none` |
| auto_budget_amount | required if the type is reset, rollover or adjusted; positive string |
| auto_budget_period | `daily`\|`weekly`\|`monthly`\|`quarterly`\|`half_year`\|`yearly` (UNDERSCORE) |
| auto_budget_currency_code / auto_budget_currency_id | the currency for the auto-budget. `getAll()` reads these keys, but the validation rules only check `currency_id`/`currency_code` (see section 10). |
| fire_webhooks | bool |

**PUT /api/v1/budgets/{id}:** same fields, all optional. SRC `.../Budget/UpdateRequest.php`.

---
## 2. Budget limits

### GET /api/v1/budget-limits
SRC routes `ShowController@indexAll`, `app/Api/V1/Controllers/Models/BudgetLimit/ShowController.php`, `app/Repositories/Budget/BudgetLimitRepository.php::getAllBudgetLimits`

- **Query:** `start` and `end` (validated by DateRangeRequest, optional; both are needed for range filtering), `page`, `limit`.
- **Filtering:** returns limits of **active budgets only** that **overlap** [start, end]: the limit's end is in the range, OR its start is in the range, OR it spans the whole range. **No ORDER BY**, so sort client-side.
- **`included`:** the response always has an `included[]` array containing the referenced `budgets` objects (`parseIncludes('budget')`). These are enriched with the query's start/end, so their `spent` is an array when both dates are given. Each item has `relationships.budget.data {type:"budgets", id}`.

`type` = `"budget_limits"`. Attributes (SRC `app/Transformers/BudgetLimitTransformer.php`, `app/Support/JsonApi/Enrichments/BudgetLimitEnrichment.php`):

| field | JSON type |
|---|---|
| created_at, updated_at | string |
| start | ATOM string (start of day) |
| end | ATOM string (`23:59:59`) |
| budget_id | **string** |
| object_has_currency_setting | true |
| currency_id | string |
| currency_name, currency_code, currency_symbol | string |
| currency_decimal_places | int |
| primary_currency_* | as for budgets |
| amount | string |
| pc_amount | string\|null |
| period | string\|null. Can be `""`: the sample has `"monthly"` and `""`. |
| spent | array<SumEntry(currency_id: **string**)>, never null |
| pc_spent | array, `[]` when convert is off |
| notes | string\|null |

- **`spent` scope:** `spent` is computed for **the limit's own period** (start_date..end_date), **in the limit's currency only**, from withdrawals with that budget. It does not depend on the query range. Sums are negative, so remaining = `amount + Σspent.sum`.
- **The last day is missing** [code v6.7.23]: the sum ends with the midnight the limit's last day begins with (only one limit of a page gets the end of that day), so what was bought on the 31st, or on the Sunday of a weekly limit, is not in it. `GET /budgets?start=…&end=…` with the dates of the limit has the whole day: `FireflyRepository.budgets(limitSpendingFrom)` takes what was spent against a limit from there.

### GET /api/v1/budgets/{id}/limits
- **Query:** `start`, `end` (unvalidated; overlap filter), `page`, `limit`.
- **Order:** `start_date DESC`.
- **Shape:** same as above, including `included`.

### Write endpoints
- **POST /api/v1/budgets/{id}/limits** body (SRC `.../BudgetLimit/StoreRequest.php`):
  - `start` (required, YYYY-MM-DD, strictly before `end`)
  - `end` (required)
  - `amount` (required, positive string)
  - `currency_id` | `currency_code` (optional; the default when both are omitted is UNVERIFIED)
  - `notes`, `fire_webhooks`
  - A limit with the **same range and currency** already existing causes FireflyException "200027: Budget limit already exists." (SRC `BudgetLimitRepository::store`). Check first, then PUT.
- **PUT /api/v1/budgets/{id}/limits/{limitId}:** `start`, `end`, `amount`, `currency_*`, `notes`, all optional.
- **DELETE** returns 204.
- **GET /api/v1/budgets/{id}/limits/{limitId}/transactions** also exists.

---
## 3. Available budgets (read-only via API)

### GET /api/v1/available-budgets
SRC `app/Api/V1/Controllers/Models/AvailableBudget/ShowController.php`

- **Query:** `start`, `end` (DateRangeRequest), `page`, `limit`.
- **Filtering:** returns rows **fully contained** in the range: `start_date >= start` AND `end_date <= end`. **No ordering**, and the sample is visibly unordered, so sort by `start` client-side. SRC `app/Repositories/Budget/AvailableBudgetRepository.php::getAvailableBudgetsByDate`.
- **No writes:** POST, PUT and DELETE are commented out in routes/api.php, so available budgets cannot be created or edited via API in 6.7.15.

`type` = `"available_budgets"`. Attributes (SRC `app/Transformers/AvailableBudgetTransformer.php`):

| field | JSON type |
|---|---|
| created_at, updated_at | string |
| object_has_currency_setting | true |
| currency_id | string |
| currency_name, currency_code, currency_symbol | string |
| currency_decimal_places | int |
| primary_currency_* | as for budgets |
| amount | string |
| pc_amount | string\|null |
| start | ATOM string |
| end | ATOM string (`23:59:59`) |
| spent_in_budgets, spent_outside_budgets | array<SumEntry(currency_id:**int**)>, negative sums, never null |
| pc_spent_in_budgets, pc_spent_outside_budgets | array |

---
## 4. Categories

### GET /api/v1/categories
SRC `app/Api/V1/Controllers/Models/Category/ShowController.php`, `.../Requests/Models/Category/ShowRequest.php`, `app/Support/JsonApi/Enrichments/CategoryEnrichment.php`, `app/Transformers/CategoryTransformer.php`

**Query:**
- `start`, `end`: DateRangeRequest (validated, strict start<end), plus an optional `date`.
- `page`, `limit`.
- `sort`: a comma list from `id`, `name`, `last_activity`. Prefix a field with `-` for DESC. SRC `config/firefly.php` `allowed_sort_parameters.Category`, `ConvertsDataTypes::convertSortParameters`.
- `filter[name]=…`, `filter[object_group_id]=…`: each value ≤50 characters.

`type` = `"categories"`. Attributes:

| field | JSON type |
|---|---|
| created_at, updated_at | ATOM string |
| name | string |
| color | string\|null. The sample has both `""` and null. Stored as 6 hex digits without `#`. |
| notes | string\|null |
| last_activity | string\|null. **Format differs from the other dates:** Carbon JSON gives UTC with microseconds, `YYYY-MM-DDTHH:MM:SS.ffffffZ`. It is **restricted to [start, end]** when those are given. |
| object_group_id | string\|null |
| object_group_title | string\|null |
| object_group_order | int\|null |
| object_has_currency_setting | always false |
| primary_currency_* | |
| spent / pc_spent | withdrawals, negative sums |
| earned / pc_earned | deposits, positive sums |
| transferred / pc_transferred | transfers, positive sums |

- The sum arrays use **currency_id as an int** (sample: number).
- All six arrays are **null** unless both `start` and `end` are given.
- SRC `app/Repositories/Category/OperationsRepository.php::sumCollectedTransactionsByCategory`.

**Other category endpoints:**
- **GET /api/v1/categories/{id}?start&end:** single item (unvalidated date parse).
- **GET /api/v1/categories/{id}/transactions:** `type` (singular, values as in budgets), `start`, `end`, `page`, `limit`. SRC `.../Category/ListController.php`.
- **POST /api/v1/categories:** `name` (required, ≤100, unique), `notes`, `color` (regex `^[0-9a-fA-F]{6}$`), `object_group_id` | `object_group_title`.
- **PUT** takes the same fields, all optional.

---
## 5. Piggy banks (multi-account since 6.2.0; changelog "Issue 6557 Piggy Banks - Draw Funds from Multiple Accounts")

**The user currently has 0 piggy banks** (the `piggy_banks.json` sample has an empty `data`). The shapes below are verified from code only.

### GET /api/v1/piggy-banks
SRC `app/Api/V1/Controllers/Models/PiggyBank/ShowController.php`, `app/Support/JsonApi/Enrichments/PiggyBankEnrichment.php`, `app/Transformers/PiggyBankTransformer.php`

- **Query:** `page`, `limit` only. There are no date parameters.
- **Order:** piggy bank `order` ASC.

`type` = `"piggy-banks"`. Attributes:

| field | JSON type / meaning |
|---|---|
| created_at, updated_at | ATOM string |
| name | string |
| percentage | int\|null. Truncated value of `current/target*100`. **null when the target is 0 or current_amount is 0.** Show 0 % in that case. |
| start_date, target_date | ATOM string\|null |
| order | int |
| active | always true |
| notes | string\|null |
| object_group_id | string\|null |
| object_group_order | int\|null |
| object_group_title | string\|null |
| accounts | array of `{account_id: string, name: string, current_amount: string, pc_current_amount: string}` |
| object_has_currency_setting | true |
| currency_id | string |
| currency_name, currency_code, currency_symbol | string |
| currency_decimal_places | int |
| primary_currency_* | |
| target_amount | string\|**null**. Null means "no target" (stored as 0). |
| pc_target_amount | string\|null |
| current_amount | string (sum over accounts) |
| pc_current_amount | string. It is effectively never null and **not gated by the convert setting**, so it can be `"0.00"`. Ignore it. |
| left_to_save | string\|null (null if no target). **Unrounded, 12 decimals.** |
| pc_left_to_save | string\|null |
| save_per_month | string (`"0.00"` when there is no target date or no target) |
| pc_save_per_month | string\|null |

**Other piggy bank read endpoints:**
- **GET /api/v1/piggy-banks/{id}:** single item, same shape.
- **GET /api/v1/piggy-banks/{id}/accounts:** the standard AccountRead list.
- **GET /api/v1/piggy-banks/{id}/events:** `page`, `limit`. Ordered by event `date` DESC, then `id` DESC. SRC `.../PiggyBank/ListController.php::piggyBankEvents`, `app/Transformers/PiggyBankEventTransformer.php`.
  - **`type` is the literal string `"piggy-banks/{id}/events"`**, for example `"piggy-banks/3/events"`. Use `ignoreUnknownKeys` and don't enum-match on it.
  - Attributes: `created_at`, `updated_at`, `amount` (string; positive = added, negative = removed), `pc_amount` (string\|null), `has_currency_setting` (bool; **not** `object_has_currency_setting` as the spec says), `currency_id`, `currency_name`, `currency_code`, `currency_symbol`, `currency_decimal_places`, `primary_currency_*`, `transaction_journal_id` (string\|null; null for manual add/remove), `transaction_group_id` (string\|null).
  - **There is no event `date` attribute.** Use `created_at` on a timeline.

### Adding or removing money via API in v6.7.15

There is **no dedicated add/remove endpoint**: routes/api.php has only index, store, show, update, delete, events, attachments and accounts. Use **PUT /api/v1/piggy-banks/{id}** with `accounts[]`, where `current_amount` is the **new absolute amount saved on that account**, not a delta.
SRC `app/Api/V1/Requests/Models/PiggyBank/UpdateRequest.php`, `app/Factory/PiggyBankFactory.php::linkToAccountIds`, `app/Repositories/PiggyBank/ModifiesPiggyBanks.php`, `app/Rules/PiggyBank/IsEnoughInAccounts.php`.

```json
PUT /api/v1/piggy-banks/7
{ "accounts": [
    { "account_id": "12", "current_amount": "1500.00" },   // changed account: new total
    { "account_id": "15" }                                  // other linked account: omit current_amount = keep as is
] }
```

**Algorithm (add Δ on account A):**
1. GET the piggy bank.
2. `new = accounts[A].current_amount + Δ`.
3. Send **every currently linked account**.
   - **Omitting an account detaches it** and drops its saved money, because the server does `$piggyBank->accounts()->sync($toBeLinked)`.
   - Entries without `current_amount`, or with `current_amount: null`, keep their previous amount.
4. Validation, which returns 422 on `accounts.N.current_amount` (`validation.cannot_add_piggy_amount`):
   - new ≥ 0;
   - if Δ > 0, Δ ≤ `left_to_save` (when a target exists) AND Δ ≤ (account balance at today 23:59:59 − the sum of all piggy-bank amounts on that account).
   - Removing money (Δ < 0) has no balance check.
   - The app refuses the change itself when the fresh amount is not the one the user started from. When it is that amount + Δ, this can be the change whose answer was lost a moment ago; the app takes it for stored only when the same sheet has really sent it (`changePiggyBankAmount(lost, onLost)`), because people save the same amounts regularly.
5. The response is the updated PiggyBankSingle.
6. The server fires `PiggyBankAmountIsChanged(diff)`. A **queued** listener then creates a PiggyBankEvent with `transaction_journal_id = null` (SRC `app/Listeners/Model/PiggyBank/CreatesPiggyBankEventForChangedAmount.php`, `ShouldQueue`).

**Other behaviour of PUT:**
- If `target_amount` is lowered below the saved total, the server removes the excess from the accounts automatically, in order.
- Omitting `accounts` entirely leaves the links unchanged (`parseAccounts` returns `[]`, which triggers "will not change").
- A top-level `current_amount` is validated but **ignored** by `getAll()`.
- Changelog v6.7.12 fixed Issue 13063, where "PUT /api/v1/piggy-banks/{id} with 'accounts' fails with 500 bcsub()".

**Other PUT fields:** `name`, `target_amount` (≥0 string), `start_date`, `target_date` (after start_date), `notes`, `order`, `object_group_id` | `object_group_title`, `transaction_currency_id` | `transaction_currency_code`.

**Linking a transfer:** money can also move with a transfer that carries `piggy_bank_id` or `piggy_bank_name` (transactions topic). The docs say this works for transfers. Source: docs `how-to/firefly-iii/finances/piggy-banks.md` (GitHub firefly-iii/docs).

**POST /api/v1/piggy-banks** (SRC `.../PiggyBank/StoreRequest.php`):

| field | rule |
|---|---|
| name | required, unique |
| accounts | **required**, `[{account_id (required, numeric), current_amount?}]`. The key is **`account_id`**; the spec's `id` is wrong. |
| target_amount | **required**, ≥0 string; `"0"` = no target |
| start_date | **required**, YYYY-MM-DD |
| target_date | optional, > start_date |
| transaction_currency_id OR transaction_currency_code | **one of them is required** (not in the OpenAPI schema) |
| notes, order, object_group_id/title | optional |

- Accounts must be of type `Asset account`, `Loan`, `Debt` or `Mortgage` (`config/firefly.php` `piggy_bank_account_types`).
- Each account must use the piggy bank's currency, unless the account's meta has `is_multi_currency=true`.
- The sum of `current_amount` must be ≤ `target_amount` when the target is > 0.

**DELETE** returns 204.

---
## 6. Subscriptions (formerly bills)

`/api/v1/bills/*` and `/api/v1/subscriptions/*` are **both registered and map to the same controllers** (`Models\Bill\{Show,Store,Update,Destroy,List}Controller`). Use `/subscriptions`. SRC routes/api.php, lines ~378-415.

- The response `type` is **always `"bills"`**, and `links.self` points to `/api/v1/bills/{id}` even when called via `/subscriptions` (confirmed by sample).
- The list responses never call `setPath`, so `links.self/first/last` look like `"/?page=1"`. Page with `meta.pagination`.
- GET index calls `correctOrder()`, which may renumber `order` in the DB as a side effect.

### GET /api/v1/subscriptions
SRC `app/Api/V1/Controllers/Models/Bill/ShowController.php`, `app/Support/JsonApi/Enrichments/SubscriptionEnrichment.php`, `app/Transformers/BillTransformer.php`, `app/Support/Models/BillDateCalculator.php`

- **Query:** `start`, `end` (DateRangeRequest: optional, both together, strict start<end), `page`, `limit`. Since v6.7.16 also optional `sort` and `filter[...]` (see "Changes in v6.7.16 and v6.7.17"; `sort=active` gives 500 per code).
- **Results:** active and inactive subscriptions, ordered by `order`, then `active` DESC, then `name` (`BillRepository::getBills`).

**What `start`/`end` populate.** Without both, `paid_dates = []`, `pay_dates = []`, `next_expected_match = null`, and `next_expected_match_diff` is the localized "not expected this period" text (sample `bills.json`). With both:
- **`paid_dates`:** journals linked to the subscription (`bill_id`) with dates in [start 00:00, end 23:59:59]. Taken from the positive (destination) transaction row, so **amounts are positive**.
- **`pay_dates`:** expected dates within [start, end] that fall **strictly after the last paid date in the range**. The end date of the subscription is **not** respected: dates after it are listed too, so the app drops them (`toSubscription`).
  - If no expected date falls in the range, the array has **exactly one date AFTER `end`**: the next expected date. The sample shows 2027-01 dates for an end in December 2026.
  - Filter client-side if you only want in-range dates.
- **`next_expected_match`:** `pay_dates[0]` if it lies within [start, end], otherwise null. 3 of the 13 sample items have null here while `pay_dates` is non-empty.
- **`next_expected_match_diff`:** a **localized human string in the user's UI language**, for example a Czech "Očekáváme za 1 týden". Display it only; never parse it.

Attributes:

| field | JSON type |
|---|---|
| created_at, updated_at | ATOM string |
| name | string |
| object_has_currency_setting | true |
| currency_id | string |
| currency_name, currency_code, currency_symbol | string |
| currency_decimal_places | int |
| primary_currency_* | |
| amount_min, amount_max, amount_avg | string |
| pc_amount_min, pc_amount_max, pc_amount_avg | string\|null |
| date | ATOM string, the first/anchor date |
| end_date, extension_date | ATOM string\|null |
| repeat_freq | string (`weekly`, `monthly`, `quarterly`, `half-year` with a HYPHEN, `yearly`; the web config also allows `daily`, see `config/firefly.php` `bill_periods`) |
| skip | int |
| active | bool |
| order | int |
| notes | string\|null |
| object_group_id | string\|null |
| object_group_order | int\|null |
| object_group_title | string\|null |
| paid_dates | array of PaidDate |
| pay_dates | array of ATOM strings (`YYYY-MM-DDT00:00:00+01:00`) |
| next_expected_match | ATOM string\|null |
| next_expected_match_diff | string |

**PaidDate** (confirmed by sample):

| field | JSON type |
|---|---|
| transaction_group_id, transaction_journal_id, subscription_id | string |
| date | ATOM string |
| currency_id | string |
| currency_code, currency_symbol | string |
| currency_decimal_places | int (on pgsql) |
| primary_currency_id, primary_currency_code, primary_currency_symbol | string |
| primary_currency_decimal_places | int |
| amount | string, positive |
| pc_amount | string\|null |
| foreign_amount | string\|null |
| pc_foreign_amount | string\|null |
| foreign_currency_id, foreign_currency_code, foreign_currency_symbol, foreign_currency_decimal_places | **optional keys**, present only when a foreign amount exists |

There is **no `currency_name`** in a PaidDate, although the spec lists one.

**Other subscription endpoints:**
- **GET /api/v1/subscriptions/{id}?start&end:** single item, with DateRangeRequest validation.
- **GET /api/v1/subscriptions/{id}/transactions:** uses **`types`** (PLURAL, validated by `IsValidTransactionTypeList`; same value vocabulary as `type` above), `start`, `end`, `page`, `limit`. SRC `.../Bill/ListController.php`, `app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php`.
- **POST /api/v1/subscriptions** (SRC `.../Bill/StoreRequest.php`):

  | field | rule |
  |---|---|
  | name | ≤255, unique. The rules do not mark it required (UNVERIFIED whether omitting it works), so always send it. |
  | amount_min, amount_max | required, positive strings, min ≤ max |
  | date | required, YYYY-MM-DD |
  | repeat_freq | required: `weekly`\|`monthly`\|`quarterly`\|`half-year`\|`yearly` |
  | skip | 0..31 |
  | currency_id \| currency_code | |
  | end_date, extension_date | after `date` |
  | active, notes, order, object_group_id/title | optional |

- **PUT** takes the same fields, all optional.

---
## 7. Tags

### GET /api/v1/tags
SRC `app/Api/V1/Controllers/Models/Tag/ShowController.php`, `app/Transformers/TagTransformer.php`

- **Query:** `page`, `limit`. There is no date filter.
- **Order:** `tag` ASC (`TagRepository::get`).

`type` = `"tags"`. Attributes:

| field | JSON type |
|---|---|
| created_at, updated_at | ATOM string |
| tag | string |
| date | `YYYY-MM-DD` string\|null (no time part) |
| description | string\|null |
| latitude, longitude | **number** (float cast, SRC `app/Models/Location.php`)\|null |
| zoom_level | int\|null |

**Other tag endpoints:**
- **GET/PUT/DELETE /api/v1/tags/{tagOrId}:** the binder looks up **by tag text first, then by numeric id**, so a tag literally named "5" shadows id 5. SRC `app/Support/Binder/TagOrId.php`.
- **GET /api/v1/tags/{tagOrId}/transactions:** `type` (singular), `start`, `end`, `page`, `limit`. The page size is clamped to ≤1338. SRC `.../Tag/ListController.php`.
- **POST /api/v1/tags:** `tag` (required, unique, ≤1024), `description`, `date` (YYYY-MM-DD), `latitude` + `longitude` + `zoom_level` (all together). SRC `.../Tag/StoreRequest.php`.

---
## 8. Autocomplete (GET only)

All autocomplete endpoints return a **bare JSON array** (no `data` envelope). Routes: `routes/api.php`, prefix `v1/autocomplete`.

**Common query parameters:**
- `query`: substring match via `whereLike('%q%')`. Case-insensitive by Laravel default; that it maps to ILIKE on pgsql is UNVERIFIED. ≤1024 characters. Empty means "all".
- `limit`: defaults to `listPageSize` (50).

**Endpoints and shapes:**
- **/autocomplete/accounts.** Item: `{id:string, name:string, name_with_balance:string, active:bool, type:string, currency_id:string, currency_name:string, currency_code:string, currency_symbol:string, currency_decimal_places:int, account_currency_id:string, account_currency_name, account_currency_code, account_currency_symbol, account_currency_decimal_places:int}` (confirmed by sample).
  - `name_with_balance` = `"Name (formatted balance)"` for Asset, Loan, Debt and Mortgage accounts, formatted in the user's locale. Display it only.
  - `date`: YYYY-MM-DD, the balance date (end of day). It defaults to today.
  - **Active accounts only.**
  - Order: account_type_id, then order, then updated_at DESC, then name.
  - Multi-word queries are AND-ed per word.
  - SRC `app/Api/V1/Controllers/Autocomplete/AccountController.php`, `app/Repositories/Account/AccountRepository.php::searchAccount`.
- **/autocomplete/bills and /autocomplete/subscriptions** (same controller): `[{id:string, name:string, active:bool}]`. Includes inactive subscriptions. Ordered by name.
- **/autocomplete/budgets:** `[{id:string, name:string, active:bool}]`. **Active budgets only**, ordered by order, then name.
- **/autocomplete/categories:** `[{id:string, name:string}]`, ordered by name. Parameters: `query`, `limit` (no date).
- **/autocomplete/tags:** `[{id:string, name:string, tag:string}]`, where `name == tag`. Ordered by tag.
- **/autocomplete/piggy-banks:** `[{id:string, name:string, name_with_balance:"Name (current / target)", currency_id:string, currency_name, currency_code, currency_symbol, currency_decimal_places:int, object_group_id:string|null, object_group_title:string|null, object_group_order:int|null}]`.
- **/autocomplete/currencies:** `[{id:string, name, code, symbol, decimal_places:int}]`. This includes **disabled currencies**: there is no enabled filter (SRC `app/Repositories/Currency/CurrencyRepository.php::searchCurrency`).
- **/autocomplete/transactions:** `[{id:string (journal id), transaction_group_id:string, name:string, description:string}]`. Results are de-duplicated by description **after** the limit is applied, so you can get fewer than `limit`. Ordered by date DESC.
- **/autocomplete/transactions-with-meta:** adds `date` (Carbon JSON, UTC `…000000Z`), `currency_code`, and `amount` (positive string). A numeric `query` is treated as a **transaction group id**.

**`types` for /autocomplete/accounts** (comma-separated, **case-sensitive, not trimmed**; any unknown token returns 422 `invalid_account_list`). SRC `app/Support/Http/Api/AccountFilter.php`, `app/Rules/Account/IsValidAccountTypeList.php`, `app/Enums/AccountTypeEnum.php`. Accepted tokens:

| Kind | Tokens |
|---|---|
| Shorthands | `all`, `normal`, `asset` (Asset + Default), `cash`, `expense` (Expense + Beneficiary), `revenue`, `special`, `hidden`, `liability`, `liabilities` (Debt + Loan + Mortgage + Credit card) |
| Enum names | `Asset account`, `Expense account`, `Revenue account`, `Loan`, `Debt`, `Mortgage`, `Credit card`, `Default account`, `Cash account`, `Initial balance account`, `Beneficiary account`, `Import account`, `Reconciliation account`, `Liability credit account` |
| Lowercase aliases | `asset account`, `expense account`, `revenue account`, `loan`, `debt`, `mortgage`, `credit card`, `credit-card`, `creditcard`, `cc`, `default account`, `cash account`, `initial balance account`, `reconciliation`. There is no lowercase `beneficiary account` and no `reconciliation account`. |

- The server **always strips** `Initial balance account`, `Reconciliation account` and `Liability credit account` from the result.
- If `types` is omitted, it defaults to `all` minus those three.
- **Recommended:** `types=Asset%20account` for source pickers, `types=Expense%20account` and `types=Revenue%20account` for counterparties, and `types=Loan,Debt,Mortgage`. URL-encode the spaces and put no space after commas.

---
## 9. Kotlin / kotlinx.serialization notes

- Use `Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }`.
- Model every amount as `String` and parse it to `BigDecimal`. Round `left_to_save` to `currency_decimal_places`.
- Use a `LenientIdSerializer` for `SumEntry.currency_id`: decode a `JsonPrimitive` as `.content` (it accepts a number or a string).
- Make all of these nullable:
  - `spent`, `pc_spent`, `earned`, `transferred` and the related lists on budgets and categories;
  - budget `currency_*`;
  - `percentage`, `target_amount`, `left_to_save`, `next_expected_match`, `period`, `color`, `last_activity`.
- Don't use enums for `repeat_freq`, `auto_budget_period` or `period`. Use a String plus a fallback.
- Don't model `data[].links`.
- Autocomplete Retrofit methods return `List<AutocompleteX>` directly.
- DELETE methods return `Response<Unit>` (204).

---
## 10. Spec ↔ code discrepancies (the code is authoritative for 6.7.15)

1. **`currency_id` type in sum entries.** The spec's `ArrayEntryWithCurrencyAndSum` says string. The code and samples give an **int** in budget, category and available-budget sums, and a string in budget-limit sums.
2. **Piggy-bank store accounts key.** The spec's `PiggyBankAccountStore` uses `id`. The code requires **`account_id`**.
3. **Piggy-bank store currency.** The spec does not list `transaction_currency_id`/`transaction_currency_code`, but the code requires one of them.
4. **Piggy-bank event currency flag.** The spec has `object_has_currency_setting`. The code emits `has_currency_setting`. Events also lack `date`.
5. **Subscription PaidDate.** The spec lists `currency_name`. The code doesn't emit it.
6. **Auto-budget enums.** The spec's `AutoBudgetPeriod` uses `half-year` and its `AutoBudgetType` lacks `adjusted`. The budget request validation uses `half_year` and allows `adjusted`.
7. **Budget POST currency keys.** Validation checks `currency_id`/`currency_code`, while `getAll()` reads `auto_budget_currency_id`/`auto_budget_currency_code`. Also, `order` is read from the `active` field (a bug). Set `order` via PUT.
8. **`pc_*` nullability.** The docs say `pc_*` is null when convert is off. In practice, category `pc_*` arrays are populated, budget `pc_spent` is an array whenever dates are given, and piggy `pc_current_amount` is `"0"`-based and never null.
9. **Piggy bank docs are outdated.** `docs.firefly-iii.org` still says a piggy bank is "tied to an asset account". Since 6.2.0 a piggy bank can span multiple accounts.


### Gotchas
- Budget and category `spent`/`earned`/`transferred` are null (not []) unless both start and end are given. With dates they are arrays whose `currency_id` is a JSON NUMBER.
- Budget-limit `spent`/`pc_spent` entries have `currency_id` as a STRING (since v6.7.12, Issue 13116) and are computed for the limit's own period and currency, independent of the query range.
- `spent` sums are NEGATIVE strings, so remaining = amount + sum(spent). `earned`/`transferred` and subscription `paid_dates.amount` are positive.
- DateRangeRequest endpoints (categories index, budget-limits, available-budgets, subscriptions) require start strictly before end: start == end returns 422. Budgets index and budget/category show parse dates without validation and silently ignore bad values.
- `data[].links` is an object with key "0" plus "self". Don't model it, and use ignoreUnknownKeys.
- Both /api/v1/subscriptions and /api/v1/bills exist and are aliases of the same controllers. The response `type` is always "bills", and links point to /bills/{id}.
- Subscription list `links.self/first/last` are "/?page=1" (setPath is never called), so paginate via meta.pagination.
- Without start/end a subscription has empty pay_dates/paid_dates and a null next_expected_match. With them, pay_dates may contain a single date AFTER `end` (the next expected date) while next_expected_match stays null.
- `next_expected_match_diff` is a localized human sentence in the user's UI language (Czech here). Never parse it.
- Subscription repeat_freq uses `half-year` (hyphen), while the budget auto_budget_period request value is `half_year` (underscore). The web UI also allows `daily` for subscriptions.
- GET /subscriptions calls correctOrder(), so it can renumber `order` in the DB.
- Subscription transactions use the PLURAL query param `types`. Budget, category and tag transactions use the singular `type`.
- There is no dedicated piggy-bank add/remove endpoint. Use PUT /piggy-banks/{id} with accounts[].current_amount set to the NEW ABSOLUTE total per account, and include EVERY linked account, otherwise sync() detaches the omitted accounts and their money.
- A piggy-bank add is limited by left_to_save and by account balance minus all piggy amounts on that account. A violation returns 422 on accounts.N.current_amount. Removals have no balance check.
- Piggy `percentage` is null when current_amount is 0 or there is no target. `target_amount` is null when the target is 0. `left_to_save` has 12 unrounded decimals.
- Piggy-bank event `type` is the literal "piggy-banks/{id}/events". The event has no `date` attribute (use created_at). Manual add/remove events are created by a queued listener with transaction_journal_id = null.
- Piggy-bank POST needs `accounts[].account_id` (not `id` as in the OpenAPI spec) and transaction_currency_id or transaction_currency_code, which are missing from the spec.
- Budget currency_* fields are null and object_has_currency_setting is false when a budget has no auto-budget.
- Category `last_activity` uses the Carbon JSON format in UTC with microseconds (…000000Z), unlike the other ATOM dates, and is restricted to the requested range. Convert it to local time before taking the date.
- Category `color` can be "" or null. Category writes expect 6 hex characters without #.
- /budget-limits returns only limits of ACTIVE budgets and is unordered. /available-budgets is unordered and returns only rows fully inside [start, end]. Sort both client-side.
- Available budgets are read-only via API in 6.7.15 (POST/PUT/DELETE routes are commented out).
- Creating a budget limit with the same range and currency as an existing one throws '200027: Budget limit already exists.'. Look it up first and PUT instead.
- Autocomplete endpoints return a bare JSON array, not a {data:…} envelope.
- Autocomplete `types` is case-sensitive and not trimmed. Unknown tokens (e.g. 'ASSET', or a space after a comma) return 422. Initial balance, Reconciliation and Liability credit accounts are always stripped. Only ACTIVE accounts are returned.
- /autocomplete/budgets returns only active budgets. /autocomplete/currencies includes disabled currencies. /autocomplete/transactions de-duplicates descriptions after the limit, so it can return fewer than `limit`.
- Tag routes take {tagOrId} and resolve by tag text first, then by id, so a tag named '5' shadows id 5. The tag transactions page size is clamped to 1338.
- pc_* fields on this server: convert-to-primary is OFF, so budgets, budget limits and subscriptions show pc_* = null, yet categories return populated pc_spent. Use the plain fields (everything is CZK).
- POST returns HTTP 200 (not 201). DELETE returns 204 with an empty body.

### Unverified
- Every piggy-bank response shape and the PUT add/remove behaviour come from code only. The user has 0 piggy banks, and no non-GET requests were allowed, so none of it was exercised against the live server.
- Whether PiggyBankEvent rows appear immediately after a PUT depends on the queue driver (the listener implements ShouldQueue). That QUEUE_CONNECTION is sync in the user's Docker setup is unverified.
- Whether whereLike in autocomplete is case-insensitive on PostgreSQL (ILIKE) was not checked in the bundled Laravel version.
- The HTTP status returned for FireflyException '200027: Budget limit already exists.' is unverified (probably 500).
- Which period strings the web UI stores for auto-budgets ('half_year' vs 'half-year') is unverified. Clients should accept both.
- The default currency when POST /budgets/{id}/limits omits currency_id/currency_code is unverified.
- Whether POST /subscriptions without `name` is rejected is unverified: the StoreRequest rules don't mark it required.
- Exact query params of GET /api/v1/budgets/transactions-without-budget were not read.
- subscription paid_dates.currency_decimal_places is a number on PostgreSQL (sample). On other DB drivers it might be a string (unverified).
- docs.firefly-iii.org returned HTTP 403 to automated fetch. The docs were read from the GitHub markdown source (firefly-iii/docs, main branch) instead, which may differ slightly from the rendered site.
- The OpenAPI cross-check used the newest available 6.7.x spec (v6.7.8), not a 6.7.15 spec, which does not exist in the api-docs repo.

### Sources
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/api.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Budget/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Budget/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/BudgetEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/BudgetTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Budget/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Budget/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Budget/OperationsRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Budget/BudgetRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Report/Summarizer/TransactionSummarizer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/StoreController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/BudgetLimitTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/BudgetLimitEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Budget/BudgetLimitRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/BudgetLimit/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/BudgetLimit/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/DateRangeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/PaginationRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/PaginationDateRangeRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Generic/QueryRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Helpers/Collector/Extensions/TimeCollection.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Http/Api/TransactionFilter.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Http/Api/AccountFilter.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/AvailableBudget/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/AvailableBudgetTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/AvailableBudgetEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Budget/AvailableBudgetRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Category/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Category/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Category/ShowRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Category/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/CategoryEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/CategoryTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Category/OperationsRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Category/CategoryRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/UpdateController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/PiggyBank/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/PiggyBank/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/PiggyBankTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/PiggyBankEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/PiggyBankEventTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/PiggyBankEventEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/PiggyBankFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/PiggyBank/ModifiesPiggyBanks.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/PiggyBank/PiggyBankRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/PiggyBank/IsEnoughInAccounts.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Listeners/Model/PiggyBank/CreatesPiggyBankEventForChangedAmount.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/bootstrap/app.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Bill/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Bill/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Bill/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Bill/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/BillTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/SubscriptionEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Models/BillDateCalculator.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Bill/BillRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Tag/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Tag/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Tag/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/TagTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/Location.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Binder/TagOrId.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Tag/TagRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/AccountController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/BillController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/BudgetController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/CategoryController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/TagController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/PiggyBankController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/CurrencyController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/TransactionController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Autocomplete/AutocompleteApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Autocomplete/AutocompleteGenericApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Autocomplete/AutocompleteTransactionApiRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/Account/IsValidAccountTypeList.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Enums/AccountTypeEnum.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Account/AccountRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Currency/CurrencyRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Journal/JournalRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Providers/AppServiceProvider.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/changelog.md
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/explanation/financial-concepts/piggy-banks.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/finances/piggy-banks.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/explanation/financial-concepts/budgets.md
- Local read-only samples from the user's v6.7.15 server: C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/{about,budgets,budget_limits,available_budgets,categories,piggy_banks,bills,subscriptions,subscriptions_dated,tags,autocomplete_accounts,autocomplete_budgets,autocomplete_categories,autocomplete_tags,autocomplete_tx}.json


---

# (a) Feature survey of third-party Firefly III mobile companions; (b) API client authentication on Firefly III 6.x (PAT, headers, OAuth PKCE, token lifetime, v6.6 invalidation, Authelia/remote-user); (c) cleartext HTTP on LAN

# Firefly III Android client: feature baseline and authentication spec
Target server: Firefly III **v6.7.15** (`GET /api/v1/about` → `version` and `api_version` both "6.7.15", `driver` "pgsql"). Primary currency is CZK. This is the latest release (GitHub `releases/latest` = v6.7.15, published 2026-12-01).

Note on sources: WebFetch got HTTP 403 from docs.firefly-iii.org. Every docs claim below was therefore read from the Markdown source that the site is built from: `github.com/firefly-iii/docs`, branch `main`, last commit 2026-11-29. Code claims come from tag `v6.7.15` and from the locked dependency versions: `laravel/passport v13.12.0`, `league/oauth2-server 9.5.0`, `laravel/framework v13.45.0` (from composer.lock@v6.7.15).

---
## A. Feature survey of third-party companion apps

Source list: docs page *Third-party apps*, section "Mobile applications" (https://docs.firefly-iii.org/references/firefly-iii/third-parties/apps/ ; raw: https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/third-parties/apps.md).

### A.1 Apps examined
| App | Platform / tech | Status (GitHub) | Auth | Evidence |
|---|---|---|---|---|
| Waterfly III | Android, Flutter, Material 3, MIT | active, v1.3.0 (2026-10-25) | **PAT only**, plus optional custom HTTP headers. Calls `/api/v1/about` and checks `api_version` >= 6.3.2 | README, FAQ, `lib/auth.dart`, AndroidManifest, pubspec |
| Abacus | iOS + Android, Expo/React Native, GPL-3 | v0.25.1 (2026-02-09) | OAuth2 (redirect `abacusfiiiapp://redirect`) **or** PAT. Tokens kept in Keychain / Keystore-encrypted prefs | README, `.github/HELP.md` |
| Photuris III (FireflyMobile) | Android, Kotlin, GPL-3 | **stale** (last release v5.0.7 2022-03, last push 2023-11) | OAuth or PAT | README, wiki/Authentication, AndroidManifest |
| OCR Firefly Mobile | Android plugin for Photuris | stale (2021) | n/a | docs page |
| FireFlow | iPhone + Apple Watch | App Store | ? | docs page only: Siri, widgets, receipt scanning, offline entry that syncs later |
| Firefly-Pico | mobile web/PWA, Vue, AGPL | active | ? | readme.md |
| Firefly Ledger PWA | PWA, MIT | active | PAT | README |
| Money | web/PWA behind nginx, MIT | active | PAT held server-side | README |
| Ledgerly, Lychnos | web front-ends | active | PAT | README |

### A.2 Feature frequency
✓ = documented by the app (README, manifest or source). – = not found. ? = not documented.

| Feature | Waterfly | Abacus | Photuris | FireFlow | Pico | Ledger PWA | Money |
|---|---|---|---|---|---|---|---|
| Dashboard with charts | ✓ 5 charts (balance and recent history), net-earnings waterfall, 30-day budget overview, upcoming bills | ✓ asset-account history chart, net worth, balance, earned, time-range selector | ✓ dashboard and reports | ? | ✓ | – | ✓ (net worth, sparklines, cash flow, spending pace) |
| Accounts with balances | ✓ all 4 types, search | ✓ | ✓ | ? | ? | ✓ asset and liability | ✓ |
| Transaction list with filters / search | ✓ | ✓ list | ✓ | ? | ✓ | ✓ | ✓ |
| Add transaction | ✓ autocomplete | ✓ | ✓ | ✓ (Siri, widget, receipt) | ✓ templates, "assistant" | ✓ quick entry | ✓ plain-text quick add |
| Edit / delete / duplicate | ✓ | – | ? | ? | ? | ✓ | ✓ |
| Split transactions | ✓ | – | ? | ? | ? | – | ✓ |
| Multi-currency | ✓ | ? | ? | ? | ? | ✓ | ✓ |
| Budgets | ✓ | ✓ | ✓ | ? | ? | – | ✓ |
| Categories | ✓ CRUD | ✓ | ? | ? | ? | – | ✓ |
| Piggy banks | ✓ view, add/remove money | ✓ | ? | ? | ? | – | ✓ |
| Bills / subscriptions | ✓ view, groups, details | – | ✓ details, reminders | ? | ? | – | ✓ calendar |
| Attachments / photos | ✓ incl. camera, share intent | – | ✓ multiple | ✓ receipt scan | ? | – | ✓ |
| Biometric / PIN lock | ✓ fingerprint | – | ? | ? | ? | ✓ WebAuthn or PIN | password |
| Notification listener (bank app → prefilled transaction) | ✓ Android | – | – | – | – | – | – |
| Home widgets / Quick Settings tile / shortcuts | – | – | ✓ 3 widgets (balance, account list, bills to pay), QS tile, shortcuts | ✓ widgets | – | – | – |
| Offline (queue / cache) | – (no local DB dependency in pubspec) | ? | ✓ | ✓ offline entry + sync | PWA | ✓ queue + background sync | ✗ (no data kept on device, by design) |
| Dark mode | ✓ dynamic color | ✓ | ? | ? | ✓ | ✓ | ✓ |

Waterfly's stated scope: be a *companion* for the most-used functions, not a replica of the web UI. Rules editing is explicitly not planned (Waterfly README).

### A.3 Recommended baseline (do not reuse any app's name, logo or design)
- **P0 (MVP).** Covers the user's request: balances, writing transactions, charts, modern UI.
  1. Login with server URL + PAT, connection test (section B.4).
  2. Dashboard:
     - net worth and per-asset-account balances;
     - spent vs. earned this month;
     - balance line chart;
     - spending by category (donut);
     - income vs. expense bars;
     - budget progress;
     - upcoming subscriptions.
  3. Accounts list (asset/liability, searchable expense/revenue) with per-account transaction history.
  4. Transaction list: infinite scroll, date/type/account filters, server-side search.
  5. Create/edit/delete withdrawal, deposit and transfer, with autocomplete for accounts, categories, budgets, tags and descriptions.
  6. Budgets overview (limit vs. spent).
  7. Categories list.
  8. Piggy banks: view, and add/remove money.
  9. Subscriptions (formerly bills): list with next due date.
  10. Material 3 with dynamic color, light/dark, Czech localization.
  11. Biometric app lock.
  12. Encrypted token storage.
- **P1:**
  - split transactions;
  - attachments (camera / share intent);
  - duplicate transaction;
  - category and piggy-bank CRUD;
  - home-screen widget (balance / quick add) and Quick Settings tile.
- **P2:**
  - notification listener;
  - offline add-queue with WorkManager (beware duplicates);
  - foreign amounts / multi-currency entry;
  - custom request headers for proxies.
- **Out of scope:** rules editor, full reports parity, admin and settings. This is consistent with Waterfly's stated scope.

---
## B. Authentication for API clients (v6.7.15)

### B.1 How `/api/v1` authenticates (source)
- The `api` middleware group is `[AcceptHeaders, 'auth:api', Binder, CatchBlockedUsers]` (bootstrap/app.php@v6.7.15).
- The `api` guard is `driver => passport, provider => users` (config/auth.php@v6.7.15).
- **Consequence: every `/api/v1/*` request is authenticated only by a Passport Bearer token, whatever `AUTHENTICATION_GUARD` is set to.** The REMOTE_USER header is never consulted for the API.
- There is **no throttle** middleware on the api group (bootstrap/app.php, routes/api.php).
- Exception: `GET /api/v1/cron/{cliToken}` runs `withoutMiddleware(['api'])` (routes/api.php L52).
- MFA middleware is not part of the api group. A PAT bypasses 2FA by design.

### B.2 Personal Access Token (recommended; the only option behind Authelia)
- Docs (how-to/firefly-iii/features/api): "If your application can't or won't use OAuth2 you must generate a Personal Access Token". Pass it as `Authorization: Bearer <token>`.
- **UI path in 6.7.15:** Options → Profile → **"Remote access and tokens"**, route `GET /profile/oauth`.
  - The page title key is `oauth_tokens` = "Remote access and tokens"; the section is "Personal Access Tokens"; the button is "Create new token" (resources/lang/en_US/firefly.php@v6.7.15).
  - Changelog v6.7.1: "oAuth tokens are now on a separate page".
  - The docs still describe "Options > Profile > OAuth", which is stale.
- The token is shown **once** (lang key `profile_personal_access_token_explanation`). It is a long JWT; the docs say "Copy the entire token. Yes, it's very long!".
  - UI: use a multi-line paste field, trim whitespace and newlines.
- **Lifetime: 1 year.**
  - Firefly does not override Passport expiry: `Passport::tokensExpireIn(...)` is commented out in AuthServiceProvider, and only `AppServiceProvider` touches Passport.
  - Passport 13.12 defaults: `personalAccessTokensExpireIn`, `tokensExpireIn` and `refreshTokensExpireIn` all fall back to `new DateInterval('P1Y')` (laravel/passport v13.12.0 src/Passport.php L293-330).
  - The UI shows an "Expires at" column for PATs.
  - The client may decode the JWT `exp` claim to warn the user before expiry. That decoding is standard JWT handling; the token itself is not validated client-side.
- Revocation: the user deletes the token in the UI (`DELETE /oauth/personal-access-tokens/{id}`, a web/session route, not for the app). After revocation the API returns 401.
- Storage:
  - Encrypt with an Android Keystore key. Abacus does the same (README).
  - Exclude the token from Auto Backup.
  - Never log the Authorization header.

### B.3 Required / recommended request headers
Enforcement is in `AcceptHeaders` (app/Http/Middleware/AcceptHeaders.php@v6.7.15) and `Api\V1\Controllers\Controller` (accepts list `['application/json','application/vnd.api+json']`).

| Header | Value | Rule / failure |
|---|---|---|
| `Authorization` | `Bearer <PAT or OAuth access_token>` | Missing or invalid → 401 `{"message":"Unauthenticated.","exception":"AuthenticationException"}` (Handler.php). |
| `Accept` | **`application/json`** (or `application/vnd.api+json`) | Must be in the controller's accepts list, otherwise **406** `BadHttpHeaderException`. **Must be the first/preferred type.** Laravel `expectsJson()` decides JSON vs. HTML error rendering; without it, a 401 becomes a **302 redirect to `/login` (HTML)**. Docs: "Make sure you have a header `Accept: application/json`, or Firefly III will not respond with JSON". The docs curl example uses `accept: application/vnd.api+json`. |
| `Content-Type` | `application/json` (a `; charset=UTF-8` suffix is OK; it is split on `;`) | For **POST and PUT** a missing header → **415** "Content-Type header cannot be empty."; a value not in [`application/x-www-form-urlencoded`, `application/json`, `application/vnd.api+json`, `application/octet-stream`] → 415. Exempt routes: `api.v1.data.bulk.transactions`, `api.v1.attachments.upload`. Set it even on body-less POSTs. |
| `X-Trace-Id` (optional) | lowercase UUID v4 | Validated against `^[a-f\d]{8}(-[a-f\d]{4}){4}[a-f\d]{8}$`, otherwise **400** `{"message":"Bad X-Trace-Id header.","exception":"HttpException"}`. Echoed back in the response header by `response()->api()` (AppServiceProvider). |

Responses:
- `Content-Type: application/vnd.api+json` for most endpoints.
- `application/json` for `/api/v1/about` (AboutController).
- `Cache-Control: no-store`.

Kotlin interceptor (shape):
```kotlin
class FireflyAuthInterceptor(private val token: () -> String?) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response {
    val r = chain.request(); val b = r.newBuilder()
      .header("Accept", "application/json")
      .header("X-Trace-Id", UUID.randomUUID().toString())
    token()?.let { b.header("Authorization", "Bearer $it") }
    if ((r.method == "POST" || r.method == "PUT") && r.body?.contentType() == null)
      b.header("Content-Type", "application/json")
    return chain.proceed(b.build())
  }
}
// OkHttpClient: followRedirects(false), followSslRedirects(false) for the API client (see gotchas)
```
Attachment upload:
- Call `POST /api/v1/attachments/{id}/upload` with the raw bytes as the body and `Content-Type: application/octet-stream`.
- An empty body → 422 `[]`; success → 204 (Attachment/StoreController).
- Download is `GET /api/v1/attachments/{id}/download` and returns `application/octet-stream`. Keep `Accept: application/json` on it: ShowController uses the base accepts list, so `Accept: application/octet-stream` would get 406.

### B.4 Connection test sequence (recommended; mirrors Waterfly `lib/auth.dart`)
1. Normalize the base URL:
   - trim whitespace and trailing `/`;
   - strip a pasted `/api/v1` or `/api`;
   - keep any sub-path;
   - Retrofit `baseUrl` = `<base>/api/v1/` and endpoint paths **without a leading slash**.
2. `GET {base}/api/v1/about`. Expect 200 and `{"data":{"version":string,"api_version":string,"php_version":string,"os":string,"driver":string}}`.
   - If the response is 3xx, has `Content-Type: text/html`, or is not JSON, report "reverse-proxy login page or wrong URL".
   - 401 → bad token.
   - Compare the `version` string: `api_version` equals `version` in 6.7.x (AboutController); `config('firefly.api_version')` = "2.1.0" is unused.
3. `GET /api/v1/about/user` returns `data: {type:"users", id:string, attributes:{created_at, updated_at (ISO-8601 string), email:string, blocked:bool, blocked_code:string|null, role:string|null}, links:{self:string, "0":{rel,uri}}}`.
   - The `links."0"` key comes from UserTransformer `links => [[rel,uri]]`.
   - A blocked user gets 401 `User is not allowed to use the API ("<code>")` (CatchBlockedUsers).
4. `GET /api/v1/currencies/primary` returns `data.attributes.{code, symbol, decimal_places:int, primary/default/native/enabled:bool, name}`.
   - **`/api/v1/currencies/native` returns 404 on 6.7.15** (observed in the captured sample). Use `primary`.
5. Optional: `GET /api/v1/configuration/app.timezone` (EitherConfigKey list; Waterfly uses it).

### B.5 Error model (Handler.php@v6.7.15)
All error bodies are JSON when `Accept` is JSON. Model them as `{message:String?, exception:String?, errors:JsonElement?}`.

| Status | Body / meaning |
|---|---|
| 400 | `exception: "HttpException"` |
| 401 | `AuthenticationException`, `AuthorizationException` or `OAuthServerException` |
| 404 | `{"message":"Resource not found","exception":"NotFoundHttpException"}` |
| 405 | `MethodNotAllowedHttpException` (rendered as 405 with `UndisclosedException`) |
| 406 / 415 | `BadHttpHeaderException` |
| 422 (Laravel validation) | `{message, errors:{field:[string...]}}` |
| 422 (Firefly `ValidationException` / `NumberFormatException`) | `{message:"Validation exception: ...", errors:{"field":"Field is invalid"}}`. Note that `errors` values here are a **string, not an array**. |
| 500 | `{"message":"Internal Firefly III Exception: ...","exception":"UndisclosedException"}` |

### B.6 OAuth2 Authorization Code + PKCE (optional; works only with built-in login `AUTHENTICATION_GUARD=web`)
**Support facts:**
- Docs list `/oauth/authorize` and `/oauth/token`.
- An "OAuth client" is created on the Remote access page. Unchecking "confidential" (UI label "Keep a secret?") creates a client without a secret (docs how-to/features/api; OAuthController::storeClient → `createAuthorizationCodeGrantClient(confidential: …)`, grant types `authorization_code` and `refresh_token`).
- league/oauth2-server 9.5 `AuthCodeGrant::$requireCodeChallengeForPublicClients = true`. A **public client must send PKCE**; S256 and plain verifiers are registered. Always use S256.
- Password grant is **disabled** (`Passport::$passwordGrantEnabled = false`; Firefly never enables it). Never ask the user for a password in-app.
- Implicit grant is disabled.
- Scopes: none defined. Send `scope=` empty.
- **Client IDs are UUID strings since v6.6.0.** Migration `2026_04_13_185808_migrations_04_2026.php` drops and recreates all `oauth_*` tables with `uuid('id')` for clients. Abacus HELP saying "it will be a number" is outdated.

**Admin prerequisite for a custom-scheme redirect:**
- `redirect_uris` is validated as `url:<valid_url_protocols>`.
- The default is `http,https,ftp,ftps,mailto,abacusfiiiapp` (config/firefly.php L258).
- The owner must add the app's scheme under `/settings/configuration` → "Allowed URL protocols" (dynamic key `configuration.valid_url_protocols`).
- Confirmed by maintainer in issue #12243 for Abacus: "please make sure you add 'abacusfiiiapp' to your settings, see /settings/configuration".
- Use a simple lowercase scheme, e.g. `fireflycz://oauth/callback`.

**Flow:**
1. Open a Custom Tab with `GET {base}/oauth/authorize?response_type=code&client_id={uuid}&redirect_uri={exact registered URI}&scope=&state={random}&code_challenge={BASE64URL(SHA256(verifier))}&code_challenge_method=S256`.
   - The route is overridden in Firefly routes/web.php with middleware `2fa-check`. The user must be logged in **and** have completed 2FA.
   - The consent view is `auth.oauth.authorize`.
   - Passport supports `prompt=none|login|consent`.
2. The redirect comes back as `{redirect_uri}?code=…&state=…`.
3. `POST {base}/oauth/token`, `Content-Type: application/x-www-form-urlencoded`, `Accept: application/json`, body `grant_type=authorization_code&client_id={uuid}&redirect_uri={same}&code_verifier={verifier}&code={code}`.
   - Response (standard league BearerTokenResponse): `{"token_type":"Bearer","expires_in":int(seconds, ~1y),"access_token":"<JWT>","refresh_token":"<opaque>"}`.
   - This route has `throttle` middleware (passport routes/web.php); no CSRF.
4. Refresh with `POST /oauth/token` and `grant_type=refresh_token&refresh_token=…&client_id={uuid}&scope=`. The refresh token TTL is 1 year (default).

**Verdict:** PAT is simpler and works in every auth mode. OAuth only adds value if the user wants per-device revocable clients without copying a JWT.

### B.7 v6.6 token invalidation and other invalidation triggers
- changelog v6.6.0 and v6.6.1: "This releases will invalidate ALL of your OAuth-tokens and clients … must be reconfigured with newly generated tokens." The cause is the table drop and recreate described in B.6.
- Passport signing keys are stored in the DB encrypted with `APP_KEY` (app/Support/System/OAuthKeys.php).
  - If they cannot be decrypted (e.g. `APP_KEY` changed), the DB copies are deleted and new keys are generated. That invalidates all tokens (inferred from source).
- Security fixes relevant to OAuth:
  - v6.6.2: OAuth tokens could be generated before 2FA confirmation.
  - v6.7.5: MFA bypass with username/password + client ID.
- **Client rule:** treat any 401 on a previously working token as "token revoked/expired/invalidated". Show a re-auth screen; never loop retries.

### B.8 Reverse proxy + remote-user auth (Authelia)
**Docs:**
- `AUTHENTICATION_GUARD=remote_user_guard` with `AUTHENTICATION_GUARD_HEADER` / `AUTHENTICATION_GUARD_EMAIL` (how-to/firefly-iii/advanced/authentication).
- With remote-user auth, Firefly does "absolutely NO checks on the validity of the header".
- "Firefly III combined with external identity providers such as Authelia can only handle Personal Access Tokens" (how-to/data-importer/how-to-configure). The same statement appears in lang key `profile_oauth_clients_external_auth`.
- Code reason (inference): Passport's `AuthorizationController` needs a `StatefulGuard`, and `RemoteUserGuard` implements only `Guard`.

**For `/api/v1/*`:**
- The remote-user header is ignored; only the Bearer token counts (B.1).
- **The proxy must not put SSO (forward-auth) in front of `/api/`.** Otherwise the app receives a 302 to the SSO portal (HTML) or a proxy 401.
- Configure an Authelia `access_control` rule with `policy: bypass` for `resources: ['^/api/.*']` on the Firefly domain. This is Authelia config and is not in the Firefly docs (UNVERIFIED there).
- The app should detect HTML/3xx and explain it.
- Optionally offer user-defined extra headers (Waterfly pattern) for proxies like Cloudflare Access.

**Other proxy settings (docs FAQ):**
- `TRUSTED_PROXIES=**` or the proxy IP (.env.example; FAQ install "I can't seem to get https working"). The default Laravel TrustProxies reads `config('trustedproxy.proxies')`; `*` and `**` are accepted.
- `APP_URL` = the external URL (FAQ using: "The Host-header does not match the host in the APP_URL").
- Forward `X-Forwarded-Proto`/`Host`/`For` (FAQ install TLS nginx snippet, including `client_max_body_size 64M`, relevant for attachment uploads).
- FAQ "Unexplainable 431 errors": with Authelia, set proxy header buffer ≥ 8192. The PAT JWT is long, so a small header buffer can break API calls.

**Security caveat:**
- If `remote_user_guard` is on **and** the Firefly container port is reachable directly on the LAN, the trust-the-header design (docs warning) means header spoofing could log into the web UI.
- This affects web sessions, not the Bearer API.
- Keep the container port firewalled to the proxy, or keep `AUTHENTICATION_GUARD=web`.

---
## C. Cleartext HTTP on the LAN
- **Official Firefly guidance:** "Firefly III does not come with TLS enabled. This is up to you to set up… The Docker image can be protected using a reverse proxy setup, where the reverse proxy enables TLS" (explanation/more-information/security, section TLS). The TLS FAQ shows reverse-proxy configs plus `X-Forwarded-Proto` and `TRUSTED_PROXIES`.
- A search of all 142 docs pages found **no** statement that specifically allows or forbids plain HTTP on a LAN, and nothing about mobile clients.
- `.env.example` defaults `COOKIE_SECURE=false`. That concerns browser sessions only; Bearer API calls use no cookies.
- **Risk (analysis, not docs):**
  - A PAT grants full read/write/delete access to the user's data for 1 year, and Firefly has no token binding.
  - Over HTTP, anyone on the same Wi-Fi can capture and replay the token.
  - The captured samples show the user's instance currently answers at a plain-HTTP LAN address (container port); the absolute `links` URLs in the samples are `http://…`.
- **Android (developer.android.com/privacy-and-security/security-config):**
  - From API 28 cleartext is **disabled by default**. Opt in via `network_security_config` with `cleartextTrafficPermitted="true"`.
  - Apps targeting API 24+ trust only system CAs by default. Add `<certificates src="user"/>` to support an internal or self-signed CA.
  - Because the server URL is entered at runtime, use `base-config cleartextTrafficPermitted="true"` with system + user trust anchors (exactly what Waterfly III ships).
  - Enforce in the app: allow `http://` only for private/LAN hosts (RFC1918, `*.local`, `*.lan`, `*.home.arpa`), show a persistent warning, and require `https://` otherwise.
- **Recommendation for this user:**
  - Publish Firefly over HTTPS through the existing Nginx Proxy Manager, with a Let's Encrypt DNS-challenge cert or an internal CA installed on the phone.
  - Set `TRUSTED_PROXIES` and `APP_URL`.
  - Keep LAN HTTP only as a fallback. Use a VPN (WireGuard/Tailscale) for remote access instead of exposing `/api` publicly.

---
## D. Client-infrastructure gotchas observed in v6.7.15 samples
- Pagination:
  - Use `meta.pagination.{total,count,per_page,current_page,total_pages}` and your own `?page=` and `limit=`.
  - **Do not follow `links.next`.** For `/bills` and `/subscriptions` the links are relative and broken (`"self":"/?page=1"`). Other links are absolute URLs built from the request host and scheme, so they depend on proxy/TRUSTED_PROXIES.
  - `page` and `limit` are clamped to 1..65536. The default `limit` is the user preference `listPageSize` (50) (Api/V1/Controllers/Controller.php).
- `start`, `end` and `date` query params are parsed with `Carbon::parse` in the app timezone. Send `YYYY-MM-DD`.
- JSON:API `links` objects may contain a numeric key `"0"`. Use `ignoreUnknownKeys = true` and do not model `links` strictly.
- Latest published OpenAPI for the 6.7 line is `dist/firefly-iii-v6.7.8-v1.yaml`. There is no 6.7.15 file.
  - `securitySchemes`: `firefly_iii_auth` (oauth2 authorizationCode, `scopes: {}`) and `local_bearer_auth` (http bearer).
  - The optional `X-Trace-Id` header is a uuid.
  - `UnauthenticatedResponse {message, exception}`.

### Gotchas
- Always send `Accept: application/json` (or `application/vnd.api+json`) as the preferred type. Without it Laravel's `expectsJson()` is false: a 401 becomes a 302 redirect to /login (HTML), and other errors render as HTML pages (Handler.php@v6.7.15).
- POST/PUT without a Content-Type header returns 415 'Content-Type header cannot be empty.', even when there is no body. Set `Content-Type: application/json` in the interceptor (AcceptHeaders.php). Exempt routes: data bulk transactions and attachment upload.
- X-Trace-Id is optional, but if sent it must be a valid UUID or the server returns 400 'Bad X-Trace-Id header.'
- Do not set `Accept: application/octet-stream` for attachment download. The controller's accepts list is only application/json and application/vnd.api+json, so that would return 406.
- PAT lifetime is 1 year (Passport 13 default P1Y, not overridden by Firefly 6.7.15). It is a long JWT shown only once. The app must handle 401 by asking for a new token.
- v6.6.0/6.6.1 dropped and recreated all oauth_* tables: every old PAT and OAuth client stopped working. OAuth client IDs are now UUID strings, not integers.
- Changing or losing APP_KEY makes the DB-stored Passport keys undecryptable. They are deleted and regenerated, which invalidates all tokens (inferred from OAuthKeys.php).
- OAuth with a custom-scheme redirect needs the owner to add the scheme in /settings/configuration 'Allowed URL protocols'. The default list is http,https,ftp,ftps,mailto,abacusfiiiapp (issue #12243).
- Public (non-confidential) OAuth clients must use PKCE (league/oauth2-server requireCodeChallengeForPublicClients=true). The password grant is disabled, so never collect username/password in-app.
- OAuth clients do not work with remote-user auth (Authelia); only PATs do (docs data-importer how-to-configure + lang key profile_oauth_clients_external_auth).
- /api/v1/* ignores the REMOTE_USER header and authenticates only by Bearer token. An SSO forward-auth in front of /api will return HTML login pages or 302s to the app. Bypass /api at the proxy.
- Behind Authelia, proxy header buffers must be at least 8192 (docs FAQ 431 errors). The PAT JWT in the Authorization header is long.
- Disable OkHttp redirect following for the API client. An http→https 301/302 would silently turn a POST into a GET, and SSO redirects would look like 200 HTML. Detect `text/html` or 3xx and show a 'wrong URL / proxy login' error, as Waterfly does.
- Don't follow `links.next`. /bills and /subscriptions return broken relative links ('/?page=1') on 6.7.15, and absolute links depend on TRUSTED_PROXIES/host. Paginate with meta.pagination plus your own page/limit.
- `/api/v1/currencies/native` returns 404 on 6.7.15. Use `/api/v1/currencies/primary`.
- JSON:API `links` objects contain a numeric key "0" ({rel,uri}). Use ignoreUnknownKeys and a loose model.
- The 422 body has two shapes: Laravel validation gives errors:{field:[msgs]}, Firefly ValidationException gives errors:{"field":"Field is invalid"} (string). Parse `errors` as JsonElement.
- `about.api_version` equals the app version string ("6.7.15") in 6.7.x. config('firefly.api_version') = 2.1.0 is unused. Do version checks on `data.version`.
- Retrofit baseUrl must end with `/api/v1/`, and endpoint paths must have no leading slash, or a sub-path install (e.g. https://host/firefly) breaks. Strip a pasted /api/v1 from the user's URL.
- Android API 28+ blocks cleartext by default. Plain-HTTP LAN servers need a network_security_config opt-in, and user-installed CAs need `<certificates src="user"/>` (API 24+ trusts only system CAs by default).
- PAT bypasses Firefly 2FA by design (the api middleware group has no MFA check). Protect it on the device: Keystore encryption, exclude from backup, biometric app lock.
- Docs still say 'Options > Profile > OAuth'. In 6.7.x the PAT UI is at /profile/oauth, titled 'Remote access and tokens'.

### Unverified
- The OAuth2 Authorization Code + PKCE flow was not exercised end-to-end against a live 6.7.15 server. The flow is derived from the source (Passport 13.12, league 9.5, Firefly routes/OAuthController) and from Abacus working after issue #12243.
- Whether custom URI schemes containing dots or hyphens (e.g. cz.example.app://) pass Firefly's `url:<protocols>` validation. A plain lowercase alphanumeric scheme is recommended.
- Exact `expires_in` value returned by /oauth/token (expected ~31536000 s for the P1Y default).
- That the /oauth/token 'throttle' middleware uses Laravel's default limit of 60 requests/min. The route shows `throttle` with no parameters; the default values were not opened in the Laravel source.
- That OAuth fails under remote_user_guard *because* Passport's AuthorizationController requires a StatefulGuard. The failure itself is stated in the docs; the cause is my inference.
- Token invalidation on APP_KEY change, inferred from OAuthKeys::restoreKeysFromDB deleting undecryptable keys. Not tested.
- Authelia `access_control` bypass rule syntax for /api/ (Authelia documentation, not Firefly docs). Not verified here.
- Android network_security_config `<domain>` with an IP-address literal (e.g. 192.168.0.107). The Android docs page does not state that IP literals are supported in domain-config, hence the base-config recommendation.
- Feature-matrix cells marked '?' (FireFlow, Firefly-Pico, parts of Abacus/Photuris). These apps do not document those features in the README/manifest files read. FireFlow is described only by the Firefly docs page.
- Waterfly III 'no offline mode' is inferred from the absence of a local-DB dependency in pubspec.yaml, not from an explicit statement.
- Whether Photuris III still works with Firefly ≥6.6 (UUID OAuth client IDs, invalidated tokens). Its last release is 2022 and it is likely broken or unmaintained.
- The effect of TRUSTED_PROXIES on absolute `links` URLs in API responses is inferred from Laravel URL generation, not tested.
- No official OpenAPI file exists for exactly 6.7.15. The latest 6.7.x spec in firefly-iii/api-docs is v6.7.8.

### Sources
- https://docs.firefly-iii.org/references/firefly-iii/third-parties/apps/ (read via https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/third-parties/apps.md; docs site returned 403 to WebFetch)
- https://docs.firefly-iii.org/how-to/firefly-iii/features/api/ (raw: .../docs/docs/how-to/firefly-iii/features/api.md)
- https://docs.firefly-iii.org/how-to/firefly-iii/advanced/authentication/ (raw: .../how-to/firefly-iii/advanced/authentication.md)
- https://docs.firefly-iii.org/references/firefly-iii/api/ and /references/firefly-iii/api/specials/
- https://docs.firefly-iii.org/explanation/more-information/security/ (TLS, Encryption sections)
- https://docs.firefly-iii.org/references/faq/install/ (TLS, https, reverse proxy, 431 errors, oauth keys)
- https://docs.firefly-iii.org/references/faq/docker/ (TRUSTED_PROXIES, links refer to http, Authentik)
- https://docs.firefly-iii.org/references/faq/firefly-iii/using/ (APP_URL host header)
- https://docs.firefly-iii.org/how-to/data-importer/how-to-configure/ (Authelia: PAT only)
- https://docs.firefly-iii.org/explanation/data-importer/introduction/ (remote user auth: PAT only)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/bootstrap/app.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/auth.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/passport.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/firefly.php (valid_url_protocols L258, version L83, api_version L85)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/trustedproxy.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/.env.example
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Providers/AppServiceProvider.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Providers/AuthServiceProvider.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Middleware/AcceptHeaders.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Middleware/CatchBlockedUsers.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Exceptions/Handler.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Exceptions/BadHttpHeaderException.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/System/AboutController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Attachment/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Attachment/ShowController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Controllers/Profile/OAuthController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/System/OAuthKeys.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Authentication/RemoteUserGuard.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/UserTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Binder/DynamicConfigKey.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/resources/views/settings/configuration/index.blade.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/resources/lang/en_US/firefly.php (oauth_tokens, profile_oauth_clients_external_auth, profile_oauth_confidential, setting_valid_url_protocols)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/api.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/web.php (oauth routes L32-68, profile/oauth L877)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/database/migrations/2026_04_13_185808_migrations_04_2026.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/changelog.md (v6.6.0, v6.6.1, v6.6.2, v6.7.1, v6.7.5, v6.7.12)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/composer.lock (laravel/passport v13.12.0, league/oauth2-server 9.5.0, laravel/framework v13.45.0)
- https://github.com/laravel/passport/blob/v13.12.0/src/Passport.php
- https://github.com/laravel/passport/blob/v13.12.0/src/PassportServiceProvider.php
- https://github.com/laravel/passport/blob/v13.12.0/routes/web.php
- https://github.com/laravel/passport/blob/v13.12.0/src/ClientRepository.php
- https://github.com/laravel/passport/blob/v13.12.0/src/Http/Controllers/AuthorizationController.php
- https://github.com/thephpleague/oauth2-server/blob/9.5.0/src/Grant/AuthCodeGrant.php
- https://github.com/laravel/framework/blob/v13.45.0/src/Illuminate/Http/Middleware/TrustProxies.php
- https://github.com/firefly-iii/api-docs/blob/main/dist/firefly-iii-v6.7.8-v1.yaml (securitySchemes, X-Trace-Id, UnauthenticatedResponse)
- https://github.com/firefly-iii/firefly-iii/issues/12243 (custom redirect scheme must be added to Allowed URL protocols)
- https://github.com/firefly-iii/firefly-iii/releases/latest (v6.7.15)
- https://github.com/dreautall/waterfly-iii (README.md, FAQ.md, lib/auth.dart, android/app/src/main/AndroidManifest.xml, res/xml/network_security_config.xml, pubspec.yaml)
- https://github.com/victorbalssa/abacus (README.md, .github/HELP.md)
- https://github.com/emansih/FireflyMobile (README.md, wiki Authentication, app/src/main/AndroidManifest.xml)
- https://github.com/cioraneanu/firefly-pico/blob/main/readme.md
- https://github.com/mcardielo/fireflyiii-pwa (README.md)
- https://github.com/Muffy0906/firefly-money (README.md)
- https://github.com/VCodeRuss/ledgerly (README.md)
- https://github.com/davidschlachter/lychnos (README.md)
- https://developer.android.com/privacy-and-security/security-config
- Local read-only samples: C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/{about,about_user,currencies_primary,currencies_native,bills,subscriptions,accounts_*,transactions}.json (shapes only)


---

# Reviewer corrections (take precedence)

- **Claim:** Auth spec (section B.4) says the Retrofit baseUrl is `<base>/api/v1/` and endpoint paths have no leading slash. The write spec (section 9) and the chart spec (section 6) declare paths as `@POST("api/v1/transactions")` and `@GET("api/v1/chart/...")`.
  **Correction:** These two conventions contradict each other. Combined, they produce `/api/v1/api/v1/...` and every call returns 404. Pick one: baseUrl = normalized `<server>/api/v1/`, and every interface path relative without the prefix (`transactions`, `chart/account/overview`, `autocomplete/accounts`, `insight/{kind}/{group}`). This also keeps sub-path installs working.
  _Source:_ The three specs themselves, plus Retrofit relative-URL resolution.
- **Claim:** Auth spec (section D) says `page` and `limit` are clamped to 1..65536 everywhere. The budget spec mixes both behaviours.
  **Correction:** Clamping applies only to legacy-parameter endpoints (`/transactions` up to v6.7.24, `/currencies`, `/budgets`, `/categories/{id}/transactions` and similar), via `Controller::getParameters`. Endpoints that use `PaginationRequest` are different. These are `/accounts`, `/accounts/{id}/transactions`, `/search/transactions`, `/subscriptions/{id}/transactions` and `/autocomplete/accounts` (via `AutocompleteApiRequest`). On them, `limit` and `page` are validated `numeric|min:1|max:131337`; out of range gives 422 and `limit` is not clamped. Only `page` is clamped to 65536 afterwards. A missing or 0 `limit` falls back to the `listPageSize` preference (50 here). Always send an explicit `limit` between 1 and 200.
  _Source:_ v6.7.15 app/Api/V1/Requests/PaginationRequest.php (rules() and withValidator()); app/Api/V1/Controllers/Controller.php getParameters() (clamp 1..2**16); app/Api/V1/Requests/Autocomplete/AutocompleteApiRequest.php (aggregates PaginationRequest)
- **Claim:** Budget spec (section 0) says any Accept value other than `application/json` or `application/vnd.api+json` raises `BadHttpHeaderException`.
  **Correction:** A missing Accept header and `*/*` both pass. `AcceptHeaders` allows `application/x-www-form-urlencoded`, `application/json`, `application/vnd.api+json`, `application/octet-stream` and `*/*`. Laravel's `accepts()` returns true when there is no Accept header. These requests do not get a 406, but `expectsJson()` is false for them, so errors come back as HTML or redirects (validation gives a 302). `application/octet-stream` and form-urlencoded pass the middleware but then fail the controller check, which returns 406 "Sorry, Accept header ... is not something this endpoint can provide." JSON error rendering depends on the first (preferred) Accept entry, as the auth spec says. Always send exactly `Accept: application/json`.
  _Source:_ v6.7.15 app/Http/Middleware/AcceptHeaders.php ($accepts list incl. '*/*'); app/Api/V1/Controllers/Controller.php L96-99; app/Exceptions/Handler.php L105-187 (expectsJson branches, invalid() redirect at L291)
- **Claim:** Auth spec (section B.3) says `X-Trace-Id` must be a lowercase UUID v4, and its interceptor sends a random one on every request.
  **Correction:** The regex is case-insensitive (`/i`) and accepts any 8-4-4-4-12 hex string, not only v4. An empty or whitespace-only value is ignored. Sending one is optional and gives the client nothing. Either omit it, or send `UUID.randomUUID().toString()`.
  _Source:_ v6.7.15 app/Http/Middleware/AcceptHeaders.php: preg_match('/^[a-f\d]{8}(-[a-f\d]{4}){4}[a-f\d]{8}$/i', trim($uuid))
- **Claim:** Read spec marks as UNVERIFIED that `/accounts/{id}/transactions` reads `types` (plural) and defaults to `all`, saying the samples do not include this endpoint.
  **Correction:** This is verified in code and by a live sample. `scratchpad/api/account_tx.json` (request `accounts/1/transactions?start=2026-12-01&end=2026-12-10&limit=2`, no `types`) contains a `reconciliation` split (group 634). That confirms the default `all`.

In code, `ObjectTypeApiRequest` reads `convertString('types','all')`, and `Account\ListController::transactions` reads that attribute. `Bill\ListController` (`/subscriptions/{id}/transactions`) uses the same request, so it is plural with default `all`. Budget, Category and Tag `ListController::transactions` and `Transaction\ShowController::index` read the singular `$request->input('type') ?? 'default'`.

Sending both `types=default&type=default` is safe on every endpoint. On the plural endpoints `types` is validated, so an unknown value gives 422. On the singular endpoints an unknown value silently falls back to `all` (`/transactions` since v6.7.25: 422, and nothing without `type`).
  _Source:_ v6.7.15 app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php; app/Api/V1/Requests/Generic/PaginationDateRangeRequest.php; app/Api/V1/Controllers/Models/{Account,Bill,Budget,Category,Tag}/ListController.php; app/Api/V1/Controllers/Models/Transaction/ShowController.php L58; sample account_tx.json
- **Claim:** Read spec marks as UNVERIFIED (source-derived only) that `/summary/basic` filters by `code` rather than `currency_code`, and that an empty result is `[]`.
  **Correction:** Confirmed in code. `BasicRequest` aggregates `SameDateRangeRequest` (required) and `Models\TransactionCurrency\CurrencyCodeRequest`, whose only rule is `'code' => 'exists:transaction_currencies,code'`. `BasicController::basic` keeps entries where `'' === $code || $code === $entry['currency_code']` and returns `response()->json($return)`. With no match, `$return` is a PHP empty array, which serializes as `[]`. `currency_code` is ignored.
  _Source:_ v6.7.15 app/Api/V1/Requests/Summary/BasicRequest.php; app/Api/V1/Requests/Models/TransactionCurrency/CurrencyCodeRequest.php; app/Api/V1/Controllers/Summary/BasicController.php L98-121
- **Claim:** Read spec (section 8) gives a pagination caveat (not observed live): deduplicate by `data[].id` and fetch `/transactions/{id}` for the full group.
  **Correction:** The core claim is verified. `GroupCollector::getGroups` sets `total` to the number of journal rows. When there is no sort or post-filter, it slices those rows (offset = (page-1)*limit) before `parseArray` groups them into groups. `withAPIInformation` joins accounts, category, budget and bill but not tags, so one row equals one journal.

Two additions:
(1) Rows are ordered by date DESC, order ASC, id DESC, so splits of one group can interleave with other groups that share the date. One group can therefore appear on non-adjacent pages, each time with a subset of its splits. Deduplication alone keeps only a partial group. Merge splits by group id and `transaction_journal_id`, or refetch `/transactions/{id}` for any group with a non-null `group_title`.
(2) This applies to every collector-backed list: `/transactions`, `/accounts/{id}/transactions`, the budget, category, tag and subscription transaction lists, and search.
  _Source:_ v6.7.15 app/Helpers/Collector/GroupCollector.php L451-506 (getGroups, getPaginatedGroups), L744-758 (withAPIInformation), L836+ (parseArray)
- **Claim:** Read spec (section 12) sets the version gate at `version` ≥ 6.3.0.
  **Correction:** Every spec was derived only from v6.7.15, and several behaviours changed inside 6.x:
- `type` vs `types` changed on the account transactions endpoint in 6.5.x and again later.
- Budget-limit `spent.currency_id` became a string in 6.7.12.
- The PUT "no update means no delete" safeguard arrived in 6.7.12.
- Piggy banks became multi-account in 6.2.0.

Hard-fail below 6.3.0. Show a persistent "untested server version" warning outside the tested 6.7.12–6.7.x range. Compare `data.version`, not `config('firefly.api_version')`.
  _Source:_ Changelog references cited in the write, read and budget specs; v6.7.15 about.json sample (version = api_version = 6.7.15)
- **Claim:** The specs give three different kotlinx `Json` configurations. The write spec has `isLenient = true`. The read, chart and budget specs use `coerceInputValues = true` without lenient mode, and the chart spec says unquoted numbers make String decoding throw.
  **Correction:** Use one shared instance: `Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true; isLenient = true }`. With `isLenient`, `String` fields accept JSON numbers, both in streaming decoding and in `decodeFromJsonElement`. That covers summary `monetary_value`, SumEntry `currency_id` (an int in budgets, categories and available budgets) and integer ids inside preference data. Keep `PhpStringMapSerializer` for `entries`/`pc_entries`, because `[]` vs `{}` is a structural difference that lenient mode does not fix. With `explicitNulls = false` you cannot send `null`. On PUT, send `""` to clear a value. That works because `ConvertEmptyStringsToNull` is in the global middleware.
  _Source:_ kotlinx.serialization lenient semantics (library behaviour, not Firefly); v6.7.15 bootstrap/app.php L85-86 (TrimStrings and ConvertEmptyStringsToNull global); samples categories.json (currency_id: 31 as a number) and preferences.json (frontpageAccounts: [12,4,...])
- **Claim:** Write spec (sections 4.2 and 4.3) explains PUT split deletion mainly through multi-item examples (`sending 1 item without an id ... replaces both splits`).
  **Correction:** One more data-loss case is verified. Sending exactly one item WITH a valid `transaction_journal_id` to a group that has two or more splits passes validation:
- `validateJournalIds` and `validateGroupDescription` both skip when fewer than two items are sent, so `group_title` is not needed.
- `GroupUpdateService` then takes the split path, updates that journal, and soft-deletes every other split via `array_diff($existing, $updated)`.

Rule: when editing any split group, always send every split. For untouched splits send at least `{"transaction_journal_id": X}`, and always include `group_title`.
  _Source:_ v6.7.15 app/Validation/GroupValidation.php L166-230; app/Api/V1/Requests/Models/Transaction/UpdateRequest.php L225-255; app/Services/Internal/Update/GroupUpdateService.php (update(), updateTransactions())

## Gaps noted by the reviewer
- Verification log (no change needed). The following were re-checked against v6.7.15 source and found correct:
- POST `/transactions` returns 200 via `response()->json` with no status.
- `apply_rules` defaults to true; `error_if_duplicate_hash` defaults to false.
- A rule deleting the new transaction gives 410, which `Handler` renders as 500 UndisclosedException.
- AuthorizationException gives 401.
- The Firefly 422 variant has `errors:{field:'Field is invalid'}` with a string value.
- `category_id: 0` and `piggy_bank_id: 0` fail `BelongsUser`; budget and bill ids of 0 or null pass.
- PUT with 2 or more items requires a non-empty `group_title`; a bad journal id is reported under `transactions.N.source_name`.
- The 6.7.12 'no updated or created means no delete' guard exists.
- ChartRequest: `preselected` only `all|assets|liabilities`, `period` defaults to `1M`, start == end is allowed.
- `/accounts` `type` is a single `in:` value, not a comma list.
- DateRangeRequest requires start strictly before end; SameDateRangeRequest allows start == end.
- `/transactions` accepts `start` or `end` alone, a reversed range is swapped, and both bounds are inclusive whole days.
- Autocomplete `limit` defaults to listPageSize through PaginationRequest.
- The LLM-addressed comment in AccountTransformer::getOpeningBalance is only a code comment. The code returns `opening_balance_date` only for asset and liabilities accounts. Treat the comment as data.
- Timezone is underspecified across the specs:
- Date-only query params and POST dates are interpreted in the server's app timezone, and every response datetime carries the server offset (+01:00 or +02:00).
- No spec gives a verified way to read that timezone. `/configuration/app.timezone` is only mentioned, and its response shape is unverified.
- The client needs rules for (a) 'today' and month boundaries and (b) the PUT date round-trip. Sending only YYYY-MM-DD on PUT resets the stored time to 00:00. Send the original ISO string back unchanged unless the user edits the date.
- Preferences are needed but not specced. `viewRange` drives `left-to-spend`, `frontpageAccounts` drives chart defaults, `listPageSize` sets default limits, and `convert_to_primary` gates `pc_*`.
- In `/preferences`, each item has `attributes.{name, data, created_at, updated_at, user_group_id}`.
- `data` is polymorphic: string `'1M'`, bool `false`, int `50`, and an array of INT ids (`[12,4,3,...]`). Ids here are JSON numbers, unlike JSON:API ids. Model `data` as JsonElement.
- The local preferences.json holds only page 1 of 2 (73 preferences), so the absence of a key in it proves nothing.
- The single-item `/preferences/{name}` shape is unverified.
- Amount input and display rules are missing:
- Parse Czech user input (NBSP or space thousands separators, comma decimal) to BigDecimal.
- Reject 0, negative values and values ≥ 10019092020.
- Scale to `currency_decimal_places` and send `toPlainString()` with a dot.
- For display, round the 12-decimal server strings. The server rounding mode is not specified, so pick HALF_UP and use it consistently.
- Format with Locale cs-CZ.
- Specify how to sum split amounts per currency without Double.
- Sign derivation per context is only sketched. Amounts are always positive, so for an account screen the sign must be derived from `source_id` and `destination_id` relative to the viewed account. That includes `reconciliation` (its direction depends on which side is the Reconciliation account) and `opening balance`. Both appear in account history because `types` defaults to `all`. Liability sign conventions (current_balance, debt_amount, liability_direction) are completely unverified because the user has no liability data. The net-worth chart must not hard-code them.
- No 'single source of truth' table exists for the three-plus vocabularies:
- Account type filter keys in requests (`asset`, `liabilities`, ...).
- Short account `type` in responses (`asset`, `liabilities`, `initial-balance`).
- Full split `source_type`/`destination_type` names (`Asset account`, ...).
- Transaction type for writes (`withdrawal`, `opening-balance`), in responses (`opening balance`, `liability credit`) and as list filter keys (`default`, `opening_balance`, `special`).
An implementer needs one mapping table and enums with an unknown fallback.
- Per-endpoint parameter matrix is missing. Implementers need a single table showing, for each endpoint:
- `type` vs `types`;
- strict start < end (DateRangeRequest: accounts, account transactions, categories index, budget-limits, available-budgets, subscriptions, chart/budget, chart/category) vs same-day allowed (summary/basic, chart/account, chart/balance, insight);
- dates validated vs silently ignored (budgets index, `/transactions`);
- the 1970-01-03..2038-01-16 date window (affects 'all time' charts);
- `limit` clamped vs validated (1..131337, 422).
- Retries and idempotency are not covered at the HTTP-client level. OkHttp's `retryOnConnectionFailure` can transparently re-send a POST on a stale pooled connection, and Firefly POSTs are not idempotent.
- Always send `error_if_duplicate_hash: true` on user-initiated creates.
- Persist the exact JSON for any app-level retry (the hash covers the full normalized split including the time).
- Treat 'Duplicate of transaction #N.' as success.
- After a write, the client has no specified refresh strategy:
- After POST, PUT or DELETE, refetch accounts, summary, charts and budget data.
- Server-side balance and chart caches (Steam CacheProperties, Preferences::mark) were not verified to invalidate immediately.
- Rules (`apply_rules` defaults to true) may change the stored transaction, so render from the response, not from the submitted form.
- Account-history pages shift when new rows are inserted; reset paging on pull-to-refresh.
- Proxy, HTML and parse-failure mapping is incomplete:
- The live server is plain HTTP (`http://192.168.0.107:30105`), so `network_security_config` cleartext opt-in is required for the MVP.
- Absolute `links` URLs are `http://` and must never be followed.
- Nginx Proxy Manager 502 pages and Authelia 302s come back as HTML. With redirects disabled, map 3xx, `text/html` and kotlinx `SerializationException` to one 'wrong URL / proxy login / server not Firefly' error. Do not report them as generic network failures.
- Search input escaping is unspecified. Free text typed by the user containing `:` or `"` (e.g. 'type:' or 'amount:') is parsed as operators. An unparsable query gives 500 (read spec). The client needs a rule: wrap free text in `description_contains:"..."`, escape or strip `"`, and map a 500 on `/search/transactions` to 'invalid search query'. Firefly's quote-escaping semantics remain UNVERIFIED.
- Error-key mapping beyond transactions is not specced. Piggy-bank PUT errors land on `accounts.N.current_amount`. A duplicate budget limit throws FireflyException 200027, which by Handler logic becomes 500 'Internal Firefly III Exception: 200027 ...', not 422. Category, budget and subscription writes produce plain field keys. Firefly 422 bodies may have an `errors` object or the string variant, and attachment upload returns `[]` on 422. One tolerant `ErrorBody(message, exception, errors: JsonElement?)` parser with per-screen key mapping is needed.
- Missing coverage for P1 features listed in the auth spec baseline:
- Attachments: the create step (`POST /api/v1/attachments` with filename, `attachable_type` = TransactionJournal and `attachable_id` = journal id) before `/upload` is not specced.
- Account create and edit is not specced.
- 'Duplicate transaction' should be a client-side copy into POST with a fresh date. Note that the hash would otherwise match the original if `error_if_duplicate_hash` is on and nothing changed.
- Number-vs-string catalogue for models:
- Strings: JSON:API `data.id`, split and account ids, `currency_id`, `user`, `user_group`, autocomplete ids, PaidDate ids.
- Numbers: pagination fields, `order`, `*_decimal_places`, insight `*_float`, `yAxisID`, tag `latitude`/`longitude`, SumEntry `currency_id` in budgets, categories and available budgets, preference `data` ids.
- Both: SumEntry `currency_id` in budget limits is a string. Summary `monetary_value` is a string, though the spec says number.
- Request bodies accept numeric ids as either strings or ints (Laravel `numeric`), so send strings consistently.
