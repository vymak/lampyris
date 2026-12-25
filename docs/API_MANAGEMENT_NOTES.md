# Firefly III management API notes (verified for v6.7.15)

Write APIs for accounts, object groups, piggy banks, categories, tags, budgets + limits, subscriptions, rules + rule groups and recurrences. Source research at tag v6.7.15; nothing was written to a live server. The reviewer corrections at the end OVERRIDE anything above them.


---

# Recurring transactions (recurrences) – Firefly III v6.7.15 REST API: list/show/create/update/delete, transactions list, trigger, repetition and occurrence semantics

# Recurring transactions (`/api/v1/recurrences`): Firefly III v6.7.15

All claims come from source code at tag `v6.7.15`, unless marked otherwise. `SRC` = `https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/`. "Code-reading" means the behaviour was derived from the code but not run against a server. Nothing was sent to the user's server.

## 0. Routes
Source: `SRC/routes/api.php` L530-549.

| Method | Path | Handler | Success |
|---|---|---|---|
| GET | `/api/v1/recurrences` | ShowController@index | 200 list |
| POST | `/api/v1/recurrences` | StoreController@store | 200 single |
| GET | `/api/v1/recurrences/{id}` | ShowController@show | 200 single |
| PUT | `/api/v1/recurrences/{id}` | UpdateController@update | 200 single |
| DELETE | `/api/v1/recurrences/{id}` | DestroyController@destroy | 204 |
| GET | `/api/v1/recurrences/{id}/transactions` | ListController@transactions | 200 transactions list |
| POST | `/api/v1/recurrences/{id}/trigger` | TriggerController@trigger | 200 transactions list (**exists in 6.7.15**) |

- There is no PATCH route.
- `{id}` is resolved by `Recurrence::routeBinder`, which only looks at the authenticated user's recurrences. Anything else returns 404 (`SRC/app/Models/Recurrence.php`).
- A related route also exists: `GET /api/v1/currencies/{code}/recurrences`.

## 1. Read model (GET list, GET single, POST and PUT responses)
Built by `SRC/app/Transformers/RecurrenceTransformer.php` and `SRC/app/Support/JsonApi/Enrichments/RecurringEnrichment.php`. The live sample `recurrences.json` matches this shape.

`data.type = "recurrences"`, `data.id` is a string. `attributes`:

| field | JSON type | notes |
|---|---|---|
| created_at, updated_at | ATOM string | |
| type | `"withdrawal"`, `"deposit"` or `"transfer"` | |
| title | string | |
| description | string | Can be `""`. This is the recurrence's own description, not the description of the transactions it creates. |
| first_date | ATOM string | Midnight in server time zone, e.g. `...T00:00:00+01:00`. Treat as a LocalDate. |
| latest_date | ATOM or null | Read-only. The weekend-adjusted date of the last occurrence the **cron** created. `null` if it never fired. |
| repeat_until | ATOM or null | |
| nr_of_repetitions | int or null | `null` when the stored value is 0 (meaning not limited by count). |
| apply_rules, active | bool | |
| notes | string or null | |
| repetitions | array of Repetition | |
| transactions | array of RecurrenceTx | |

The resource also has `links: {"self": "<url>", "0": {"rel": "self", "uri": "/recurring/{id}"}}`. The key `"0"` is numeric, so model `links` as a `JsonObject` or ignore it.

**Repetition** (read):
- `id` (string), `created_at`, `updated_at`
- `type` (`daily|weekly|ndom|monthly|yearly`)
- `moment`: always a string, e.g. `""`, `"3"`, `"24"`, `"2,3"`, `"2026-10-01"`
- `skip` (int), `weekend` (int 1–4)
- `description`: generated text in the **user's language** (Czech here). Display it, don't parse it.
- `occurrences`: array of ATOM strings at midnight. See §8.

**RecurrenceTx** (read):
- `id` (string). This is the recurrence-transaction id, not the recurrence id.
- `description`
- `amount`: string with 12 decimals
- `foreign_amount`: string, `""` (recurrences created in the web UI) or null
- `currency_id` (string) plus `currency_name`, `currency_code`, `currency_symbol`, `currency_decimal_places` (int)
- `primary_currency_*`
- `pc_amount`, `pc_foreign_amount`: null unless the "convert to primary currency" preference is on
- `foreign_currency_id` (string or null) plus `foreign_currency_name`, `_code`, `_symbol`, `_decimal_places` (all nullable)
- `source_id` (string), `source_name`, `source_iban` (`""` or null), `source_type` (e.g. `"Asset account"`)
- `destination_*`: same fields as source. The type can be `"Cash account"`.
- `tags`: array of strings
- `category_id` and `category_name`, `budget_id` and `budget_name`, `piggy_bank_id` and `piggy_bank_name`, `subscription_id` and `subscription_name`: all string or null
- `object_has_currency_setting`: always true

Kotlin: make every field nullable and set `ignoreUnknownKeys = true`.

## 2. GET /api/v1/recurrences
- Query parameters: `limit` and `page` only. There is no type or active filter, so filter on the client.
- Order: `active` DESC, then transaction type id ASC, then `title` ASC (`RecurringRepository::get`).
- `meta.pagination` and `links` (`self`, `first`, `next`, `last`) are correct for this endpoint.

## 3. GET /api/v1/recurrences/{id}
Returns `{data: Recurrence}`. Returns 404 if the recurrence is not the user's or was deleted.

## 4. POST /api/v1/recurrences (create)
Sources: `SRC/app/Api/V1/Requests/Models/Recurrence/StoreRequest.php` (rules L78-117, withValidator L121-136, getAll L57-73), `SRC/app/Validation/RecurrenceValidation.php`, `SRC/app/Support/Request/GetRecurrenceData.php`, `SRC/app/Factory/RecurrenceFactory.php`, `SRC/app/Services/Internal/Support/RecurringTransactionTrait.php`.

### 4.1 Top-level fields
| field | type | req | rules / notes |
|---|---|---|---|
| type | string | **yes** | `withdrawal`, `transfer` or `deposit`, lowercase |
| title | string | **yes** | 1–255 chars. Must be unique among the user's non-deleted recurrences. Exact match, so case-sensitive on PostgreSQL (`FireflyValidator::validateUniqueObjectForUser`). |
| description | string | no | 1–32768 chars. **Not nullable**: `""` or `null` returns 422 because of ConvertEmptyStringsToNull. **Omit it when empty** (the server then stores `""`). |
| first_date | `"YYYY-MM-DD"` | **yes** | Rule is only `date`. **The API does not require a future date.** OpenAPI and the docs say "must be after today", but only the web form enforces `after:today` (`SRC/app/Http/Requests/RecurrenceFormRequest.php` L163). Send exactly 10 characters, see gotcha G9. |
| repeat_until | `"YYYY-MM-DD"` or null | conditional | See 4.2 |
| nr_of_repetitions | int or null | conditional | 1–255. See 4.2 |
| apply_rules | bool | no | Default true. IsBoolean also accepts 0, 1, "true", "false". **See G7.** |
| active | bool | no | Default true |
| notes | string | no | Newlines are kept on create |
| repetitions | array | **yes, at least 1** | `validateOneRepetition` |
| transactions | array | **yes, at least 1** | `validateOneRecurrenceTransaction` |

### 4.2 End condition: choose exactly one mode
Source: `validateRecurringConfig` and `validateRecurrenceRepetition`.

| Mode | What to send |
|---|---|
| Forever | `"repeat_until": null` as an **explicit** JSON null. Omit `nr_of_repetitions` or send it as null. |
| Until a date | `"repeat_until": "YYYY-MM-DD"`. Omit `nr_of_repetitions` or send it as null. |
| N times | `"nr_of_repetitions": N` and **leave the `repeat_until` key out entirely**. |

These return 422 (message: "Require either a number of repetitions, or an end date (repeat_until). Not both."):
- Both keys left out.
- `nr_of_repetitions: N` together with `"repeat_until": null`. The server turns the null into `new Carbon(null)`, which is "now", so it counts as a date.
- `nr_of_repetitions: 0` (fails `min:1`).

OpenAPI lists `repeat_until` as required, which does not match this code.

### 4.3 Repetition item
| field | type | req | rules |
|---|---|---|---|
| type | string | **yes** | `daily`, `weekly`, `ndom`, `monthly` or `yearly` |
| moment | **JSON string** | depends on type | Rule `string` with at most 10 chars. A JSON number such as `24` returns 422. Valid formats are in §7. |
| skip | int | no | 0–31, default 0 |
| weekend | int | no | 1–4, default 1. **Not nullable on create**: `null` returns 422. |

### 4.4 Transaction item
`GetRecurrenceData::getSingleTransactionData` only keeps these keys:
- `id`
- `amount`, `description`
- `currency_id`, `currency_code`
- `foreign_amount`, `foreign_currency_id`, `foreign_currency_code`
- `source_id`, `destination_id`
- `budget_id`, `category_id`, `piggy_bank_id`, `bill_id`
- `tags`

**Every other key is validated but then thrown away**: `source_name`, `destination_name`, `budget_name`, `category_name`, `piggy_bank_name`, `subscription_id`, and any per-item `type`.

| field | type | req | rules / effect |
|---|---|---|---|
| description | string | **yes** | 1–255 chars. Used as the description of every generated transaction. |
| amount | decimal string | **yes** | Must be greater than 0. No scientific notation. Use a dot as the decimal separator (`IsValidPositiveAmount`). |
| currency_id or currency_code | string | no | Must exist. If both are left out, the user group's **primary currency (CZK)** is used. Send the currency of the asset-side account. |
| foreign_amount | decimal string or null | no | If it is greater than 0, you must also send `foreign_currency_id` or `foreign_currency_code`. Sending a foreign currency with no foreign amount, or an amount of 0, returns 422 (`CurrencyValidation`). |
| foreign_currency_id or foreign_currency_code | string or null | conditional | See the row above. |
| source_id | numeric string | **effectively yes** | Must belong to the user. Names are ignored. Use IDs only. |
| destination_id | numeric string | **effectively yes** | Same as `source_id`. Use the user's cash account ID for cash. |
| budget_id | string or null | no | Must exist and belong to the user. `null` or `"0"` means no budget. |
| category_id | string or null | no | Must exist and belong to the user. `"0"` returns 422 because BelongsUser rejects 0. `null` means no category. **A name does not work**: create the category first and send its ID. |
| piggy_bank_id | string or null | no | Must exist and belong to the user. The piggy-bank event is created later by the journal factory. |
| bill_id | string or null | no | **The subscription link.** `subscription_id` as an input key is ignored in 6.7.15, even though responses return `subscription_id`. `bill_id` is not covered by the validation rules. The factory only looks up the user's own subscriptions, so an unknown ID is silently not linked. |
| tags | array of strings | no | On create, `[]` returns 422 (`min:1`) and `null` triggers a PHP warning, likely a 500 (G12). **Leave it out when there are no tags.** Blank strings are removed. |

Allowed account types (`SRC/config/firefly.php` `source_dests` L777-796; validated by `validateAccountInformation`):

| type | source | allowed destinations |
|---|---|---|
| withdrawal | Asset | Expense, Loan, Debt, Mortgage, Cash |
| withdrawal | Loan, Debt or Mortgage | Expense, Cash |
| deposit | Revenue or Cash | Asset, Loan, Debt, Mortgage |
| deposit | Loan, Debt or Mortgage | Asset |
| transfer | Asset | Asset |
| transfer | Loan, Debt or Mortgage | Loan, Debt, Mortgage |

When both accounts are Asset or Liability accounts in different currencies (create only):
- `amount` must be in the source account's currency.
- `foreign_amount` plus a foreign currency **equal to the destination account's currency** are required (`TransactionValidation::sanityCheckForeignCurrency`).

### 4.5 Validation order and response
- Order of the after-validators: config, at least one transaction, at least one repetition, `repeat_until`/`nr` exclusivity, moment, foreign currency, accounts. The foreign-currency and account checks are skipped while earlier errors exist, so 422s can arrive in waves.
- Typical error keys: `repeat_until`, `nr_of_repetitions`, `repetitions`, `repetitions.N.type`, `repetitions.N.moment`, `transactions`, `transactions.N.source_id`, `transactions.N.destination_id`, `transactions.N.foreign_amount`.
- Success returns 200 with `{data: Recurrence}`.
- If the factory fails after validation, the recurrence is force-deleted and the server returns 500.

Example (placeholder values):
```json
{"type":"withdrawal","title":"Example","first_date":"2027-01-01","repeat_until":null,
 "apply_rules":true,"active":true,
 "repetitions":[{"type":"monthly","moment":"15","skip":0,"weekend":4}],
 "transactions":[{"description":"Example","amount":"1000.00","currency_code":"CZK",
   "source_id":"1","destination_id":"5","category_id":"12","budget_id":"3","bill_id":"7"}]}
```

## 5. PUT /api/v1/recurrences/{id} (update)
Sources: `SRC/app/Api/V1/Requests/Models/Recurrence/UpdateRequest.php` (getAll L58-80, rules L85-125, withValidator L130-148), `SRC/app/Services/Internal/Update/RecurrenceUpdateService.php`, `RecurrenceValidation::validateTransactionId` (L263) and `valUpdateAccountInfo` (L165).

### 5.1 General
- It is a partial update: keys that are present are changed, keys that are absent stay as they are.
- **`type` cannot be changed.** It is not in `getAll()`. A top-level `type` is only used to validate the accounts and is never saved. To change the type, delete the recurrence and create a new one.
- **`transactions` with at least one item is required on every PUT.** `validateTransactionId` always runs and returns 422 "Need at least one transaction." Smallest valid body: `{"active":false,"transactions":[{"id":"<rtId>"}]}`.
- `validateRecurringConfig` does **not** run on update. Only "not both non-null" is checked.
- Not atomic: the top-level fields are saved before repetitions and transactions are processed. A later 500 leaves a partial update.

### 5.2 Top-level fields
| field | behaviour |
|---|---|
| title | 1–255 chars, unique among the user's recurrences except this one. `null` returns 422. |
| description | 1–32768 chars. **Cannot be cleared**: `""` and `null` return 422. |
| first_date | Must be a date after 1970-01-02 and before 2038-01-17. No future check. `latest_date` is **not** reset. |
| repeat_until | If present: saves the value (date or null) **and sets the repetition count to 0**. `null` means forever, as long as `nr_of_repetitions` is not also set. |
| nr_of_repetitions | If present and non-zero: clears `repeat_until` and saves N. `null` is saved as 0. |
| repeat_until and nr_of_repetitions both non-null | 422 |
| apply_rules, active | bool |
| notes | Saved through `convertString`, which **removes `\r`, `\n` and `\t`**, so multi-line notes are flattened. `""` or `null` deletes the note. |

### 5.3 `transactions[]` matching
Matching is done by `id`:
- 1 stored item and 1 submitted item: `id` is optional. If you send it, it must match, otherwise 422 `transactions.0.id`.
- Fewer submitted than stored: every submitted item needs an `id`. Stored items that are not matched are **deleted**.
- At least as many submitted as stored: at most `max(1, submitted − stored)` items may lack a matching `id`. Those are **created**.
- **Bug: if a request adds or removes items, the matched items are not updated in that same request.** `updateCombination` only runs when nothing is left over on either side. Change the structure in one PUT and edit field values in a second PUT.
- A new item inside a PUT must contain `description`, `amount`, `source_id` and `destination_id`. They are read without checks, so a missing key likely gives a 500 (code-reading).

### 5.4 Per-item update (only the keys you send)
- **source_id / destination_id**: validated against the recurrence type. If you send only one side, the other side's stored value is used for validation. There is no cross-currency check on update.
- **amount**: must be positive. `null` returns 422.
- **description**: 1–255 chars.
- **foreign_amount**: `null` clears the stored foreign amount.
- **currency_id / currency_code**: an unknown value or 0 is ignored and the currency stays unchanged.
- **foreign_currency_id / foreign_currency_code**: **cannot be cleared**. `null` or 0 is ignored (code-reading).
- **budget_id, bill_id, piggy_bank_id**: `null` or `"0"` removes the link. A valid ID sets it.
- **category_id**: `null` removes it, `"0"` returns 422, a valid ID sets it.
- **tags**: the array replaces all tags. `[]` removes all tags (`min:0`, fixed in issue 12868). `null` likely gives a 500 (G12).
- These keys are ignored: `*_name`, `subscription_id`, `type`.

### 5.5 `repetitions[]`
Source: `updateRepetitions` and `matchRepetition`.
- Left out or `[]`: repetitions stay unchanged.
- Submitted count differs from the stored count: **all repetitions are deleted and recreated** from the payload. Missing values default to moment `""`, skip 0, weekend 1.
- Same count, and exactly 1 stored: that repetition is updated with the keys you sent. However, `validateRepetitionMoment` checks the raw payload, so every item **must include `type` and a valid `moment`**, otherwise 422. Send the full item `{type, moment, skip, weekend}`.
- Same count, more than 1 stored: `id` is stripped from the payload, so each item has to equal an existing repetition on every field you sent. **Any change throws a FireflyException and returns 500**, after the top-level fields were already saved.
- `weekend: null` passes validation on update but is cast to 0 and saved as 0. After that, GET fails because `RecurrenceRepetitionWeekend::from(0)` throws a ValueError (500), and weekend dates are silently dropped. **Always send 1–4.**

Response: 200 with `{data: Recurrence}`.

Examples:
- Pause: `{"active":false,"transactions":[{"id":"18"}]}`
- Change amount and day of month: `{"repetitions":[{"type":"monthly","moment":"20","skip":0,"weekend":1}],"transactions":[{"id":"18","amount":"1100.00"}]}`
- Switch to 12 repetitions: `{"nr_of_repetitions":12,"transactions":[{"id":"18"}]}`
- Switch to forever: `{"repeat_until":null,"transactions":[{"id":"18"}]}`

## 6. DELETE /api/v1/recurrences/{id}
Returns 204 with no body.

`RecurrenceDestroyService` **soft-deletes**:
- the recurrence's meta
- each recurrence transaction and its meta
- the repetitions
- the recurrence itself

What stays:
- **Transactions it already created are not deleted.** They keep their `recurrence_id` journal meta (OpenAPI says the same).
- Notes are not removed.

After deletion the title can be reused, and there is no way to undo it through the API.

## 7. Repetition `moment` formats
Sources: `RecurrenceValidation` L219-385, `CalculateRangeOccurrences`, `CalculateXOccurrencesSince`, OpenAPI `RecurrenceRepetition`.

| type | moment | meaning |
|---|---|---|
| daily | `""`, null or left out (anything else returns 422) | Every day |
| weekly | `"1"`–`"7"` | ISO weekday, 1 = Monday, 7 = Sunday |
| monthly | `"1"`–`"31"` | Day of the month. If the month is shorter, the last day of the month is used (`min(day, daysInMonth)`; docs say the same). |
| ndom | `"W,D"` | W = week of month 1–5, D = ISO weekday 1–7. `"2,3"` = 2nd Wednesday. |
| yearly | `"YYYY-MM-DD"` | Only the month and day are used; the year is ignored (OpenAPI says the same). |

- **skip** (0–31): fires on every (skip+1)-th period. 0 = every period, 1 = every other period.
- **weekend** (`SRC/app/Enums/RecurrenceRepetitionWeekend.php`, `FiltersWeekends`):
  - 1 = create on the weekend day as normal
  - 2 = skip that occurrence entirely
  - 3 = move it to the Friday before
  - 4 = move it to the Monday after
  - Moved dates are de-duplicated. For example, daily with weekend 4 turns Saturday, Sunday and Monday into a single Monday.

## 8. How occurrences are calculated and created

**Only the cron or the trigger endpoint creates transactions.**

The cron runs through `firefly-iii:cron` or `/api/v1/cron/{token}`:
- `RecurringCronjob` runs at most once every 12 hours per user (`last_rt_job_<id>`), unless forced.
- `CreateRecurringTransactions` works out occurrences from `first_date` up to the job date + 2 days. The 2 extra days catch weekend occurrences moved to Friday.
- **It creates a transaction only when an occurrence falls exactly on the job date. Missed days are never caught up.**

A recurrence is skipped when any of these is true:
- it is inactive
- `nr_of_repetitions` > 0 and the number of generated, non-deleted journals is already at that limit
- `repeat_until` is earlier than the job date
- the start date is later than the job date, where start date = `latest_date` if it is on or after `first_date`, otherwise `first_date`
- it already fired today
- a transaction already exists for that occurrence (`createdPreviously` checks the `recurrence_date` journal meta)

What the generated group looks like:
- One journal per recurrence transaction.
- Group title is null for a single transaction, or the recurrence title for split transactions.
- Note: `Created from recurring transaction ":title" (#id)`, localised.
- Journal meta: `recurrence_id`, `recurrence_total`, `recurrence_count`, `recurrence_date`.
- `latest_date` is set to the occurrence date.

`first_date` is where the schedule starts. It is not necessarily an occurrence itself. For example, monthly on the 24th with first_date 10 December gives a first occurrence on 24 December.

The `occurrences` array in the response (`RecurringEnrichment::collectRepetitions` L353-403 and `RecurringRepository::getXOccurrencesSince`/`filterMaxDate`):
- Calculation: `getXOccurrencesSince(rep, latest_date ?? first_date, now, 5)`, or 9 for daily. Both dates are shifted back 4 days first. Then the weekend rule is applied, only dates strictly after today and on or before `repeat_until` are kept, and the list is cut to the number of remaining repetitions.
- Result: **up to 5 future dates (up to 9 for daily). There can be fewer, and today's occurrence is never in the list.**
- The list is **not filtered by `active`**.
- When `latest_date` is set, the list is calculated from `latest_date`, so it can show dates before a `first_date` that was moved later. The cron will not create those. **Client: hide occurrences for inactive recurrences and drop dates earlier than `first_date`.**
- `nr_of_repetitions` counts the existing, non-deleted generated journals. Deleting a generated transaction frees a slot.

## 9. GET /api/v1/recurrences/{id}/transactions
Source: `ListController`.
- Query: `limit`, `page`, `start` and `end` (`YYYY-MM-DD`, send both), `type` (TransactionTypeFilter; default `default`).
- Returns a `TransactionArray` (`type: "transactions"`) with the groups whose journals have `recurrence_id` = id, excluding deleted ones.
- Each split includes `recurrence_id`, `recurrence_total` and `recurrence_count`.
- **Bug: the pagination links point to `/api/v1/transactions?...`** because the paginator path is set to `api.v1.transactions.index`. Build page URLs yourself instead of following `links.next`.

## 10. POST /api/v1/recurrences/{id}/trigger ("create now")
Sources: `TriggerController`, `SRC/app/Api/V1/Requests/DateRequest.php`, OpenAPI `triggerRecurrenceRecurrence`.

**Request**
- Send the query parameter `date=YYYY-MM-DD`, between 1970-01-02 and 2038-01-17. A value in the JSON body is also read, but OpenAPI documents the query parameter.
- `date` is **required in practice**. The rule is not enforced because `ApiRequest::$required` is `''`, but the controller calls `$date->format()`, so a missing date gives a 500.

**What it does**
- Runs the same job for this recurrence only, with job date = `date` and `force = false`. It creates a transaction only under the same conditions as §8. In particular, `date` must exactly equal an occurrence (weekend-adjusted) and be on or after `max(first_date, latest_date)`.
- The created journal's date is then **overwritten with the current date and time**. `recurrence_date` keeps the occurrence date.
- `latest_date` is **restored to its old value**, so that occurrence can still appear in `occurrences`.
- The cron will not create it again, and a second trigger for the same date returns `data: []`.
- **Response**: 200 `TransactionArray` with one group, or an empty `data` array when nothing matched.

**Use it for**:
- a "Create now" button, using a date from `repetitions[].occurrences`
- catching up a missed past occurrence that is later than `latest_date` (compute that date on the client)

## 11. Recommended client approach
- Support **exactly 1 repetition and 1 transaction** per recurrence, like the web UI (the docs say split transactions can't be created there). This avoids the multi-item PUT problems.
- Build POST and PUT bodies as `JsonObject` (`buildJsonObject`), so you control whether a key is left out or sent as an explicit null. The forever mode needs an explicit `"repeat_until": null`, while N-times needs the key left out.
- Always send IDs, never names: `source_id`, `destination_id`, `category_id`, `budget_id`, `bill_id`, `piggy_bank_id`. To use a new payee, first create the expense account (`POST /api/v1/accounts`), then use its ID.
- Every PUT should contain:
  - `transactions: [{id, ...changed fields}]`
  - when the schedule changes, the full `repetitions: [{type, moment, skip, weekend}]`
- Send `moment` as a string and `weekend` as an int from 1 to 4.
- Send all dates as plain `YYYY-MM-DD`.


### Gotchas
- G1 Every PUT needs `transactions` with at least 1 item, even to change only `active` or `title`; otherwise 422 "Need at least one transaction." Smallest body: {"active":false,"transactions":[{"id":"<rtId>"}]} (RecurrenceValidation::validateTransactionId).
- G2 The recurrence `type` cannot be changed through PUT (it is missing from UpdateRequest::getAll). A top-level `type` only affects account validation. To change it, delete and recreate.
- G3 Names are ignored. GetRecurrenceData keeps only *_id keys plus amount, description, currency fields and tags. source_name, destination_name, category_name, budget_name, piggy_bank_name and subscription_id pass or fail validation but are never saved. Always send IDs. A subscription is linked with input key `bill_id`; the response calls it `subscription_id`.
- G4 End condition on create: N times means `nr_of_repetitions: N` with the `repeat_until` key left out. Sending `"repeat_until": null` together with N > 0 returns 422 on both fields, because null is turned into Carbon(now). Forever means an explicit `"repeat_until": null`. Leaving out both keys returns 422. OpenAPI marks repeat_until as required, which is misleading.
- G5 Recurrence `description` is not nullable. On create "" or null returns 422 (omit the key); on update it cannot be cleared. Title can't be null on update either.
- G6 On PUT, notes lose all newlines (convertString/clearString removes \r, \n and \t). On create they are kept.
- G7 apply_rules is saved but appears to be ignored when transactions are generated. CreateRecurringTransactions never passes apply_rules to TransactionGroupRepository::store, which defaults to true, so rules seem to always run (code-reading).
- G8 The cron creates a transaction only when an occurrence equals today's job date. Missed days are never caught up. Use POST /trigger?date= for a missed occurrence later than latest_date. The cron fires at most once per 12 hours per user.
- G9 Send first_date, repeat_until and the trigger date as plain YYYY-MM-DD. A full ATOM string is converted to the server time zone and the date part is stored, so a different offset can shift it by a day.
- G10 `moment` must be a JSON string (rule `string`); a number such as 24 returns 422. Each PUT repetition must include `type` and a valid `moment`, otherwise 422.
- G11 `weekend: null` on PUT is cast to 0 and saved. GET then fails (RecurrenceRepetitionWeekend::from(0) gives a 500) and weekend dates are silently dropped. Always send 1 to 4. On create, null returns 422.
- G12 tags: on create [] returns 422 (min:1), so omit the key. On update [] clears all tags. `tags: null` makes getSingleTransactionData run foreach over null, a PHP warning that is probably turned into a 500 (code-reading).
- G13 category_id "0" returns 422 (BelongsUser rejects 0); use null to remove the category. budget_id, bill_id and piggy_bank_id accept null or "0" to remove the link.
- G14 PUT repetitions: a different count deletes and recreates all repetitions. With the same count and more than one stored, any changed field throws a FireflyException (500) after the top-level fields were already saved. PUT is not atomic.
- G15 PUT transactions: if the request adds or removes items, the matched items are not updated in that same request (updateCombination only runs when nothing is left over). Use separate PUTs. New items must contain description, amount, source_id and destination_id.
- G16 A foreign currency cannot be removed through PUT: foreign_currency_id null or 0 is ignored, while foreign_amount null does clear the amount (code-reading).
- G17 The `occurrences` list contains at most 5 future dates (9 for daily), strictly after today, and can be shorter. It is shown even for inactive recurrences and is calculated from latest_date when set, ignoring a later first_date. Filter on the client. After a trigger, latest_date is restored, so the triggered date can still be listed.
- G18 The trigger always needs `date`; without it the controller calls format() on null and returns 500. The created transaction's date is set to the current date and time (not the occurrence date); `recurrence_date` keeps the occurrence date. When nothing matches, the response is 200 with data [].
- G19 In GET /recurrences/{id}/transactions the pagination links point to /api/v1/transactions. Build page URLs yourself.
- G20 `foreign_amount` in a GET can be "" (recurrences created in the web UI) or null (created through the API); treat both as none. pc_amount is null unless the convert-to-primary preference is on. links contains a numeric key "0".
- G21 Without currency_id or currency_code, the primary currency (CZK) is used regardless of the account's currency. Send the currency of the asset-side account. Asset and liability accounts in different currencies need foreign_amount plus the destination currency (checked on create only).
- G22 DELETE is a soft delete of the recurrence, its repetitions and its recurrence transactions. Transactions it already created stay and keep recurrence_id. The API has no undo.
- G23 nr_of_repetitions counts existing, non-deleted generated journals from the very first one. Lowering N below that number stops the recurrence immediately; deleting a generated transaction frees a slot.
- G24 The API does not require first_date to be in the future, although OpenAPI and the docs say it must be. The web form enforces after:today only on create. Mirror that in the app's create form.

### Unverified
- Code-reading, not run: `tags: null` gives HTTP 500 (PHP 8 warning from foreach over null, turned into ErrorException by Laravel).
- Code-reading, not run: rules always run on cron- and trigger-generated transactions, because apply_rules is not passed to TransactionGroupRepository::store, which defaults it to true.
- Exact outcome when only source_name or destination_name is sent without an ID: the names are dropped, and findAccount(types, null, null) probably creates or uses an unnamed Expense or Cash account. Never send name-only accounts.
- Code-reading: a foreign currency cannot be cleared through PUT, and what the cron does with foreign_currency_id set but foreign_amount null was not traced.
- Code-reading: a PUT that changes one of several repetitions with the same count returns 500, and a new PUT split without description or amount returns 500.
- PHP relative-date edge cases not tested: ndom week 5 in a month without a 5th such weekday ("fifth Monday of February") probably spills into the next month; yearly moment Feb-29 in non-leap years; getYearlyInRange stops after 10 iterations, so a yearly recurrence may stop being created more than 10 years after first_date.
- With skip > 0 the displayed occurrences are counted from latest_date while the cron counts from first_date, so the two may disagree (code-reading).
- The server's app time zone (TZ env) is unknown. The +01:00/+02:00 offsets in the live sample suggest a Central European zone.
- Laravel null and empty-array behaviour (null fails non-nullable rules; min:1 on [] fails) relies on Laravel's documented ConvertEmptyStringsToNull note and standard rule semantics. The server runs laravel/framework v13.45.0 according to composer.lock. Issue 12868 (`min:1` changed to `min:0` for update tags) supports the [] claim.
- OpenAPI was checked against the newest available spec, firefly-iii-v6.7.8-v1.yaml; there is no 6.7.15 file in api-docs/dist. Source code at v6.7.15 was used as the primary authority.

### Sources
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/api.php (L530-549)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Recurrence/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Recurrence/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/RecurrenceValidation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/TransactionValidation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/CurrencyValidation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/FireflyValidator.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/GetRecurrenceData.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/BelongsUser.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsBoolean.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsValidPositiveAmount.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/RecurrenceFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/CategoryFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/BillFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/TransactionCurrencyFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/AccountFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/TransactionJournalFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/TransactionJournalMetaFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Support/RecurringTransactionTrait.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Update/RecurrenceUpdateService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/RecurrenceDestroyService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/ShowController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/ListController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Recurrence/TriggerController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/DateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/ApiRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Jobs/CreateRecurringTransactions.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Cronjobs/RecurringCronjob.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Recurring/RecurringRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/TransactionGroup/TransactionGroupRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Listeners/Model/TransactionGroup/ProcessesNewTransactionGroup.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Repositories/Recurring/CalculateRangeOccurrences.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Repositories/Recurring/CalculateXOccurrencesSince.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Repositories/Recurring/FiltersWeekends.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Enums/RecurrenceRepetitionWeekend.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/RecurringEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/RecurrenceTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/TransactionGroupTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Recurrence.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/RecurrenceRepetition.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Requests/RecurrenceFormRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/firefly.php (expected_source_types L508-552, source_dests L777-814)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/resources/lang/en_US/validation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/changelog.md (issues 12868, 12692, 12296, 10827)
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/composer.lock (laravel/framework v13.45.0)
- https://github.com/firefly-iii/api-docs/blob/main/dist/firefly-iii-v6.7.8-v1.yaml (paths /v1/recurrences*, schemas RecurrenceStore, RecurrenceUpdate, RecurrenceRepetition*, RecurrenceTransaction*)
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/recurring.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/explanation/financial-concepts/recurring.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/advanced/cron.md
- https://github.com/laravel/docs/blob/12.x/validation.md (A Note on Optional Fields)
- Local read-only sample (shape only): C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/recurrences.json


---

# CATEGORIES, TAGS, BUDGETS + BUDGET LIMITS, SUBSCRIPTIONS (bills) CRUD: Firefly III v6.7.15 REST API v1

# Specifikace: kategorie, štítky, rozpočty a limity rozpočtů, předplatná (bills) pro Firefly III v6.7.15

**Legenda zdrojů.** `GH:` = `https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/` (kód přesně u vydaného tagu, `config/firefly.php` uvádí `'version' => '6.7.15'`). `OA:` = `https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml` (nejnovější YAML řady 6.7.x v repozitáři api-docs; soubory pro 6.7.9 až 6.7.15 nejsou k dispozici, vrací 404). `DOCS:` = `https://github.com/firefly-iii/docs/blob/main/docs/docs/`. Když se kód a OpenAPI/dokumentace rozcházejí, **platí kód**. Ukázky z živého serveru (`scratchpad/api/*.json`) jsem použil jen pro tvar dat, bez soukromých hodnot.

Formulace „z kódu“ znamená, že je to odvozené čtením zdrojového kódu a za běhu to ověřené není.

---
## 0. Společná pravidla pro všech pět zdrojů (jen věci, které ještě nebyly popsané)
- **Routy** [GH:routes/api.php]. Existuje jen `POST`, `PUT` a `DELETE`, žádný `PATCH`. `/api/v1/bills` a `/api/v1/subscriptions` jsou **plné aliasy**: stejné controllery i stejný seznam rout (index, store, show, update, delete, attachments, rules, transactions).
- **JSON:API `type`** (z transformerů a controllerů, potvrzeno živými ukázkami): `categories`, `tags`, `budgets`, `budget_limits` a `bills`. Hodnota je `bills` i při volání přes `/subscriptions` [GH:app/Api/V1/Controllers/Models/Bill/StoreController.php]. `data.links` je objekt `{"self": "...", "0": {"rel","uri"}}`, takže ho při parsování ignorujte (`ignoreUnknownKeys`).
- **Sémantika PUT = částečná aktualizace.** Request používá `getAllData()` a do dat vezme jen klíče, které v těle skutečně jsou (`$this->has()`) [GH:app/Support/Request/ConvertsDataTypes.php]. Výjimka je poloha štítku (oddíl 2). V těchto zdrojích nejsou žádná pole, která by se nahrazovala celá.
- **`null` a vynechaný klíč nejsou totéž.** Laravel spouští validační pravidla i pro klíč s hodnotou `null`. U polí bez `nullable` a s pravidly `numeric`/`date`/`exists`/`min` proto `null` vrátí **422**. V Kotlinu použijte `explicitNulls = false` a těla PUT skládejte jako `JsonObject`, kde explicitní `null`/`""` posíláte jen tam, kde to níže výslovně dává smysl.
- **Normalizace textu** [GH:app/Support/Request/ConvertsDataTypes.php]. `convertString` odstraní `\r \n \t` a ořízne okraje, takže **zalomení řádků se ztratí** v těchto polích: všechny názvy, `notes` rozpočtu a `description` štítku. `stringWithNewlines` zalomení **zachová** v těchto polích: `notes` kategorie, `notes` limitu rozpočtu a `notes` předplatného.
- **Částky** [GH:app/Rules/IsValidPositiveAmount.php, GH:app/Support/Validation/ValidatesAmountsTrait.php]: řetězec, desetinná tečka, hodnota musí být **> 0** a < `10019092020`, bez vědeckého zápisu (`E`).
- **Booleany** [GH:app/Rules/IsBoolean.php]: přijímá `true/false`, `0/1`, `"true"/"false"/"on"/"off"/"yes"/"no"/"y"/"n"`. Posílejte JSON bool.
- **Data.** Posílejte `YYYY-MM-DD`. Validační rozsah je `after:1970-01-02` a `before:2038-01-17` (všechny requesty níže).
- **Unikátnost názvů** `uniqueObjectForUser:<table>,<field>[,<excludeId>]` [GH:app/Validation/FireflyValidator.php `validateUniqueObjectForUser`]: přesné porovnání `=` na `(user_id, field)`, `whereNull('deleted_at')`. Soft-smazané záznamy se do kontroly nepočítají, takže jejich název lze hned znovu použít. Na PostgreSQL je porovnání citlivé na velikost písmen, takže „Jídlo“ a „jídlo“ mohou existovat současně. V migracích nejsou žádné unikátní DB indexy na názvy kategorií, štítků, rozpočtů ani předplatných [GH:database/migrations/*]. Text chyby: „This name is already in use.“ [GH:resources/lang/en_US/validation.php].
- Texty validačních chyb jdou přes `trans()`, takže se mohou lokalizovat. **Klient má rozhodovat podle klíče pole, ne podle textu.**

---
## 1. Kategorie
### POST /api/v1/categories
Zdroje: [GH:app/Api/V1/Requests/Models/Category/StoreRequest.php], [GH:app/Repositories/Category/CategoryRepository.php `store`], [GH:app/Factory/CategoryFactory.php].

| pole | typ | povinné | pravidla a chování |
|---|---|---|---|
| `name` | string | **ano** | 1–100 znaků, unikátní pro uživatele |
| `notes` | string\|null | ne | max. 65535, zalomení zachová; `""` nebo absence znamená, že poznámka nevznikne |
| `color` | string\|null | ne | regex `^[0-9a-fA-F]{6}$`, **bez `#`**. Když pole chybí, uloží se `""`. Živá data skutečně obsahují `color: ""`, proto klient musí `""` brát jako `null`. Pole přibylo ve v6.7.8 [GH:changelog.md, issue 8405] |
| `object_group_id` | int | ne | pravidla `numeric` a `belongsToUser:object_groups,id`. **Neposílejte `null`** (vrátí 422), klíč raději vynechte |
| `object_group_title` | string | ne | max. 255. Neprázdný název najde existující skupinu objektů, nebo ji vytvoří, a připojí ji |

Když pošlete obě pole skupiny, vyhraje `object_group_id`, protože se zpracuje až po názvu. Skupiny u kategorií přibyly ve v6.7.12 („Groupable accounts and categories“) [GH:changelog.md]. `OA:` `CategoryStore` zná jen `name/notes/color`.

### PUT /api/v1/categories/{id}
Zdroje: [GH:app/Api/V1/Requests/Models/Category/UpdateRequest.php], [GH:app/Services/Internal/Update/CategoryUpdateService.php].
- `name`: nepovinné (oprava ve v6.7.12, kdy nešlo poslat barvu bez názvu [GH:changelog.md]; `OA:` ho stále značí jako povinné). 1–100 znaků, unikátní mimo sebe sama. **Přejmenování aktualizuje** triggery pravidel `category_is`, akce `set_category` a metadata `category_name` u opakovaných transakcí ze starého názvu na nový.
- `color`: `""`/`null` barvu smaže, hex hodnota ji nastaví, absence ji nechá beze změny.
- `notes`: absence nic nezmění, `""`/`null` poznámku smaže, jinak se uloží text (oříznutý).
- `object_group_title`: neprázdná hodnota skupinu připojí, `""`/`null` ji odpojí.
- `object_group_id`: hodnota > 0 skupinu připojí, `0` ji odpojí. `null` vrátí 422.
- **Pozor:** když pošlete zároveň `object_group_title:"X"` a `object_group_id:0` (nebo `null`, které se převede na 0), skupina X se nejdřív připojí a hned zase odpojí. Posílejte jen jeden z těch dvou klíčů.

### Odpověď (POST i PUT)
[GH:app/Transformers/CategoryTransformer.php]: `id, created_at, updated_at, name, color, notes, last_activity, object_group_id, object_group_title, object_group_order, object_has_currency_setting(false), primary_currency_{id,name,code,symbol,decimal_places}, spent, pc_spent, earned, pc_earned, transferred, pc_transferred`. Pole `spent…` jsou bez období `null` (potvrzuje i živá ukázka).

### DELETE /api/v1/categories/{id} → 204
[GH:app/Services/Internal/Destroy/CategoryDestroyService.php], [GH:app/Handlers/Observer/DeletedCategoryObserver.php], [GH:app/Models/Category.php].
- Kategorie se **soft-smaže**, model používá `SoftDeletes`.
- **Natvrdo se smažou** vazební řádky `category_transaction_journal` a `category_transaction`. Transakce tím přijdou o kategorii (budou „bez kategorie“), ale **samy smazané nejsou**.
- Smažou se řádky `rt_meta` s `name='category_id'` a `value=id` (opakované transakce navázané přes ID). Observer smaže přílohy a poznámky.
- **Co se nemění:** triggery `category_is` a akce `set_category` v pravidlech dál obsahují starý název. `SetCategory` volá `CategoryFactory::findOrCreate`, takže **příští běh pravidla kategorii se stejným názvem znovu vytvoří** [GH:app/TransactionRules/Actions/SetCategory.php]. Metadata `rt_meta` s `category_name` se nemažou (dopad viz UNVERIFIED).

---
## 2. Štítky (tags)
Routy: `POST /api/v1/tags` a `GET|PUT|DELETE /api/v1/tags/{tagOrId}` [GH:routes/api.php].

**Binder `TagOrId`** [GH:app/Support/Binder/TagOrId.php] hledá **nejdřív přesnou shodu názvu**, teprve potom číselné ID. Z toho plyne:
- Když existuje štítek pojmenovaný „12“ (nebo „2024“), `/tags/12` míří na něj, ne na štítek s ID 12.
- Obejít se to dá úvodní nulou (z kódu): `/tags/012` nenajde štítek s názvem „012“, pak `(int)"012"` = 12 a použije se ID.
- Štítky, jejichž název obsahuje `/`, přes název adresovat nejde.
- Doporučení: adresujte vždy přes ID a ověřte, že `data.id` v odpovědi odpovídá požadovanému ID.

### POST /api/v1/tags
Zdroje: [GH:app/Api/V1/Requests/Models/Tag/StoreRequest.php], [GH:app/Models/Location.php `requestRules`], [GH:app/Factory/TagFactory.php].

| pole | typ | povinné | pravidla a chování |
|---|---|---|---|
| `tag` | string | **ano** | 1–1024 znaků, unikátní, oříznutý (`trim`) |
| `date` | `YYYY-MM-DD`\|null | ne | 1970-01-02 < date < 2038-01-17 |
| `description` | string\|null | ne | max. 32768, zalomení řádků se odstraní; když chybí, uloží se `""` a v odpovědi je `null` |
| `latitude` | number\|null | ne | −90..90, `required_with:longitude` |
| `longitude` | number\|null | ne | −180..180, `required_with:latitude` |
| `zoom_level` | number\|null | ne | 0..80, `required_with:latitude` |

Poloha se uloží, jen když `latitude` i `longitude` nejsou `null` **a zároveň nejsou 0.0** (souřadnice 0/0 se berou jako „bez polohy“). `zoom_level` 0 se uloží jako `null` [GH:app/Factory/TagFactory.php].

**Odpověď** [GH:app/Transformers/TagTransformer.php]: `id, created_at, updated_at, tag, date ('Y-m-d'|null), description (null pro ""), latitude, longitude, zoom_level` (poslední tři jsou `null`, když štítek polohu nemá).

### PUT /api/v1/tags/{tagOrId}
Zdroje: [GH:app/Api/V1/Requests/Models/Tag/UpdateRequest.php], [GH:app/Repositories/Tag/TagRepository.php `update`], [GH:app/Support/Request/AppendsLocationData.php].
- `tag`, `date` a `description` se aktualizují částečně. `date:null` datum smaže, `description:null` nebo `""` popis smaže.
- **POZOR na polohu:** když v PUT chybí (nebo jsou `null`) všechny tři klíče `latitude`, `longitude` a `zoom_level`, nastaví se `remove_location=true` a **existující poloha se smaže**.
  - Při každém PUT proto vždy znovu pošlete aktuální `latitude`, `longitude` i `zoom_level`, pokud má štítek polohu zachovat.
  - Pro odstranění polohy pošlete všechny tři jako `null`, nebo je všechny vynechte.
  - Částečná trojice (například bez `zoom_level`) vrátí 422.
- **Přejmenování neaktualizuje pravidla ani opakované transakce.** `TagRepository::update` takovou logiku nemá. Akce `add_tag` volá `TagFactory::findOrCreate`, takže **starý název znovu vytvoří** [GH:app/TransactionRules/Actions/AddTag.php].

### DELETE /api/v1/tags/{tagOrId} → 204
[GH:app/Repositories/Tag/TagRepository.php `destroy`], [GH:app/Handlers/Observer/DeletedTagObserver.php], [GH:app/Models/Tag.php].
- Natvrdo se smažou řádky `tag_transaction_journal`. Transakce přijdou o štítek, ale smazané nejsou.
- Štítek se soft-smaže a observer smaže přílohy i polohy.
- Pravidla a opakované transakce s tímto názvem zůstanou beze změny.

---
## 3. Rozpočty (budgets)
### POST /api/v1/budgets
Zdroje: [GH:app/Api/V1/Requests/Models/Budget/StoreRequest.php], [GH:app/Validation/AutoBudget/ValidatesAutoBudgetRequest.php], [GH:app/Repositories/Budget/BudgetRepository.php `store`].

| pole | typ | povinné | pravidla a chování |
|---|---|---|---|
| `name` | string | **ano** | 1–255 znaků (PUT ale dovoluje jen 100, **držte se max. 100**), unikátní |
| `active` | bool | ne | výchozí hodnota `true` |
| `order` | int | ne | **ignoruje se**. Nový rozpočet vždy dostane `max(order)+1`. `getAll()` navíc chybně mapuje `order` z pole `active`, na výsledek to ale vliv nemá |
| `notes` | string\|null | ne | 1–32768 znaků, **zalomení řádků se odstraní** |
| `auto_budget_type` | enum | ne | `reset`\|`rollover`\|`adjusted`\|`none`. `OA:` uvádí jen `reset/rollover/none`, kód ale přijímá i `adjusted` |
| `auto_budget_amount` | string částka | podmíněně | povinné pro reset/rollover/adjusted, musí být > 0 |
| `auto_budget_period` | enum | podmíněně | `daily`\|`weekly`\|`monthly`\|`quarterly`\|**`half_year`**\|`yearly` (s **podtržítkem**, `OA:` chybně uvádí `half-year`). Povinné pro reset/rollover/adjusted |
| `auto_budget_currency_id` / `auto_budget_currency_code` | string | ne | výchozí je primární měna (CZK). Když pošlete obě, vyhraje `code` |
| `fire_webhooks` | bool | ne | výchozí `true` |

- Pravidla `exists` kontrolují klíče `currency_id`/`currency_code`, ne `auto_budget_currency_*`. **Neplatný `auto_budget_currency_code` proto neskončí chybou 422, ale tiše se nahradí primární měnou.**
- **Auto-budget se vytvoří jen tehdy,** když jsou v těle všechny tři klíče (type, amount, period) a typ není `none`. Zároveň hned vznikne **počáteční limit pro aktuální období** (dnešek v časové zóně aplikace) s částkou auto-budgetu a `fire_webhooks=false`.
- **POZOR:** `"auto_budget_type":"none"` bez kladné částky vrátí **422** u `auto_budget_amount` („The amount is required.“), protože validátor bere nečíselný typ jako aktivní. Pokud auto-budget nechcete, klíče `auto_budget_*` při POST vůbec neposílejte.

### PUT /api/v1/budgets/{id}
Zdroje: [GH:app/Api/V1/Requests/Models/Budget/UpdateRequest.php], [GH:app/Repositories/Budget/BudgetRepository.php `update`, `updateAutoBudget`].
- `name`: 1–100 znaků, unikátní mimo sebe sama. **Přejmenování aktualizuje** triggery `budget_is` a akce `set_budget`.
- `active`: bool. Neaktivní rozpočty cron auto-budgetu přeskakuje a `/v1/budget-limits` jejich limity nevrací.
- `order`: **ignoruje se** (`update()` pole nepoužívá). Přes API se rozpočty v 6.7.15 přeřadit nedají; web používá vlastní `POST budgets/reorder` [GH:routes/web.php].
- `notes`: `""`/`null` poznámku smaže, zalomení řádků se odstraní.
- **Změny `auto_budget_*` se použijí, jen když tělo obsahuje `auto_budget_type`.** Samotné `auto_budget_amount` se tiše ignoruje. Posílejte vždy `type`, `amount` a `period` (případně i měnu) společně.
  - `type:"none"` smaže auto-budget, ale existující limity zůstanou. Kvůli validátoru je i tak potřeba poslat kladnou částku, např. `"auto_budget_amount":"1"`; ta se jinak nepoužije.
  - Typ reset/rollover/adjusted u rozpočtu bez auto-budgetu ho **vytvoří, ale nevytvoří limit pro aktuální období** (na rozdíl od POST). Limit se objeví až při příštím „magickém dni“ cronu. Pokud má dashboard ukázat částku hned, pošlete pro aktuální období vlastní `POST .../limits`.
  - Úprava existujícího auto-budgetu změní typ, částku, období a měnu, ale **nezmění už existující limity**. Aktuální měsíc si ponechá starou částku.
- `fire_webhooks`.

### Odpověď
[GH:app/Transformers/BudgetTransformer.php]: `id, created_at, updated_at, active, name, order, notes, auto_budget_type, auto_budget_period, object_group_id/order/title (jen pro čtení, rozpočty přes API do skupin zařadit nejde), object_has_currency_setting, currency_{id,code,name,symbol,decimal_places}, primary_currency_*, auto_budget_amount, pc_auto_budget_amount, spent, pc_spent`.
- Pole `currency_*` patří k měně auto-budgetu a bez auto-budgetu jsou `null`.
- `auto_budget_type` je bez auto-budgetu `null`, **nikdy `"none"`**.
- `spent` a `pc_spent` jsou v odpovědi na POST/PUT `null`.
- Na serveru uživatele má všech 7 rozpočtů `auto_budget_type=reset` a `auto_budget_period=monthly` (živá ukázka).

### DELETE /api/v1/budgets/{id} → 204
[GH:app/Services/Internal/Destroy/BudgetDestroyService.php].
- Odešle se událost `DestroyingBudget` (webhooky) a smažou se přílohy.
- **Všechny limity rozpočtu se natvrdo smažou** a pro každý se přepočítají dostupné rozpočty (available budgets).
- Smažou se poznámky a soft-smažou se auto-budgety.
- Smažou se řádky `budget_transaction_journal` a `budget_transaction`, takže transakce přijdou o rozpočet (smazané nejsou). Rozpočet sám se soft-smaže.
- **Co se nemění:** pravidla `set_budget` a `budget_is`. `SetBudget` hledá jen podle názvu, takže akce pak tiše nic neudělá [GH:app/TransactionRules/Actions/SetBudget.php]. Nemažou se ani `rt_meta budget_id` u opakovaných transakcí (na rozdíl od kategorií).

---
## 4. Limity rozpočtů (budget limits)
### GET /api/v1/budgets/{id}/limits?start=&end=&page=&limit=
[GH:app/Api/V1/Controllers/Models/BudgetLimit/ShowController.php `index`], [GH:app/Repositories/Budget/BudgetLimitRepository.php `getBudgetLimits`], [GH:app/Api/V1/Controllers/Controller.php `getParameters`].
- `start` a `end` jsou nepovinné a parsují se benevolentně: neplatná hodnota se ignoruje a **pořadí start < end se tu nevaliduje**.
  - Obě data: vrátí limity, které se s obdobím **překrývají** (končí v něm, začínají v něm, nebo ho celé pokrývají).
  - Jen `start`: `start_date >= start`.
  - Jen `end`: `end_date <= end`.
  - Žádné: vrátí vše, seřazené `start_date DESC`.
- Odpověď obsahuje kolekci `budget_limits`, pole `included:[budgets]` a `relationships.budget`.
- Atributy [GH:app/Transformers/BudgetLimitTransformer.php]:
  - `start` (atom, 00:00:00 místního času) a `end` (atom, 23:59:59)
  - `budget_id`, `object_has_currency_setting(true)`, `currency_*`, `primary_currency_*`
  - `amount`, `pc_amount`, `notes`
  - `period` (`monthly`… u limitů generovaných auto-budgetem; u ručně vytvořených limitů repository ukládá `''`)
  - `spent` a `pc_spent`: **seznam** položek `{sum (záporný řetězec), currency_id (string), currency_name, currency_symbol, currency_code, currency_decimal_places}`. Jde o `array_values`, takže JSON je vždy seznam [GH:app/Support/JsonApi/Enrichments/BudgetLimitEnrichment.php], [GH:app/Support/Report/Summarizer/TransactionSummarizer.php].
- Varianta pro všechny rozpočty najednou: `GET /api/v1/budget-limits?start&end` [GH:ShowController `indexAll`]. Používá `DateRangeRequest`: `start` a `end` jsou nepovinné, ale buď obě, nebo žádné, a musí platit start < end. Vrací **jen aktivní** a nesmazané rozpočty.
- Jeden limit: `GET /api/v1/budgets/{id}/limits/{limitId}`.

### POST /api/v1/budgets/{id}/limits
Zdroje: [GH:app/Api/V1/Requests/Models/BudgetLimit/StoreRequest.php], [GH:app/Api/V1/Controllers/Models/BudgetLimit/StoreController.php], [GH:BudgetLimitRepository `store`].

| pole | typ | povinné | pravidla a chování |
|---|---|---|---|
| `start` | `YYYY-MM-DD` | **ano** | `before:end`, tedy **striktně** před koncem. Jednodenní limit (start == end) přes API vytvořit nejde |
| `end` | `YYYY-MM-DD` | **ano** | `after:start` |
| `amount` | string | **ano** | > 0 |
| `currency_id` / `currency_code` | | ne | výchozí je primární měna. Validátor zároveň měnu povolí (`enable`) pro administraci |
| `notes` | string\|null | ne | max. 32768, zalomení zachová |
| `fire_webhooks` | bool | ne | výchozí `true` |

- `budget_id` v těle se ignoruje, bere se z cesty (`OA:` ho uvádí jako povinné a readOnly).
- **Duplicita** = stejný rozpočet + stejné **datum začátku** + stejné **datum konce** + stejná měna. Výsledkem je **422** s `errors.start = ["There is already a budget limit (amount) for this budget and currency in the given period."]` (`validation.limit_exists`).
- Výjimka `FireflyException('200027: Budget limit already exists.')` je jen pojistka v repository (souběh dvou požadavků) a vrací obecnou odpověď výjimky.
- Překryvy s **neshodnými** daty se **neodmítají**.
- **Vedlejší účinky:** přepočítají se dostupné rozpočty pro dané období (`setCreate(true)`, tedy je i založí) a vznikne webhook `STORE_UPDATE_BUDGET_LIMIT` [GH:app/Listeners/Model/BudgetLimit/ProcessesBudgetLimits.php].

### PUT /api/v1/budgets/{id}/limits/{limitId}
Částečná aktualizace. Zdroje: [GH:.../BudgetLimit/UpdateRequest.php], [GH:BudgetLimitRepository `update`].
- `amount`: > 0. **Neposílejte `null`**: projde pravidlem `nullable`, ale převede se na `''` a uloží se, takže dojde k chybě.
- `start` / `end`: `start` se zarovná na začátek dne, `end` na konec dne. Pokud `end < start`, vrátí 422 (shoda dat je povolená).
- **PUT nekontroluje duplicity**, takže si jím můžete vyrobit dva limity pro stejné období a měnu.
- `currency_id` / `currency_code`.
- `notes`: absence nic nezmění, `null`/`""` poznámku smaže.
- `fire_webhooks`.
- Když limit nepatří rozpočtu z cesty, vznikne `FireflyException('20028: The budget limit does not belong to the budget.')`. Stejně se chová i GET a DELETE.

### DELETE /api/v1/budgets/{id}/limits/{limitId} → 204
Smaže limit **natvrdo** (model `BudgetLimit` nemá `SoftDeletes`), přepočítá dostupné rozpočty bez zakládání nových a vždy vyšle webhook [GH:BudgetLimitRepository `destroyBudgetLimit`, GH:app/Models/BudgetLimit.php].

### Jak web UI mapuje „nastavit částku na toto období“
Web volá `POST /budget-limits/store` a `POST /budget-limits/update/{id}` [GH:app/Http/Controllers/Budget/BudgetLimitController.php]. Chování webu je **upsert** podle (rozpočet, měna, start, end):
- částka `0` limit smaže,
- záporná částka se převede na kladnou,
- hodnota nad 2147483647 se ořízne.

Totéž v API (dashboard):
1. `GET /api/v1/budgets/{id}/limits?start=P_START&end=P_END`, nebo jedno volání `GET /api/v1/budget-limits?start&end` pro všechny rozpočty. Z výsledku vyberte limit, jehož **datumová část** `start` == P_START, `end` == P_END a `currency_code` odpovídá zvolené měně. Endpoint vrací i limity, které se s obdobím jen překrývají.
2. Limit nalezen a částka > 0: `PUT {"amount":"…"}`. Limit nalezen a částka = 0: `DELETE`. Limit nenalezen a částka > 0: `POST {"start","end","amount","currency_code"}`.
3. Období dashboardu: `YYYY-MM-01` až poslední den měsíce. Přesně to odpovídá limitům, které generuje měsíční auto-budget (`Navigation::startOfPeriod`/`endOfPeriod`).

### Vztah k auto-budgetům
Zdroje: [GH:app/Jobs/CreateAutoBudgetLimits.php], [GH:app/Support/Cronjobs/AutoBudgetCronjob.php].
- Cron (`firefly-iii:cron` nebo `/api/v1/cron/<token>`) se pro jednoho uživatele spustí **nejvýš jednou za 12 hodin** a limity zakládá jen v „magický den“:
  - daily: každý den
  - weekly: pondělí
  - monthly: 1. den v měsíci
  - quarterly: 01-01, 04-01, 07-01, 10-01
  - **half_year: 01-01 a 07-01** (DOCS `how-to/firefly-iii/finances/budgets.md` tvrdí 1. června a 1. prosince, ale kód dělá něco jiného)
  - yearly: 01-01
- Limit vytvoří **jen tehdy, když pro přesné datum začátku a konce období žádný limit neexistuje** (v jakékoli měně). **Existující limit nikdy nepřepisuje.** Ruční úprava limitu aktuálního období přes PUT tedy přepsána nebude.
- **reset:** částka nového limitu = částka auto-budgetu.
- **rollover:** zbytek = limit minulého období + `spent` minulého období (`spent` je záporné). Když je zbytek kladný, nový limit = zbytek + částka auto-budgetu; jinak jen částka auto-budgetu.
- **adjusted:** nový limit = minulý limit + částka auto-budgetu + `spent`. Při velkém přečerpání se nastaví na `1`.
- Ruční úprava limitu proto u rollover/adjusted ovlivní výpočet pro příští období.
- Neaktivní rozpočet cron přeskočí.
- Okrajový případ: když v magický den limit smažete a cron se týž den spustí znovu po víc než 12 hodinách, limit se vytvoří znovu.

---
## 5. Předplatná (subscriptions, dříve bills)
Používejte `/api/v1/subscriptions`. `/api/v1/bills` je identický alias.

### POST /api/v1/subscriptions
Zdroje: [GH:app/Api/V1/Requests/Models/Bill/StoreRequest.php], [GH:app/Factory/BillFactory.php].

| pole | typ | povinné | pravidla a chování |
|---|---|---|---|
| `name` | string | **prakticky ano** | 1–255 znaků, unikátní. Pravidla ho nevyžadují, ale factory čte `$data['name']` bez kontroly, takže bez něj server spadne (z kódu). `OA:` ho uvádí jako povinné |
| `amount_min`, `amount_max` | string | **ano** | obě > 0 a min ≤ max, jinak 422 u `amount_min` („The minimum amount cannot be larger than the maximum amount.“) |
| `currency_id` / `currency_code` | | ne | výchozí je primární měna |
| `date` | `YYYY-MM-DD` | **ano** | první očekávané datum platby |
| `end_date` | date\|null | ne | `nullable`, **striktně po** `date` |
| `extension_date` | date\|null | ne | `nullable`, striktně po `date` |
| `repeat_freq` | enum | **ano** | `weekly`\|`monthly`\|`quarterly`\|**`half-year`** (se spojovníkem)\|`yearly`. **`daily` API nepřijme**, přestože ho web přijímá (`config/firefly.php bill_periods` + [GH:app/Http/Requests/BillStoreRequest.php]) |
| `skip` | int | ne | 0–31, výchozí 0. „monthly + skip 2“ znamená jednou za 3 měsíce [DOCS:how-to/firefly-iii/finances/subscriptions.md] |
| `active` | bool | ne | **Výchozí hodnota je FALSE** (`BillFactory`: `active` = 0). Web ho natvrdo nastavuje na `true` [GH:app/Http/Controllers/Bill/CreateController.php]. **Vždy posílejte `active:true`** |
| `notes` | string\|null | ne | max. 32768, zalomení zachová |
| `object_group_id` / `object_group_title` | int / string | ne | bez validačních pravidel. Název skupinu najde nebo vytvoří, ID ji připojí (ID vyhraje) |
| `order` | int | ne | při vytvoření se **ignoruje** (zůstane výchozí hodnota DB 0) |

- Volitelné query parametry `?start=&end=` přímo v URL POST zapnou výpočet `pay_dates`, `paid_dates` a `next_expected_match` pro dané období [GH:.../Bill/StoreController.php, GH:app/Support/JsonApi/Enrichments/SubscriptionEnrichment.php].
- **Pravidlo se automaticky nevytváří**, ani přes API, ani ve webovém UI u tagu 6.7.15. Web po uložení přesměruje na předchozí URL a předvyplněný formulář pravidla nabízí jen ručně přes `GET /rules/create-from-bill/{bill}` [GH:routes/web.php]. DOCS (`how-to/firefly-iii/finances/subscriptions.md`) tvrdí, že web po vytvoření přesměruje na tvorbu pravidla; kód to nedělá, docs jsou zastaralé.
- Pro automatické párování musí klient přes API pravidel sám vytvořit pravidlo s akcí `link_to_bill` = název předplatného. `GET /subscriptions/{id}/rules` vrátí pravidla, jejichž akce `link_to_bill` má hodnotu rovnou názvu [GH:app/Repositories/Bill/BillRepository.php `getRulesForBill`].

### PUT /api/v1/subscriptions/{id}
Částečná aktualizace. Zdroje: [GH:.../Bill/UpdateRequest.php], [GH:app/Services/Internal/Update/BillUpdateService.php], [GH:app/Listeners/Model/Bill/UpdatesRulesForChangedBill.php].
- `name`: `""` se ignoruje. **Přejmenování** (přes událost `UpdatedExistingBill`) přepíše triggery `bill_is/bill_starts/bill_ends/bill_contains` a akce `link_to_bill` ze starého názvu na nový.
- **POZOR:** když tělo obsahuje neprázdné `object_group_title` nebo nenulové `object_group_id`, služba skončí dřív a **událost se nevyšle**. Pravidla pak dál ukazují na starý název. Přejmenování a změnu skupiny proto posílejte ve dvou samostatných PUT.
- `amount_min` / `amount_max`: min ≤ max se kontroluje jen tehdy, když jsou v těle obě. Posílejte vždy obě.
- `date`, `repeat_freq` (stejný výčet; když má předplatné `daily`, klíč vynechte, jinak 422), `skip`, `active`, `currency_id/code`.
- `end_date` / `extension_date`: pravidlo `date` **bez `nullable`**, takže `null` vrátí 422 a **tato data přes API smazat nejdou** (z kódu). Musí být striktně po `date`, proto s nimi posílejte i `date`.
- `notes`: `""`/`null` poznámku smaže (oprava ve v6.7.7, issue 12934 [GH:changelog.md]).
- `order`: int ≥ 0. Předplatné se přesune na danou pozici a ostatní se posunou (`updateOrder`).
- `object_group_title`: neprázdný připojí skupinu a služba tím skončí; `""`/`null` skupinu odpojí a pokračuje dál.
- `object_group_id`: nenulové připojí skupinu a služba skončí; `0`/`null` skupinu odpojí.
- `OA:` u `BillUpdate` značí `name` jako povinné, kód ne. `order` v `OA:` není.

### Odpověď
[GH:app/Transformers/BillTransformer.php]: `id, created_at, updated_at, name, object_has_currency_setting(true), currency_*, primary_currency_*, amount_min, pc_amount_min, amount_max, pc_amount_max, amount_avg, pc_amount_avg, date (atom), end_date, extension_date, repeat_freq, skip, active, order, notes, object_group_*, paid_dates[], pay_dates[], next_expected_match, next_expected_match_diff`.
- PUT nikdy nepočítá `pay_dates` ani `paid_dates`, protože controller enrichmentu nepředá `start`/`end`.
- Položka `paid_dates`: `{amount, currency_*, date, foreign_amount, pc_amount, pc_foreign_amount, primary_currency_*, subscription_id, transaction_group_id, transaction_journal_id}` (tvar ze živé ukázky).

### DELETE /api/v1/subscriptions/{id} → 204
[GH:app/Services/Internal/Destroy/BillDestroyService.php], [GH:app/Models/Bill.php].
- Smažou se přílohy a poznámky a předplatné se **soft-smaže**.
- Kód **nemaže** `transaction_journals.bill_id`. Cizí klíč `ON DELETE SET NULL` [GH:database/migrations/2016_06_16_000002_create_main_tables.php] se při soft-delete neuplatní a `withBillInformation()` dělá `leftJoin bills` bez filtru `deleted_at` [GH:app/Helpers/Collector/Extensions/MetaCollection.php].
- Transakce tedy **mohou dál vracet `bill_id`/`bill_name` smazaného předplatného**. DOCS tvrdí, že transakce o vazbu přijdou. Transakce se v žádném případě nemažou.
- Klient má proto `bill_id`, na které `GET /subscriptions/{id}` vrátí 404, brát jako „bez předplatného“.
- Pravidla s akcí `link_to_bill` zůstanou. `LinkToBill` hledá přes `findByName`, které soft-smazané záznamy nevidí, takže akce nic neudělá.

### GET /api/v1/subscriptions/{id}/transactions
[GH:.../Bill/ListController.php `transactions`], [GH:app/Api/V1/Requests/Generic/PaginationDateRangeRequest.php], [GH:app/Api/V1/Requests/DateRangeRequest.php], [GH:app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php], [GH:app/Support/Http/Api/TransactionFilter.php].
- `page` a `limit`: 1–131337, výchozí je preference `listPageSize` uživatele, jinak 50.
- `start` a `end`: `YYYY-MM-DD`, nepovinné, ale buď obě, nebo žádné. Platí start < end striktně. `start` se zarovná na 00:00, `end` na 23:59:59.
- **`types`**: kód čte `types`; `OA:` ho chybně uvádí jako `type`, které 6.7.15 ignoruje. Hodnoty oddělené čárkou: `all` (výchozí), `withdrawal(s)`/`expense(s)`, `deposit(s)`/`income`, `transfer(s)`, `opening_balance`, `reconciliation(s)`, `special(s)`, `default`. Neznámá hodnota se chová jako `all`.
- Odpověď má stejný tvar jako `/transactions` (transaction groups).


### Gotchas
- Tag PUT bez všech tří klíčů latitude/longitude/zoom_level smaže existující polohu štítku (AppendsLocationData nastaví remove_location). Při každém PUT znovu pošlete všechny tři hodnoty.
- /tags/{x} hledá nejdřív podle NÁZVU, až pak podle ID. Štítek pojmenovaný '12' zastíní ID 12; obejít to jde úvodní nulou (/tags/012, z kódu).
- Budget PUT: změny auto_budget_* se použijí jen tehdy, když je v těle i auto_budget_type. Samotná auto_budget_amount se tiše ignoruje.
- auto_budget_type 'none' bez kladné auto_budget_amount vrátí 422. Pro vypnutí pošlete {auto_budget_type:'none', auto_budget_amount:'1'}; existující limity zůstanou.
- Období auto-budgetu půlrok je 'half_year' (podtržítko), period předplatného je 'half-year' (spojovník). OpenAPI 6.7.8 má u rozpočtů chybně 'half-year' a chybí v něm typ 'adjusted'.
- Pole order rozpočtu se ignoruje v POST (vždy max+1) i v PUT. Přes API v6.7.15 nelze rozpočty přeřadit.
- Notes rozpočtu, description štítku a všechny názvy procházejí convertString, který odstraní zalomení řádků. Notes kategorie, limitu a předplatného zalomení zachovají.
- Neplatný auto_budget_currency_code v Budget POST nevrátí 422 (validuje se jiný klíč), tiše se použije primární měna.
- Budget PUT, který zakládá auto-budget u existujícího rozpočtu, nevytvoří limit pro aktuální období (POST ano). Limit vznikne až při příštím magickém dni cronu.
- Duplicitní limit (stejný rozpočet, start, end a měna) vrátí 422 s chybou na poli 'start' (limit_exists). 200027 je jen pojistka repository. Překrývající se, ale ne shodná období se neodmítají a PUT duplicity nekontroluje vůbec.
- Limit přes API: start musí být striktně před end, takže jednodenní limit nelze vytvořit. Amount musí být > 0; 'nastavit 0' jako ve webu znamená DELETE.
- Cron auto-budgetu existující limity nikdy nepřepisuje; ruční úprava limitu aktuálního období je bezpečná. U rollover/adjusted ale ovlivní výpočet příštího období.
- Subscription POST bez 'active' vytvoří NEAKTIVNÍ předplatné (BillFactory má výchozí 0). Vždy posílejte active:true.
- repeat_freq 'daily' API nepřijme (web ano). U existujícího denního předplatného klíč repeat_freq v PUT vynechte.
- Subscription PUT s neprázdným object_group_title nebo nenulovým object_group_id skončí dřív a nevyšle UpdatedExistingBill, takže přejmenování neaktualizuje pravidla. Přejmenování a skupinu měňte ve dvou PUT.
- Subscription PUT: end_date a extension_date mají pravidlo 'date' bez 'nullable', takže null vrátí 422 a přes API je smazat nejde (z kódu).
- Ani API, ani web v6.7.15 při vytvoření předplatného automaticky nevytvoří pravidlo. Dokumentace tvrdí opak (je zastaralá). Párování zajistí jen pravidlo s akcí link_to_bill = název předplatného.
- Smazané předplatné se soft-smaže a transaction_journals.bill_id zůstane. Transakce mohou dál ukazovat bill_id/bill_name smazaného předplatného, proto 404 na tom ID berte jako 'bez předplatného'.
- GET /subscriptions/{id}/transactions: filtr typů čte query parametr 'types' (kód), ne 'type' (OpenAPI).
- Přejmenování nebo smazání kategorie či štítku: akce pravidel set_category/add_tag volají findOrCreate, takže při příštím běhu znovu vytvoří starý název. Přejmenování kategorie, rozpočtu i předplatného pravidla aktualizuje, přejmenování štítku ne.
- Category PUT: object_group_id null vrátí 422. Kombinace title 'X' + object_group_id 0 skupinu připojí a hned odpojí. Posílejte jen jeden z klíčů.
- Barva kategorie je 6 hex znaků bez '#'. Kategorie bez barvy mají v živých datech color '' (prázdný řetězec), takže '' berte jako null.
- Unikátnost názvů je na PostgreSQL citlivá na velikost písmen a nezapočítává soft-smazané záznamy; v DB na názvy nejsou unikátní indexy.
- Rozpočet může mít max. 255 znaků v POST, ale jen 100 v PUT. Držte se max. 100.
- Smazání rozpočtu natvrdo smaže všechny jeho limity a pravidla set_budget pak tiše nefungují.
- GET /budget-limits vrací jen limity aktivních rozpočtů. GET /budgets/{id}/limits s oběma daty vrací i limity, které se s obdobím jen překrývají, takže filtrujte přesnou shodu dat.

### Unverified
- Vše označené 'z kódu' je odvozené čtením zdrojového kódu u tagu v6.7.15, za běhu na serveru jsem nic neověřoval (zákaz kontaktu s 192.168.0.107 a zákaz ne-GET požadavků).
- Že Subscription POST bez 'name' skončí 500 (PHP undefined array key → ErrorException): z kódu, neotestováno.
- Že 'end_date': null v Subscription PUT vrátí 422 (Laravel spouští pravidlo 'date' na null bez 'nullable'): z kódu a ze sémantiky validace Laravelu, neotestováno.
- Jak se 'after:date' v Subscription PUT vyhodnotí, když v těle chybí 'date' (Laravel pak nejspíš porovnává s null a projde): neověřeno, proto doporučuji 'date' posílat vždy.
- Budget PUT, který zakládá nový auto-budget bez auto_budget_period: period=null se nejspíš neuloží (DB chyba/500), neověřeno.
- Hodnota 'period' u ručně vytvořených limitů: repository ukládá '' (z kódu), zda API vrací '' nebo null, neověřeno.
- Category POST bez color uloží '' (z kódu; živá data obsahují '' u části kategorií, ale není jisté, že vznikly přes API).
- Po smazání předplatného: že transakce v API dál vracejí bill_id/bill_name, je odvozeno z leftJoin bez filtru deleted_at; za běhu neověřeno. Dokumentace tvrdí opak.
- Dopad nesmazaných rt_meta 'category_name' (po smazání kategorie) a 'budget_id' (po smazání rozpočtu) na opakované transakce: neověřeno.
- Vedlejší účinek $currency->enabled = false v BudgetLimitRepository store/update a BillUpdateService (globální sloupec; per-administration stav v API se řídí pivotní tabulkou, viditelný dopad je proto nepravděpodobný): neověřeno.
- Zda budou validační texty lokalizované do češtiny (trans() a locale uživatele): neověřeno, klient má rozhodovat podle klíčů polí.
- Obcházení binderu štítků úvodní nulou (/tags/012 → ID 12): z kódu, neotestováno.
- OpenAPI je ověřené jen proti v6.7.8 (nejnovější dostupný YAML řady 6.7.x), ne proti 6.7.15.

### Sources
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/api.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/web.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/firefly.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/changelog.md
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Category/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Category/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Category/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Category/CategoryRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/CategoryFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Update/CategoryUpdateService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/CategoryDestroyService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Handlers/Observer/DeletedCategoryObserver.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Category.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/CategoryTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Tag/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Tag/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Tag/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Tag/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Binder/TagOrId.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Tag/TagRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/TagFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Handlers/Observer/DeletedTagObserver.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Tag.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Location.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/AppendsLocationData.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/TagTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Budget/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Budget/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Budget/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Budget/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/AutoBudget/ValidatesAutoBudgetRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Enums/AutoBudgetType.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Budget/BudgetRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/BudgetDestroyService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/BudgetTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Budget.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/BudgetLimit/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/BudgetLimit/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/BudgetLimit/ShowController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Budget/BudgetLimitRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/BudgetLimit.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/BudgetLimitTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/BudgetLimitEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Report/Summarizer/TransactionSummarizer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Listeners/Model/BudgetLimit/ProcessesBudgetLimits.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Jobs/CreateAutoBudgetLimits.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Cronjobs/AutoBudgetCronjob.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Controllers/Budget/BudgetLimitController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Bill/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Bill/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Bill/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Bill/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Bill/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Bill/ListController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/BillFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Update/BillUpdateService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/BillDestroyService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Support/BillServiceTrait.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Listeners/Model/Bill/UpdatesRulesForChangedBill.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Bill/BillRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/BillTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/SubscriptionEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Bill.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Controllers/Bill/CreateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Requests/BillStoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Helpers/Collector/Extensions/MetaCollection.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/database/migrations/2016_06_16_000002_create_main_tables.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Console/Commands/Correction/RemovesBills.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/FireflyValidator.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsValidPositiveAmount.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Validation/ValidatesAmountsTrait.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsBoolean.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/DateRangeRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/PaginationRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Generic/PaginationDateRangeRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Generic/ObjectTypeApiRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Http/Api/TransactionFilter.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/TransactionRules/Actions/SetCategory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/TransactionRules/Actions/AddTag.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/TransactionRules/Actions/SetBudget.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/TransactionRules/Actions/LinkToBill.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/resources/lang/en_US/validation.php
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/subscriptions.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/budgets.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/explanation/financial-concepts/budgets.md


---

# Firefly III v6.7.15 REST API: create, update and delete for ACCOUNTS (POST/PUT/DELETE /api/v1/accounts), OBJECT GROUPS (/api/v1/object-groups) and PIGGY BANKS (/api/v1/piggy-banks)

# Firefly III v6.7.15: write API spec for Accounts, Object Groups and Piggy Banks

**How this was checked.** I read the source at tag `v6.7.15` (that is the ground truth). I cross-checked it against the newest published OpenAPI file (6.7.8, from `firefly-iii/api-docs`) and against the docs markdown (`firefly-iii/docs`, `main`). Nothing was tested against a live server.
- **code** means I read it in the source.
- **UNVERIFIED** means the runtime effect was not observed.

The common rules are already known and not repeated here: `Accept` header, POST returns 200, DELETE returns 204, 422 shapes, `ConvertEmptyStringsToNull`.

**Base URL for every source reference:** `https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/`

| Key | File |
|---|---|
| R | routes/api.php |
| A-SR / A-UR | app/Api/V1/Requests/Models/Account/StoreRequest.php / UpdateRequest.php |
| A-SC / A-UC / A-DC | app/Api/V1/Controllers/Models/Account/{Store,Update,Destroy}Controller.php |
| AF | app/Factory/AccountFactory.php |
| AMF | app/Factory/AccountMetaFactory.php |
| AUS | app/Services/Internal/Update/AccountUpdateService.php |
| AST | app/Services/Internal/Support/AccountServiceTrait.php |
| ADS | app/Services/Internal/Destroy/AccountDestroyService.php |
| DAO | app/Handlers/Observer/DeletedAccountObserver.php |
| AR | app/Repositories/Account/AccountRepository.php |
| AT / AE | app/Transformers/AccountTransformer.php / app/Support/JsonApi/Enrichments/AccountEnrichment.php |
| UAI | app/Listeners/Model/Account/UpdatesAccountInformation.php |
| CRS | app/Services/Internal/Support/CreditRecalculateService.php |
| FV | app/Validation/FireflyValidator.php |
| UIB / UAN / IVPA / IB | app/Rules/UniqueIban.php, UniqueAccountNumber.php, IsValidPositiveAmount.php, IsBoolean.php |
| CDT / ALD | app/Support/Request/ConvertsDataTypes.php / AppendsLocationData.php |
| LOC | app/Models/Location.php (requestRules) |
| CFG | config/firefly.php |
| WEB | app/Http/Controllers/Account/CreateController.php, DeleteController.php, app/Http/Requests/AccountFormRequest.php |
| OG-C | app/Api/V1/Controllers/Models/ObjectGroup/{Show,List,Update,Destroy}Controller.php |
| OG-UR | app/Api/V1/Requests/Models/ObjectGroup/UpdateRequest.php |
| OGR / COG / OGT / OGM | app/Repositories/ObjectGroup/ObjectGroupRepository.php, CreatesObjectGroups.php, app/Transformers/ObjectGroupTransformer.php, app/Models/ObjectGroup.php |
| MIG530 | database/migrations/2020_06_07_063612_changes_for_v530.php |
| CATE / SUBE | app/Support/JsonApi/Enrichments/CategoryEnrichment.php / SubscriptionEnrichment.php |
| CAT-SR | app/Api/V1/Requests/Models/Category/StoreRequest.php (+UpdateRequest.php) |
| P-SR / P-UR | app/Api/V1/Requests/Models/PiggyBank/StoreRequest.php / UpdateRequest.php |
| P-SC / P-UC / P-DC | app/Api/V1/Controllers/Models/PiggyBank/{Store,Update,Destroy}Controller.php |
| PF / MPB / PM | app/Factory/PiggyBankFactory.php, app/Repositories/PiggyBank/ModifiesPiggyBanks.php, app/Models/PiggyBank.php |
| IEA / PE / PT | app/Rules/PiggyBank/IsEnoughInAccounts.php, app/Support/JsonApi/Enrichments/PiggyBankEnrichment.php, app/Transformers/PiggyBankTransformer.php |
| AMT / CR | app/Support/Amount.php, app/Repositories/Currency/CurrencyRepository.php |
| CL | changelog.md |
| OAS | https://github.com/firefly-iii/api-docs (dist, 6.7.8 yaml) / https://api-docs.firefly-iii.org/ |
| DOCS | https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/accounts.md, .../liabilities.md, .../piggy-banks.md, docs/docs/references/firefly-iii/transaction-types.md |

---

## 1. ACCOUNTS

### 1.1 Routes [R]

- `GET /api/v1/accounts`, `POST /api/v1/accounts`
- `GET`, `PUT`, `DELETE /api/v1/accounts/{id}`
- `GET /api/v1/accounts/{id}/piggy-banks`, `/transactions`, `/attachments`

`{id}` only resolves to the authenticated user's own, non-deleted accounts. Anything else returns 404 (`Account::routeBinder` in app/Models/Account.php).

### 1.2 POST /api/v1/accounts: request fields [A-SR rules() + getAllAccountData()]

| Field | JSON type to send | Required | Validation / allowed values | Used for which types / notes |
|---|---|---|---|---|
| `name` | string | **yes** | 1..1024, `uniqueAccountForUser` (see 1.5) | all |
| `type` | string | **yes** | `asset`, `expense`, `revenue`, `liability`, `liabilities` (validator also lets `cash` through, see note) | `liability` = `liabilities`. The real type comes from `liability_type` [A-SR getAllAccountData] |
| `account_role` | string | **required if type=asset** | `defaultAsset`, `sharedAsset`, `savingAsset`, `ccAsset`, `cashWalletAsset` [CFG accountRoles] | stored only for Asset (forced to `''` otherwise) [AF cleanMetaDataArray] |
| `credit_card_type` | string | required if `account_role=ccAsset` | only `monthlyFull` [CFG ccTypes] | stored only for Asset + ccAsset [AF storeMetaData, CFG valid_cc_fields] |
| `monthly_payment_date` | string date (`YYYY-MM-DD`) | required if `account_role=ccAsset` OR `credit_card_type=monthlyFull` | `date` | POST stores the raw string; the response gives it as ATOM [AT getCCInfo] |
| `liability_type` | string | **required if type=liability(ies)** | `loan`, `debt`, `mortgage` | the API cannot create the `Credit card` liability type |
| `liability_direction` | string | **required if type=liability(ies)** | `credit` = somebody owes me ("I am owed"); `debit` = I owe [AST comments in updateCreditTransaction; OAS LiabilityDirectionProperty] | meta, kept only for Loan/Debt/Mortgage [AF cleanMetaDataArray] |
| `interest` | string decimal | no | `numeric`, 0..100. **null gives 422** (not nullable) | stored as meta; returned only for liabilities [AT getInterest] |
| `interest_period` | string | no | `daily`, `weekly`, `monthly`, `quarterly`, `half-year`, `yearly` [CFG interest_periods]; nullable | **PUT accepts only daily, monthly, yearly** (see 1.3) |
| `currency_id` | integer | no | `numeric`, must exist. **null gives 422** | Default if both currency fields are missing: the primary currency (CZK) [AST getCurrency]. Not stored for Expense/Revenue [CFG valid_currency_account_types; AF storeMetaData] |
| `currency_code` | string(3) | no | exists in transaction_currencies | same as above |
| `iban` | string or null | no | IBAN checksum (`FV::validateIban`); spaces stripped; uniqueness in 1.5 | all |
| `bic` | string or null | no | 8 or 11 chars, `^[a-z]{6}[0-9a-z]{2}([0-9a-z]{3})?$`, case-insensitive [FV validateBic] | meta `BIC` |
| `account_number` | string or null | no | 1..255; uniqueness in 1.5; whitespace stripped on save [AMF crud] | meta |
| `opening_balance` | string decimal | `required_with:opening_balance_date` | `numeric`, negatives allowed. **`"0"` means no opening balance** [AST validOBData] | only Asset, Loan, Debt, Mortgage [CFG can_have_opening_balance]. Ignored for expense/revenue |
| `opening_balance_date` | string date | `required_with:opening_balance` | `date`; POST parses `YYYY-MM-DD` as midnight [CDT getCarbonDate] | as above |
| `virtual_balance` | string decimal | no | **must be > 0** [IVPA]: `"0"` and negatives give 422; omit or send null for none | only Asset; forced to null for other types [AF createAccount, CFG can_have_virtual_amounts] |
| `active` | boolean | no (default true) | IsBoolean (bool, 0/1, "true"/"false"/…); **null gives 422** | all |
| `include_net_worth` | boolean | no (default true) | as above | meta, all types |
| `order` | integer | no | 0..16777216, nullable | only Asset and Loan/Debt/Mortgage; 0, missing or > max appends at max+1 [AF storeOrder]. Response `order` is null for expense/revenue [AT] |
| `notes` | string or null | no | max 32768 | note |
| `object_group_id` | integer | no | `belongsToUser:object_groups` (0 passes = no group); **null gives 422** | when both are sent, the id is applied last and wins [AF createAccount] |
| `object_group_title` | string | no | 0..255 | find-or-create by exact title [COG] |
| `latitude` / `longitude` / `zoom_level` | number | no | lat -90..90, lon -180..180, zoom 0..80, required_with each other [LOC] | stored only if all three are non-null [ALD isValidPost] |
| `liability_amount` / `liability_start_date` | - | - | validated (amount > 0, required_with each other) **but never read** | do not send. Use opening_balance + opening_balance_date [A-SR; no other reference in app/] |

Notes on POST:
- **`type=cash`:** it passes the `in:` rule, but `uniqueAccountForUser` returns false because `accountTypeByIdentifier.cash` does not exist. The result is a 422 on `name` [FV validateByAccountTypeString, CFG]. Do not offer it in the UI.
- **Name conflict:** the request fails validation with 422. Without validation, the factory would silently return the existing account [AF create → find()].
- **Response:** 200 with `{data:{type:"accounts", id, attributes{…}, links}}`. It has the same shape as `GET /accounts/{id}`: enriched, balances as of now [A-SC, AT].
  - For liabilities, attributes have `type: "liabilities"`, a lowercase `liability_type`, `liability_direction`, `interest`, `interest_period` and `debt_amount` [AT].
  - For expense/revenue without a currency meta, `object_has_currency_setting=false` and the currency fields show the primary currency [AT].

**Side effects of POST** [A-SC, AF, AR resetAccountOrder, UAI]:
1. `resetAccountOrder()` renumbers the active asset accounts to 0..n-1 (inactive accounts get 0). It does the same for liabilities, and sets the order of every other type to 0.
2. The event `CreatedNewAccount` triggers a queued listener (`ShouldQueue`). It runs `CreditRecalculateService` (liability `current_debt` meta, shown as `debt_amount`) and converts the virtual balance to the primary currency.
3. **New asset accounts are NOT added to the `frontpageAccounts` preference.** The web UI does add them [WEB CreateController::store]. Dashboard charts that use the default account set will not show a new account until that preference is updated.
4. Opening balance: creates an `Opening balance` journal against an auto-created "Initial balance account". A positive amount puts money into the account, a negative one takes it out [AST createOBGroupV2].

**Liabilities with a start amount (POST), code path** [AF createAccount, AST, CRS, AUS]:
- `storeOpeningBalance` creates an `Opening balance` journal with the sign as sent.
- `storeCreditLiability` creates a `Liability credit` journal, signed by direction.
- `storeOrder()` then calls the full `AccountUpdateService::update()`, which **unconditionally deletes the Liability credit journal**. Only the Opening balance journal remains (an orphan "Liability credit account" counterparty also stays behind).
- `CreditRecalculateService` then, **for `debit`**, flips the opening balance so that money flows away from the liability (negative leg on the liability). It also sets meta `start_of_debt` / `current_debt`.
- **Send `opening_balance` as a POSITIVE number and let `liability_direction` set the sign.** The docs also say to set the amount as positive [DOCS accounts.md], and the web form forces it positive [WEB AccountFormRequest].
- A negative amount sent with `credit` is **not** corrected.
- The docs' statement that the start debt is stored as a `Liability credit` transaction [DOCS transaction-types.md] does not match the v6.7.15 code.

### 1.3 PUT /api/v1/accounts/{id} [A-UR, A-UC, AUS]

**Semantics:** partial update. Only keys present in the body are processed, including keys with an explicit `null` (`getAllData` uses `has()`) [CDT]. There are no array fields. **Explicit null is meaningful** (it clears values), so build PUT bodies as a JsonObject, not as a data class with `explicitNulls`.

**Account type cannot be changed between families.** The controller overwrites `data['type']` with the account's current short type, and the service never reads `account_type_name` [A-UC, AUS].
- Only *within* liabilities: `liability_type` (`loan|debt|mortgage`) switches Loan, Debt and Mortgage [AUS updateAccount]. It is ignored for non-liabilities.
- For assets, `account_role` can change, e.g. defaultAsset → savingAsset → ccAsset.

**Do NOT send `type` in PUT** (do not echo the GET object back). When `type` is present:
- `type=asset` makes `account_role` required.
- `type=liability` makes `liability_type`, `liability_direction`, `interest` and `interest_period` required.
- Name, IBAN and account-number uniqueness are checked against the family named in the body.

Without `type`, none of the `required_if:type,…` rules fire [A-UR rules].

Field-by-field behaviour on PUT:

| Field | Effect |
|---|---|
| `name` | renames. The queued listener also rewrites rule triggers (`*account_is/contains/starts/ends`) and actions (`set_source_account`, `set_destination_account`, `convert_*`) that hold the old name [UAI renameRules] |
| `active` | bool; `false` also removes the account from the `frontpageAccounts` preference [AUS updatePreferences]. null gives 422. The app sends it only when the user changes it, so an old form does not bring back an account archived elsewhere |
| `iban` | null or `""` clears it (the response shows `iban: null`); otherwise stored with spaces stripped [AUS updateAccount] |
| `bic`, `account_number` | null clears the meta (an empty string deletes it) [AMF crud] |
| `interest` | must be numeric 0..100; null gives 422 |
| `interest_period` | **only `daily`, `monthly`, `yearly`** [A-UR]. A liability saved with weekly, quarterly or half-year (allowed on POST) gives 422 if the client sends the field back. null gives 422 |
| `include_net_worth` | bool. Never echo what `GET /accounts` says: its `false` can mean "no value", which counts (API_NOTES, accounts), and sent back it takes the account out of the net worth. The app sends it only when the user changes it |
| `account_role` | null keeps the current role [AST updateMetaData]. Setting `ccAsset` requires `credit_card_type` and `monthly_payment_date` **in the same body** |
| `monthly_payment_date` | parsed with `convertDateTime` and stored as ATOM |
| `liability_direction` | `credit` or `debit` (null gives 422); updates meta only. The existing opening balance is not re-signed unless `opening_balance` is sent too |
| `liability_type` | `loan`, `debt` or `mortgage`; changes the liability's type |
| `currency_id` / `currency_code` | changes the currency meta only; existing transactions are **not converted** (code: only meta is written). **The opening balance stays in the old currency too, also when `opening_balance` is in the same body** (verified on v6.7.23: `updateOBGroupV2` takes the currency from the meta values loaded before the change), and an account shows only amounts in its own currency, so its balance becomes 0. It takes a **second PUT** with `opening_balance`, `opening_balance_date` and, for liabilities, `liability_direction`; the app sends it by itself (`openingBalanceAgain`). The same goes for a positive opening balance entered later: a new one gets the currency of its source, the hidden "Initial balance" account, which keeps the currency the account had before (`getCurrencyByAccount`); only an update takes the currency of the account. (Not handled: a NEW account with the name a renamed account had finds that one's hidden account by the name, so its opening balance can be in the wrong currency too.) The response rounds `opening_balance` to the decimals of the account's currency. **422 `piggy_no_change_currency`** if the account has piggy banks and the currency differs [A-UR withValidator] |
| `virtual_balance` | null or `""` resets to 0; `"0"` or negative gives 422 [IVPA]; positive sets it. The update service does not check the account type, so send it only for assets [AUS updateAccount]. The server's web form accepts a negative one: the app shows it and leaves it out of the PUT while it is unchanged. |
| `opening_balance` + `opening_balance_date` | Asset/Loan/Debt/Mortgage only: creates or updates the Opening balance journal. **For liabilities `liability_direction` MUST be in the same body.** The code reads `$data['liability_direction']` unguarded, so a missing key gives a PHP undefined-key error, i.e. 500 (code-derived). Sign is forced: credit is positive, debit is negative [AUS updateOpeningBalance] |
| `opening_balance: null` (or `""`) | **deletes** the Opening balance journal (date can be omitted) [AST isEmptyOBData] |
| `opening_balance: "0"` + date | **nothing happens**: neither update nor delete |
| `opening_balance_date` | on PUT a bare `YYYY-MM-DD` is parsed with `createFromFormat('Y-m-d')` and gets the **current time of day**. Send ATOM `…T00:00:00+01:00` if the time matters [CDT convertDateTime] |
| `order` | Asset and Loan/Debt/Mortgage only. Moves the account and shifts the others in its family [AUS updateAccountOrder] |
| `notes` | null or `""` deletes the note |
| `object_group_id` | N≠0 moves the account to group N; **0 removes it from any group** |
| `object_group_title` | `"X"` find-or-creates the group and moves the account; `""` or null removes it from the group |
| both group fields | if the title is `""`/null, the account ends up **without** a group even when an id is sent, because the detach runs last [AUS update]. Send only one of the two |
| `lat`/`lon`/`zoom` | all three non-null creates or updates the location. **The location cannot be removed through the API**: `remove_location` is computed but `AccountUpdateService` ignores it [ALD, AUS updateLocation]. OpenAPI wrongly says null removes it |
| `liability_amount` / `liability_start_date` | parsed but ignored |

**Always-on side effects of PUT:**
- The account's `Liability credit` journal is deleted, if one exists.
- The `UpdatedExistingAccount` listener recalculates credit and the virtual balance in the primary currency, and renames rules [AUS, UAI].
- Small bug in UAI: a rule trigger that matches the old **account_number** is rewritten with the account's **IBAN**.

**Response:** 200 with the same enriched account object as POST.

### 1.4 DELETE /api/v1/accounts/{id} [A-DC, ADS, DAO, MPB]

- Returns 204 with an empty body.
- **The API has no "move transactions to" option.** The controller calls `destroy($account, null)`. Only the web UI sends `move_account_before_delete` [WEB DeleteController].
- What gets deleted:
  1. The Opening balance journal and its opposing "Initial balance account".
  2. **Every journal that has a leg on this account, both legs, plus the whole TransactionGroup of each one** (soft delete). This includes **transfers to and from other asset accounts, whose balances therefore change**. The docs say the same: deleting an account removes its transactions and changes other balances [DOCS accounts.md].
  3. Every recurring transaction with any repetition whose source or destination is this account. **The whole recurrence is deleted**, not just that repetition [ADS destroyRecurrences].
  4. `account_piggy_bank` rows. **A piggy bank linked only to this account becomes unreachable.** The piggy routeBinder and all piggy queries join through accounts, so the API returns 404 and cannot delete it afterwards [DAO, PM routeBinder]. Piggy banks with other accounts lose this account's saved share.
  5. Attachments, notes, location and account meta. The account row itself is soft-deleted.
- Not touched (code): rules that reference the account, budgets, categories and tags, the `object_groupables` row (harmless), and the `frontpageAccounts` preference (cleanup UNVERIFIED).
- What the client should do before DELETE:
  - Show the transaction count (`GET /accounts/{id}/transactions?limit=1` → `meta.pagination.total`) and the linked piggy banks (`GET /accounts/{id}/piggy-banks`).
  - Warn that the transfers are removed from the other accounts too.
  - Delete or relink the piggy banks first.

### 1.5 Uniqueness rules

- **Name** [FV validateUniqueAccountForUser]: unique among the user's non-deleted accounts **within a family**:
  - asset → `Asset account`
  - expense → `Expense account`
  - revenue → `Revenue account`
  - liability / liabilities → `Loan` + `Debt` + `Mortgage` + `Credit card`
  - The same name is allowed in different families (asset "X" and expense "X").
  - PUT **without** `type` compares only against the account's exact type (e.g. Debt, not Loan).
  - The comparison is SQL `=`, so on PostgreSQL it is case-sensitive.
- **IBAN** [UIB]:
  - asset or liability: must not exist on any asset, expense, revenue or liability account.
  - expense: may also exist on at most one revenue account.
  - revenue: may also exist on at most one expense account.
  - PUT without `type` applies the strict all-families check.
- **Account number** [UAN]: unique across Asset, Expense and Revenue, with the same expense/revenue exception. **Liabilities are not checked.**

### 1.6 Liability recommendations for the app
- Offer only loan, debt and mortgage. The docs recommend modelling credit cards as asset accounts with role `ccAsset` [DOCS accounts.md, account-types.md].
- POST `{type:"liabilities", liability_type, liability_direction, opening_balance:"<positive>", opening_balance_date, interest?, interest_period?}`. Use `interest_period` ∈ {daily, monthly, yearly} so that later PUTs keep working.
- When editing the amount, PUT `opening_balance` + `opening_balance_date` + `liability_direction` together.
- Display: `current_balance` is negative for `debit` and positive for `credit`. `debt_amount` is the positive remaining debt [CRS, AST comments].

---

## 2. OBJECT GROUPS

### 2.1 Routes [R]
- `GET /api/v1/object-groups`, `GET|PUT|DELETE /api/v1/object-groups/{id}`, `GET /{id}/piggy-banks`, `GET /{id}/bills`
- **There is no POST** and no `{id}/accounts` or `{id}/categories` endpoint.
- Autocomplete: `GET /api/v1/autocomplete/object-groups?query=&limit=` returns a plain array `[{id, name, title}]`.

### 2.2 Model and membership
- Members are linked through the polymorphic pivot `object_groupables`: **Account, Bill (subscription), Category, PiggyBank** [OGM].
- Grouping for accounts and categories was added in v6.7.12 [CL].
- Each object has at most one group (`sync([id])`).
- There is one group list per user, shared by all object types.
- No foreign keys on the pivot [MIG530; no later migration touches it].

### 2.3 Creating groups (implicit only)
- Send `object_group_title` on POST/PUT of accounts [AF, AUS], categories [CAT-SR], piggy banks [PF, MPB] or bills (field names for bills come from OpenAPI, UNVERIFIED).
- Lookup is by exact title; otherwise a new group is created with order = max+1. The title is truncated to 255 [COG].

### 2.4 GET list / show [OG-C ShowController, OGT]
- Parameters: `page`, `limit`. Sorted by `order` ASC, then `title` ASC.
- Since v6.7.18 the list validates `page` and `limit` as numeric 1..131337 (`limit=0` gives 422) and accepts the optional `contains=Account` (only groups with an account). See "Changes in v6.7.18" in `docs/API_NOTES.md`.
- The whole collection is loaded and then sliced.
- **Side effect:** both the list and show call `resetOrder()`, which renumbers `order` to 1..n.
- Item shape: `{type:"object_groups", id:"<string>", attributes:{created_at, updated_at, title, order:int}, links}`.

### 2.5 PUT /api/v1/object-groups/{id} [OG-UR, OGR]
- Partial. Fields:
  - `title`: string 1..1024 (keep it ≤255), unique per user (`uniqueObjectGroup`). null or `""` gives 422.
  - `order`: int 0..16777216, nullable. The group moves and the others shift, then `resetOrder()` renumbers 1..n.
- Response: 200, an `object_groups` item built from the same model instance. The order may come from before the final renumbering, so re-GET the list (UNVERIFIED).

### 2.6 DELETE /api/v1/object-groups/{id} [OG-C, OGR destroy]
- 204. The group row is **hard-deleted** (no SoftDeletes on ObjectGroup).
- **Only piggy banks are detached.** Pivot rows for accounts, bills and categories are left orphaned.
- `AccountEnrichment` and `CategoryEnrichment` then read `$this->objectGroups[$key]['id']` without any guard [AE, CATE]. This is expected to throw a PHP undefined-key error, i.e. **HTTP 500, on any GET that enriches such an account or category** (code-derived; runtime UNVERIFIED).
- `SubscriptionEnrichment` has the guard [SUBE].
- **Required client flow before DELETE:**
  1. For each member account, PUT `{"object_group_id":0}`.
  2. For each member category, PUT `{"object_group_title":null}` (category semantics UNVERIFIED).
  3. Detach the bills.
  4. Then DELETE the group.

### 2.7 Listing members
- Piggy banks: `GET /object-groups/{id}/piggy-banks`.
- Bills: `GET /object-groups/{id}/bills`. Its **pagination links point to `/api/v1/currencies/{id}/bills`** (wrong route name in ListController), so build page URLs yourself.
- Accounts: `GET /api/v1/accounts?type=all&filter[object_group_id]={id}`. Use `0` for ungrouped accounts [CFG allowed_filter_parameters, AR getAccountsByType].
- Categories: `GET /api/v1/categories?filter[object_group_id]={id}` (config and repository support it; controller wiring UNVERIFIED).

---

## 3. PIGGY BANKS

### 3.1 POST /api/v1/piggy-banks [P-SR, P-SC, PF]

| Field | Type | Required | Rules / semantics |
|---|---|---|---|
| `name` | string | **yes** | 1..255, unique among the user's piggy banks [FV validateUniquePiggyBankForUser] |
| `accounts` | array | **yes** | each item is an object `{account_id, current_amount?}` |
| `accounts[].account_id` | integer | **yes** | user's account (0 passes validation but is skipped). Type must be Asset, Loan, Debt or Mortgage [CFG piggy_bank_account_types]. The account currency must equal the piggy currency unless the account meta `is_multi_currency` = `true` [P-SR withValidator] |
| `accounts[].current_amount` | string decimal | no | ≥ 0. **If it exceeds what is free on the account** (balance minus other piggy banks), the account is **silently NOT linked** [PF linkToAccountIds/canAddAmount]. If no account gets linked, the piggy bank becomes unreachable (404) |
| `target_amount` | string decimal | **yes** | ≥ 0; null gives 422. `"0"` means no target (response `target_amount: null`) [PE]. If target > 0 and the sum of current_amount is greater than target, 422 on `target_amount` |
| `start_date` | date string | **yes** | after 1970-01-01 and before 2038-01-17 |
| `target_date` | date string or null | no | must be after `start_date` |
| `transaction_currency_id` | integer | one of id/code required | **Always send the id.** With code only, the validator checks the account currency against the code, but the factory always sees `transaction_currency_id=0` → find(0) = null → **primary currency** [PF getCurrency, CDT convertInteger, CR find] |
| `transaction_currency_code` | string | one of id/code required | see above |
| `notes` | string | no | max 65000 |
| `order` | int | no | 0..16777216; stored as-is without shifting others; default is max+1 after a 1..n renumber [PF setOrder] |
| `object_group_id` / `object_group_title` | int / string | no | the id wins when both are sent [PF store] |

- Response: 200, `data.type = "piggy_banks"` [P-SC].
- Attributes [PT]: `id`, `name`, `percentage`, `start_date`, `target_date`, `order`, `active` (always true), `notes`, `object_group_*`, `accounts`, `currency_*`, `primary_currency_*`, `target_amount`, `pc_target_amount`, `current_amount`, `pc_current_amount`, `left_to_save`, `pc_left_to_save`, `save_per_month`, `pc_save_per_month`.
- `accounts` is `[{account_id:"<string>", name, current_amount, pc_current_amount}]` [PE].

### 3.2 PUT /api/v1/piggy-banks/{id} [P-UR, P-UC, MPB update]

Partial for scalar fields:

| Field | Effect |
|---|---|
| `name` | rename (null or `""` gives 422). Fires `PiggyBankNameIsChanged`: `UpdatesRulesForChangedPiggyBankName` writes the new name into every rule action `update_piggy` that has the old one (v6.7.15 and v6.7.23) |
| `target_amount` | value, or null meaning 0 (no target). If the saved amount is then greater than target (target ≠ 0), the excess is removed from the accounts automatically [MPB removeAmountFromAll]. The app asks for a confirmation first (`PiggyBankDraft.moneyRemovalConfirmed`), the same for unlinking an account that holds money. |
| `target_date` | null **clears** it |
| `start_date` | null sets start_date to NULL, so **never send null**. A piggy bank stored without one stays so: the key is left out. |
| `notes` | null or `""` deletes |
| `order` | moves and shifts the others |
| `transaction_currency_id` | integer: changes currency **without checking the accounts' currencies** (no withValidator on PUT). **null gives 500**: `Amount::getTransactionCurrencyById(0)` throws [AMT]. Omit it unless changing |
| `transaction_currency_code` | **ignored** on PUT |
| `accounts` | missing or `[]` means no change. Non-empty means a **full replace (sync)**: unlisted accounts are unlinked and their saved share is dropped. An item without `current_amount`, or with null, keeps the previous amount. Increases are validated by `IsEnoughInAccounts` → 422 `cannot_add_piggy_amount` [IEA]. Changed totals fire `PiggyBankAmountIsChanged` (creates piggy events) |
| `object_group_title` | non-empty: set it and **return early** (the id is ignored); `""` or null: detach |
| `object_group_id` | ≠0 sets it; **0 does nothing** (use the title to detach) |

- Response: 200, `data.type = "piggy-banks"` (note the hyphen, unlike POST) [P-UC].
- The v6.7.12 fix for issue 13063 (PUT with `accounts` returned 500 from bcsub) is included in 6.7.15 [CL].
- Dates on PUT go through `convertDateTime`: a bare `YYYY-MM-DD` gets the current time of day.

### 3.3 DELETE /api/v1/piggy-banks/{id} [P-DC, MPB destroy]
- 204. Detaches the object group.
- Deletes attachments, piggy bank events, repetitions and notes, then soft-deletes the piggy bank.
- Transactions that were linked through events stay as ordinary transactions.
- `account_piggy_bank` rows are not deleted (effect UNVERIFIED; queries go through the soft-deleted piggy model).

---

## 4. Kotlin / Retrofit implementation notes
- **POST:** serialize with `Json { explicitNulls = false }` so nulls are omitted. Null gives 422 for `interest`, `currency_id`, `object_group_id`, `active`, `include_net_worth`, `liability_type`, `liability_direction`, `interest_period` (PUT) and `target_amount`.
- **PUT:** build a `JsonObject` with only the changed keys. Use `JsonNull` deliberately, because explicit null clears values:
  - accounts: `iban`, `bic`, `account_number`, `notes`, `opening_balance`, `object_group_title`; `virtual_balance` (resets to 0)
  - piggy banks: `target_date`, `notes`, `object_group_title`
- Send amounts as plain decimal strings with a dot (BigDecimal.toPlainString). Never send `"0"` for `virtual_balance`.
- Do not branch on `data.type` for piggy-bank responses: it is `piggy_banks` on POST and `piggy-banks` on PUT.

## 5. OpenAPI (6.7.8) vs code (v6.7.15)
- AccountUpdate lists `name` and `type` as required. In code both are optional, and sending `type` causes trouble (see 1.3).
- AccountUpdate says a null location removes it. In code it does not.
- `InterestPeriodProperty` lists weekly, quarterly and half-year, but PUT rejects them. `interest` is marked nullable, but null gives 422.
- AccountStore does not list `object_group_id` / `object_group_title`, which the code supports.
- `liability_amount` / `liability_start_date` are accepted by the code and ignored.
- PiggyBankStore lists `account_id` as required; the code requires `accounts[]`.
- In code the piggy currency fields are `transaction_currency_id` / `_code`. PiggyBankUpdate's `currency_id` / `currency_code` are ignored.
- There is no POST for object groups. Only an `ObjectGroupUpdate` schema exists.

### Gotchas
- PUT /accounts/{id}: never send 'type'. The body type triggers required_if rules (asset → account_role; liability → liability_type, direction, interest, interest_period) and changes the uniqueness scope. The account type itself is never changed: the controller overwrites it.
- Only liabilities can change type via PUT (liability_type loan|debt|mortgage). An account cannot move between the asset, expense and revenue families.
- interest_period: POST accepts daily|weekly|monthly|quarterly|half-year|yearly, but PUT accepts only daily|monthly|yearly. A liability stored with weekly, quarterly or half-year gives 422 if the client sends that value back on PUT.
- interest, currency_id, object_group_id, active and include_net_worth are not nullable: an explicit null gives 422. Omit them instead.
- virtual_balance must be > 0 (IsValidPositiveAmount). '0' and negatives give 422. On PUT, null or '' resets it to 0. On POST it is ignored for non-asset accounts.
- opening_balance '0' is treated as no opening balance. On PUT, '0' + date does nothing at all. To delete the opening balance, send opening_balance: null.
- PUT with opening_balance on a Loan/Debt/Mortgage must include liability_direction in the same body. Otherwise the code reads an undefined array key, which becomes HTTP 500 (code-derived).
- Liability start amount: always send a positive opening_balance and let liability_direction set the sign (debit = I owe = negative balance after CreditRecalculateService; credit = positive). On POST a Liability credit journal is created and immediately deleted by storeOrder → update(); only an Opening balance journal remains. The docs' claim that it is stored as Liability credit is outdated.
- Every PUT on an account deletes any 'Liability credit' journal of that account.
- liability_amount and liability_start_date are validated but never used.
- type=cash passes the 'in' rule but always fails uniqueAccountForUser, so POST gives 422 on name.
- Expense and revenue accounts never store a currency (valid_currency_account_types). The response then shows the primary currency with object_has_currency_setting=false.
- Changing an account's currency gives 422 if it has piggy banks. Otherwise only the meta changes; existing transactions are not converted.
- Account location cannot be removed through the API: remove_location is ignored by AccountUpdateService, although OpenAPI says null removes it.
- Account object groups: object_group_id 0 or object_group_title ''/null detaches. Sending both a title of ''/null and an id leaves the account WITHOUT a group, because the detach runs last.
- Renaming an account silently rewrites rule triggers and actions that contain the old name (queued listener). Small bug: a trigger matching the old account number is rewritten with the IBAN.
- POST /accounts does not add new asset accounts to the frontpageAccounts preference (the web UI does), so dashboard charts using the default account set will not show them.
- On PUT, a bare YYYY-MM-DD in opening_balance_date, monthly_payment_date or the piggy bank dates is parsed with createFromFormat and gets the current time of day. Send ATOM with T00:00:00 if that matters.
- DELETE /accounts has no 'move transactions to' option (web UI only). It deletes all journals touching the account, including transfers (which changes other accounts' balances), and whole transaction groups.
- Account DELETE also deletes every recurrence with a repetition that references the account (the whole recurrence) and unlinks piggy banks. A piggy bank whose only account was deleted becomes unreachable (404) and cannot be deleted through the API afterwards.
- Name uniqueness is per account family (asset / expense / revenue / all liabilities). IBAN must be unique across families, except one expense↔revenue duplicate. Account number is unique across asset, expense and revenue only (liabilities not checked).
- Object groups: there is no POST. Groups are created only by sending object_group_title on accounts, categories, piggy banks or bills (exact title match, otherwise a new group).
- GET /object-groups and GET /object-groups/{id} renumber the groups' order to 1..n as a side effect.
- DELETE /object-groups/{id} detaches only piggy banks. The rows linking accounts, bills and categories stay orphaned (no FK), and AccountEnrichment and CategoryEnrichment index the missing group without a guard, which likely gives HTTP 500 on account and category GETs. Detach members first.
- GET /object-groups/{id}/bills pagination links point to /api/v1/currencies/{id}/bills (wrong route name). Build page URLs yourself.
- There is no endpoint that lists a group's accounts or categories: use GET /accounts?type=all&filter[object_group_id]={id} (0 = ungrouped) and the same filter on /categories.
- Piggy POST: send transaction_currency_id, not only transaction_currency_code. With code only, the factory falls back to the primary currency, while the validator checked the account currency against the code.
- Piggy POST: an accounts[].current_amount above what is free on the account is silently skipped and the account is not linked. With no linked accounts the piggy bank is unreachable. Prefer '0' at creation and add money later via PUT, which returns 422 instead.
- Piggy target_amount is required; '0' means no target (response target_amount null).
- Piggy PUT: a non-empty accounts array replaces the whole set (sync); [] or a missing key means no change. transaction_currency_code is ignored. transaction_currency_id null gives HTTP 500. start_date null clears the start date. object_group_title wins over object_group_id and returns early. object_group_id 0 does nothing.
- Piggy response data.type is 'piggy_banks' on POST and 'piggy-banks' on PUT.
- The OpenAPI 6.7.8 schemas are wrong for piggy banks (account_id instead of accounts[]; currency_id/currency_code instead of transaction_currency_id/_code) and for AccountUpdate (name and type marked required).

### Unverified
- Nothing was executed against any server. All behaviour comes from reading the source at tag v6.7.15.
- HTTP 500 after DELETE /object-groups/{id} for member accounts and categories: inferred from the unguarded array access in AccountEnrichment and CategoryEnrichment plus the missing FK on object_groupables. Not observed.
- HTTP 500 on account PUT with opening_balance for a liability without liability_direction: inferred from the unguarded $data['liability_direction'] read (PHP warning → ErrorException). Not observed.
- That CreditRecalculateService has already fixed the opening balance sign when the POST/PUT response is built depends on the queue driver (listener is ShouldQueue). The QUEUE_CONNECTION of the user's Docker setup was not checked.
- Final current_balance and debt_amount values for liabilities after POST/PUT come from the code path only. Verify on a disposable liability, and only with the user's approval, because it writes to the live instance.
- Whether other journals in a split group survive when the account DELETE soft-deletes the whole TransactionGroup of a journal touching the account. Their visibility in the API was not checked.
- Whether the frontpageAccounts preference is cleaned up after an account DELETE (no code found in the destroy path; a CorrectsFrontpageAccounts console command exists).
- Category PUT detach semantics (object_group_title null/'' and object_group_id 0) were not read in detail. Only the request fields were confirmed. Bill/subscription object group field handling was not read in this pass.
- Wiring of filter[object_group_id] in the categories index controller (config and repository support it; controller not read).
- Effect of leftover account_piggy_bank rows after a piggy bank soft-delete, and of the orphan 'Liability credit account' created and left behind during liability POST.
- Whether the object group PUT response's 'order' reflects the final resetOrder renumbering (the response is built from the in-memory model).
- Name comparison case sensitivity is assumed from SQL '=' on PostgreSQL; the DB collation was not checked.
- DB column length limits (account name, object group title > 255) were not checked; the validators allow 1024.
- AccountServiceTrait::getCurrency sets the legacy global transaction_currencies.enabled flag to false when an account is stored or updated with a currency. v6 uses per-group currency pivots, so the impact is believed to be nil, but this is unverified.
- The source contains a comment in AccountTransformer::getOpeningBalance addressed to LLMs, claiming 'asset and liabilities are incapable of having an opening balance'. It contradicts config can_have_opening_balance and the actual opening balance code, so it was treated as data and disregarded.
- The exact file name of the 6.7.8 OpenAPI yaml in firefly-iii/api-docs/dist was not re-checked in this pass (a local copy was used); no 6.7.15 spec is published.

### Sources
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/routes/api.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Account/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Account/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Account/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Account/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/Account/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/AccountFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/AccountMetaFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Update/AccountUpdateService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Support/AccountServiceTrait.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/AccountDestroyService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Handlers/Observer/DeletedAccountObserver.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Account/AccountRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/AccountTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/AccountEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Listeners/Model/Account/UpdatesAccountInformation.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Support/CreditRecalculateService.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/FireflyValidator.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/UniqueIban.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/UniqueAccountNumber.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsValidPositiveAmount.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/IsBoolean.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Request/AppendsLocationData.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Location.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/Account.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/config/firefly.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Controllers/Account/CreateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Controllers/Account/DeleteController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Http/Requests/AccountFormRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/ObjectGroup/ShowController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/ObjectGroup/ListController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/ObjectGroup/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/ObjectGroup/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/ObjectGroup/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/ObjectGroup/ObjectGroupRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/ObjectGroup/CreatesObjectGroups.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/ObjectGroupTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/ObjectGroup.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/database/migrations/2020_06_07_063612_changes_for_v530.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/CategoryEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/SubscriptionEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/PiggyBank/StoreRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/PiggyBank/UpdateRequest.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/StoreController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/UpdateController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Controllers/Models/PiggyBank/DestroyController.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Factory/PiggyBankFactory.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/PiggyBank/ModifiesPiggyBanks.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Models/PiggyBank.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Rules/PiggyBank/IsEnoughInAccounts.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/JsonApi/Enrichments/PiggyBankEnrichment.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Transformers/PiggyBankTransformer.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Support/Amount.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Repositories/Currency/CurrencyRepository.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/database/migrations/2024_11_30_075826_multi_piggy.php
- https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/changelog.md
- https://github.com/firefly-iii/api-docs (dist, 6.7.8 OpenAPI yaml: AccountStore, AccountUpdate, ObjectGroupUpdate, PiggyBankStore, PiggyBankUpdate, enum properties)
- https://api-docs.firefly-iii.org/
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/accounts.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/liabilities.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/how-to/firefly-iii/finances/piggy-banks.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/references/firefly-iii/transaction-types.md
- https://github.com/firefly-iii/docs/blob/main/docs/docs/references/firefly-iii/account-types.md


---

# Firefly III v6.7.15 REST API: Rules and Rule Groups (CRUD, test/trigger, full trigger and action catalogue, expressions, ordering)

# Firefly III v6.7.15: Rules and Rule Groups API spec (management)

**Ground truth:** source at tag `v6.7.15`. Shorthand used below: `G/` = `https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/`.
**OpenAPI:** the api-docs repo has no 6.7.15 file. The newest one is `dist/firefly-iii-v6.7.8-v1.yaml`, and it is stale in several places (see §8). **Wherever the code and the spec disagree, the code wins.**
**Live samples:** the user's `rules.json` and `rule_groups.json` confirm the field types listed below. No values are copied here.

---

## 0. Endpoint overview

Routes are defined in `G/routes/api.php` L552-591.

| Method | Path | Controller | Success |
|---|---|---|---|
| GET | `/api/v1/rule-groups` | `RuleGroup\ShowController@index` | 200, paged, `ORDER BY order ASC` |
| POST | `/api/v1/rule-groups` | `RuleGroup\StoreController@store` | 200, single `rule_groups` |
| GET | `/api/v1/rule-groups/{id}` | `ShowController@show` | 200 |
| PUT | `/api/v1/rule-groups/{id}` | `UpdateController@update` | 200 |
| DELETE | `/api/v1/rule-groups/{id}` | `DestroyController@destroy` | 204, empty body |
| GET | `/api/v1/rule-groups/{id}/rules` | `ListController@rules` | 200, paged `rules`, **unordered** |
| GET | `/api/v1/rule-groups/{id}/test` | `TriggerController@testGroup` | 200, `transactions` list |
| POST | `/api/v1/rule-groups/{id}/trigger` | `TriggerController@triggerGroup` | 204, empty body |
| GET | `/api/v1/rules` | `Rule\ShowController@index` | 200, paged, **no ORDER BY** |
| POST | `/api/v1/rules` | `Rule\StoreController@store` | 200, single `rules` |
| GET | `/api/v1/rules/validate-expression?expression=` | `ExpressionController` | 200 `{"valid":true}` or 422 |
| GET | `/api/v1/rules/{id}` | `ShowController@show` | 200 |
| PUT | `/api/v1/rules/{id}` | `UpdateController@update` | 200 |
| DELETE | `/api/v1/rules/{id}` | `DestroyController@destroy` | 204 |
| GET | `/api/v1/rules/{id}/test` | `TriggerController@testRule` | 200, `transactions` list |
| POST | `/api/v1/rules/{id}/trigger` | `TriggerController@triggerRule` | 204 |

**Related read-only endpoints** (`G/routes/api.php` L60-78, L393, L412, L191, L669):
- `GET /api/v1/autocomplete/rules?query=&limit=` and `GET /api/v1/autocomplete/rule-groups?query=&limit=` return a plain array of `{id: string, name, description, active}` (`G/app/Api/V1/Controllers/Autocomplete/RuleController.php`, `RuleGroupController.php`).
- `GET /api/v1/subscriptions/{id}/rules`, `GET /api/v1/currencies/{code}/rules`, `GET /api/v1/data/export/rules`.
- Pickers for action values: `/api/v1/autocomplete/{budgets,subscriptions,piggy-banks,accounts,categories,tags}`.

**There are no move-up/down endpoints** (see §6).

**Route binding:** `{id}` is looked up only among the current user's records (`Rule::routeBinder`, `RuleGroup::routeBinder` in `G/app/Models/Rule.php`, `G/app/Models/RuleGroup.php`). An ID that is unknown, belongs to someone else, or is soft-deleted returns 404 `{"message":"Resource not found","exception":"NotFoundHttpException"}` (`G/app/Exceptions/Handler.php` L116-120).

**Error responses:**
- A `FireflyException` or PHP error under the API returns HTTP 500 `{"message":"Internal Firefly III Exception: ...","exception":"UndisclosedException"}` (Handler L164-185).
- Validation errors return 422 (the shape is already known).

---

## 1. Rule groups

### 1.1 Read object (`type: "rule_groups"`)

Source: `G/app/Transformers/RuleGroupTransformer.php`.

- Top-level `id` is a string.
- `attributes`:
  - `created_at`, `updated_at`: ISO-8601 strings
  - `title`: String
  - `description`: String (declare it nullable in Kotlin to be safe with legacy rows)
  - `order`: Int, 1-based global position for the user
  - `active`: Boolean
- `links`: the object contains `self` plus a key `"0"`: `{rel, uri}`. Ignore it (`ignoreUnknownKeys`).
- The DB column `rule_groups.stop_processing` exists in the model (`G/app/Models/RuleGroup.php` fillable/casts) but is **not exposed or settable** through the API.

### 1.2 GET `/api/v1/rule-groups`

- Standard `page` and `limit` parameters.
- Sorted by `order ASC` (`RuleGroupRepository::get()`, `G/app/Repositories/RuleGroup/RuleGroupRepository.php`).

### 1.3 POST `/api/v1/rule-groups`

Source: `G/app/Api/V1/Requests/Models/RuleGroup/StoreRequest.php`.

| field | JSON | req | rules and behaviour |
|---|---|---|---|
| `title` | string | yes | `min:1`, `max:100`. Unique among the user's **non-deleted** groups (`uniqueObjectForUser:rule_groups,title`, `G/app/Validation/FireflyValidator.php` L738). `convertString` strips newlines and tabs and trims. |
| `description` | string or null | no | 1..32768 if non-empty. On **create** newlines are stripped (`convertString`). If absent, stored as `""`. |
| `order` | int | no | `numeric`, 0..16777216. If absent, the group is appended last. |
| `active` | bool | no | Default `true`. `IsBoolean` accepts `true`, `false`, `0`, `1`, `"true"`, `"false"`, `"yes"`, `"no"`, `"on"`, `"off"`, `"y"`, `"n"`. |

Repository behaviour (`RuleGroupRepository::store()` L381, `resetOrder()` L290, `setOrder()` L351):
- The group is inserted with order 31337. `resetOrder()` then renumbers all groups 1..n, so the new group ends up last.
- If `order` is given, the group is inserted at that position and the others (order ≥ k) are shifted by +1.
- There is **no clamping**: a value greater than n leaves a gap. The gap is normalised by the next `resetOrder`.
- **Gotcha (inferred from code, not checked live):** when `order` is omitted, the 200 response can show `"order": 31337` (a stale in-memory value) while the DB holds n. Re-fetch the list after creating a group.

### 1.4 PUT `/api/v1/rule-groups/{id}`

Source: `G/app/Api/V1/Requests/Models/RuleGroup/UpdateRequest.php`, `RuleGroupRepository::update()` L401.

**Partial update.** Only keys that are present are applied (`getAllData()` uses `has()`, `G/app/Support/Request/ConvertsDataTypes.php` L412).

Fields:
- `title`: 1..100, unique excluding this group.
- `description`: newlines kept.
- `active`
- `order`

Explicit `null` still counts as "present":
- `"order": null` becomes 0 and moves the group to the top.
- `"description": null` becomes `""`.
- `"title": null` and `"active": null` return 422.
- **Never serialise nulls** in PUT bodies.

Order handling:
- If the order changed, the server runs `resetOrder()` and then `setOrder()`.
- No clamping. Send a value in 1..count.

`active=false` effects:
- The group's rules stop firing automatically on transaction store/update (`RuleRepository::getStoreRules`/`getUpdateRules` filter `rule_groups.active`).
- The API test and trigger endpoints still run them (§1.7, §1.8).

### 1.5 DELETE `/api/v1/rule-groups/{id}`

- Returns 204 with an empty body.
- The controller calls `destroy($group, null)` (`G/app/Api/V1/Controllers/Models/RuleGroup/DestroyController.php`, repository L76).

Effects:
- **Every rule in the group is soft-deleted.** `Rule` uses `SoftDeletes`.
- The rules' triggers and actions are hard-deleted by `DeletedRuleObserver` (`G/app/Handlers/Observer/DeletedRuleObserver.php`, `DeletedRuleGroupObserver.php`).
- The group itself is soft-deleted, and the remaining groups are renumbered 1..n.
- The API has **no "move rules elsewhere" option**. The web UI's `move_rules_before_delete` is in `G/app/Http/Controllers/RuleGroup/DeleteController.php`.
- To keep the rules: first `PUT /rules/{id}` with `rule_group_id` = target for each rule, then delete the group.
- There is no restore endpoint.

### 1.6 GET `/api/v1/rule-groups/{id}/rules`

- Paged list of `type: "rules"`, the same object as §2.1.
- Includes inactive rules.
- `getRules()` has no `ORDER BY` (L278), so sort client-side by `order`.

### 1.7 GET `/api/v1/rule-groups/{id}/test` (dry run)

Query parameters (`G/app/Api/V1/Requests/Models/RuleGroup/TestRequest.php`):

| param | format | rules |
|---|---|---|
| `start` | YYYY-MM-DD | optional; `date`, after 1970-01-02, before 2038-01-17 |
| `end` | YYYY-MM-DD | optional; same range, `after_or_equal:start` |
| `accounts[]` | int, repeated | optional; each must exist and belong to the user (422 otherwise) |

**`start` and `end` are read from the QUERY STRING only** (`getDate()` uses `$this->query()`).

`accounts` must use array syntax: `accounts[]=1&accounts[]=2`. A scalar `accounts=1` makes `getAccounts(): array` throw a TypeError, which returns 500.

Behaviour (`G/app/Api/V1/Controllers/Models/RuleGroup/TriggerController.php`):
- Only **active rules** are tested (`getActiveRules`, ordered by `order`). The group's own `active` flag is not checked.
- If the group has no active rules, the response is **500** `"Internal Firefly III Exception: 200023: No rules in this rule group."`
- The result is the de-duplicated union of each rule's matches. `stop_processing` is ignored.
- Strict rule: one search that ANDs all active triggers plus the date/account filters.
- Non-strict rule: one search per active trigger (OR), each AND-ed with the date/account filters (`G/app/TransactionRules/Engine/SearchRuleEngine.php` `find()`, `findStrictRule`, `findNonStrictRule`).
- Date filters are **inclusive**: `start` means `date >= start 00:00:00` and `end` means `date <= end 23:59:59` (`G/app/Helpers/Collector/Extensions/TimeCollection.php` L437-454).
- `accounts[]` becomes the `account_id` search operator: either the source or the destination is in the set. Any account type is accepted, so the OpenAPI claim "only asset/liabilities" is not implemented.
- Each internal search is capped at 31,337 hits.

Response 200:
- A standard transactions collection (`type: "transactions"`, TransactionGroup objects, the same schema as `GET /api/v1/transactions`, enriched).
- **All results are on one page**: the paginator uses `per_page` = 31337 and `meta.pagination.total` = count. `page` and `limit` are effectively ignored.
- The OpenAPI parameters `search_limit` and `triggered_limit` are **not implemented**.

### 1.8 POST `/api/v1/rule-groups/{id}/trigger` (applies changes!)

**Parameters:**
- Same query parameters as §1.7 (`G/app/Api/V1/Requests/Models/RuleGroup/TriggerRequest.php`).
- `accounts` is **not validated** here. Unknown IDs make the search find nothing.

**Execution:**
- Actions run **synchronously** inside the HTTP request (`SearchRuleEngine::fire()`), then the server returns **204 with an empty body**.
- The OpenAPI wording "asynchronous job execution" is outdated.
- No result count or per-action failure information is returned.
- Failed actions fire `RuleActionFailedOnArray` (a user notification), not an HTTP error.
- Use a long read timeout.

**Differences from automatic processing:**
- The controller calls `setRules()`, not `setRuleGroups()`. As a result **`rule.stop_processing` does NOT skip later rules** ("Since not in the context of a group, do not stop", `SearchRuleEngine.php` L112). Compare with automatic processing in `G/app/Listeners/Model/TransactionGroup/SupportsGroupProcessingTrait.php` L49-86, which uses `setRuleGroups()`.
- `group.active` is not checked.
- Changes made by rules here do **not** fire webhooks or re-run rules (`fireWebhooks=false`, `applyRules=false` in `fireStrictRule`/`fireNonStrictRule`).

**DANGER:** if `start`/`end` are sent in the JSON body instead of the query string, validation passes but the values are ignored. The actions then run over the **entire history**.

---

## 2. Rules

### 2.1 Read object (`type: "rules"`)

Source: `G/app/Transformers/RuleTransformer.php`.

`attributes`:
- `rule_group_id`: String
- `rule_group_title`: String
- `title`: String
- `description`: String, **HTML-escaped** (see below)
- `order`: Int, 1-based position **within its group**
- `active`, `strict`, `stop_processing`: Boolean
- `trigger`: `"store-journal" | "update-journal" | "manual-activation"`
- `triggers[]`: `{id: String, created_at, updated_at, type: String, value: String, prohibited: Boolean, order: Int, active: Boolean, stop_processing: Boolean}`
- `actions[]`: `{id: String, created_at, updated_at, type: String, value: String, order: Int, active: Boolean, stop_processing: Boolean}`

Notes on `triggers[]` and `actions[]`:
- Both are sorted by `order ASC`.
- `triggers[]` never contains the internal `user_action` row. That row is the `trigger` moment.
- `type` is returned without the `-` prefix. Negation is reported as `prohibited: true`.
- For no-context triggers `value` is always `"true"`.
- Action `value` is `""` for no-value actions. The DB columns are NOT NULL `varchar(255)`.

**Rule descriptions are HTML-escaped.** The `Rule::description` mutator calls `e($value)` (`G/app/Models/Rule.php` L83-86):
- `&` comes back as `&amp;` and `"` as `&quot;` (also `<`, `>`, `'`).
- Decode for display.
- Sending the GET value back unchanged double-escapes it. Send a description only when the user edited it, and send the decoded text.
- Rule-group descriptions and titles are **not** escaped.

If a legacy rule has no `user_action` row, the transformer throws a 500 for that rule and for any list that contains it.

### 2.2 Semantics

Sources: `RuleRepository`, `SearchRuleEngine`, and the docs page `how-to/firefly-iii/features/rules.md`.

- **`trigger`** (when the rule runs automatically):
  - `store-journal`: after a transaction is created.
  - `update-journal`: after a transaction is edited.
  - `manual-activation`: never automatic. It runs only via UI "apply" or the API trigger endpoints (`getStoreRules`/`getUpdateRules` filter on these values).
- **`strict`**:
  - `true`: ALL active triggers must match (one AND search).
  - `false`: ANY trigger is enough (one search per trigger, union).
  - **The default in code is `false`** (`RuleRepository::store` L345). The OpenAPI spec says the default is `true`, which is wrong. Always send it explicitly.
- **`rule.stop_processing`:** in group context (automatic processing), if this rule matched, the later rules of the same group are skipped. It is ignored by the API trigger endpoints.
- **`trigger.stop_processing`:** applies to non-strict rules only. Once this trigger finds at least one transaction, the remaining triggers are not searched.
- **`trigger.prohibited`:** NOT/negation. It is stored as a `-` prefix on the trigger type.
- **`action.stop_processing`:** if this action changed the journal, the later actions for that journal are skipped.
- Inactive rules, triggers and actions are skipped.

**Execution order:** groups by `order`, then rules by `order` and then `id`.

**Edge case:** a strict rule with **zero active triggers** matches every transaction in scope. Its search contains only the date/account/journal operators.

### 2.3 POST `/api/v1/rules`

Source: `G/app/Api/V1/Requests/Models/Rule/StoreRequest.php`.

| field | JSON | req | rules and behaviour |
|---|---|---|---|
| `title` | string | yes | 1..100. Unique across **all** of the user's rules, not per group. |
| `description` | string | no | ≤32768, newlines kept, then HTML-escaped (§2.1). |
| `rule_group_id` | string or int | yes unless `rule_group_title` | `belongsToUser:rule_groups` |
| `rule_group_title` | string | yes unless `rule_group_id` | must match an existing group; it is never created. **Avoid it** (see below). |
| `trigger` | string | **yes** | `in:store-journal,update-journal,manual-activation` |
| `order` | int | no | 0..16777216. Default: appended last. Clamped to max+1 (`RuleRepository::setOrder` L283). |
| `active` | bool | no | default `true` |
| `strict` | bool | no | default **`false`** |
| `stop_processing` | bool | no | default `false` |
| `triggers` | array | yes | at least 1 item and at least 1 active item |
| `actions` | array | yes | at least 1 item and at least 1 active item |

**`triggers[]` item:**

| key | JSON | notes |
|---|---|---|
| `type` | string | required, `in:` all keys of `config('search.operators')` (`G/app/Support/Request/GetRuleConfiguration.php`). Use the canonical keys from §3. |
| `value` | string | always send it. Validated as `min:1`, `max:1024`, `ruleTriggerValue`. **The DB column is `varchar(255)`** (`G/database/migrations/2016_06_16_000002_create_main_tables.php` L417), so keep values ≤255 characters or PostgreSQL errors out with a 500. |
| `prohibited` | bool | default `false` |
| `active` | bool | default `true` |
| `stop_processing` | bool | default `false` |
| `order` | (ignored) | the stored order is the array index + 1 (`RuleRepository::storeTriggers` L490) |

**`actions[]` item:**

| key | JSON | notes |
|---|---|---|
| `type` | string | required, `in:` keys of `config('firefly.rule-actions')`, the 23 keys in §4 |
| `value` | string | **the key MUST be present on every action.** `getRuleActions()` reads `$action['value']` without a default (StoreRequest L211, UpdateRequest L221), so a missing key raises "Undefined array key" and a 500. Use `""` for no-value actions. Required non-empty for the context actions (§4). DB column `varchar(255)` (migration L395). |
| `active` | bool | default `true` |
| `stop_processing` | bool | default `false` |
| `order` | (ignored) | array index + 1 |

**Validation quirks:**
- **Trigger `value` is NOT actually required by the validator.** The rule string is `required_if:actions.*.type,<trigger keys>` (StoreRequest L89), which references the *actions* array by mistake, so it never fires.
  - On POST, a trigger without a `value` key is stored as `""`. For a context trigger such as `description_contains` that can match broadly.
  - The client must enforce non-empty values itself.
  - `""` or `null` are rejected (`min:1`), but only if the key is present.
- The "at least one active" checks use strict `true ===` against the raw input. Send JSON booleans, not strings.
- Error keys:
  - Missing or empty `triggers` or `actions`: the error is attached to **`errors.title`** ("Rule must have at least one trigger." / "Rule must have at least one action.").
  - All triggers or actions inactive: `errors["triggers.N.active"]` / `errors["actions.N.active"]`.
  - Bad values: `errors["triggers.N.value"]` "This value is invalid for the selected trigger.", or `errors["actions.N.value"]` "This value is invalid for the selected action." or "Invalid expression. …" (`G/resources/lang/en_US/validation.php` L73-75, L110-113).

**Group resolution** (`RuleRepository::store` L322-335):
- If both `rule_group_id` and `rule_group_title` are present, **the title wins**.
- `"rule_group_title": null` becomes `""`. The lookup then fails with `FireflyException('No such rule group.')`, which returns 500. Omit the key instead.
- `belongsToUser` does **not** filter `deleted_at` (FireflyValidator L106-116). A soft-deleted group's ID or title passes validation and then fails with 500.
- Title validation also returns 422 when a deleted group and a live group share the title, because the count must be exactly 1.
- Recommendation: always send `rule_group_id` taken from a fresh `GET /rule-groups`.

**Response:** 200 with the rule, refreshed. Trigger and action IDs are new.

### 2.4 PUT `/api/v1/rules/{id}`

Sources: `G/app/Api/V1/Requests/Models/Rule/UpdateRequest.php`, `RuleRepository::update()` L404-449.

**Partial update for scalars.** `title`, `description`, `rule_group_id`, `trigger`, `strict`, `stop_processing`, `active` and `order` are applied only if the key is present.

`rule_group_title` is validated but **ignored**: it is not in `getAll()`. To move a rule, use `rule_group_id`.

**`triggers` key present: full replacement.**
- All existing triggers except `user_action` are deleted (L434) and recreated from the array.
- New IDs are created, and the order comes from the array position.
- Editing a single trigger is impossible: always send the whole list.

**`actions` key present: full replacement** (L442), handled independently of `triggers`. Omit a key to leave that list untouched.

Null and empty values:

| sent | result |
|---|---|
| `"triggers": []` | 422 |
| `"triggers": null` | **accepted, and wipes all triggers** (`has()` is true, `get()` is null, so an empty list is stored; the null-check in `withValidator` does not fire, UpdateRequest L150/L193/L231-250). Combined with a strict rule and `store-journal`, this could then match every new transaction. **Never serialise null.** |
| `"actions": null` | wipes all actions |
| `"order": null` | becomes 0, moving the rule to the top |
| `"rule_group_id": null` | becomes 0, then a DB error (500) |
| `"description": null` | becomes `""` |

Per-item requirements:
- Every trigger item MUST contain the `type` and `value` keys. `$trigger['value']` has no default (L245), so a missing key returns 500.
- Every action item MUST contain `type` and `value`.
- `prohibited`, `active` and `stop_processing` on PUT trigger items are passed through raw. `storeTriggers` negates only when `prohibited` is exactly JSON `true`, so the string `"true"` is silently ignored (RuleRepository L499-501). Use JSON booleans.

`order`:
- The server runs `resetRuleOrder(group)` and then `moveRule()`.
- The value is clamped to max+1. Positions are 1-based within the group.

`rule_group_id`:
- Moves the rule into that group and renumbers it there.
- The old group keeps a gap until its next reset.
- A soft-deleted group's ID passes validation, orphans the rule, and returns 500.

**Response:** 200 with the rule.

### 2.5 DELETE `/api/v1/rules/{id}`

- Returns 204.
- Triggers and actions are hard-deleted and the rule is soft-deleted (`RuleRepository::destroy` L57, `DeletedRuleObserver`).
- The siblings' `order` is not renumbered; the gap closes on the next store or update in that group.
- Transactions the rule already changed are untouched.

### 2.6 GET `/api/v1/rules/{id}/test`

Source: `G/app/Api/V1/Requests/Models/Rule/TestRequest.php`, `G/app/Api/V1/Controllers/Models/Rule/TriggerController.php`.

- Parameters, query-only rules and response are as in §1.7: `start`, `end`, `accounts[]`, where each account is `required|exists|belongsToUser`.
- The test runs even if the rule or its group is **inactive**, because `find()` does not check `active`.

### 2.7 POST `/api/v1/rules/{id}/trigger`

- Same parameters as §2.6, but `accounts.*` are not `required` here.
- Runs synchronously and returns 204 with an empty body.
- An inactive rule does nothing and still returns 204 (`fireRule` checks `active`).
- Changes do not fire webhooks.
- The same DANGER as §1.8 applies: `start`/`end` must go in the query string.

### 2.8 GET `/api/v1/rules/validate-expression?expression=<url-encoded>`

Source: `G/app/Api/V1/Controllers/Models/Rule/ExpressionController.php`, `G/app/Api/V1/Requests/Models/Rule/ValidateExpressionRequest.php`.

- Valid: 200 `{"valid": true}`.
- Invalid: 422 with `errors.expression: ["Invalid expression. <Symfony message>"]`.
- If the expression engine is OFF, the response is **always** 200.
- **Read-only probe for the engine state:** `expression==(`. A 422 means the engine is ON; a 200 means it is OFF.

---

## 3. Trigger catalogue (`triggers[].type`), v6.7.15

**Where the list comes from:**
- Validation accepts **every key** of `config/search.php` `operators`: **235 keys** = **145 canonical** + **90 aliases**.
- The UI offers canonical keys only, excluding `user_action` (`G/app/Http/Controllers/Json/RuleController.php` `trigger()`).
- Use exactly the **144 canonical keys** below.
- Aliases are accepted and stored verbatim, but avoid them. Examples: `amount_exactly`→`amount_is`, `from_account_is`→`source_account_is`, `subscription_is`→`bill_is`, `date`/`on`→`date_on`, `before`→`date_before`, `has_notes`→`any_notes`.
- **Never send `user_action`.** It would be stored as an extra row that later PUTs never delete.

**Negation** is `"prohibited": true`. A `-` prefix inside `type` returns 422.

**Value rules** (`FireflyValidator::validateRuleTriggerValue` L407-500, then the search engine):
- **No-context triggers (22):** send `value: "true"`. For 21 of them the validator requires exactly the string `"true"`, also when `prohibited` is set; `has_foreign_amount` is not checked. Server side the value is stored as `""` and the read model returns `"true"`.
- **Amounts:** use a dot decimal and a positive number, for example `"123.45"`.
  - `amount_less` and `amount_more` must pass `is_numeric` (so `"12,5"` is rejected).
  - `amount_is`, `foreign_amount_*` and `*_balance_*` are not validated.
  - At search time commas become dots and the absolute value is used (`G/app/Support/Search/OperatorQuerySearch.php` L2377-2458).
- **`source_account_id` / `destination_account_id`:** must be numeric and > 0 (one ID).
- **`account_id`, `id`, `journal_id`:** comma-separated lists work at search time and are not validated.
- **`transaction_type`:** `ucfirst(value)` must be an existing type. Use `withdrawal`, `deposit` or `transfer` (English only). The full type set is Withdrawal, Deposit, Transfer, Opening balance, Reconciliation, Invalid, Liability credit.
- **`currency_is` / `foreign_currency_is`:** a currency code (`CZK`), a name, or `"Name (CZK)"` (`findCurrency`, OperatorQuerySearch L273). An unknown currency matches nothing.
- **Dates** (`G/app/Support/ParseDateString.php`), accepted formats:
  - `YYYY-MM-DD` (years 19xx and 20xx)
  - keywords: `today`, `yesterday`, `tomorrow`, `start of this week`, `end of this week`, and the same pair for `month`, `quarter` and `year`
  - relative: `+Nd`, `-Nw`, `+Nm`, `-Nq`, `+Ny`, combinable with spaces (e.g. `-1m +3d`)
  - partial ranges: `YYYY-MM-xx`, `YYYY-xx-xx`, `xxxx-MM-xx`, `xxxx-xx-DD`, `xxxx-MM-DD`, `YYYY-xx-DD`
  - a bare year: `YYYY`
- **Date validation at save time:** only `date_before` and `date_after` (plus aliases) are checked. Other date triggers with a bad value are saved but match nothing. `_before`/`_after` act inclusively per the collector (`<= 23:59:59` and `>= 00:00:00`).
- **Quoting:** the engine wraps the value in `"…"` when building the search query (`SearchRuleEngine` L256, L343). Avoid `"` inside values.

### 3.1 No-context triggers (value `"true"`), 22 keys

| key | EN label (en_US) | CZ |
|---|---|---|
| `reconciled` | Transaction is reconciled | Transakce je odsouhlasená |
| `has_attachments` / `has_no_attachments` | Has any / no attachments | Má / nemá přílohy |
| `has_any_category` / `has_no_category` | Has a (any) / no category | Má / nemá kategorii (počáteční zůstatky bez kategorie vynechává, `MetaCollection::withoutCategory`) |
| `has_any_budget` / `has_no_budget` | Has a (any) / no budget | Má / nemá rozpočet |
| `has_any_bill` / `has_no_bill` | Has a (any) / no subscription | Má / nemá předplatné |
| `has_any_tag` / `has_no_tag` | Has (any) / no tag(s) | Má / nemá štítky |
| `any_notes` / `no_notes` | Has (any) / no notes | Má / nemá poznámky |
| `any_external_url` / `no_external_url` | Has an / no external URL | Má / nemá externí URL |
| `any_external_id` / `no_external_id` | Has an / no external ID | Má / nemá externí ID |
| `source_is_cash` | Source account is (cash) | Zdroj je hotovost |
| `destination_is_cash` | Destination account is (cash) | Cíl je hotovost |
| `account_is_cash` | Either account is cash | Kterýkoli účet je hotovost |
| `has_foreign_amount` | (no en_US label) | Má částku v cizí měně |
| `exists` | Any transaction matches(!) | Pravda pro výdaje, příjmy a převody; počáteční zůstatky, vyrovnání a liability credit vynechává (`GroupCollector::exists`). S `prohibited` nenajde nic. |

### 3.2 Context triggers (value required), 122 keys

**Text families**, each with the variants `_is` (je přesně), `_contains` (obsahuje), `_starts` (začíná na), `_ends` (končí na). These 17 families give 68 keys:

| family keys | meaning (CZ) |
|---|---|
| `description_*` | Popis |
| `notes_*` | Poznámky |
| `source_account_*` | Název zdrojového účtu |
| `destination_account_*` | Název cílového účtu |
| `account_*` | Název kteréhokoli účtu (zdroj nebo cíl) |
| `source_account_nr_*` | Číslo účtu / IBAN zdroje |
| `destination_account_nr_*` | Číslo účtu / IBAN cíle |
| `account_nr_*` | Číslo účtu / IBAN kteréhokoli |
| `category_*` | Kategorie |
| `budget_*` | Rozpočet |
| `bill_*` | Předplatné (subscription) |
| `tag_*` (`tag_is`, `tag_contains`, `tag_starts`, `tag_ends`) | Kterýkoli štítek |
| `external_id_*` | Externí ID |
| `internal_reference_*` | Interní reference |
| `external_url_*` | Externí URL |
| `attachment_name_*` | Název přílohy |
| `attachment_notes_are` / `_contains` / `_starts` / `_ends` | Poznámky přílohy (note the suffix `_are`, not `_is`) |

**Other context triggers:**

| key(s) | value | CZ |
|---|---|---|
| `tag_is_not` | tag name | Žádný štítek není … |
| `account_id` | ID or comma list | ID kteréhokoli účtu |
| `source_account_id`, `destination_account_id` | single int > 0 | ID zdrojového / cílového účtu |
| `id` | ID or comma list | ID transakce |
| `journal_id` | ID or comma list | ID transaction journal |
| `recurrence_id` | ID | ID opakované transakce |
| `transaction_type` | withdrawal / deposit / transfer | Typ transakce |
| `currency_is`, `foreign_currency_is` | code or name | Měna / cizí měna |
| `sepa_ct_is` | text | SEPA CT |
| `date_on`, `date_before`, `date_after` | date | Datum transakce je / před / po |
| `interest_date_{on,before,after}` | date | Datum úroku |
| `book_date_{on,before,after}` | date | Datum zaúčtování |
| `process_date_{on,before,after}` | date | Datum zpracování |
| `due_date_{on,before,after}` | date | Datum splatnosti |
| `payment_date_{on,before,after}` | date | Datum platby |
| `invoice_date_{on,before,after}` | date | Datum faktury |
| `created_at_{on,before,after}` | date | Vytvořeno |
| `updated_at_{on,before,after}` | date | Naposledy upraveno |
| `amount_is`, `amount_less`, `amount_more` | amount | Částka je / ≤ / ≥ (per the labels) |
| `foreign_amount_is`, `foreign_amount_less`, `foreign_amount_more` | amount | Cizí částka je / menší / větší |
| `source_balance_{gte,gt,lte,lt,is}` | amount | Zůstatek zdroje ≥ / > / ≤ / < / = (heavy search) |
| `destination_balance_{gte,gt,lte,lt,is}` | amount | Zůstatek cíle (heavy search) |

Count check: 68 + 1 + 6 + 1 + 2 + 1 + 27 + 6 + 10 = **122**. With the 22 no-context keys that makes 144, plus the internal `user_action`, for 145 canonical keys.

---

## 4. Action catalogue (`actions[].type`), 23 keys

Source: `G/config/firefly.php` L448-482 (`rule-actions`) and L483-499 (`context-rule-actions`).

The **context list** enforced by `required_if` is: `set_category`, `set_budget`, `add_tag`, `remove_tag`, `set_description`, `set_source_account`, `set_destination_account`, `set_notes`, `link_to_bill`, `convert_transfer`. The list also names `append_*`/`prepend_*`, which are not valid types.

`ruleActionValue` (FireflyValidator L339-400) additionally checks that the named entity **exists** for `set_budget`, `link_to_bill`, `convert_transfer` and `update_piggy`. It skips that check when the value is an expression and the engine is ON.

| key | value | required by validator | runtime notes | CZ |
|---|---|---|---|---|
| `set_category` | category name | yes | created if missing (`CategoryFactory::findOrCreate`) | Nastavit kategorii |
| `clear_category` | `""` | no | | Odebrat kategorii |
| `set_budget` | budget name | yes, must exist | applies to withdrawals only | Nastavit rozpočet |
| `clear_budget` | `""` | no | | Odebrat rozpočet |
| `add_tag` | tag name | yes | created if missing | Přidat štítek |
| `remove_tag` | tag name | yes | | Odebrat štítek |
| `remove_all_tags` | `""` | no | | Odebrat všechny štítky |
| `set_description` | text | yes | | Nastavit popis |
| `set_source_account` | account name | yes | for withdrawals and transfers it must be an existing asset account | Nastavit zdrojový účet |
| `set_destination_account` | account name | yes | analogous | Nastavit cílový účet |
| `set_notes` | text | yes | | Nastavit poznámky |
| `clear_notes` | `""` | no | | Smazat poznámky |
| `link_to_bill` | subscription name | yes, must exist | | Propojit s předplatným |
| `convert_withdrawal` | optional expense account name | no | blank: named after the original account; created if missing; not on split groups | Převést na výdaj |
| `convert_deposit` | optional revenue account name | no | as above | Převést na příjem |
| `convert_transfer` | asset or liability account name | yes, must exist | not on split groups | Převést na převod |
| `switch_accounts` | `""` | no | transfers only; not on split groups | Prohodit zdroj a cíl |
| `update_piggy` | piggy bank name | effectively yes (existence check) | adds or removes the amount depending on the linked account | Přidat/odebrat v pokladničce |
| `delete_transaction` | `""` | no | **irreversible**: deletes the whole group if it has one journal, otherwise that journal | SMAZAT transakci |
| `set_source_to_cash` | `""` | no | | Zdroj = hotovost |
| `set_destination_to_cash` | `""` | no | | Cíl = hotovost |
| `set_amount` | number ≠ 0, dot decimal | **not validated** | a non-numeric or zero value fails only at runtime; not on split groups | Nastavit částku |
| `set_transaction_date` | date (`Carbon::parse`) | **not validated** | added in v6.7.12 (changelog) | Nastavit datum transakce |

"No value" actions are `clear_category`, `clear_budget`, `remove_all_tags`, `clear_notes`, `switch_accounts`, `delete_transaction`, `set_source_to_cash` and `set_destination_to_cash`. Send `"value": ""`. The server turns it into null and stores `""`.

Sources:
- the action classes `G/app/TransactionRules/Actions/*.php`
- the docs page `references/firefly-iii/rule-actions.md` (conversion semantics)
- the en_US labels in `G/resources/lang/en_US/firefly.php`

Do not trust the OpenAPI `RuleActionKeyword` enum. It lists `user_action` and `append_*` (invalid) and is missing `update_piggy`, `switch_accounts`, `set_source_to_cash`, `set_destination_to_cash`, `set_amount`, `remove_all_tags`… and `set_transaction_date`.

---

## 5. Rule expressions (action values starting with `=`)

**Enabling:**
- The runtime gate is the admin setting `AppConfiguration('enable_expression_engine')`, **default false**: Administration → Configuration → "Enable expression engine" (`G/app/Http/Controllers/Admin/ConfigurationController.php` L82, L124).
- Changelog v6.7.1: "now disabled by default and must be turned on again in /settings".
- The config feature flag `feature_flags.expression_engine=true` is not the gate.
- The setting is not exposed in `GET /api/v1/configuration`. Use the probe in §2.8.

**Engine OFF:**
- `=…` values are stored and used **literally**.
- The existence checks of `ruleActionValue` still apply.

**Engine ON:**
- A value is an expression when it starts with `=` and is longer than 1 character (`ActionExpression::isExpression`).
- On save, `IsValidActionExpression` lints `substr(value, 1)` with a whitelist of variable names. A syntax error or unknown variable returns 422 `actions.N.value: "Invalid expression. <msg>"`.
- Existence checks are skipped for expressions.
- At runtime the expression is evaluated per journal (`RuleAction::getValue`, `G/app/Models/RuleAction.php` L43-66):
  - A `SyntaxError` falls back to the raw string.
  - An array result throws.
  - `\=` at the start means a literal `=`: the first character is stripped.

**Syntax:** Symfony ExpressionLanguage **v8.2.0** (composer.lock).
- Literals: `'str'`, `"str"`, numbers, `true`, `false`, `null`, `[…]`, `{k: v}`
- `~` for string concatenation
- Arithmetic: `+ - * / % **`
- Comparison: `== === != !== < > <= >=`, plus `matches`, `contains`, `starts with`, `ends with`
- Logic: `and`/`&&`, `or`/`||`, `not`/`!`, `xor`
- Membership: `in`, `not in`
- Conditionals: `a ? b : c`, `?:`, `??`

**Functions:** only `min`, `max`, `substr`, `strlen`, `strpos`, `strtolower`, `strtoupper`, `ucfirst`, `ucwords` (`G/app/TransactionRules/Engine/CustomExpressionLanguage.php`). The override drops Symfony's default `constant()`/`enum()`.

**Variables** (lint whitelist, `G/app/TransactionRules/Expressions/ActionExpression.php`):
- `created_at`, `updated_at`, `transaction_group_title`, `group_created_at`, `group_updated_at`
- `description`, `date`, `transaction_type_type`
- `source_account_id`, `amount`, `currency_code`, `currency_name`, `currency_symbol`, `currency_decimal_places`
- `foreign_amount`, `foreign_currency_code`, `foreign_currency_name`, `foreign_currency_symbol`, `foreign_currency_decimal_places`
- `destination_account_id`, `source_account_name`, `source_account_iban`, `source_account_type`, `destination_account_name`, `destination_account_iban`, `destination_account_type`
- `category_id`, `category_name`, `budget_id`, `budget_name`, `tags`
- `interest_date`, `payment_date`, `invoice_date`, `book_date`, `due_date`, `process_date`
- `notes`

**Examples** from the docs:
- `=description`
- `=amount-(amount/121)*21`
- `=description~description`
- `=strlen(description)`
- `=substr(description, 0, -4)`
- `=substr(destination_account_name, 0, strpos(destination_account_name,'via'))`

**Scope:**
- Expressions apply to every action that uses a value (§4 rows with a value).
- **Triggers do not support expressions.**
- The OpenAPI example `{{ description | upper }}` is not valid syntax for this engine.

---

## 6. Ordering (no move endpoints)

- **Groups:** global order 1..n per user. `PUT /api/v1/rule-groups/{id}` with `{"order": k}`. Not clamped, so keep k in 1..count.
- **Rules:** order 1..n **within their group**. `PUT /api/v1/rules/{id}` with `{"order": k}`. Clamped to max+1.
- **Move up/down:** send the current order −1 or +1. The server shifts the neighbours. **Re-fetch the list afterwards.**
- **Triggers and actions:** their order is the array position inside a full-replacement PUT. The per-item `order` field is ignored.
- **UI-only routes** (session and CSRF required, not usable with a PAT): `POST /rule-groups/move` and `POST /rules/move-rule/{rule}/{ruleGroup}` (`G/routes/web.php` L1236, L1259).

---

## 7. Kotlin / Retrofit hints

```kotlin
val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
// PUT DTOs: all fields nullable = null so absent keys are not sent (explicitNulls=false).
// Nested trigger/action DTOs: NON-null fields so "value"/booleans are ALWAYS sent.
@Serializable data class RuleTriggerIn(val type: String, val value: String /* "true" for no-context */,
  val prohibited: Boolean = false, val active: Boolean = true,
  @SerialName("stop_processing") val stopProcessing: Boolean = false)
@Serializable data class RuleActionIn(val type: String, val value: String /* "" when no value */,
  val active: Boolean = true, @SerialName("stop_processing") val stopProcessing: Boolean = false)
@Serializable data class RuleStore(val title: String, val description: String? = null,
  @SerialName("rule_group_id") val ruleGroupId: String, val trigger: String /* store-journal|update-journal|manual-activation */,
  val order: Int? = null, val active: Boolean = true, val strict: Boolean, // send explicitly
  @SerialName("stop_processing") val stopProcessing: Boolean = false,
  val triggers: List<RuleTriggerIn>, val actions: List<RuleActionIn>)
@Serializable data class RuleUpdate(val title: String? = null, val description: String? = null,
  @SerialName("rule_group_id") val ruleGroupId: String? = null, val trigger: String? = null,
  val order: Int? = null, val active: Boolean? = null, val strict: Boolean? = null,
  @SerialName("stop_processing") val stopProcessing: Boolean? = null,
  val triggers: List<RuleTriggerIn>? = null, // full list or null(=omitted)
  val actions: List<RuleActionIn>? = null)

@GET("api/v1/rules/{id}/test") suspend fun testRule(@Path("id") id: String,
  @Query("start") start: String?, @Query("end") end: String?,
  @Query("accounts[]") accounts: List<Long>?): TransactionListResponse
@POST("api/v1/rules/{id}/trigger") suspend fun triggerRule(@Path("id") id: String,
  @Query("start") start: String, @Query("end") end: String, // QUERY, never body
  @Query("accounts[]") accounts: List<Long>?, @Body empty: JsonObject = JsonObject(emptyMap())): Response<Unit>
```

**Safe UX for triggering rules:**
1. Run `GET …/test` with the same start, end and accounts.
2. Show the count and a preview.
3. Get explicit confirmation.
4. Call `POST …/trigger`.
5. Re-fetch the affected data.

---

## 8. Where code contradicts OpenAPI (6.7.8 yaml) or the docs

1. `strict`: the spec default is `true`; the code default is `false`.
2. The trigger endpoints are described as asynchronous; they are synchronous and return 204.
3. `search_limit` and `triggered_limit` are documented but not implemented.
4. "Only asset/liability accounts, others dropped" is documented; the code accepts any account ID.
5. "Both start and end must be present" is documented; the code accepts either one alone.
6. The `RuleActionKeyword` and `RuleTriggerKeyword` enums are outdated. The authoritative lists are `config/firefly.php` and `config/search.php`.
7. `RuleTriggerUpdate` lacks `prohibited`, but the code honours it on PUT.
8. `RuleUpdate` mentions `rule_group_title`, but the code ignores it on PUT.
9. The validate-expression example `{{ … }}` is wrong.

### Gotchas
- POST /rules/{id}/trigger and /rule-groups/{id}/trigger read start/end ONLY from the query string; if sent in the JSON body they pass validation but are ignored, so actions run over the ENTIRE history.
- Trigger endpoints run synchronously inside the request and return 204 with an empty body. There is no result count, and failed actions surface only as user notifications. Use a long timeout and always run the matching GET .../test first.
- POST /rule-groups/{id}/trigger uses setRules(), so rule.stop_processing does NOT stop later rules and the group's active flag is ignored. Automatic processing (setRuleGroups) behaves differently.
- GET /rule-groups/{id}/test and /trigger return HTTP 500 ('200023: No rules in this rule group.') when the group has no ACTIVE rules.
- accounts must be sent as accounts[]=N (PHP array). A scalar accounts=N causes a TypeError and a 500.
- Test endpoints return ALL matches in one page (per_page 31337); page and limit are ignored. Date filters are inclusive.
- PUT /rules: a present 'triggers' or 'actions' key REPLACES the whole list (new IDs, order = array position). 'triggers': null is NOT rejected and wipes all triggers; 'actions': null wipes all actions. Never serialise nulls (kotlinx explicitNulls=false).
- PUT null scalars count as present: order null moves to position 0 (top), rule_group_id null leads to a DB error 500, description null becomes ''. Omit unchanged fields.
- Every action item (POST and PUT) and every trigger item (PUT) MUST contain the 'value' key; a missing key causes 'Undefined array key' and a 500. Use '' for no-value actions and 'true' for no-context triggers.
- Trigger 'value' is not really required by validation (the required_if mistakenly references actions.*.type). On POST, a context trigger without a value is stored empty and can match broadly; validate client-side.
- trigger_value and action_value are varchar(255) in the DB while validation allows trigger values up to 1024 characters. Values over 255 cause a PostgreSQL error and a 500, so cap at 255.
- Send JSON booleans. The 'at least one active trigger/action' checks use strict true===, and PUT trigger 'prohibited' must be JSON true (the string 'true' is silently ignored).
- Negation = 'prohibited': true; a '-' prefix in 'type' is rejected (422). Never send 'user_action' in triggers[].
- Validation accepts 235 trigger keys including 90 aliases; use the 144 canonical keys (the UI list). For no-context triggers send the string 'true'.
- Missing or empty triggers/actions are reported under errors.title, not under errors.triggers.
- strict defaults to FALSE in code (OpenAPI says true); always send it. A strict rule with zero active triggers matches every transaction in scope.
- Rule descriptions are HTML-escaped on save (e()); GET returns &amp; etc. Decode for display; re-sending the raw GET value double-escapes it.
- rule_group_title on POST wins over rule_group_id, and null becomes '' which causes a 500. It is ignored on PUT. Soft-deleted group IDs/titles pass belongsToUser validation and then fail with 500. Always use rule_group_id from a fresh GET.
- Rule titles must be unique across ALL of the user's rules, not per group. Group titles must be unique among non-deleted groups.
- DELETE /rule-groups/{id} soft-deletes ALL its rules (triggers and actions hard-deleted). There is no move-rules option in the API; move rules first via PUT rule_group_id.
- No move up/down endpoints: change 'order' via PUT and re-fetch. Rule order is per group and clamped to max+1; group order is global and NOT clamped.
- GET /rules and GET /rule-groups/{id}/rules have no ORDER BY; sort client-side by group order, then rule order.
- Expression engine is OFF by default since v6.7.1 (admin setting, not exposed in /api/v1/configuration). Probe with GET /rules/validate-expression?expression==( (422 = ON, 200 = OFF). With it OFF, '=...' values are literal.
- set_amount and set_transaction_date values are not validated on save; set_budget, link_to_bill, convert_transfer and update_piggy names must already exist (422 otherwise). Conversions, set_amount and switch_accounts do not work on split transactions.
- Changes made by rule test/trigger do not fire webhooks (fireWebhooks=false).

### Unverified
- POST /rule-groups without 'order' may return 'order': 31337 in the response while the DB stores n. Inferred from Eloquent dirty-tracking in RuleGroupRepository::store/setOrder; not tested live.
- 500 on a missing 'value' key (Undefined array key converted to ErrorException) is inferred from code; not tested live.
- 'triggers': null on PUT wiping all triggers (and 'actions': null wiping actions) is inferred from UpdateRequest and RuleRepository::update; not tested live.
- The 255-character limit comes from the 2016 create_main_tables migration; no later ALTER was found among the 62 migrations at the tag, but the actual column type on the user's PostgreSQL was not inspected.
- How trigger values containing double quotes or backslashes behave after being wrapped in "..." for the search parser is not verified.
- Whether the expression variable 'tags' evaluates to an array (which would throw 'Result of evaluating the expression is an array') is not verified; the docs list it as a text field.
- Runtime expression errors other than SyntaxError (e.g. division by zero) are not caught in RuleAction::getValue; their effect on the trigger endpoint (500 vs partial run) is not verified.
- ActionExpressionLanguageProvider (constant/constant2) is registered only on the ExpressionLanguage singleton, while ActionExpression resolves CustomExpressionLanguage directly, so these functions are likely unavailable. Inferred, not tested.
- Whether the expression engine is enabled on the user's server is unknown (use the validate-expression probe).
- Inclusivity of amount_less/amount_more (labels say 'or equal') and foreign_amount_less/more (labels say strict) was not verified in the collector code.
- The newest OpenAPI file is v6.7.8; no v6.7.15 yaml exists in api-docs/dist, so the spec comparison is against 6.7.8.
- Rule-group 'description' could be null in legacy rows; new rows store ''. Declared nullable as a precaution.
- Timing and performance of synchronous trigger runs on large histories was not measured.

### Sources
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/api.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/web.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Rule/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Rule/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Rule/TestRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Rule/TriggerRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Rule/ValidateExpressionRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/RuleGroup/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/RuleGroup/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/RuleGroup/TestRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/RuleGroup/TriggerRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Rule/ (Show/Store/Update/Destroy/Trigger/ExpressionController.php)
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/RuleGroup/ (Show/Store/Update/Destroy/List/TriggerController.php)
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Autocomplete/RuleController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Rule/RuleRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/RuleGroup/RuleGroupRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/RuleTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/RuleGroupTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/Rule.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/RuleGroup.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/RuleAction.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Handlers/Observer/DeletedRuleGroupObserver.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Handlers/Observer/DeletedRuleObserver.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/TransactionRules/Engine/SearchRuleEngine.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/TransactionRules/Engine/CustomExpressionLanguage.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/TransactionRules/Expressions/ActionExpression.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/TransactionRules/Actions/ (SetAmount, SetTransactionDate, UpdatePiggyBank, Convert*, SetCategory, SetBudget, AddTag, SetSourceAccount, DeleteTransaction, SwitchAccounts)
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsValidActionExpression.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsBoolean.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Request/GetRuleConfiguration.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Request/ConvertsDataTypes.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Validation/FireflyValidator.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/ParseDateString.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/Search/OperatorQuerySearch.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Helpers/Collector/Extensions/TimeCollection.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Listeners/Model/TransactionGroup/SupportsGroupProcessingTrait.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Providers/FireflyServiceProvider.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Http/Controllers/Json/RuleController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Http/Controllers/RuleGroup/DeleteController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Http/Controllers/Admin/ConfigurationController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/System/ConfigurationController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/Handler.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/search.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/bindables.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/database/migrations/2016_06_16_000002_create_main_tables.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/resources/lang/en_US/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/resources/lang/en_US/validation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/changelog.md
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/composer.lock
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/features/rules.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/features/expressions.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/rule-actions.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/rule-triggers.md
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/references/firefly-iii/rule-expressions.md
- https://raw.githubusercontent.com/symfony/symfony-docs/8.0/reference/formats/expression_language.rst
- Local read-only samples (shapes only): C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/rules.json, rule_groups.json


---

# Reviewer corrections (take precedence)

- **Claim:** Categories spec: 'Kategorie bez barvy mají v živých datech color "" (prázdný řetězec), takže "" berte jako null.'
  **Correction:** The live data has both forms. In scratchpad/api/categories.json, 12 of 19 categories have color null and 7 have "". Treat both null and "" as 'no colour'. A category POST without color always stores "", because Category StoreRequest::getAll() always includes 'color' => convertString('color'). Older categories and categories created in the web UI have null.
  _Source:_ C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/api/categories.json; https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/StoreRequest.php (getAll L44-53)
- **Claim:** Accounts spec 1.4 (DELETE /accounts): only account_piggy_bank rows are removed, so a piggy bank linked only to this account becomes unreachable (404).
  **Correction:** This is incomplete. AccountDestroyService::destroy() also runs PiggyBank::query()->where('account_id', $account->id)->delete(), a soft delete keyed on the legacy piggy_banks.account_id column. That column still exists (the 2024_11_30_075826_multi_piggy migration made it nullable and did not drop it). So a piggy bank whose legacy account_id still points to the account is soft-deleted, not orphaned. Only piggy banks linked purely through the pivot become unreachable. I did not check whether upgraded legacy rows still have account_id filled in. Impact on the user is low today: piggy_banks.json has 0 items. Also confirmed: DeletedAccountObserver deletes every journal that touches the account and soft-deletes the whole TransactionGroup of each one.
  _Source:_ https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Destroy/AccountDestroyService.php L58; .../app/Handlers/Observer/DeletedAccountObserver.php; .../database/migrations/2024_11_30_075826_multi_piggy.php L89-139
- **Claim:** Accounts spec 2.6 (object-group DELETE flow): 'For each member category, PUT {"object_group_title":null} (category semantics UNVERIFIED)'.
  **Correction:** Verified. In CategoryUpdateService::update(), object_group_title null or "" goes through convertString() and becomes '', which triggers detach(). object_group_id 0 also detaches. object_group_id null returns 422, because the rule is 'numeric' without 'nullable'. Category POST (CategoryRepository::store) never detaches. Subscriptions also verified: Bill StoreRequest and UpdateRequest read object_group_id and object_group_title (no validation rules for them). In BillUpdateService, a title of ''/null and an id of 0/null both detach and processing continues. A non-empty title or a non-zero id returns early and skips the UpdatedExistingBill event. The 'field names from OpenAPI, UNVERIFIED' caveat for bills can be dropped.
  _Source:_ https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Services/Internal/Update/CategoryUpdateService.php L90-117; .../app/Api/V1/Requests/Models/Category/UpdateRequest.php L51-52, L70; .../app/Repositories/Category/CategoryRepository.php L373-387; .../app/Services/Internal/Update/BillUpdateService.php L84-114
- **Claim:** Categories spec (PUT): 'když pošlete zároveň object_group_title:"X" a object_group_id:0 (nebo null, které se převede na 0), skupina X se nejdřív připojí a hned zase odpojí'.
  **Correction:** Remove '(nebo null ...)'. object_group_id null fails validation with 422 (rule ['numeric','belongsToUser:object_groups,id'], no nullable) before any conversion happens. The attach-then-detach sequence only happens with an explicit 0.
  _Source:_ https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Category/UpdateRequest.php L70; .../app/Services/Internal/Update/CategoryUpdateService.php L104-117
- **Claim:** Accounts spec section 4 (POST): 'Null gives 422 for ... liability_type, liability_direction, interest_period (PUT) ...'.
  **Correction:** On POST, liability_type, liability_direction and interest_period are all 'nullable'. So null gives 422 for liability_type and liability_direction only when type is liability or liabilities (the implicit required_if fires), and interest_period null passes on POST. On PUT, liability_direction and interest_period have no 'nullable', so null is always 422 there. interest (POST and PUT) and currency_id remain non-nullable, as the spec says. Also confirmed: on PUT interest_period is limited to 'in:daily,monthly,yearly', while POST uses config interest_periods (daily, weekly, monthly, quarterly, half-year, yearly).
  _Source:_ https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/Models/Account/StoreRequest.php L120-126; .../Account/UpdateRequest.php L115-117; config/firefly.php L346
- **Claim:** Several specs assume PostgreSQL. Examples: 'Na PostgreSQL je porovnání citlivé na velikost písmen'; rules spec 'keep values <=255 characters or PostgreSQL errors out with a 500'; 'actual column type on the user's PostgreSQL was not inspected'.
  **Correction:** The user's database engine is unknown. CLAUDE.md lists 'databázový engine a jeho verze (MariaDB / PostgreSQL)' as not yet known. The uniqueness validators use a plain WHERE '=' (validateUniqueObjectForUser, validateBelongsToUser). On MariaDB/MySQL with the default utf8mb4 *_ci collation that comparison ignores case and usually accents, so 'Jídlo' vs 'jídlo' (or 'jidlo') returns 422. Values over varchar(255) raise an error only in strict SQL mode; otherwise they are silently truncated. The client should cap trigger and action values at 255 characters, and should handle a 422 on name, whatever the case, for both engines.
  _Source:_ C:/Users/vymet/Projects/Claude/agents/firefly-iii/CLAUDE.md ('Zatím neznámé'); https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Validation/FireflyValidator.php L106-116 and validateUniqueObjectForUser
- **Claim:** Recurrences spec section 10: POST /recurrences/{id}/trigger 'Runs the same job for this recurrence only, with job date = date'.
  **Correction:** A minor precision fix. DateRequest::withValidator() sets the date attribute to getCarbonDate('date')->endOfDay(), so the job date is 23:59:59 of that day in the app time zone. If start and end request attributes are present, the date must also lie between them (validation.between_date). The claim that a missing date gives a 500 is confirmed: the controller calls $date->format() on null. The date is read via $this->get(), so either a query or a body value works.
  _Source:_ https://github.com/firefly-iii/firefly-iii/blob/v6.7.15/app/Api/V1/Requests/DateRequest.php L36-52; .../app/Api/V1/Controllers/Models/Recurrence/TriggerController.php (trigger())
- **Claim:** Object groups (section 2.7 and the gaps list): 'Accounts: `GET /api/v1/accounts?type=all&filter[object_group_id]={id}`'.
  **Correction (live test against the v6.7.15 test server, 2026-12-10):** the parameter is accepted (200, while `filter[object_group]` gives 422) but returns NO account, also for the group that the account is in (`object_group_id` = the group id in the unfiltered list). A plain `object_group_id=` query parameter is ignored. The app therefore loads every account and filters by `object_group_id` itself (pages after the first in parallel).

## Gaps noted by the reviewer
- VERIFICATION LOG (not a gap). These doubtful claims were checked against raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15 and are CORRECT as written: (1) A tag PUT without latitude/longitude/zoom_level deletes the existing location. isValidEmptyPUT() treats missing keys as null, and TagRepository::update() then deletes the locations. Account PUT can never remove a location: AccountUpdateService::updateLocation() only acts on update_location. (2) Rule and rule-group test/trigger read start/end only via $this->query(), so body values are ignored. (3) PUT /rules with 'triggers': null stores an empty trigger list. has() is true, getRuleTriggers() returns [], and RuleRepository::update() deletes and recreates the triggers. 'actions': null does the same for actions. (4) BillFactory defaults active to 0; Bill repeat_freq does not accept daily; Bill PUT end_date/extension_date are not nullable. (5) Recurrence PUT always needs transactions: validateTransactionId adds 'at_least_one_transaction' when the list is empty. (6) ObjectGroupRepository::destroy() detaches only piggy banks, ObjectGroup has no SoftDeletes, no observer exists, and Account/CategoryEnrichment index objectGroups[$key] without a guard. Also confirmed: the piggy bank resource key is 'piggy_banks' on POST and 'piggy-banks' on PUT; the object-group bills pagination uses route api.v1.currencies.bills; recurrence transactions pagination uses api.v1.transactions.index; convertDateTime() uses createFromFormat('Y-m-d'), which keeps the current time of day; Budget StoreRequest maps 'order' from 'active', accepts 'half_year' and 'adjusted', and 'none' without an amount gives 422; rule strict defaults to false, rule_group_title wins over the id, and Rule::description is stored with e(); TagOrId tries the name first; recurrence tags: null passes validation (nullable) before foreach; the changelog version claims hold (6.7.1 expression engine off by default, 6.7.7 issues 12868/12934, 6.7.8 issue 8405 colour, 6.7.12 groupable accounts/categories, issue 13063, set_transaction_date action).
- The user asked to enter transactions and transfers, but no spec in this batch covers POST/PUT/DELETE /api/v1/transactions (withdrawal, deposit, transfer, splits, foreign currency on transfers). Make sure another spec covers it.
- Dashboard budget editing: available budgets are READ-ONLY in v6.7.15. routes/api.php L425-429 comments out POST, PUT and DELETE for /api/v1/available-budgets. No spec says this, so the app can only edit budget limits, not the 'available' amount. The read-side parameters for the dashboard are also missing: GET /api/v1/budgets?start=&end= (spent per budget) and the spent list on /budget-limits.
- The accounts spec says POST /accounts does not add the account to frontpageAccounts, but gives no fix. PUT /api/v1/preferences/{preferenceName} exists (routes/api.php L842), but the payload shape for frontpageAccounts (a data array of ids) is not specified or verified.
- The piggy bank spec does not cover GET /api/v1/piggy-banks/{id}/events and /{id}/accounts (routes/api.php). There is no dedicated add/remove-money endpoint, only PUT accounts[] with full-replace semantics. The spec does not say how the client computes the free amount on an account to pre-validate before IsEnoughInAccounts returns 422.
- Object groups cannot be created, renamed in place before having members, or assigned to budgets. There is no POST /object-groups, and budgets are not groupable (ObjectGroup relations: accounts, bills, categories, piggyBanks). The user asked to 'přidávat skupiny'. The UI must create groups implicitly via object_group_title on a member, and the spec should state the UX consequences, e.g. no empty groups. 'Skupiny' may also mean rule groups, which the rules spec covers.
- The specs treat location semantics separately and they conflict in practice. Tag PUT must always resend all three coordinates or the location is wiped; account PUT can never clear a location. Rules for accounts, tags and transactions need one combined per-entity table.
- The queue driver (QUEUE_CONNECTION) is unknown. Account rename rewriting rules, CreditRecalculateService and the virtual-balance conversion run in ShouldQueue listeners, so POST/PUT responses may show values from before recalculation. The specs should tell the client to re-fetch after a short delay or on screen return.
- Category list filtering: config allowed_filter_parameters includes Category.object_group_id, and Category ShowController::index passes 'filter' to getCategories(). The query-string syntax that ShowRequest parses (filter[object_group_id]=) was not verified.
- Laravel 'after:<field>' when the other field is missing from a PUT body is unresolved in two specs: Bill end_date/extension_date after:date, and piggy target_date after:start_date. The outcome (pass or 422) depends on how Laravel's compareDates treats a non-date parameter. Until tested, the client should always send the anchor date together with these fields.
- AccountServiceTrait::getCurrency() runs $currency->enabled = false; $currency->save() on every account store/update that touches currency (L542-543). The accounts spec mentions it only as unverified. Whether this hides the currency from GET /api/v1/currencies or from currency pickers for the user group was not checked, and that would affect the app's currency selection UI.
- Budget PUT validates auto_budget_currency_id and auto_budget_currency_code with 'exists' (UpdateRequest L90-92), unlike POST, where an invalid code is silently replaced by the primary currency. The budgets spec documents only the POST behaviour.
