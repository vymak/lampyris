# AI receipt scanning (Gemini) and Firefly III attachments: verified notes

Research of 2026-12-10. The reviewer corrections at the end OVERRIDE anything above them.


---

# Firefly III v6.7.15 Attachments REST API (/api/v1/attachments) for a Kotlin/OkHttp Android client: create, upload, download, list per transaction, update, delete, limits, MIME rules, error formats

# Firefly III v6.7.15: Attachments API, implementer spec

Ground truth is the source at tag `v6.7.15`, the latest stable release (published 2026-12-01; everything newer is a `develop-*` pre-release). The newest 6.7.x OpenAPI file in `firefly-iii/api-docs/dist` is `firefly-iii-v6.7.8-v1.yaml`. There is no 6.7.15 yaml. Where the yaml and the source disagree, the source wins, and each case is noted below.

Here, "Derived from source" means I read it in the code but did not run it against a live server.

---

## 0. TL;DR flow for "attach a receipt photo to a new transaction"

1. `POST /api/v1/transactions` creates the transaction. From the response, read `data.attributes.transactions[i].transaction_journal_id` for the split you want. Do **not** use `data.id`, which is the transaction *group* id.
2. `POST /api/v1/attachments` with a JSON body: `{"filename":"receipt-2026-12-10.jpg","attachable_type":"TransactionJournal","attachable_id":"<journal id>","title":"...","notes":"..."}`. The server returns **200** and the attachment object, with `size=0`, `mime=""` and `hash=""`. Save `data.id`.
3. `POST /api/v1/attachments/{id}/upload` with the raw file bytes as the body (`Content-Type: application/octet-stream`). Success is **204** with no body. Failure is **422** with body `[]`.
4. If step 3 fails, **`DELETE /api/v1/attachments/{id}`**. If you skip this, an empty "ghost" attachment stays behind and the split reports `has_attachments: true`.
5. Optional: `GET /api/v1/attachments/{id}` and check that `size > 0` and `mime` is what you expected.

---

## 1. Common request rules (every call)

These come from `app/Http/Middleware/AcceptHeaders.php`, `bootstrap/app.php` and `app/Exceptions/Handler.php`.

| Header | Rule |
|---|---|
| `Authorization: Bearer <PAT>` | `api` middleware group: `AcceptHeaders`, `auth:api`, `Binder`, `CatchBlockedUsers`. |
| `Accept` | Must match one of `application/x-www-form-urlencoded`, `application/json`, `application/vnd.api+json`, `application/octet-stream`, `*/*`, or be absent. Anything else (for example `image/jpeg` or `application/pdf`) gets **406** `{"message":"Accept header \"image/jpeg\" is not something this server can provide.","exception":"BadHttpHeaderException"}`. **Always send `Accept: application/json`**, on downloads as well (see §1.1). |
| `Content-Type` (POST/PUT) | Must be one of `application/x-www-form-urlencoded`, `application/json`, `application/vnd.api+json`, `application/octet-stream`. Parameters after `;` are ignored, so OkHttp's `application/json; charset=utf-8` is fine. A missing header gets **415** `"Content-Type header cannot be empty."`. A wrong one gets **415** `"Content-Type cannot be \"...\""`. **Exempt routes:** `api.v1.attachments.upload` (the upload endpoint) and `api.v1.data.bulk.transactions`. |
| `X-Trace-Id` (optional) | If you send it, it must be a UUID. Otherwise you get **400** `{"message":"Bad X-Trace-Id header.","exception":"HttpException"}`. |

### 1.1 Why `Accept: application/json` matters, even for binary download

`Handler::render()` only produces JSON errors when `$request->expectsJson()` is true. In Laravel 13.45 (the version in `composer.lock`), that means the **first** Accept type contains `/json` or `+json`, or the request is AJAX with `*/*`.

If you send `Accept: application/octet-stream` or `*/*`, or omit Accept, error responses come back as HTML views or redirects instead of JSON. For example, an invalid token should, per Laravel's default `unauthenticated()`, produce a 302 redirect to `/login`. OkHttp follows that redirect and ends with **200 + an HTML login page**. This is derived from source and was not tested live.

Sending `Accept: application/json` does not change a successful download: the controller always sends the bytes with `Content-Type: application/octet-stream`.

**About the "octet-stream gives 406" note:** it is true for **v6.0.0**, where the accept list was `x-www-form-urlencoded, json, vnd.api+json, */*`. Since **v6.1.0** the list includes `application/octet-stream`, and in v6.7.15 it passes. Use `application/json` anyway, for the reason above.

### 1.2 Error body shapes (only when the request expects JSON)

| Status | Body | Trigger |
|---|---|---|
| 401 | `{"message":"Unauthenticated.","exception":"AuthenticationException"}` | Bad or missing token |
| 404 | `{"message":"Resource not found","exception":"NotFoundHttpException"}` | Id not found or not owned by the user. Route binders `Attachment::routeBinder`, `TransactionGroup` and `TransactionJournal` are user-scoped. |
| 406 / 415 | `{"message":"...","exception":"BadHttpHeaderException"}` | Header rules in §1 |
| 400 | `{"message":"...","exception":"HttpException"}` | Bad X-Trace-Id |
| 422 (validation) | Laravel standard: `{"message":"The given ID seems invalid for this model.","errors":{"attachable_id":["The given ID seems invalid for this model."]}}` | Form-request rules |
| 422 (upload) | `[]`, an **empty JSON array with no message** | Empty body, disallowed MIME, or disk write failure |
| 500 | `{"message":"Internal Firefly III Exception: <msg>","exception":"UndisclosedException"}` (with `APP_DEBUG=false`; with debug on you get `message, exception, line, file, trace`) | Any other exception, including `FireflyException` in download. **Note:** the Handler maps *every* unhandled exception to 500 for JSON requests, including Laravel `HttpException` subclasses such as `PostTooLargeException` (413). |

Success content type: JSON endpoints answer `Content-Type: application/vnd.api+json` (`Controller::CONTENT_TYPE`).

---

## 2. Routes (routes/api.php @ v6.7.15)

```
GET    /api/v1/attachments                     ShowController@index     (paginated: ?limit=&page=)
POST   /api/v1/attachments                     StoreController@store
GET    /api/v1/attachments/{attachment}        ShowController@show
GET    /api/v1/attachments/{attachment}/download  ShowController@download
POST   /api/v1/attachments/{attachment}/upload    StoreController@upload
PUT    /api/v1/attachments/{attachment}        UpdateController@update
DELETE /api/v1/attachments/{attachment}        DestroyController@destroy
GET    /api/v1/transactions/{transactionGroup}/attachments   Transaction\ListController@attachments
```

Other models have the same `GET .../{id}/attachments` route: accounts, bills, subscriptions, budgets, categories, piggy-banks, tags.

**There is NO `/api/v1/transaction-journals/{id}/attachments` route.** The `transaction-journals` group only has `GET {tj}`, `DELETE {tj}` and `GET {tj}/links`.

---

## 3. POST /api/v1/attachments (create the metadata record)

Sources: `StoreController::store`, `Requests/Models/Attachment/StoreRequest`, `Rules/IsValidAttachmentModel`, `Factory/AttachmentFactory`.

Request (`Content-Type: application/json`; form-urlencoded also works):

```json
{
  "filename": "receipt-2026-12-10.jpg",
  "attachable_type": "TransactionJournal",
  "attachable_id": "1234",
  "title": "Receipt Albert",
  "notes": "1x milk 24.90\n1x bread 39.90"
}
```

Validation rules:

| Field | Rules | Notes |
|---|---|---|
| `filename` | required, min:1, max:255 | Download sends `basename(filename)` in Content-Disposition, so avoid `/`. Prefer ASCII. |
| `title` | min:1, max:255 | Optional. **Omit it** rather than sending `""` or `null`. The factory turns `''` into NULL. How `null` behaves against `min:1` was not tested. |
| `notes` | min:1, max:32768 | Optional. Newlines are kept (`stringWithNewlines`). Stored as a Note row on the attachment. |
| `attachable_type` | required, `in:` the short class names from `config('firefly.valid_attachment_models')` | Case-sensitive. Accepted by `in:`: `Account, Bill, Budget, Category, PiggyBank, Tag, Transaction, TransactionJournal, Recurrence`. **`Recurrence` always fails** the `attachable_id` rule, because `IsValidAttachmentModel` has no Recurrence case and falls to `default => false`. There is **no `Subscription` alias**: use `Bill`. The OpenAPI `AttachableType` enum lists only `Account, Budget, Bill, TransactionJournal, PiggyBank, Tag`. |
| `attachable_id` | required, numeric, `IsValidAttachmentModel` | The id must exist **for the authenticated user**. JSON string or number both work. |

**What id to use for transactions:**
- `TransactionJournal` takes a **journal id** (`transaction_journal_id`, one per split). It does not take the group id.
- `Transaction` takes the id of a *transaction row* (one leg of a split). The factory converts it to that row's `transaction_journal_id` and stores the type as `TransactionJournal`. The v1 transaction JSON does not expose transaction-row ids, so use `TransactionJournal`.
- A group id passed as `TransactionJournal` will either 422 or, worse, attach to an unrelated journal that happens to have that id. Group ids and journal ids are separate sequences.

Response: **200** (not 201), `Content-Type: application/vnd.api+json`:

```json
{
  "data": {
    "type": "attachments",
    "id": "42",
    "attributes": {
      "created_at": "2026-12-10T21:00:00+01:00",
      "updated_at": "2026-12-10T21:00:00+01:00",
      "attachable_id": "1234",
      "attachable_type": "TransactionJournal",
      "hash": "",
      "filename": "receipt-2026-12-10.jpg",
      "download_url": "http://<host>/api/v1/attachments/42/download",
      "upload_url": "http://<host>/api/v1/attachments/42/upload",
      "title": "Receipt Albert",
      "notes": "1x milk 24.90\n1x bread 39.90",
      "mime": "",
      "size": 0
    },
    "links": {
      "self": "http://<host>/api/v1/attachments/42",
      "0": { "rel": "self", "uri": "/attachment/42" }
    }
  }
}
```

Field notes, from `AttachmentTransformer` and Fractal 0.21 `JsonApiSerializer::item`:
- Every id is a **string**.
- `hash` is the MD5 hex of the file. It is `""` until upload.
- `mime` is `""` and `size` is `0` until upload.
- `title` and `notes` can be `null`.
- The DB column `uploaded` is **not exposed**. Treat `size > 0` (or a non-empty `hash`) as "file present".
- `links` is an **object** shaped like `{"self": url, "0": {rel, uri}}`, because Fractal `array_merge`s the transformer's custom link list into the self link. Ignore `links`.
- `download_url` and `upload_url` are built with Laravel `route()`, so the host comes from the incoming request (and TrustProxies). Build URLs yourself from the configured base URL and the id.
- The OpenAPI example for `upload_url` wrongly shows `/download`. The source uses `/upload`.

The API does **not** check for duplicates: posting the same file twice creates two attachments. Only the web-form path (`AttachmentHelper::hasFile`) checks MD5.

---

## 4. POST /api/v1/attachments/{id}/upload (send the bytes)

Sources: `StoreController::upload`, `AttachmentHelper::saveAttachmentFromApi`, `config/firefly.php`.

- **Body:** the raw file bytes and nothing else. The server reads them with `$request->getContent()`.
- **Content-Type:** this route is exempt from the Content-Type check, so any value or none is accepted. Send `application/octet-stream`, which is what the OpenAPI spec says.
  - **Never use `multipart/form-data`.** PHP does not make `php://input` available for multipart POSTs (php.net wrappers page), so the server sees an empty body and returns 422 `[]`.
- **Accept:** `application/json`.
- **Response codes:**
  - **204**, empty body: success.
  - **422** with `[]` covers three cases, and you cannot tell them apart from the response:
    - (a) empty body;
    - (b) the detected MIME is not allowed;
    - (c) temp-file or disk write failure.
  - 404 if the id is not found.
- **Overwrite:** you can upload again to the same id. The file `storage/upload/at-<id>.data` is replaced, and `md5`, `mime` and `size` are recomputed.
- **How MIME is decided:** the server runs PHP `finfo_open(FILEINFO_MIME_TYPE)` (libmagic) on the **content**. Your Content-Type header and the file extension are ignored. If the detected type is not in `firefly.allowedMimes`, the upload is rejected. The server log then shows `Mime type X is not allowed for API file upload.`, while the client only gets `[]`.
- **Allowed MIME types** (`config/firefly.php` → `allowedMimes`):
  - Text and markup: `text/plain, text/html, text/xml, application/xml`
  - Images: `image/jpeg, image/svg+xml, image/png, image/heic, image/heic-sequence, image/webp, image/gif, image/tiff, image/bmp, image/x-icon, image/vnd.microsoft.icon`
  - `application/pdf`, `application/octet-stream`
  - MS Office: `application/msword`, the openxml word/excel/powerpoint document, template and slideshow types, `application/vnd.ms-excel`, `application/vnd.ms-powerpoint`
  - `application/x-iwork-pages-sffpages`
  - The StarOffice / OpenOffice `application/vnd.sun.xml.*`, `application/vnd.stardivision.*` and `application/vnd.oasis.opendocument.*` families
  - `message/rfc822`, `application/json`

  Because `application/octet-stream` is allowed, unknown binaries that libmagic labels octet-stream are accepted. Types such as `application/zip` are rejected. For receipts, send **JPEG** (or PNG/WebP/PDF). HEIC is accepted only if the server's libmagic reports `image/heic`, so convert it to JPEG on the device.
- **Size limits:**
  - `firefly.maxUploadSize = 1073741824` (1 GiB) is enforced **only on the web-form path** (`validSize` in `processFile`). The API path has **no size check**.
  - In practice, the limit comes from the stack in front of the app:
    - Laravel global `ValidatePostSize` compares `Content-Length` with PHP `post_max_size` and throws `PostTooLargeException`. Firefly's Handler turns that into a 500 JSON for JSON requests (derived from source).
    - The official image `fireflyiii/core` is built `FROM serversideup/php:8.6-fpm-nginx` (per `firefly-iii/base-image` `Dockerfile.web`). serversideup's documented defaults are `PHP_POST_MAX_SIZE=100M`, `PHP_UPLOAD_MAX_FILE_SIZE=100M`, `NGINX_CLIENT_MAX_BODY_SIZE=100M` and `PHP_MEMORY_LIMIT=256M`. Because nginx and PHP share the same limit, a body over 100M is most likely rejected first by nginx with an **HTML 413**.
    - A reverse proxy in front can impose a lower limit.
    - The whole body is held in PHP memory several times (string, temp file, disk put), so very large files can hit the 256M memory limit.
  - **Client recommendation:** downscale receipt photos to about 1600–2000 px on the long edge, JPEG quality around 80, aiming for under 2 MB, with a hard client cap of about 10 MB.
- **Encryption at rest:** **none for new uploads.** The code comment says "Save the file, without encryption". Files are written to the `upload` disk, which is `storage_path('upload')`, i.e. `/var/www/html/storage/upload/at-<id>.data` in Docker (a declared VOLUME). On read, the server tries `SafeDecrypter::decryptString` (Laravel `Crypt` with `APP_KEY`) and falls back to the raw bytes. Only attachments created **before 4.8.1** were encrypted, and those still need the original `APP_KEY`. Back up the `upload` volume separately from the DB.

---

## 5. GET /api/v1/attachments/{id}/download

Source: `ShowController::download`.

- Request: `GET` with `Authorization` and `Accept: application/json` (see §1.1).
- **200** response headers:
  - `Content-Type: application/octet-stream` (always, whatever the stored mime; use the attributes' `mime` to choose a viewer)
  - `Content-Disposition: attachment; filename="<basename(filename)>"`, with `"` and `\` backslash-escaped
  - `Content-Length`
  - `Content-Transfer-Encoding: binary`
  - `Content-Description: File Transfer`
  - `Cache-Control: must-revalidate, post-check=0, pre-check=0`
  - `Pragma: public`
  - `Expires: 0`
  - `Connection: Keep-Alive`

  The server builds the whole file in memory and sends it as a single response, with no Range support.
- Errors (JSON when Accept is JSON):
  - Not uploaded (`uploaded=false`) or `size==0`: **500** `"Internal Firefly III Exception: 200000: File has not been uploaded (yet)."`
  - File present but empty: **500** `"...200002: File is empty (zero bytes)."`
  - File missing on disk: **500** `"...200003: File does not exist."`
  - Unknown or foreign id: **404**.

  Check `size > 0` before you download, to avoid the 500s.

---

## 6. GET /api/v1/attachments/{id}

Source: `ShowController::show`. Returns **200** with the same `{"data":{...}}` shape as §3. It does not include file data.

## 7. GET /api/v1/transactions/{groupId}/attachments

Source: `Transaction\ListController::attachments`.

- `{groupId}` is the **transaction group id** (`data.id` of a transaction).
- The server merges `$journal->attachments` across **all splits** of the group. Soft-deleted rows are excluded. **Not-yet-uploaded rows are included.**
- Use each item's `attributes.attachable_id` (the journal id) to map attachments back to splits.
- Pagination: `?limit=` (clamped to 1..65536; defaults to the user's `listPageSize` preference, which defaults to 50) and `?page=` (1..65536).
- Response shape: `{"data":[AttachmentRead...], "meta":{"pagination":{"total","count","per_page","current_page","total_pages"}}, "links":{"self","first","last",...}}`. That is the Fractal JsonApiSerializer collection format, and the OpenAPI calls it `AttachmentArray` = `data` + `meta`.
- There is no per-journal endpoint. To get one split's attachments, filter by `attachable_id`, or use `GET /api/v1/attachments` (all of the user's attachments, paginated) and filter there.

## 8. PUT /api/v1/attachments/{id}

Sources: `UpdateController`, `UpdateRequest`, `AttachmentRepository::update`.

- JSON body. Every field is optional, and only the keys you send are applied (`getAllData`):
  - `filename` (min:1, max:255). Ignored if empty or unchanged.
  - `title` (max:255).
  - `notes` (max:32768). Sending `""` is meant to delete the note (`updateNote`). Whether that gets past `min:1` and `ConvertEmptyStringsToNull` was not tested.
  - `attachable_type` + `attachable_id`: these **move** the attachment, and only take effect when both are sent.
- **Gotcha:** unlike store, update does **not** convert `Transaction` to `TransactionJournal`. It stores the literal `FireflyIII\Models\Transaction`, which drops the attachment out of transaction lists and the `has_attachments` count. Always use `TransactionJournal` when moving.
- Response: **200** with the `{"data":{...}}` attachment object. The OpenAPI `AttachmentUpdate` lists only `filename, title, notes`. The source also accepts `attachable_type` and `attachable_id`.
- Bytes cannot be changed here. Use `/upload` to replace the file.

## 9. DELETE /api/v1/attachments/{id}

Sources: `DestroyController`, `AttachmentRepository::destroy`, `DeletedAttachmentObserver`.

- Returns **204** with an empty body.
- The server deletes the physical file `at-<id>.data` from the upload disk, deletes the attachment's notes (observer), and **soft-deletes** the DB row (`SoftDeletes`). It disappears from every API list and count, and the file cannot be restored through the API.

---

## 10. How splits report `has_attachments`

Sources: `TransactionGroupTransformer`, `Support/JsonApi/Enrichments/TransactionGroupEnrichment`.

- In `GET /api/v1/transactions` and `GET /api/v1/transactions/{id}` (both use `TransactionGroupEnrichment`), every element of `data.attributes.transactions[]` has a boolean `has_attachments` equal to `attachment_count > 0`.
- `attachment_count` is `COUNT(attachments.id) WHERE attachable_type = 'FireflyIII\Models\TransactionJournal' AND attachable_id = <journal id>`. The SoftDeletes scope excludes deleted rows.
- It does **not** filter on `uploaded`. So a metadata record whose upload failed still shows `true`. That is why step 4 of §0 is mandatory.
- The flag is per **split (journal)**. There is no group-level flag, so compute "any split has attachments" on the client.
- Not checked for other list endpoints (for example `accounts/{id}/transactions`).

---

## 11. Kotlin / OkHttp sketch

Uses OkHttp 4.12 and kotlinx.serialization, with no new dependencies.

```kotlin
val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

@Serializable data class AttachmentStore(
    val filename: String,
    @SerialName("attachable_type") val attachableType: String = "TransactionJournal",
    @SerialName("attachable_id") val attachableId: String,   // journal id!
    val title: String? = null,          // omitted when null (explicitNulls=false)
    val notes: String? = null,
)
@Serializable data class AttachmentAttrs(
    @SerialName("attachable_id") val attachableId: String,
    @SerialName("attachable_type") val attachableType: String,
    val filename: String,
    val hash: String? = null,
    val title: String? = null,
    val notes: String? = null,
    val mime: String? = null,
    val size: Long = 0,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)
@Serializable data class AttachmentRead(val type: String, val id: String, val attributes: AttachmentAttrs)
@Serializable data class AttachmentSingle(val data: AttachmentRead)
@Serializable data class AttachmentArray(val data: List<AttachmentRead>)   // meta/links ignored
@Serializable data class FfError(val message: String? = null, val exception: String? = null)

private fun Request.Builder.ff(token: String) = this
    .header("Authorization", "Bearer $token")
    .header("Accept", "application/json")

// 1) create
val create = Request.Builder().url("$base/api/v1/attachments").ff(token)
    .post(json.encodeToString(AttachmentStore(filename = "receipt-2026-12-10.jpg", attachableId = journalId, title = t, notes = n))
        .toRequestBody("application/json".toMediaType()))      // header becomes "application/json; charset=utf-8" -> OK
    .build()
// expect code 200 (NOT 201); parse AttachmentSingle; id = data.id

// 2) upload: known length (File/ByteArray) => Content-Length is sent; never multipart
val up = Request.Builder().url("$base/api/v1/attachments/$id/upload").ff(token)
    .post(jpegBytes.toRequestBody("application/octet-stream".toMediaType()))
    .build()
// success: code == 204. 422 (body "[]") => DELETE /api/v1/attachments/$id and report "unsupported file / upload failed".

// 3) download: stream, don't body.string()
val dl = Request.Builder().url("$base/api/v1/attachments/$id/download").ff(token).get().build()
client.newCall(dl).execute().use { r ->
    val ct = r.header("Content-Type").orEmpty()
    if (r.code == 200 && ct.startsWith("application/octet-stream")) {
        r.body!!.byteStream().use { input -> outFile.outputStream().use { input.copyTo(it) } }
    } else { /* parse FfError if ct contains json; else treat as auth/proxy problem */ }
}
```

Use a client with longer `writeTimeout` and `readTimeout` for uploads, for example 60 s (OkHttp's default is 10 s). Consider `followRedirects(false)` on the API client so a redirect to `/login` shows up as an error and is not silently followed.


### Gotchas
- attachable_id for transactions must be the JOURNAL id (data.attributes.transactions[i].transaction_journal_id), not the transaction GROUP id (data.id). Group and journal ids are separate sequences and often differ.
- GET /api/v1/transactions/{id}/attachments takes the GROUP id and merges every split. There is no /api/v1/transaction-journals/{id}/attachments route in v6.7.15. Filter by attributes.attachable_id per split.
- Creating an attachment is two steps: POST /attachments (metadata, returns 200, not 201) and then POST /attachments/{id}/upload (raw bytes, returns 204 with an empty body). If the upload fails, DELETE the record. Otherwise the split shows has_attachments=true for an empty ghost attachment, and downloading it returns 500 '200000: File has not been uploaded (yet).'
- An upload failure returns 422 with body '[]' (an empty JSON array) and no message. Empty body, disallowed MIME and disk write errors are indistinguishable on the client. The details are only in the server log.
- The server detects MIME from the content with PHP finfo/libmagic. Your Content-Type header and file extension are ignored. Send JPEG/PNG/WebP/PDF. Convert HEIC to JPEG on the device.
- Never send the upload as multipart/form-data. PHP does not expose php://input for multipart POSTs, so the server sees an empty body and returns 422. Send raw bytes with Content-Type application/octet-stream (the route is exempt from the Content-Type whitelist).
- Always send 'Accept: application/json', even for /download. Error rendering depends on expectsJson(). With Accept octet-stream, */* or no Accept, errors come back as HTML or a 302 redirect to /login that OkHttp follows silently (200 + HTML). A successful download still returns application/octet-stream bytes.
- The 'Accept: application/octet-stream gives 406' note applied to v6.0.x. Since v6.1.0 octet-stream is in the allowed Accept list. Accept types outside the list (image/jpeg, application/pdf, ...) still return 406 BadHttpHeaderException.
- Download always uses Content-Type application/octet-stream whatever the stored file type. Use attributes.mime to pick a viewer. Stream the body with byteStream() and never call body.string().
- The 'uploaded' DB flag is not in the JSON. Use size > 0 (or a non-empty hash) to know the file exists. A freshly created attachment has size 0, mime "" and hash "".
- 'links' in the attachment object is an object like {"self": url, "0": {"rel":"self","uri":"/attachment/ID"}}, not a list. Ignore it (ignoreUnknownKeys) or the parse will fail.
- download_url and upload_url are absolute URLs built from the request host and proxy headers. Build URLs from your configured base URL plus the id. The OpenAPI example for upload_url wrongly shows /download.
- Every id in the JSON is a string, including attachable_id.
- attachable_type is case-sensitive. 'Subscription' is not accepted (use 'Bill'). 'Recurrence' passes the in: rule but always fails attachable_id validation with 422 'The given ID seems invalid for this model.'
- PUT with attachable_type 'Transaction' stores it literally, without converting to a journal (store does convert). The attachment then disappears from transaction lists and has_attachments. Use TransactionJournal.
- The API does not check for duplicates: the same file can be attached twice. OkHttp's retry on connection failure or a user double-tap can create duplicate records. Check the list before you retry.
- firefly.maxUploadSize (1 GiB) is NOT enforced on the API path. The real limit comes from PHP post_max_size, nginx client_max_body_size and any reverse proxy (official image defaults: 100M). A body over the limit most likely gets an HTML 413 from nginx. If PHP rejects it instead, the Firefly Handler turns it into a JSON 500. Cap and compress on the client (aim for under 2 MB).
- New attachments are stored unencrypted as storage/upload/at-<id>.data (Docker volume /var/www/html/storage/upload). Back up this volume as well as the DB. Only pre-4.8.1 attachments are APP_KEY-encrypted.
- DELETE soft-deletes the DB row but physically deletes the file and the attachment's notes. It cannot be restored through the API.
- X-Trace-Id is optional, but if you send it, it must be a UUID or you get 400.
- For POST/PUT JSON, Content-Type must be application/json (a charset parameter is fine, as OkHttp sends). A missing or other Content-Type gets 415.
- has_attachments is per split (transactions[i].has_attachments). Compute group-level 'any attachment' on the client.

### Unverified
- Runtime behaviour was not tested against a live server. Every behaviour above comes from reading the v6.7.15 source (and Laravel 13.45 / Fractal 0.21 source).
- That an invalid token with a non-JSON Accept header gives a 302 redirect to /login, which OkHttp follows to a 200 HTML page. Derived from Firefly's Handler plus Laravel's default unauthenticated() handling; not tested.
- The exact effective upload size limit on the user's TrueNAS deployment. The serversideup defaults (100M for nginx and PHP, 256M memory) come from the serversideup docs and the base-image repo's main branch, not from the exact image tag the user runs. TrueNAS app env vars or a reverse proxy may change them.
- Whether an over-limit upload reaches the client as nginx's HTML 413 or as Firefly's JSON 500 (from PostTooLargeException via the Handler) depends on which layer rejects it first.
- Which exact MIME string the server's libmagic reports for HEIC, CSV and similar files (for example whether CSV is text/plain, which is allowed, or text/csv, which is not).
- Whether sending JSON null or "" for the optional title/notes on POST, or notes "" on PUT, passes the 'min:1' rule together with ConvertEmptyStringsToNull. Omitting the field is safe.
- That download_url/upload_url use the request host rather than APP_URL. No forceRootUrl was found in AppServiceProvider or RouteServiceProvider, but other places were not searched.
- Whether endpoints other than GET /api/v1/transactions and /api/v1/transactions/{id} (for example accounts/{id}/transactions) compute has_attachments the same way.
- OkHttp-specific advice (that response headers with non-ASCII filenames are parsed leniently, and the retry behaviour for non-idempotent POSTs) comes from general knowledge, not from sources fetched in this research.

### Sources
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/routes/api.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Attachment/StoreController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Attachment/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Attachment/UpdateController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Attachment/DestroyController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Attachment/StoreRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Requests/Models/Attachment/UpdateRequest.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Rules/IsValidAttachmentModel.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Factory/AttachmentFactory.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/AttachmentTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Helpers/Attachments/AttachmentHelper.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Attachment/AttachmentRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/Attachment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Handlers/Observer/DeletedAttachmentObserver.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/System/SafeDecrypter.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/firefly.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/filesystems.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/config/bindables.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Http/Middleware/AcceptHeaders.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.0.0/app/Http/Middleware/AcceptHeaders.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.1.0/app/Http/Middleware/AcceptHeaders.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/BadHttpHeaderException.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Exceptions/Handler.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/bootstrap/app.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Controller.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/ListController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Api/V1/Controllers/Models/Transaction/ShowController.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Journal/JournalAPIRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Repositories/Journal/JournalRepository.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Transformers/TransactionGroupTransformer.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Support/JsonApi/Enrichments/TransactionGroupEnrichment.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/app/Models/TransactionJournal.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/resources/lang/en_US/validation.php
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/composer.lock
- https://raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/changelog.md
- https://api.github.com/repos/firefly-iii/firefly-iii/releases/latest
- https://raw.githubusercontent.com/firefly-iii/api-docs/main/dist/firefly-iii-v6.7.8-v1.yaml
- https://raw.githubusercontent.com/firefly-iii/docs/main/docs/docs/how-to/firefly-iii/features/api.md
- https://raw.githubusercontent.com/laravel/framework/v13.45.0/src/Illuminate/Http/Concerns/InteractsWithContentTypes.php
- https://raw.githubusercontent.com/thephpleague/fractal/9e817358dc451dfdcf656d6757f0c04e92dea0e8/src/Serializer/JsonApiSerializer.php
- https://raw.githubusercontent.com/firefly-iii/base-image/main/Dockerfile.web
- https://serversideup.net/open-source/docker-php/docs/reference/environment-variable-specification
- https://www.php.net/manual/en/wrappers.php.php


---

# Android (minSdk 26, target/compile 37, activity-compose 1.13.0, Compose): photographing receipts with TakePicture + FileProvider, Photo Picker, OpenDocument attachments with OpenableColumns metadata, EXIF-correct downscale to about 1600 px JPEG q85 with no new dependencies, opening downloaded attachments with ACTION_VIEW, and Compose launchers that survive process death

# Receipt photo, image picker, attachments: implementer spec (verified 2026-12-10)

## 0. Project facts this spec is built on (read from the repo)
- `app/build.gradle.kts`: `compileSdk = 37`, `minSdk = 26`, `targetSdk = 37`. `applicationId = "cz.vymak.lampyris"` and **debug uses `applicationIdSuffix = ".debug"`**. Never hard-code the FileProvider authority. Use `${applicationId}` in the manifest and `context.packageName` in code.
- `gradle/libs.versions.toml`: `activityCompose = "1.13.0"`, `coreKtx = "1.19.1"`, `okhttp = "4.12.0"`, navigation-compose 2.10.2. **No new dependency is needed.** Do NOT add `androidx.exifinterface`.
- The manifest declares only `INTERNET` and `USE_BIOMETRIC`. It has no `<provider>`, no `CAMERA` and no storage permissions. The `tools` namespace is already declared.
- `ui/lock/AppLockGate.kt` stops composing the app content while locked and keeps its state in `rememberSaveableStateHolder`. `AppLockController` locks on cold start and after at least 60 s in the background (see section 7.4).
- activity 1.13.0 is the current stable release (2026-03-11). Its release notes for 1.12.4 / 1.13.0-rc01 include: "The Photo and Video ActivityResultContracts now will correctly launch when being used on devices with the latest URI security fixes."

---
## 1. Manifest and FileProvider

### 1.1 Provider subclass (required)
The FileProvider reference (and its source javadoc) says: "It is possible to use FileProvider directly instead of extending it. However, this is not reliable and will causes crashes on some devices." So subclass it. The protected constructor `FileProvider(@XmlRes int resourceId)` was added in core 1.8.0. With it, the paths resource is used when the `<meta-data>` is missing (source: `getFileProviderPathsMetaData`). Keep the meta-data anyway, as the docs show.

```kotlin
// app/src/main/java/cz/vymak/lampyris/files/AppFileProvider.kt
package cz.vymak.lampyris.files

import androidx.core.content.FileProvider
import cz.vymak.lampyris.R

class AppFileProvider : FileProvider(R.xml.file_paths)
```

```xml
<!-- inside <application> -->
<provider
    android:name=".files.AppFileProvider"
    android:authorities="${applicationId}.fileprovider"
    android:exported="false"
    android:grantUriPermissions="true">
    <meta-data
        android:name="android.support.FILE_PROVIDER_PATHS"
        android:resource="@xml/file_paths" />
</provider>
```
The source enforces these attributes at attach time: `exported=true` causes `SecurityException("Provider must not be exported")`, and a missing `grantUriPermissions` causes `SecurityException("Provider must grant uri permissions")`.

### 1.2 `res/xml/file_paths.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<paths xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- The camera app writes the receipt photo here (TakePicture / EXTRA_OUTPUT). -->
    <cache-path name="camera" path="camera/" />
    <!-- Downloaded Firefly III attachments opened with ACTION_VIEW. -->
    <cache-path name="attachments" path="attachments/" />
</paths>
```
- `<cache-path>` maps to `Context.getCacheDir()`. `path` is a subdirectory, not a file, and wildcards are not supported. `name` is the URI path segment, so `getUriForFile` returns `content://<authority>/camera/<file>`.
- Expose only directories that another app must read or write. Keep `cacheDir/uploads/` (copies of picked files) and `cacheDir/ai/` (downscaled JPEGs) **out of** `file_paths.xml`.
- `getUriForFile` throws `IllegalArgumentException` when the file is outside the configured roots. It checks the canonical path.
- Do not use `<root-path>`. It is not in the public reference list, although the source still parses it.
- Cache dir: "When the device is low on internal storage space, Android may delete these cache files". Other apps cannot access internal storage, and no permission is needed.

### 1.3 Permissions and features
- **Do NOT declare `android.permission.CAMERA`.** The MediaStore docs say: "if you app targets M and above and declares as using the CAMERA permission which is not granted, then attempting to use this action will result in a SecurityException." The minimize-permissions guide says: "don't declare the CAMERA permission. Instead, invoke the ACTION_IMAGE_CAPTURE intent action." Check the **merged** manifest (Android Studio > Merged Manifest) to make sure no library injects `CAMERA`.
- No storage permissions are needed. The Photo Picker "doesn't require any runtime permissions", and SAF "doesn't require any system permissions".
- `<uses-feature>` is optional. Without the `CAMERA` permission there is no implied camera requirement. If you want to state it explicitly: `<uses-feature android:name="android.hardware.camera.any" android:required="false" />`.
- Optional Photo Picker backport (Android 4.4 to 10, and Go 11/12 with Google Play services). Place it inside `<application>`, verbatim from the docs:
```xml
<!-- Trigger Google Play services to install the backported photo picker module. -->
<service android:name="com.google.android.gms.metadata.ModuleDependencies"
         android:enabled="false"
         android:exported="false"
         tools:ignore="MissingClass">
    <intent-filter>
        <action android:name="com.google.android.gms.metadata.MODULE_DEPENDENCIES" />
    </intent-filter>
    <meta-data android:name="photopicker_activity:0:required" android:value="" />
</service>
```
- `<queries>` is NOT needed to launch intents. The package-visibility guide says: "invoke the intent and handle the ActivityNotFoundException". Add it only if you must know in advance (for example, to hide the camera button with `resolveActivity`). Without it, `resolveActivity` returns null on API 30+ for apps targeting 30+:
```xml
<queries>
    <intent><action android:name="android.media.action.IMAGE_CAPTURE" /></intent>
</queries>
```

---
## 2. Take a photo: `ActivityResultContracts.TakePicture`
- Contract: `ActivityResultContract<Uri, Boolean>`. The input is a **content Uri** that the camera writes into. The output is `true` "if the image was saved into the given Uri".
- Source (androidx-main, same logic as 1.13.0):
```kotlin
Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    .putExtra(MediaStore.EXTRA_OUTPUT, input)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
// parseResult = resultCode == Activity.RESULT_OK
```
  The grant flags were added in January 2026 (fix for b/433708587, shipped in 1.12.4 and 1.13.0), so activity 1.13.0 already meets the Android 17 recommendation. **Android 17 behavior change (all apps):** the system still auto-grants read/write for `ACTION_IMAGE_CAPTURE`, but "Starting in Android 18, the system will no longer automatically grant these permissions". If you ever build the intent by hand, add both flags yourself. Detection: `StrictMode.VmPolicy.Builder().detectImplicitUriPermissionGrant()` or the log text `Please set the grant explicitly in the app`.
- `EXTRA_OUTPUT` semantics (MediaStore): "If the EXTRA_OUTPUT is present, then the full-sized image will be written to the Uri value of EXTRA_OUTPUT." Since Lollipop, the Uri is also copied into ClipData automatically.
- Errors you must handle around `launcher.launch(uri)`:
  - `ActivityNotFoundException`: thrown synchronously out of `launch()` when no camera app exists. `ComponentActivity.onLaunch` calls `ActivityCompat.startActivityForResult`, and the registry re-throws after clearing the launched key.
  - `SecurityException`: only if `CAMERA` ends up declared in the manifest but not granted.
  - `false` result: the user cancelled. Delete the target file.
- Defensive check (practice, not documented): treat the capture as successful only if `saved && file.length() > 0`.

---
## 3. Pick an existing image: Photo Picker (`PickVisualMedia`)
- Requires androidx.activity 1.7.0 or newer (the project has 1.13.0). Input: `PickVisualMediaRequest(PickVisualMedia.ImageOnly)`. Output: `Uri?`, which is null when the user picks nothing. "Keep in mind that Uri returned by the photo picker isn't writable."
- Intent selection order (source `createIntent`):
  1. `MediaStore.ACTION_PICK_IMAGES`, used when `SDK_INT >= 33`, or `SDK_INT >= 30` with `getExtensionVersion(R) >= 2`.
  2. `ACTION_SYSTEM_FALLBACK_PICK_IMAGES` (`"androidx.activity.result.contract.action.PICK_IMAGES"`), resolved with `MATCH_SYSTEM_ONLY`. Only system apps can provide it. This is how OEM or backported pickers plug in.
  3. `Intent.ACTION_OPEN_DOCUMENT` with `type = "image/*"`. This needs no permission.
- `isPhotoPickerAvailable()` with no arguments is deprecated since 1.7.0. Use `PickVisualMedia.isPhotoPickerAvailable(context)` if needed. You normally don't need it, because the contract falls back by itself.
- **Grant lifetime:** "By default, the system grants your app access to media files until the device is restarted or until your app stops." So **process the Uri immediately** (downscale into `cacheDir/ai/`) and don't store the Uri to read later. `takePersistableUriPermission` is possible but unnecessary here.
- The picker opens in half-screen mode.

---
## 4. Pick any file as an attachment: `OpenDocument`
- Contract `ActivityResultContract<Array<String>, Uri?>`. Source:
```kotlin
Intent(Intent.ACTION_OPEN_DOCUMENT).putExtra(Intent.EXTRA_MIME_TYPES, input).setType("*/*")
```
  It does **not** add `CATEGORY_OPENABLE`. The `Intent.ACTION_OPEN_DOCUMENT` javadoc says: "Callers must include CATEGORY_OPENABLE in the Intent to obtain URIs that can be opened with ContentResolver.openFileDescriptor". Without it, virtual files (for example cloud docs) can be returned that `openInputStream` cannot read. The class is `open` and the docs invite overriding `createIntent`:
```kotlin
class OpenOpenableDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
}
// launch: pickAttachment.launch(arrayOf("*/*"))  or arrayOf("image/*", "application/pdf")
```
- `EXTRA_MIME_TYPES` takes concrete or partial types (`"audio/*"`). MIME matching is case-sensitive, so use lowercase.
- Grant: "the system gives your app a URI permission grant for that file, which lasts until the user's device restarts." Results also carry persistable grants. Still copy the file to `cacheDir/uploads/` right away (see 4.2), because the upload happens after the transaction is saved.
- Android 11+: files in `Android/data/` and `Android/obb/` cannot be selected.

### 4.1 Metadata (OpenableColumns)
- `OpenableColumns.DISPLAY_NAME` (`"_display_name"`): "If this is not provided then the name should default to the the last segment of the file's URI". The SAF guide warns it "might not necessarily be the filename".
- `OpenableColumns.SIZE` (`"_size"`): "Null if unknown". The SAF guide calls the result "implementation-specific, and unpredictable" if you read it without an `isNull` check.
- `ContentResolver.query(...)`: "May return null". `getType(uri)`: "null if the URL is invalid or the type is unknown". `openInputStream`: returns "null if the provider recently crashed", and throws `FileNotFoundException`.
```kotlin
data class PickedFile(val file: File, val displayName: String, val mimeType: String, val size: Long)
class FileTooLargeException(val bytes: Long) : IOException("File too large: $bytes bytes")

suspend fun importPickedFile(context: Context, uri: Uri, maxBytes: Long): PickedFile =
    withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        var name: String? = null
        var declaredSize: Long? = null
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                if (si >= 0 && !c.isNull(si)) declaredSize = c.getLong(si)
            }
        }
        val known = declaredSize
        if (known != null && known > maxBytes) throw FileTooLargeException(known)
        val displayName = (name ?: uri.lastPathSegment ?: "attachment")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(200)
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mime = cr.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
        val target = File(File(context.cacheDir, "uploads").apply { mkdirs() }, UUID.randomUUID().toString())
        try {
            (cr.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())).use { input ->
                target.outputStream().use { output ->
                    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw FileTooLargeException(total)
                        output.write(buf, 0, n)
                    }
                }
            }
        } catch (t: Throwable) { target.delete(); throw t }
        PickedFile(target, displayName, mime, target.length())
    }
```
### 4.2 Upload body (OkHttp 4.12.0, verified in `RequestBody.kt` at tag `parent-4.12.0`)
`fun File.asRequestBody(contentType: MediaType? = null): RequestBody`. `contentLength()` is `length()`, so the upload has a real Content-Length and is not chunked. Use `picked.file.asRequestBody(picked.mimeType.toMediaTypeOrNull())`. The Firefly III endpoint, its headers and its size limits are out of scope here.

---
## 5. Downscale for the AI request (target 1600 px long edge, JPEG quality 85)

### 5.1 API 28+: `ImageDecoder` (EXIF orientation is applied automatically)
- The public reference does not mention orientation, but the **AOSP source** shows it:
  - Android 9: `SkAndroidCodec::MakeFromCodec(std::move(codec), SkAndroidCodec::ExifOrientationBehavior::kRespect)`.
  - Current `libs/hwui/hwui/ImageDecoder.cpp`: `width()`/`height()` and the initial target size swap when `SkEncodedOriginSwapsWidthHeight(getOrigin())`, and `setTargetSize(w, h)` is interpreted in the **oriented** space.
  - Result: `info.size` in `onHeaderDecoded` is already the display orientation, and the output bitmap is upright. Do not rotate again.
- `decodeBitmap` "may take several seconds ... only be called from a worker thread". It throws `IOException`, and `ImageDecoder.DecodeException` covers malformed data. All setters must be called inside `onHeaderDecoded`.
- The default allocator usually gives `Bitmap.Config.HARDWARE`, which is immutable and graphics-memory only. Use `ALLOCATOR_SOFTWARE` ("Useful for ... accessing the pixels on the final output") before `compress`.
- `createSource(File)` is for files you own, such as the camera output. `createSource(ContentResolver, Uri)` accepts `content`, `android.resource` and `file` URIs (picker results). Both are "safe to call from any thread".

### 5.2 API 26–27: `BitmapFactory` two-pass decode plus framework `android.media.ExifInterface`
- `inJustDecodeBounds = true` returns null but fills `outWidth`, `outHeight` and `outMimeType`. `inSampleSize` is rounded down to a power of two.
- BitmapFactory does **not** apply EXIF. Use the **framework** `android.media.ExifInterface`. Its `ExifInterface(InputStream)` and `ExifInterface(FileDescriptor)` constructors are API 24 (`ExifInterface(File)` is API 29, `ExifInterface(String)` is API 5), so all are fine for minSdk 26. The reference notes "known issues on some versions" and recommends the AndroidX library, so wrap it in try/catch and default to NORMAL.
- Orientation constants (framework values): NORMAL=1, FLIP_HORIZONTAL=2, ROTATE_180=3, FLIP_VERTICAL=4, TRANSPOSE=5, ROTATE_90=6, TRANSVERSE=7, ROTATE_270=8, UNDEFINED=0. The mapping to "flip horizontally first, then rotate clockwise" comes from androidx `ExifInterface.isFlipped()`/`getRotationDegrees()`: 2→(0°,flip), 3→(180°), 4→(180°,flip), 5→(270°,flip), 6→(90°), 7→(90°,flip), 8→(270°).

### 5.3 Reference implementation (no new dependencies)
```kotlin
sealed interface ReceiptSource {
    data class CameraFile(val path: String) : ReceiptSource
    data class Picked(val uri: Uri) : ReceiptSource
}

object ReceiptImageScaler {
    private const val MAX_EDGE = 1600
    private const val JPEG_QUALITY = 85

    /** Returns a JPEG (no EXIF block is written by Bitmap.compress) at most MAX_EDGE px on the long edge. */
    suspend fun toJpeg(context: Context, src: ReceiptSource): ByteArray = withContext(Dispatchers.IO) {
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeP(context, src) else decodeLegacy(context, src)
        val opaque = if (decoded.hasAlpha()) flattenOnWhite(decoded).also { decoded.recycle() } else decoded
        try {
            ByteArrayOutputStream().use { out ->
                if (!opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) throw IOException("JPEG encode failed")
                out.toByteArray()
            }
        } finally { opaque.recycle() }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeP(context: Context, src: ReceiptSource): Bitmap {
        val source = when (src) {
            is ReceiptSource.CameraFile -> ImageDecoder.createSource(File(src.path))
            is ReceiptSource.Picked -> ImageDecoder.createSource(context.contentResolver, src.uri)
        }
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width; val h = info.size.height        // already EXIF-oriented
            val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(w, h))
            if (scale < 1f) decoder.setTargetSize(
                (w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        }
    }

    private fun decodeLegacy(context: Context, src: ReceiptSource): Bitmap {
        fun open(): InputStream = when (src) {
            is ReceiptSource.CameraFile -> FileInputStream(src.path)
            is ReceiptSource.Picked -> context.contentResolver.openInputStream(src.uri)
                ?: throw FileNotFoundException(src.uri.toString())
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not a decodable image")
        val orientation = try {
            open().use { android.media.ExifInterface(it)
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL) }
        } catch (e: Exception) { android.media.ExifInterface.ORIENTATION_NORMAL }
        var sample = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / (sample * 2) >= MAX_EDGE) sample *= 2   // keep >= MAX_EDGE, scale exactly below
        val decoded = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IOException("Decode failed")
        val (degrees, flip) = when (orientation) {
            2 -> 0 to true; 3 -> 180 to false; 4 -> 180 to true; 5 -> 270 to true
            6 -> 90 to false; 7 -> 90 to true; 8 -> 270 to false; else -> 0 to false
        }
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(decoded.width, decoded.height))
        if (degrees == 0 && !flip && scale >= 1f) return decoded
        val m = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (flip) postScale(-1f, 1f)            // flip first ...
            if (degrees != 0) postRotate(degrees.toFloat()) // ... then rotate clockwise
        }
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (out !== decoded) decoded.recycle()
        return out
    }

    private fun flattenOnWhite(src: Bitmap): Bitmap =
        Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        }
}
```
- Memory. ARGB_8888 is "Each pixel is stored on 4 bytes":
  - 1600×1200 output ≈ 7.3 MiB.
  - A full 4000×3000 decode would be ≈ 45.8 MiB, and a 50 MP sensor ≈ 191 MiB. Never decode full size. ImageDecoder's `setTargetSize` and BitmapFactory's `inSampleSize` avoid it.
  - Android 17 adds "app memory limits based on the device's total RAM". Check `ApplicationExitInfo` with `REASON_MEMORY_LIMITER` from 37.2.
- JPEG "only supports opaque pixels", which is why transparent PNG screenshots are flattened on white.
- `Bitmap.compress` "may take several seconds ... only be called from a worker thread".

---
## 6. Open a downloaded attachment (ACTION_VIEW + FileProvider)
- Store the bytes as `cacheDir/attachments/<attachmentId>/<sanitized name>`, or as `cacheDir/attachments/<attachmentId>.<ext>`, and pass the human name through `getUriForFile(context, authority, file, displayName)` (core 1.5.0+). Never write to a path built from the raw server filename.
- `setData()` "automatically clears any type that was previously set", and `setType()` clears data. **Use `setDataAndType()`.**
- `FileProvider.getType()` infers from the file extension and falls back to `application/octet-stream`. Prefer the MIME type from the Firefly attachment and pass it through `Intent.normalizeMimeType()` (matching is case-sensitive).
- For apps targeting 30+, the intent must carry `FLAG_GRANT_READ_URI_PERMISSION`. The grant also gives the viewer package visibility of our provider. Grants last "while the stack of the receiving Activity is active".
- `Intent.createChooser()` copies the grant flags and ClipData from the target intent. But with a chooser you lose the `ActivityNotFoundException` signal, so prefer direct `startActivity` plus a catch.
```kotlin
fun openDownloadedAttachment(context: Context, file: File, displayName: String, mime: String?): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, displayName)
    val type = Intent.normalizeMimeType(
        mime?.takeIf { it.isNotBlank() } ?: context.contentResolver.getType(uri) ?: "application/octet-stream")
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try { context.startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
}
```

---
## 7. Compose wiring and process death

### 7.1 How `rememberLauncherForActivityResult` works (activity-compose source)
- `val key = rememberSaveable { UUID.randomUUID().toString() }`. The registry key survives process death **only if the same composable is composed again at the same place after restore**.
- `DisposableEffect(registry, key, contract) { register(key, contract) { currentOnResult.value(it) }; onDispose { unregister() } }`. Do not call `unregister()` on the returned launcher, because that throws `IllegalStateException`.
- `ActivityResultRegistry` saves its registered keys, launched keys and pending results in the activity's saved state. A result that arrives while no callback is registered is parked in `pendingResults` and delivered when `register(key, …)` is called again with the same key. `unregister` while a launch is in flight keeps the request-code mapping, but it **drops** any result already parked for that key (log: "Dropping pending result").
- Compose docs caution: launching "from inside the composable" gives a runtime error because the launcher is not initialized yet. Launch from `onClick`, or from a `LaunchedEffect`/`DisposableEffect`.
- Activity Result guide: "in cases of memory-intensive operations such as camera usage, almost certain—that your process and your activity will be destroyed", and "any additional state needed to handle the result must be saved and restored separately from these APIs".

### 7.2 Rules
1. Register the launchers **unconditionally**, at the editor screen's root composable. Do not put them inside `if (showSheet)`, a dialog, a menu or a lazy item. Pass `() -> Unit` lambdas down to the UI.
2. Save the camera target in `rememberSaveable` as a String path. A `Uri` also works, because it is Parcelable and Bundle-storable. Keep it small. The docs warn that large Bundle state leads to `TransactionTooLargeException`. As an alternative, use `SavedStateHandle` in the ViewModel.
3. In the result callback, hand work to the ViewModel at once. Downscale the image and copy the attachment immediately, because picker grants end "until the device is restarted or until your app stops".
4. Cache cleanup at startup must **not** delete the pending camera file. After a process death the cold start runs before the result is delivered. Delete only files older than, for example, 24 h, or skip the path stored in saved state.

### 7.3 Reference composable
```kotlin
@Composable
fun rememberReceiptImageActions(
    onSource: (ReceiptSource) -> Unit,
    onError: (ReceiptCaptureError) -> Unit,
): ReceiptImageActions {
    val context = LocalContext.current
    val currentOnSource by rememberUpdatedState(onSource)
    val currentOnError by rememberUpdatedState(onError)
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val path = pendingCameraPath
        pendingCameraPath = null
        if (path != null) {
            val file = File(path)
            if (saved && file.length() > 0L) currentOnSource(ReceiptSource.CameraFile(path)) else file.delete()
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) currentOnSource(ReceiptSource.Picked(uri))
    }
    return remember(takePicture, pickImage) {
        ReceiptImageActions(
            takePhoto = {
                val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                val file = File(dir, "receipt-${UUID.randomUUID()}.jpg")
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                pendingCameraPath = file.absolutePath
                try {
                    takePicture.launch(uri)
                } catch (e: ActivityNotFoundException) {
                    pendingCameraPath = null; file.delete(); currentOnError(ReceiptCaptureError.NoCameraApp)
                } catch (e: SecurityException) {
                    pendingCameraPath = null; file.delete(); currentOnError(ReceiptCaptureError.CameraBlocked)
                }
            },
            pickImage = {
                try { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                catch (e: ActivityNotFoundException) { currentOnError(ReceiptCaptureError.NoPicker) }
            },
        )
    }
}
data class ReceiptImageActions(val takePhoto: () -> Unit, val pickImage: () -> Unit)
enum class ReceiptCaptureError { NoCameraApp, CameraBlocked, NoPicker }
```
Use the same pattern for the attachment picker: `rememberLauncherForActivityResult(OpenOpenableDocument())`, with `try/catch ActivityNotFoundException`.

### 7.4 Project-specific interaction with the app lock
`AppLockGate` disposes the content while locked. That runs `onDispose`, which unregisters the launcher, and keeps saveable state in `rememberSaveableStateHolder`. After unlock, the content composes again with the same saved UUID key, so a parked result should be delivered.
- Must-test cases:
  - (a) Stay in the camera for more than 60 s with the app lock on, which triggers a re-lock on `onStart`.
  - (b) Process death while the camera is open: a cold start begins locked.
- Expected in both cases: the photo arrives after unlock, and `pendingCameraPath` is restored.

---
## 8. Out of scope but blocking: local network access on Android 17
`targetSdk = 37` and the user's server is `192.168.0.107`, which is in the local range `192.168.0.0/16`.
- "Starting in Android 17 (API level 37), local network protections are enforced for apps targeting Android 17 or higher". This applies to "networking libraries like Cronet and OkHttp".
- The app needs `<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK"/>` plus a runtime request. The permission is in the `NEARBY_DEVICES` group.
- Without it, TCP connections "typically result in a timeout error".
- The manifest currently lacks this permission. Hand it to the networking/connection owner.

---
## 9. Test plan
- Emulator API 37 (AVD `Medium_Phone_API_37.0`) and an API 26/27 emulator, which exercises the BitmapFactory + ExifInterface path and the ACTION_OPEN_DOCUMENT picker fallback. Test each camera orientation: portrait, landscape and upside-down.
- Process death: open the camera, then run `adb shell am kill cz.vymak.lampyris.debug` ("kills only processes that are safe to kill"; the app is in the background). Take the photo and return. **Do not use `force-stop`**, which clears the task and saved state. Also try Developer options > "Don't keep activities".
- No camera app: an emulator or profile without a camera handler should show a friendly error and leave no orphan file.
- `StrictMode` with `detectImplicitUriPermissionGrant()` (Android 17) in debug builds: expect no violation from TakePicture.
- Open a downloaded PDF/JPG with and without a viewer installed.
- Pick a Google Drive document: with `CATEGORY_OPENABLE` it is either offered as openable or hidden. A virtual file must not crash the copy.

### Gotchas
- Do NOT declare android.permission.CAMERA, even through a library merged into the manifest. If it is declared and not granted, ACTION_IMAGE_CAPTURE throws SecurityException (MediaStore docs). Check the merged manifest.
- FileProvider authority must use ${applicationId} in the manifest and context.packageName in code. The debug build has applicationIdSuffix '.debug', so a hard-coded 'cz.vymak.lampyris.fileprovider' breaks debug, or the two builds clash.
- Subclass FileProvider (class AppFileProvider : FileProvider(R.xml.file_paths)). The official docs and source javadoc say using FileProvider directly 'is not reliable and will causes crashes on some devices'.
- The provider must be android:exported="false" with android:grantUriPermissions="true"; otherwise FileProvider.attachInfo throws SecurityException at startup.
- getUriForFile throws IllegalArgumentException for files outside the <paths> roots (it checks canonical paths). Create cacheDir/camera/ and cacheDir/attachments/ with mkdirs() and list both in file_paths.xml.
- launcher.launch() throws ActivityNotFoundException synchronously when no camera app or picker exists. Wrap every launch() in try/catch. Do not rely on resolveActivity(), which returns null on API 30+ without a <queries> entry.
- activity 1.13.0's TakePicture already adds FLAG_GRANT_READ and FLAG_GRANT_WRITE (added Jan 2026). A hand-built ACTION_IMAGE_CAPTURE intent must add both flags itself: Android 18 stops auto-granting them, and Android 17 logs 'Please set the grant explicitly in the app'.
- androidx OpenDocument does NOT add CATEGORY_OPENABLE (source: setType("*/*") + EXTRA_MIME_TYPES only). The Intent docs say callers must include it to get URIs that openFileDescriptor can open. Subclass and add it, otherwise virtual (cloud) documents can break openInputStream.
- OpenableColumns.SIZE may be null ('Null if unknown'), and DISPLAY_NAME may not be a real filename. ContentResolver.query/getType/openInputStream can all return null. Count bytes while copying and enforce the size limit yourself.
- Photo Picker URI grants last only 'until the device is restarted or until your app stops'. Downscale or copy right away in the result callback; never keep the picker Uri to read after a possible process death.
- ImageDecoder (API 28+) applies EXIF orientation itself (AOSP: ExifOrientationBehavior::kRespect, and width/height are swapped by origin), and info.size and setTargetSize use the oriented coordinates. Rotating again produces sideways receipts.
- BitmapFactory (API 26-27) ignores EXIF. Read orientation with the framework android.media.ExifInterface(InputStream) (API 24), not androidx, which would be a new dependency, and apply 'flip horizontally first, then rotate clockwise': 2=(0,flip) 3=180 4=(180,flip) 5=(270,flip) 6=90 7=(90,flip) 8=270.
- The default ImageDecoder allocator typically yields an immutable Bitmap.Config.HARDWARE bitmap. Set decoder.allocator = ALLOCATOR_SOFTWARE before Bitmap.compress or any pixel access.
- Never decode a camera photo at full size: 4 bytes per pixel means 4000x3000 is about 46 MiB and 50 MP is about 191 MiB. Android 17 adds per-app memory limits based on device RAM. Use setTargetSize, or inSampleSize plus a Matrix, and decode and compress on Dispatchers.IO.
- JPEG cannot store alpha. Flatten transparent picker images (PNG screenshots) onto white before compress, or transparent areas turn black.
- Intent.setData() clears the type and setType() clears the data. For ACTION_VIEW use setDataAndType(uri, Intent.normalizeMimeType(mime)) plus FLAG_GRANT_READ_URI_PERMISSION; MIME matching is case-sensitive.
- Using createChooser() for ACTION_VIEW copies the grant flags, but you no longer get ActivityNotFoundException when no viewer exists. Prefer direct startActivity plus a catch.
- rememberLauncherForActivityResult keys the registry with rememberSaveable { UUID }. Register launchers unconditionally at the screen root, never inside a conditional dialog, sheet or menu, or the result after process death never finds its callback. Unregistering while a result is parked drops it.
- Never call launcher.launch() during composition, because the launcher is not initialized yet. Call it only from onClick or from LaunchedEffect/DisposableEffect.
- Keep only the small camera target (path String or Uri) in rememberSaveable or SavedStateHandle. Bitmaps or byte arrays in the Bundle cause TransactionTooLargeException.
- Startup cache cleanup must skip the pending camera file. After a process death the cold start runs before the TakePicture result is delivered, so a blanket purge of cacheDir/camera deletes the photo the user just took.
- This project's AppLockGate stops composing content while locked (it re-locks after 60 s in the background and on cold start). Test that a photo taken during a long camera session or across process death is still delivered after unlock.
- Do not use 'adb shell am force-stop' to simulate process death; it clears the task and saved state. Use 'adb shell am kill <pkg>' while the camera is in front, or the 'Don't keep activities' option.
- OUT OF SCOPE BUT BLOCKING: with targetSdk 37 on Android 17 devices, LAN traffic (192.168.0.0/16, including the user's server 192.168.0.107) through OkHttp is blocked unless ACCESS_LOCAL_NETWORK is declared and granted at runtime. The current manifest lacks it, and failures show up as TCP timeouts.

### Unverified
- Contract and registry behavior (TakePicture flags, OpenDocument without CATEGORY_OPENABLE, PickVisualMedia selection, rememberLauncherForActivityResult keying, pending-result parking) was read from androidx-main source, not from a 1.13.0 tag (the AndroidX GitHub mirror has no per-artifact tags). The commit history of ActivityResultContracts.kt shows only a ktfmt formatting commit (2026-09-02) after the Jan 2026 grant-flag commit, and the release notes confirm that fix is in 1.12.4/1.13.0. So the behavior is believed identical to 1.13.0, but this is UNVERIFIED against the exact artifact.
- That ImageDecoder respects EXIF orientation on every API 28+ device comes from AOSP source (android-9.0.0_r1 core/jni ImageDecoder.cpp uses ExifOrientationBehavior::kRespect; main libs/hwui swaps dimensions by origin). The public ImageDecoder reference does not state it, and OEM modifications are not covered. UNVERIFIED as a documented guarantee.
- Whether Bitmap.compress works on HARDWARE-config bitmaps is not documented. The spec avoids the question by using ALLOCATOR_SOFTWARE.
- The output format camera apps write for ACTION_IMAGE_CAPTURE + EXTRA_OUTPUT (JPEG assumed) is not documented in MediaStore. The decoders handle formats generically.
- Checking 'saved && file.length() > 0' is a defensive practice against camera apps that misreport the result, not documented behavior.
- How exactly the Google Play services backported photo picker is reached is UNVERIFIED. The source defines GMS_ACTION_PICK_IMAGES but createIntent only uses ACTION_PICK_IMAGES, then ACTION_SYSTEM_FALLBACK_PICK_IMAGES (MATCH_SYSTEM_ONLY), then ACTION_OPEN_DOCUMENT. The manifest service entry is verbatim from the docs.
- The framework android.media.ExifInterface 'has known issues on some versions'; which versions and which issues is not stated. It is only used on API 26-27, wrapped in try/catch with NORMAL as fallback.
- Whether BitmapFactory on API 26-27 can decode HEIF/HEIC images from the picker was not verified. Code treats a null bitmap or outWidth <= 0 as 'not decodable'.
- That re-encoding with Bitmap.compress drops the original EXIF (GPS etc.) before sending to the AI is an inference (Bitmap has no EXIF API), not a documented statement.
- Whether picker or SAF URI grants survive process death is not explicitly documented: the picker lasts 'until restart or until your app stops', SAF 'until the device restarts'. The spec assumes they may not, and copies immediately.
- The exact API level of StrictMode.VmPolicy.Builder.detectImplicitUriPermissionGrant() was not checked (presented on the Android 17 page, so presumably API 37). Guard it with an SDK_INT check in debug code.
- The analysis of AppLockGate (dispose, then park the result, then re-register with the same saved UUID) comes from reading project and androidx source. It still needs a device test (camera longer than 60 s with lock on; process death with cold-start lock).
- Firefly III-side attachment constraints (allowed MIME list, max upload size, upload endpoint and headers) and Gemini-side image size and token limits were not researched here (other topics).

### Sources
- https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.TakePicture
- https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.PickVisualMedia
- https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.OpenDocument
- https://developer.android.com/reference/android/provider/MediaStore#ACTION_IMAGE_CAPTURE
- https://developer.android.com/training/data-storage/shared/photopicker
- https://developer.android.com/reference/androidx/core/content/FileProvider
- https://developer.android.com/develop/ui/compose/libraries
- https://developer.android.com/training/basics/intents/result
- https://developer.android.com/develop/ui/compose/state-saving
- https://developer.android.com/training/data-storage/shared/documents-files
- https://developer.android.com/training/secure-file-sharing/retrieve-info
- https://developer.android.com/reference/android/provider/OpenableColumns
- https://developer.android.com/reference/android/content/ContentResolver
- https://developer.android.com/reference/android/content/Intent (setData, setType, setDataAndType, ACTION_OPEN_DOCUMENT, CATEGORY_OPENABLE, EXTRA_MIME_TYPES, createChooser)
- https://developer.android.com/reference/android/graphics/ImageDecoder
- https://developer.android.com/topic/performance/graphics/load-bitmap
- https://developer.android.com/reference/android/media/ExifInterface (constructor API levels from data-version-added in the HTML)
- https://developer.android.com/reference/android/graphics/Bitmap.Config
- https://developer.android.com/reference/android/graphics/Bitmap (compress, createScaledBitmap)
- https://developer.android.com/media/camera/camera-intents
- https://developer.android.com/training/package-visibility/use-cases
- https://developer.android.com/privacy-and-security/minimize-permission-requests
- https://developer.android.com/guide/topics/manifest/uses-feature-element
- https://developer.android.com/training/data-storage/app-specific
- https://developer.android.com/jetpack/androidx/releases/activity
- https://developer.android.com/about/versions/17/behavior-changes-all
- https://developer.android.com/about/versions/17/behavior-changes-17
- https://developer.android.com/about/versions/16/behavior-changes-16
- https://developer.android.com/privacy-and-security/local-network-permission
- https://developer.android.com/tools/adb
- https://github.com/androidx/androidx/blob/androidx-main/activity/activity/src/main/java/androidx/activity/result/contract/ActivityResultContracts.kt
- https://github.com/androidx/androidx/blob/androidx-main/activity/activity-compose/src/main/java/androidx/activity/compose/ActivityResultRegistry.kt
- https://github.com/androidx/androidx/blob/androidx-main/activity/activity/src/main/java/androidx/activity/result/ActivityResultRegistry.kt
- https://github.com/androidx/androidx/blob/androidx-main/activity/activity/src/main/java/androidx/activity/ComponentActivity.kt
- https://github.com/androidx/androidx/blob/androidx-main/core/core/src/main/java/androidx/core/content/FileProvider.java
- https://github.com/androidx/androidx/blob/androidx-main/exifinterface/exifinterface/src/main/java/androidx/exifinterface/media/ExifInterface.java (orientation semantics only; library not to be added)
- https://api.github.com/repos/androidx/androidx/commits?path=activity/activity/src/main/java/androidx/activity/result/contract/ActivityResultContracts.kt
- https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/core/jni/android/graphics/ImageDecoder.cpp
- https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-9.0.0_r1/graphics/java/android/graphics/ImageDecoder.java
- https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/libs/hwui/hwui/ImageDecoder.cpp
- https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/RequestBody.kt
- Local project files: C:\Users\vymet\AndroidStudio\firefly-iii\app\build.gradle.kts, gradle\libs.versions.toml, app\src\main\AndroidManifest.xml, app\src\main\res\xml\network_security_config.xml, app\src\main\java\cz\vymak\lampyris\ui\AppRoot.kt, ui\lock\AppLockGate.kt, ui\lock\AppLockController.kt


---

# Google Gemini API (Google AI Studio API key, BYOK) over REST from an Android app: key validation, model picker, receipt OCR via generateContent with inline image and structured JSON output, errors and data-use notice. State as of 2026-12-10.

# Gemini API from Android (user's own AI Studio key): implementation spec (verified 2026-12-10)

Scope: Kotlin, OkHttp 4.12 and kotlinx.serialization, no new dependencies, minSdk 26. The app calls the Gemini Developer API directly with the API key that the user pastes in Settings. It does three things: (1) validate the key, (2) let the user pick a model, (3) turn a receipt photo into structured JSON (amount, items for the note, Czech description, optional category).

Source tags [S#] are listed at the end. Every page was read in full as Markdown (append `.md`, or `.md?generate-content=true` for the generateContent variant). **UNVERIFIED** marks anything I could not confirm from official text.

> Docs moved: `ai.google.dev/gemini-api/docs/*` now returns 301 to `aistudio.google.com/docs/*`, and `ai.google.dev/api/*` returns 301 to `aistudio.google.com/api-reference/*`. Most guide pages now default to the new **Interactions API** (`POST /v1beta/interactions` with an `Api-Revision` header). generateContent pages are the `?generate-content=true` variants. Google calls generateContent "legacy" but "fully supported", and no deprecation timeline is published [S30][S31]. This spec uses **generateContent**: it is stateless, and Interactions stores state by default (`store=true`) [S30].

---

## 1. Base URL, auth, API version

| Item | Value | Source |
|---|---|---|
| Host | `https://generativelanguage.googleapis.com` | [S3][S5] |
| Version | Use **`v1beta`** in a single constant (all REST examples in the generateContent guides use it). `v1` (GA) also supports Structured Output, Thinking, System Instructions and the Models API. Google GenAI SDKs default to `v1` from Nov 2026. | [S7][S8][S9] |
| Auth | Header **`x-goog-api-key: <key>`**. The guides' REST examples use it [S8][S9][S11][S12]. The API reference pages show `?key=$GEMINI_API_KEY` [S3][S4][S5]. Google Cloud: "use the `x-goog-api-key` HTTP header … If you can't use the HTTP header, you can use the `key` query parameter. However, this method includes your API key in the URL, exposing your key to theft" [S32]. **Use the header only.** | [S32] |
| Other headers | `Content-Type: application/json`. `Api-Revision` appears only in Interactions examples and is not used for generateContent. | [S2][S8] |

Key facts [S1]:
- Every key belongs to a Google Cloud project. Rate limits apply **per project, not per key**. RPD resets at midnight Pacific [S22].
- Since **2026-05-28**, new AI Studio keys are "auth keys" restricted to the Gemini API. The API **rejects unrestricted standard keys**. Since **2026-05-07**, long-dormant unrestricted keys are blocked and show a "Blocked" tag in AI Studio.
- Google: "Never expose keys client-side in production … Keys compiled in client-side code can be extracted." Our key is typed in at runtime, never compiled in. Still: store it encrypted (Android Keystore AES-GCM via `javax.crypto`, no new dependency), never log it (redact the `x-goog-api-key` header in any OkHttp logging), and never put it in a URL.
- The auth-key string format (prefix, length) is not documented. **Don't validate the key format on the client** beyond non-empty and trimmed. (UNVERIFIED that the legacy `AIza…` pattern still holds.)
- Optional Android-app key restriction (Cloud console) requires the `X-Android-Package` and `X-Android-Cert` (SHA-1) headers on every request [S33]. Out of scope by default.

---

## 2. Validating the key: `models.list`

```
GET https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000
x-goog-api-key: <key>
```
- `pageSize`: default 50, maximum 1000 (larger values are capped). `pageToken`: send the previous `nextPageToken`. **All other params must match the call that produced the token.** No `nextPageToken` in the response means the last page. Loop until it is absent [S3].
- Response `{"models":[Model…], "nextPageToken":"…"}` [S3]. Model fields [S3][S4]:

| field | type | note |
|---|---|---|
| `name` | string (required) | `models/{model}`, e.g. `models/gemini-3.5-flash-lite`. Strip `models/` to get the id for URLs. |
| `baseModelId` | string | per docs, "pass this to the generation request". Prefer `name` (UNVERIFIED that `baseModelId` is always populated). |
| `version` | string | |
| `displayName` | string ≤128 chars | show in the picker |
| `description` | string | |
| `inputTokenLimit`, `outputTokenLimit` | int | |
| `supportedGenerationMethods` | string[] | e.g. `generateContent`, `embedContent`. The docs call them "Pascal case" but the examples are camelCase. |
| `thinking` | bool | "Whether the model supports thinking" |
| `temperature`, `maxTemperature`, `topP` | number | defaults (sampling params are ignored on newer models, §4) |
| `topK` | int | |

Single model: `GET /v1beta/models/{model}` returns one `Model` [S4]. Use `Json { ignoreUnknownKeys = true }` because new fields appear over time.

**Invalid key: official example** [S20]: HTTP **400**
```json
{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT",
 "details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com",
   "metadata":{"service":"generativelanguage.googleapis.com"}},
  {"@type":"type.googleapis.com/google.rpc.LocalizedMessage","locale":"en-US","message":"API key not valid. Please pass a valid API key."}]}}
```
Detect it as `error.details[@type==…ErrorInfo].reason == "API_KEY_INVALID"` and don't parse the message text. **403 PERMISSION_DENIED** means the key is wrong, blocked or leaked, or the project is restricted, needs verification (`FREE_TIER_VERIFICATION_REQUIRED`) or has a billing problem. The leaked-key message is "Your API key was reported as leaked. Please use another API key." [S20][S21]

**Critical caveat** [S21]: `models.list` "only validate[s] that your API key exists and [doesn't] check project tier eligibility or billing status. A 200 OK … doesn't guarantee that inference calls … are enabled". Recommended flow:
1. `models.list` returns 200: the key exists. Show the model picker.
2. After the user picks a model, send one tiny **smoke-test** `generateContent` (text only, e.g. `"Odpověz pouze: OK"`, no schema). A 200 confirms the key works for inference. Only then encrypt and save the key and model and hide the key; show it masked (e.g. `••••1234`) with a "Změnit klíč" action. Failed requests count against quota but are not billed [S23].

---

## 3. Models (as of 2026-12-10) and picker filtering

Current general-purpose models. All accept text, image, video, audio and PDF, output text, and support Structured outputs and Thinking [S13][S14][S15][S16][S8]:

| id | status / note | free tier | paid price in/out per 1M | default thinking (levels) |
|---|---|---|---|---|
| **`gemini-3.5-flash-lite`** | stable, rel. 2026-07-21. "Fastest, lowest-cost general model … structured JSON extraction at scale" | yes | $0.30 / $2.50 | `minimal` (minimal, low, medium, high) |
| **`gemini-4-hydrogen`** | stable, rel. 2026-11-12. "Default general-purpose" model | yes | $1.50 / $7.50 | `high` (low, medium, high, xhigh; **minimal is an error**) |
| `gemini-4-neon` | stable, rel. 2026-11-18 | **no, paid tier only** | $3.00 / $15.00 | high |
| `gemini-4-carbon` | stable, rel. 2026-11-10 | **no, paid tier only** | $4.00 / $20.00 | medium (low, medium, high) |
| `gemini-3.8-flash` | stable, rel. 2026-09-02 (models.md calls it "previous-generation") | yes | $0.75 / $3.75 until 2026-12-31, then $1.50 / $7.50 | medium (low, medium, high; **minimal is an error**) |
| `gemini-3.6-flash` | stable, previous generation | yes | same as 3.8 Flash | medium (minimal…high) |
| `gemini-3.1-flash-lite` | **deprecated** 2026-05-07, shutdown ≥ 2027-05-07, replaced by 3.5-flash-lite | yes | $0.25 / $1.50 | minimal |
| `gemini-2.5-flash-lite` | not deprecated, but "access limited to users who have actively used [2.5] in the past" | n/a | | no `thinkingLevel` (400) |

Your specific questions [S13][S19]:
- **`gemini-2.5-flash`** is deprecated and no longer selectable in AI Studio. Since **2026-12-01**, API requests **auto-route to `gemini-3.5-flash-lite`** at 3.5 Flash-Lite rates.
- Other routings: `gemini-2.5-pro` goes to `gemini-3.8-flash`, `gemini-3.5-flash` to `gemini-3.6-flash`, `gemini-3.7-flash` to `gemini-3.8-flash`, and `gemini-4-argon` to `gemini-4-carbon` from 2026-12-15.
- **`gemini-flash-latest`** appears in the docs only as an *example* of the "latest" alias pattern. The docs say the alias is hot-swapped with every release, with 2 weeks' email notice. Whether it currently resolves, and to what, is **UNVERIFIED** (that needs a keyed `models.list`). Don't hard-code it.

**Recommended default for receipt OCR:** `gemini-3.5-flash-lite`. It is cheapest and fastest, on the free tier, and explicitly recommended for "structured JSON extraction". Offer `gemini-4-hydrogen` as the "higher accuracy" option, sent with `thinkingLevel: LOW`. Hard-coded fallback list if `models.list` fails or filters to nothing: `["gemini-3.5-flash-lite","gemini-4-hydrogen"]`.

**Picker filter.** The API exposes no modality flags, so the filter is name-based:
```kotlin
private val EXCLUDE = Regex(
  "embedding|tts|image|imagen|nano-banana|veo|lyria|live|native-audio|transcribe|translate|" +
  "robotics|computer-use|omni|genie|decision|deep-research|antigravity|aqa", RegexOption.IGNORE_CASE)
fun GModel.isReceiptCapable(): Boolean {
  val id = name.removePrefix("models/")
  return "generateContent" in supportedGenerationMethods &&
         id.startsWith("gemini-") &&            // drops gemma/imagen/veo/lyria/etc.
         !EXCLUDE.containsMatchIn(id) &&
         (outputTokenLimit ?: 1) > 0            // gemini-decision-1 has 0 output tokens
}
```
Sorting and labels:
- Put the recommended model first, then stable models, then `-preview`/`-exp`. Label previews: "might come with more restrictive rate limits" and "will be deprecated with at least 2 weeks notice" [S13].
- Show "jen placená úroveň" for `gemini-4-neon` and `gemini-4-carbon` [S14].
- Optionally hide known auto-routed ids (`gemini-2.5-flash`, `gemini-2.5-pro`, `gemini-3.5-flash`, `gemini-3.7-flash`, `gemini-4-argon`). `models.list` has no status field, but the generateContent response carries `modelStatus.modelStage` (`STABLE` / `PREVIEW` / `LEGACY` / `RETIRED` …) [S5].

---

## 4. generateContent with inline image and structured JSON

```
POST https://generativelanguage.googleapis.com/v1beta/models/{modelId}:generateContent
x-goog-api-key: <key>
Content-Type: application/json
```
Build the URL as a full string, e.g. `"$BASE/$VER/models/$id:generateContent".toHttpUrl()`. The `:` must stay literal (UNVERIFIED that OkHttp's `addPathSegment` leaves `:` unescaped, so avoid it).

### 4.1 Request body (recommended)
```json
{
  "systemInstruction": { "parts": [ { "text": "<SYSTEM PROMPT CZ, §6>" } ] },
  "contents": [ {
    "role": "user",
    "parts": [
      { "inlineData": { "mimeType": "image/jpeg", "data": "<base64, no line breaks>" } },
      { "text": "<USER PROMPT CZ, §6>" }
    ]
  } ],
  "generationConfig": {
    "responseMimeType": "application/json",
    "responseJsonSchema": { "<JSON Schema, §5>": "" },
    "mediaResolution": "MEDIA_RESOLUTION_HIGH",
    "thinkingConfig": { "thinkingLevel": "LOW" }
  },
  "store": false
}
```
Field notes, each with its source:
- **Field naming.** ProtoJSON: "Parsers accept both the lowerCamelCase name … and the original proto field name" [S34]. Official REST examples use both styles: `inline_data`/`mime_type` [S5][S9] and `inlineData`/`mimeType` [S10][S30]. Pick **camelCase** consistently.
- **Unknown fields.** The ProtoJSON parser "should reject unknown fields by default" [S34]. A typo or misplaced field returns 400 INVALID_ARGUMENT, so don't send `null`-valued unknowns. A `null` on a known field "leaves the field unset" [S34]. Set `explicitNulls = false` anyway.
- **Bytes.** `data` is standard base64 ("standard or URL-safe … with/without paddings are accepted") [S34]. Use `java.util.Base64.getEncoder()` (API 26+) or `android.util.Base64.NO_WRAP`. Never `DEFAULT`, which inserts line breaks.
- **systemInstruction:** "Currently, text only" [S5].
- **Part order:** "When using a single image with text, place the text prompt *after* the image part in the `contents` array" (generateContent variant [S9]). The Interactions variant says the opposite; ignore it here.
- **Structured output, two documented REST forms (use exactly one):**
  - (a) `responseMimeType:"application/json"` + `responseJsonSchema:{JSON Schema}`. The reference lists both fields in GenerationConfig for v1beta and v1 [S5][S6], and the SDKs use `response_json_schema` / `responseJsonSchema` [S8].
  - (b) `responseFormat: {"text": {"mimeType":"APPLICATION_JSON", "schema":{JSON Schema}}}`. All current REST examples use this form [S8].
  - The guide: "set `response_json_schema` (or `responseFormat.text.schema` in REST)" [S8]. **Recommendation:** (a) as primary because it is the same field the SDKs send and it has existed longer. If you get 400 "unknown name", fall back to (b).
  - Do **not** use legacy `responseSchema` (OpenAPI subset, `"type":"OBJECT"`). It is no longer in the GenerationConfig field list, though one old reference example still uses it [S5].
- **temperature / topP / topK / candidateCount: don't send.** They are "no longer supported and … silently ignored on Gemini 3.6 Flash and newer models" [S5]. They return deprecation warning headers, "will return 400 errors in a future release" [S21], and out-of-range values already return 400 on Hydrogen [S18]. `candidate_count` is unsupported on Gemini 3 and later [S17][S21]. For determinism, rely on the system instruction plus the schema [S17].
- **thinkingConfig**, per model [S12][S18]:

| model id pattern | send |
|---|---|
| `gemini-4*` | `"thinkingLevel":"LOW"` (Hydrogen and Neon default to `high`; `minimal` is an error) |
| `gemini-3*` containing `flash-lite` | omit (default `minimal` is cheapest) |
| other `gemini-3*` | `"thinkingLevel":"LOW"` (`minimal` is an error on 3.8 Flash) |
| `gemini-2.5*` and older | omit ("Gemini 2.5 series models don't support `thinkingLevel`"; using it with earlier models "results in an error") |

  Enum names per reference: `MINIMAL|LOW|MEDIUM|HIGH|XHIGH` [S5]. One guide REST example uses lowercase `"xhigh"` [S12], so both casings appear in official docs. Uppercase is the ProtoJSON-standard form. Never send `thinkingBudget` together with `thinkingLevel` (400) [S12]. Defensive rule: on a 400 whose message mentions "thinking", retry once without `thinkingConfig`.
- **maxOutputTokens: omit.** It caps thinking plus output combined. If hit, you get `MAX_TOKENS` with "truncated or empty output", and thinking is still billed. Docs say to lower `thinkingLevel` instead of setting a small cap, and to "remove hardcoded low caps (such as 8,192)" [S12][S18].
- **mediaResolution** (optional, global): `MEDIA_RESOLUTION_HIGH` is "recommended for most image analysis tasks". On Gemini 3/4 an image is ≤1120 tokens at HIGH and also at the default; LOW is 280 and MEDIUM 560. Per-part `MEDIA_RESOLUTION_ULTRA_HIGH` (2240 tokens, Gemini 3/4 only, "experimental") could help very long receipts. That benefit is UNVERIFIED [S11].
- **`store`:** a top-level request field that "Configures the logging behavior for a given request … takes precedence over the project-level logging config" [S5]. Since **2026-10-26**, generateContent stores requests by default for *new* projects. Log storage exists only on paid-tier projects, with retention ≤55 days [S25][S26]. Send `"store": false` so receipts aren't kept in AI Studio logs.
- **safetySettings: omit.** "If the threshold is not set, the default block threshold is Off for Gemini 2.5 and later models" [S28].

### 4.2 Image limits and preparation
- Supported MIME types: `image/png`, `image/jpeg`, `image/webp`, `image/heic`, `image/heif` [S9]. The Blob reference also lists `image/jpg`, `image/gif`, `image/avif` [S5]. **Re-encode to JPEG** anyway.
- Inline size: the image guide says total request (prompts + system instructions + inline bytes) is **20 MB** [S9]. The file-input page says inline is "100 MB per request/payload (50 MB for PDFs)" [S10]. These sources conflict, so design for the 20 MB limit. Base64 inflates by about 4/3.
- Practical target (recommendation, not a doc value): apply EXIF orientation first ("Verify that images are correctly rotated" [S9]; use `android.media.ExifInterface` `TAG_ORIENTATION` [S35], since `BitmapFactory` ignores EXIF). Downscale the longest side to about 2048 px and save as JPEG quality about 85, giving roughly 0.3–1.5 MB. Use "clear, non-blurry images" [S9].
- Legacy token math (2.5-era text): images ≤384 px per side cost 258 tokens; larger images are tiled into 768×768 tiles at 258 tokens each [S9]. For Gemini 3/4 the `media_resolution` caps above apply [S11].

### 4.3 Response
Shape [S5] (values illustrative):
```json
{
  "candidates": [ {
    "content": { "role": "model", "parts": [ { "text": "{\"is_receipt\":true,\"merchant\":\"Albert\", … }" } ] },
    "finishReason": "STOP", "index": 0
  } ],
  "usageMetadata": { "promptTokenCount": 1650, "candidatesTokenCount": 310, "thoughtsTokenCount": 0,
    "totalTokenCount": 1960,
    "promptTokensDetails": [ {"modality":"TEXT","tokenCount":530}, {"modality":"IMAGE","tokenCount":1120} ] },
  "modelVersion": "gemini-3.5-flash-lite",
  "responseId": "…",
  "modelStatus": { "modelStage": "STABLE" }
}
```
Handling algorithm:
1. If HTTP is not 2xx, go to §7.
2. If `promptFeedback.blockReason` is set (`SAFETY|OTHER|BLOCKLIST|PROHIBITED_CONTENT|IMAGE_SAFETY`): "the prompt was blocked and no candidates are returned" [S5]. Not billed [S23].
3. `c = candidates[0]`. Missing means error.
4. Check `c.finishReason`:
   - `STOP`: OK.
   - `MAX_TOKENS`: truncated JSON. Retry with a lower thinking level.
   - `SAFETY`, `RECITATION`, `PROHIBITED_CONTENT`, `SPII`, `BLOCKLIST`, `LANGUAGE`, `OTHER`, `MALFORMED_RESPONSE`: user-facing failure. `SPII` means "content potentially contains Sensitive Personally Identifiable Information", which is relevant to card numbers on receipts. Full enum in [S5].
5. `json = c.content.parts.filter { it.thought != true }.joinToString("") { it.text ?: "" }`. Parts may carry `thoughtSignature` or `thought` [S5]. Don't assume `parts[0]`.
6. Parse with `Json { ignoreUnknownKeys = true }`. The output is "syntactically valid JSON … matching the provided schema" but "does not guarantee the values are semantically correct. Always validate" [S8].
7. Log `usageMetadata` for cost display. Every token, including thinking, is billed on the paid tier [S16].

---

## 5. Receipt JSON Schema (for `responseJsonSchema`)

Rules from [S8] that shaped this schema:
- Supported keywords: `type` (string, number, integer, boolean, object, array, null), `title`, `description`, `properties`, `required`, `additionalProperties`, `enum`, `format` (date-time / date / time), `minimum` / `maximum`, `items`, `prefixItems`, `minItems` / `maxItems`. `anyOf` and `$ref` work as shown in the examples.
- Make a field nullable with a type array: `{"type":["string","null"]}`.
- "The model ignores unsupported properties."
- Output keeps schema key order.
- Complexity rules: mark properties `required` and use null for empty values, keep property names short, avoid numeric and array bounds, and trim large enums. Oversized schemas return `400 INVALID_ARGUMENT`.

**Money: use `number`, not `string`.** Constrained decoding then guarantees a parseable numeric literal, with no "1 234,50 Kč" variants. Parse it as `JsonPrimitive.content`, then `BigDecimal` (never `Double`), then `setScale(2, HALF_UP)`, then format to the string Firefly III expects. Item amounts may be negative (discounts). No `minimum`/`maximum`; validate in the app.

```json
{
  "type": "object",
  "properties": {
    "is_receipt":  { "type": "boolean", "description": "true, pokud je na obrázku účtenka/paragon/faktura" },
    "merchant":    { "type": ["string","null"], "description": "Obchodní název prodejce nebo provozovny" },
    "date":        { "type": ["string","null"], "format": "date", "description": "Datum nákupu YYYY-MM-DD" },
    "total":       { "type": ["number","null"], "description": "Celková zaplacená částka, desetinná tečka, bez měny" },
    "currency":    { "type": ["string","null"], "description": "Kód měny ISO 4217, např. CZK, EUR" },
    "items": {
      "type": "array",
      "items": {
        "type": "object",
        "properties": {
          "name":   { "type": "string" },
          "qty":    { "type": ["number","null"], "description": "Množství (u vážených položek kg)" },
          "price":  { "type": ["number","null"], "description": "Jednotková cena" },
          "amount": { "type": ["number","null"], "description": "Cena řádku; sleva záporně" }
        },
        "required": ["name","qty","price","amount"],
        "additionalProperties": false
      }
    },
    "description": { "type": "string", "description": "Krátký český popis transakce, max. 40 znaků" },
    "category":    { "anyOf": [ { "type": "string", "enum": ["<kategorie 1>", "<kategorie 2>"] }, { "type": "null" } ] },
    "confidence":  { "type": "number", "description": "Celková jistota 0 až 1" }
  },
  "required": ["is_receipt","merchant","date","total","currency","items","description","category","confidence"],
  "additionalProperties": false
}
```
Notes:
- **Build the schema dynamically.** If the user has no categories, or doesn't want suggestions, **remove `category`** from both `properties` and `required`, because an empty `enum` is invalid. If there are many categories (heuristic above 50), use `{"type":["string","null"]}`, list the names in the prompt, and match exactly or fuzzily in the app ("Trim large enum lists" [S8]). If `anyOf` plus `null` is ever rejected, fall back to adding a sentinel value such as `"—"` to the enum. Behavior there is UNVERIFIED.
- **Currency:** optionally use an enum of the user's enabled Firefly currencies via the same `anyOf` pattern. Otherwise validate `^[A-Z]{3}$` in the app and fall back to the default currency.
- In the app, build the schema with `buildJsonObject`/`buildJsonArray`, because `"type":["string","null"]` cannot come from a simple data class.
- **Post-validation in the app:**
  - `is_receipt == false`: show "Na fotce není účtenka".
  - `total > 0`.
  - `date` parses with `LocalDate.parse`; warn if it is in the future or older than about a year.
  - Warn when `Σ items.amount` differs from `total` by more than about 0.05 per item.
  - Check that `category` is in the list.
  - Trim `description`.
  - Build the Firefly note from the items, e.g. `"Rohlík 4 × 3,90 = 15,60 Kč"` per line.

---

## 6. Czech prompts

**systemInstruction**:
```
Jsi asistent pro převod účtenek do osobního účetnictví (Firefly III). Z fotografie vytěž údaje přesně podle zadaného JSON schématu.
Pravidla:
1. Uváděj jen to, co je na účtence skutečně vidět. Nic si nedomýšlej. Co nelze spolehlivě přečíst, vrať jako null.
2. Částky piš jako čísla s desetinnou tečkou, bez měny, mezer a oddělovačů tisíců („1 234,50 Kč“ → 1234.50).
3. total = celková zaplacená částka (řádek „Celkem“, „K úhradě“, „Celkem Kč“, „Total“). Nepoužívej mezisoučet, DPH, přijatou hotovost ani vrácené peníze.
4. currency = kód ISO 4217 („Kč“ → CZK, „€“ → EUR). Když měna na účtence není, použij výchozí měnu ze zadání.
5. date = datum nákupu ve formátu RRRR-MM-DD (na českých účtenkách obvykle DD.MM.RRRR). Chybí-li, vrať null.
6. items = položky v pořadí jako na účtence: name (název položky), qty (množství, u vážených položek kg), price (jednotková cena), amount (cena řádku). Slevy a „Zaokrouhlení“ uveď jako samostatné položky (sleva se zápornou částkou). Nezahrnuj řádky DPH, mezisoučty, způsob platby ani vrácené peníze.
7. merchant = obchodní název prodejce nebo provozovny (ne právnická osoba s IČO, pokud je uveden i obchodní název).
8. description = krátký český popis transakce do 40 znaků, např. „Nákup potravin – Albert“ nebo „Tankování – Shell“.
9. category = nejvhodnější kategorie ze seznamu povolených hodnot. Když žádná nesedí, vrať null.
10. confidence = tvoje celková jistota od 0 do 1.
11. Pokud na obrázku není účtenka, nastav is_receipt na false, items na prázdný seznam a ostatní pole na null (description na prázdný text, confidence na 0).
12. Neopisuj čísla platebních karet, autorizační kódy ani jiné osobní údaje.
```
**User text part** (after the image):
```
Vytěž údaje z této účtenky. Dnešní datum: {yyyy-MM-dd}. Výchozí měna: {CZK}.
```

---

## 7. Errors and retries

Error body shape [S20]: `{"error":{"code":int,"message":string,"status":"SCREAMING_CASE","details":[{"@type":…}]}}`
```kotlin
@Serializable data class GErrorEnvelope(val error: GError)
@Serializable data class GError(val code: Int = 0, val message: String = "", val status: String = "",
                                val details: List<JsonObject> = emptyList())
fun GError.reason(): String? = details.firstOrNull {
  it["@type"]?.jsonPrimitive?.contentOrNull == "type.googleapis.com/google.rpc.ErrorInfo"
}?.get("reason")?.jsonPrimitive?.contentOrNull
```

| HTTP / status | Meaning [S20][S21] | App action |
|---|---|---|
| 400 INVALID_ARGUMENT, reason `API_KEY_INVALID` | invalid key | "Neplatný API klíč", no retry |
| 400 INVALID_ARGUMENT (other) | malformed body, unknown field, schema too complex, unsupported thinking level | log the message; thinking fallback (§4.1); no retry |
| 400 FAILED_PRECONDITION | "Gemini API free tier is not available in your country. Please enable billing" | show billing hint (Czech Republic is an available region [S29]) |
| 402 RESOURCE_EXHAUSTED | Prepay credit balance depleted. "Don't retry" | message |
| 403 PERMISSION_DENIED | wrong, blocked or leaked key, unrestricted standard key, project restricted, needs verification (`FREE_TIER_VERIFICATION_REQUIRED`), billing issue, or a paid-only model on the free tier (UNVERIFIED which code that case returns) | "Klíč nemá oprávnění / je blokovaný", no retry |
| 404 NOT_FOUND | resource or model not found | "Model není dostupný", re-open the picker (exact message for an unknown model UNVERIFIED) |
| 408 | timeout | retry |
| 429 RESOURCE_EXHAUSTED | RPM, TPM, RPD or spend limit exceeded. Free-tier numbers only appear in AI Studio (`aistudio.google.com/rate-limit`) [S22] | backoff retry. If retries keep failing: "Vyčerpán limit, zkuste později (denní limit se obnovuje o půlnoci tichomořského času)" |
| 499 CANCELLED | client closed the connection | raise timeouts |
| 500 INTERNAL | server error, possibly input too long | retry, then suggest another model |
| 503 UNAVAILABLE | overloaded | retry, then suggest another model |
| 504 DEADLINE_EXCEEDED | processing exceeded the deadline | "Set a larger 'timeout'", then retry |

Retry policy [S21]:
- Retry only 408, 429 and 5xx, never 400, 402 or 403.
- Exponential backoff (1 s, 2 s, 4 s, …) with jitter and a max-retries cap. For an interactive scan, 3 retries is reasonable.
- The `google.rpc.RetryInfo.retryDelay` and `QuotaFailure` detail payloads on 429 are **UNVERIFIED** (not in the docs read). Honor `retryDelay` if present, parsed defensively.
- 4xx/5xx "still counts against quota" but is not billed [S23].

OkHttp: thinking calls can take tens of seconds, and the 10 s defaults will cause 499/timeouts. Use e.g. `callTimeout(90, SECONDS)` and `readTimeout(90, SECONDS)`. Run calls on `Dispatchers.IO` and keep a cancel button.

---

## 8. Data-use notice (show before the first photo is sent, store consent)

Official terms ("Gemini API Additional Terms of Service", effective 2026-03-23) [S24]:
- **Unpaid Services** (free quota): "Google uses the content you submit to the Services and any generated responses to provide, improve, and develop Google products and services and machine learning technologies". Also: "human reviewers may read, annotate, and process your API input and output". And: "**Do not submit sensitive, confidential, or personal information to the Unpaid Services.**"
- **EEA, Switzerland, UK:** "the terms under 'How Google uses Your Data' in 'Paid Services' apply to all Services, including … unpaid quota in the Gemini API". So for a Czech user, prompts and responses are *not* used to improve products, even on the free tier.
- **Paid Services:** prompts and responses are not used to improve products, but are "log[ged] … for a limited period of time" for abuse detection. The abuse-monitoring page says prompts, context and output are retained **55 days** [S27]. Model pages show "Used to improve our products: Yes (free) / No (paid)" [S16].
- Also in the terms: users must be 18 or older. "Use … is for developers building … for professional or business purposes, not for consumer use." And: "You may use only Paid Services when making API Clients available to users in the European Economic Area, Switzerland, or the United Kingdom" [S24]. This is relevant if the app is ever distributed. How it applies to bring-your-own-key personal use is a legal question (UNVERIFIED interpretation).

Suggested Czech dialog text, faithful to the sources:
> „Fotografie účtenky se odešle ke zpracování do služby Google Gemini API pod vaším API klíčem. Pokud používáte bezplatnou úroveň mimo EHP, Švýcarsko a Spojené království, může Google odeslaný obsah a odpovědi použít ke zlepšování svých produktů a mohou je číst lidští hodnotitelé. Pro uživatele v EHP (včetně ČR), ve Švýcarsku a ve Spojeném království platí podle podmínek Google i pro bezplatnou kvótu pravidla placených služeb, tedy obsah se ke zlepšování produktů nepoužívá. Google však vstupy a výstupy uchovává po dobu 55 dní kvůli odhalování zneužití. Neodesílejte fotografie s citlivými údaji (např. celé číslo karty).“
> [Rozumím a souhlasím] [Zrušit]

Link: `https://aistudio.google.com/docs/terms`

---

## 9. Kotlin model sketches
```kotlin
val GeminiJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }
@Serializable data class ListModelsResponse(val models: List<GModel> = emptyList(), val nextPageToken: String? = null)
@Serializable data class GModel(val name: String, val baseModelId: String? = null, val version: String? = null,
  val displayName: String? = null, val description: String? = null, val inputTokenLimit: Int? = null,
  val outputTokenLimit: Int? = null, val supportedGenerationMethods: List<String> = emptyList(),
  val thinking: Boolean? = null)
@Serializable data class GenResponse(val candidates: List<Candidate> = emptyList(),
  val promptFeedback: PromptFeedback? = null, val usageMetadata: Usage? = null, val modelVersion: String? = null)
@Serializable data class Candidate(val content: Content? = null, val finishReason: String? = null)
@Serializable data class Content(val role: String? = null, val parts: List<Part> = emptyList())
@Serializable data class Part(val text: String? = null, val thought: Boolean? = null)
@Serializable data class PromptFeedback(val blockReason: String? = null)
@Serializable data class Usage(val promptTokenCount: Int? = null, val candidatesTokenCount: Int? = null,
  val thoughtsTokenCount: Int? = null, val totalTokenCount: Int? = null)
// Receipt: parse "total"/"amount" as JsonElement -> jsonPrimitive.content -> BigDecimal (never Double)
```
Cost estimate (calculation, not a doc figure): one receipt is about 1.1k image + 0.5k text input tokens and about 0.4k output tokens. On paid 3.5 Flash-Lite that is roughly $0.0015, on Hydrogen with low thinking roughly $0.005–0.01. Free tier: $0 within the AI Studio limits.

---

## Sources
- [S1] https://aistudio.google.com/docs/api-key.md?generate-content=true (redirected from https://ai.google.dev/gemini-api/docs/api-key)
- [S2] https://aistudio.google.com/docs/api-key (Interactions variant)
- [S3] https://aistudio.google.com/api-reference/models/list-models.md
- [S4] https://aistudio.google.com/api-reference/models/get-model.md
- [S5] https://aistudio.google.com/api-reference/generate-content/generate-content.md (v1beta)
- [S6] https://aistudio.google.com/api-reference/generate-content/generate-content.md?api-version=v1
- [S7] https://aistudio.google.com/api-reference/api-versions.md
- [S8] https://aistudio.google.com/docs/structured-output.md?generate-content=true
- [S9] https://aistudio.google.com/docs/image-understanding.md?generate-content=true
- [S10] https://aistudio.google.com/docs/file-input-methods.md?generate-content=true
- [S11] https://aistudio.google.com/docs/media-resolution.md?generate-content=true
- [S12] https://aistudio.google.com/docs/thinking.md?generate-content=true
- [S13] https://aistudio.google.com/docs/models.md
- [S14] https://aistudio.google.com/docs/choosing-a-model.md
- [S15] https://aistudio.google.com/docs/latest-model.md?generate-content=true
- [S16] model pages under https://aistudio.google.com/docs/models/: gemini-3.5-flash-lite.md, gemini-4-hydrogen.md, gemini-3.8-flash.md, gemini-3.6-flash.md, gemini-3.1-flash-lite.md
- [S17] https://aistudio.google.com/docs/whats-new-gemini-3.6.md?generate-content=true
- [S18] https://aistudio.google.com/docs/whats-new-gemini-4-hydrogen.md?generate-content=true
- [S19] https://aistudio.google.com/docs/deprecations.md
- [S20] https://aistudio.google.com/docs/api-errors.md?generate-content=true
- [S21] https://aistudio.google.com/docs/troubleshooting.md
- [S22] https://aistudio.google.com/docs/rate-limits.md
- [S23] https://aistudio.google.com/docs/billing.md
- [S24] https://aistudio.google.com/docs/terms.md
- [S25] https://aistudio.google.com/docs/logs-datasets.md
- [S26] https://aistudio.google.com/docs/logs-policy.md
- [S27] https://aistudio.google.com/docs/usage-policies.md
- [S28] https://aistudio.google.com/docs/safety-settings.md?generate-content=true
- [S29] https://aistudio.google.com/docs/available-regions.md
- [S30] https://aistudio.google.com/docs/migrate-to-interactions.md.txt
- [S31] https://aistudio.google.com/llms.txt
- [S32] https://docs.cloud.google.com/docs/authentication/api-keys-use
- [S33] https://docs.cloud.google.com/docs/authentication/api-keys
- [S34] https://protobuf.dev/programming-guides/json/
- [S35] https://developer.android.com/reference/android/media/ExifInterface


### Gotchas
- A 200 from models.list only proves the key exists. It does not check tier eligibility or billing, so send a tiny generateContent smoke test before saving the key (troubleshooting page).
- Invalid key returns HTTP 400 INVALID_ARGUMENT with error.details[ErrorInfo].reason = API_KEY_INVALID, not 401/403. Blocked, leaked or restricted keys and unverified projects return 403 PERMISSION_DENIED.
- Send the key only in the x-goog-api-key header. The reference pages show ?key=, which puts the key in URLs and logs. Redact the header in any OkHttp logging.
- The Gemini API rejects unrestricted standard keys. New AI Studio keys (since 2026-05-28) are auth keys with an undocumented format, so do not validate a key prefix such as AIza.
- Do not send temperature/topP/topK/candidateCount. They are silently ignored on Gemini 3.6+ and 4, out-of-range values already give 400, and future models will return 400.
- thinkingLevel depends on the model: Gemini 4 and 3.8 Flash reject MINIMAL, 2.5 models reject thinkingLevel entirely, and sending thinkingBudget together with thinkingLevel is a 400. Gemini 4 Hydrogen defaults to HIGH (slow and costly), so send LOW for receipts.
- Do not set a small maxOutputTokens. It caps thinking plus output, and hitting it gives finishReason MAX_TOKENS with truncated or empty JSON while thinking tokens are still billed.
- Structured output has two documented REST forms: responseMimeType+responseJsonSchema, or responseFormat.text{mimeType:APPLICATION_JSON, schema}. Use one, not both. Legacy responseSchema (OpenAPI, uppercase types) is no longer in the GenerationConfig field list.
- The ProtoJSON parser rejects unknown fields (400), so a misplaced or misspelled field breaks the request. Both camelCase and snake_case names are accepted; pick camelCase consistently.
- Base64 must have no line breaks: use java.util.Base64.getEncoder() or android.util.Base64.NO_WRAP, never DEFAULT.
- For generateContent, put the text part after the image part. The Interactions-variant docs say the opposite.
- Apply EXIF rotation before re-encoding (BitmapFactory ignores it). Downscale to about 2048 px long side, JPEG q~85. The inline limit is 20 MB per the image guide versus 100 MB per the file-input page (conflict), so design for 20 MB.
- Read the JSON by concatenating all non-thought parts' text, not just parts[0]. Check promptFeedback.blockReason and finishReason (STOP only) before parsing.
- finishReason SPII exists. Card numbers or personal data on a receipt can stop generation, so the prompt tells the model not to transcribe them.
- Structured output guarantees valid JSON syntax, not correct values. Validate the total against the items sum, the date range, the ISO currency code, and that the category is in the list.
- Parse money from JsonPrimitive.content into BigDecimal, never Double. Discount lines can be negative. Czech receipts often have a 'Zaokrouhlení' rounding line.
- An empty enum is invalid: drop the category property and its required entry when there are no categories. Very large enums increase schema states and risk 400, so trim them or move the list to the prompt.
- Since 2026-10-26, generateContent stores requests by default for new projects (log storage exists only on the paid tier). Send top-level "store": false.
- Rate limits apply per project, not per key, and RPD resets at midnight Pacific. Free-tier numbers are only visible in AI Studio. gemini-4-neon and gemini-4-carbon are paid-tier only.
- Auto-routed or deprecated ids may still appear in lists: gemini-2.5-flash routes to gemini-3.5-flash-lite since 2026-12-01; gemini-3.5-flash to 3.6-flash; 3.7-flash to 3.8-flash; 4-argon to 4-carbon from 2026-12-15; gemini-3.1-flash-lite shuts down at the earliest on 2027-05-07.
- Raise OkHttp timeouts (e.g. 90 s call and read). Thinking calls exceed the 10 s defaults, which surfaces as 499 CANCELLED or 504.
- Retry only 408, 429 and 5xx with exponential backoff and jitter, never 400/402/403. Failed requests count against quota but are not billed.
- Data use: free-tier content may be used to improve products and read by human reviewers, except in the EEA, CH and UK, where paid-service data terms apply even to unpaid quota. Abuse-monitoring logs are kept 55 days. The terms also require users to be 18+, describe the API as for professional or business use, and allow only Paid Services when making API clients available to EEA, CH or UK users.
- The docs moved to aistudio.google.com (ai.google.dev returns 301) and default to the Interactions API. Use the ?generate-content=true page variants. generateContent is labelled legacy but 'fully supported', with no deprecation timeline.

### Unverified
- Whether the alias gemini-flash-latest (or gemini-flash-lite-latest) currently resolves, and to which model. The docs use it only as an example of the 'latest' pattern; checking needs a keyed models.list.
- The exact set of models and field values that models.list returns for a given key/project (e.g. whether baseModelId is always populated, the full list of supportedGenerationMethods values, and whether auto-routed deprecated ids are still listed).
- The format, prefix and length of the new AI Studio 'auth keys', and whether they work with the ?key= query parameter (the header is documented in guide examples).
- The exact error code and message for unrestricted standard keys, for paid-only models (gemini-4-neon/carbon) called on the free tier, for a missing or empty key, and for an unknown model id (404 message text).
- The structure of 429 error details (google.rpc.RetryInfo.retryDelay, google.rpc.QuotaFailure quotaId); not shown in the docs read.
- Free-tier RPM/TPM/RPD numbers for gemini-3.5-flash-lite and gemini-4-hydrogen. The docs only point to the AI Studio rate-limit page.
- Whether an anyOf [enum string, null] for category is accepted by every model. It follows the documented anyOf and type-null patterns but was not tested; the fallback is a sentinel enum value.
- The relative robustness of responseMimeType+responseJsonSchema versus responseFormat.text across older models such as gemini-2.5-flash-lite. Both are listed in the v1beta and v1 reference, and the responseJsonSchema description there looks like a rendering collision with _responseJsonSchema.
- Lowercase thinkingLevel values: one official REST example uses "xhigh", while the reference enum uses uppercase. Uppercase is assumed to be the safe ProtoJSON form.
- Benefit of per-part MEDIA_RESOLUTION_ULTRA_HIGH for long receipts (the docs call per-part resolution experimental). The recommended 2048 px / JPEG q85 preprocessing is an engineering recommendation, not a documented value.
- The inline request size limit: 20 MB (image-understanding guide) versus 100 MB (file-input-methods page). The docs conflict.
- That OkHttp HttpUrl.addPathSegment leaves ':' unescaped in 'model:generateContent'. Recommendation: build the full URL string and parse it with toHttpUrl().
- How the terms clause 'only Paid Services when making API Clients available to users in the EEA, Switzerland, or the United Kingdom' applies to a personal bring-your-own-key app. This is a legal interpretation, not verified.
- Cost-per-receipt estimates: these are calculations from published per-token prices, not measured usage.
- The API level of the android.media.ExifInterface(InputStream) constructor. The class and TAG_ORIENTATION are confirmed, but the fetched page summary did not show API levels; it is believed to be API 24, below minSdk 26.

### Sources
- https://ai.google.dev/gemini-api/docs/api-key (301 -> https://aistudio.google.com/docs/api-key)
- https://aistudio.google.com/docs/api-key
- https://aistudio.google.com/docs/api-key.md?generate-content=true
- https://aistudio.google.com/api-reference/models
- https://aistudio.google.com/api-reference/models/list-models.md
- https://aistudio.google.com/api-reference/models/get-model.md
- https://aistudio.google.com/api-reference/generate-content/generate-content.md
- https://aistudio.google.com/api-reference/generate-content/generate-content.md?api-version=v1
- https://aistudio.google.com/api-reference/api-versions.md
- https://aistudio.google.com/docs/structured-output.md?generate-content=true
- https://aistudio.google.com/docs/structured-output
- https://aistudio.google.com/docs/image-understanding.md?generate-content=true
- https://aistudio.google.com/docs/file-input-methods.md?generate-content=true
- https://aistudio.google.com/docs/media-resolution.md?generate-content=true
- https://aistudio.google.com/docs/thinking.md?generate-content=true
- https://aistudio.google.com/docs/models.md
- https://aistudio.google.com/docs/choosing-a-model.md
- https://aistudio.google.com/docs/latest-model.md?generate-content=true
- https://aistudio.google.com/docs/models/gemini-3.5-flash-lite.md
- https://aistudio.google.com/docs/models/gemini-4-hydrogen.md
- https://aistudio.google.com/docs/models/gemini-3.8-flash.md
- https://aistudio.google.com/docs/models/gemini-3.6-flash.md
- https://aistudio.google.com/docs/models/gemini-3.1-flash-lite.md
- https://aistudio.google.com/docs/models/gemini-decision-1.md
- https://aistudio.google.com/docs/whats-new-gemini-3.6.md?generate-content=true
- https://aistudio.google.com/docs/whats-new-gemini-4-hydrogen.md?generate-content=true
- https://aistudio.google.com/docs/deprecations.md
- https://aistudio.google.com/docs/api-errors.md?generate-content=true
- https://aistudio.google.com/docs/troubleshooting.md
- https://aistudio.google.com/docs/rate-limits.md
- https://aistudio.google.com/docs/billing.md
- https://aistudio.google.com/docs/pricing.md
- https://aistudio.google.com/docs/terms.md
- https://aistudio.google.com/docs/logs-datasets.md
- https://aistudio.google.com/docs/logs-policy.md
- https://aistudio.google.com/docs/usage-policies.md
- https://aistudio.google.com/docs/safety-settings.md?generate-content=true
- https://aistudio.google.com/docs/available-regions.md
- https://aistudio.google.com/docs/migrate-to-interactions.md.txt
- https://aistudio.google.com/llms.txt
- https://docs.cloud.google.com/docs/authentication/api-keys-use
- https://docs.cloud.google.com/docs/authentication/api-keys
- https://protobuf.dev/programming-guides/json/
- https://developer.android.com/reference/android/media/ExifInterface


---

# Reviewer corrections (take precedence)

- **Claim:** Android spec section 0, 1.1 and 9: applicationId is "cz.vymak.lampyris". The code uses `package cz.vymak.lampyris.files`, `import cz.vymak.lampyris.R`, and the test step runs `adb shell am kill cz.vymak.lampyris.debug`.
  **Correction:** The repo is already renamed. namespace and applicationId are both "cz.vymak.lampyris", the source root is app/src/main/java/cz/vymak/lampyris/, the Application class is .LampyrisApp, and the debug package is cz.vymak.lampyris.debug (applicationIdSuffix ".debug" is still there). Use `package cz.vymak.lampyris.files`, `import cz.vymak.lampyris.R` and `adb shell am kill cz.vymak.lampyris.debug`. The authority pattern stays correct: `${applicationId}.fileprovider` in the manifest and `context.packageName` in code.
  _Source:_ C:\Users\vymet\AndroidStudio\firefly-iii\app\build.gradle.kts lines 18, 22, 42; C:\Users\vymet\AndroidStudio\firefly-iii\app\src\main\AndroidManifest.xml
- **Claim:** Gemini spec section 3 model table: `gemini-3.1-flash-lite` is "deprecated 2026-05-07, shutdown ≥ 2027-05-07, replaced by 3.5-flash-lite".
  **Correction:** 2026-05-07 is its release date, not a deprecation date. models.md lists gemini-3.1-flash-lite under Stable. deprecations.md gives release May 7, 2026, earliest shutdown May 7, 2027, suggested successor gemini-3.5-flash-lite, and no deprecation date. Do not label it "deprecated" in the picker. At most show a hint pointing to 3.5 Flash-Lite as the successor.
  _Source:_ https://aistudio.google.com/docs/deprecations.md ; https://aistudio.google.com/docs/models.md
- **Claim:** Gemini spec section 4.1: "candidate_count is unsupported on Gemini 3 and later [S17][S21]".
  **Correction:** The v1beta GenerationConfig reference only says candidateCount "doesn't work for previous generation models (Gemini 1.0 family)". The advice not to send it is still fine, but the stated reason does not match the reference. temperature/topP/topK are confirmed: "no longer supported and is silently ignored on Gemini 3.6 Flash and newer models".
  _Source:_ https://aistudio.google.com/api-reference/generate-content/generate-content.md
- **Claim:** Gemini spec section 7 error table: "408 timeout, retry", attributed to [S20][S21].
  **Correction:** The api-errors table has no 408. It lists 400 INVALID_ARGUMENT, 400 FAILED_PRECONDITION, 402 RESOURCE_EXHAUSTED (Prepay), 403, 404, 409 ABORTED (mostly Live API), 429, 499, 500, 503 and 504. It does not mention RetryInfo/retryDelay. Retrying 408 does no harm, but it should not be cited as documented.
  _Source:_ https://aistudio.google.com/docs/api-errors.md?generate-content=true

## Gaps
- Verified OK against v6.7.15 source (raw.githubusercontent.com/firefly-iii/firefly-iii/v6.7.15/...): (1) AcceptHeaders.php: the Accept list includes application/octet-stream and */*. The Content-Type list is x-www-form-urlencoded/json/vnd.api+json/octet-stream, checked only for POST and PUT. $exempt = ['api.v1.data.bulk.transactions','api.v1.attachments.upload']. X-Trace-Id must match the UUID regex. (2) Attachment StoreController: store() sets no status, so Laravel returns 200. upload() returns `[]` with 422 for an empty body or a failed saveAttachmentFromApi, and `[]` with 204 on success. (3) Handler.php chooses JSON only via $request->expectsJson(). AuthenticationException + expectsJson gives 401 JSON. Unhandled exceptions give 500 with 'UndisclosedException'. There is no unauthenticated() override and no PostTooLargeException handling. bootstrap/app.php withExceptions is empty, and the api group is AcceptHeaders, auth:api, Binder, CatchBlockedUsers. (4) routes/api.php: the attachments routes are as in the spec (upload is named api.v1.attachments.upload). transaction-journals has only show, delete and links. transactions/{transactionGroup}/attachments exists. (5) StoreRequest rules are as in the spec. IsValidAttachmentModel has no Recurrence arm (default false). (6) base-image Dockerfile.web is FROM serversideup/php:8.6-fpm-nginx with no upload-size env overrides.
- Verified OK for Gemini (aistudio.google.com): all the model ids exist. gemini-2.5-flash has auto-routed to gemini-3.5-flash-lite since 2026-12-01, and 2.5-pro to 3.8-flash. models.md uses gemini-flash-latest only as an example. The top-level request field `store` exists. Logs-datasets: projects created on or after 2026-10-26 store by default, log storage is paid-tier only, retention is 55 days, and request-level store takes precedence. GenerationConfig contains both responseJsonSchema and responseFormat, and responseSchema is gone. thinkingLevel enum is MINIMAL|LOW|MEDIUM|HIGH|XHIGH, and using it with pre-Gemini-3 models is an error. modelStatus.modelStage exists. The reference examples use ?key=, while the structured-output REST examples use the x-goog-api-key header. api-key page: new keys have been auth keys since 2026-05-28, "The Gemini API rejects requests from unrestricted standard keys", dormant unrestricted keys are blocked from 2026-05-07, and no key prefix is documented. 400 API_KEY_INVALID is confirmed.
- Structured output: the guide says "set response_json_schema (or responseFormat.text.schema in REST)", and every official REST curl example uses generationConfig.responseFormat.text.schema. The spec's choice of responseJsonSchema as primary is defensible, since the field is in the reference and the SDKs send it, but it departs from the official REST samples. The exact responseFormat.text.mimeType value ("APPLICATION_JSON") and the anyOf[enum, null] category pattern were NOT verified. anyOf and $ref are not in the supported-keywords list; they appear only in examples and in the limitations section.
- Project-specific risk the specs miss: ApiClientFactory.createClient() (app/src/main/java/cz/vymak/lampyris/data/api/ApiClientFactory.kt) has a HeadersInterceptor that adds `Authorization: Bearer <Firefly PAT>`, Accept and User-Agent to EVERY request, plus NotApiResponseInterceptor/ServerClock. The Gemini client must be a brand-new OkHttpClient.Builder(). Do NOT reuse this client or call its newBuilder(), or the Firefly token is sent to Google. The existing logging interceptor redacts only Authorization, so the Gemini client must call redactHeader("x-goog-api-key") and must never log at BODY level.
- Existing Firefly client already covers several Firefly-spec gotchas: followRedirects(false), one-shot write bodies (no silent POST retry, so no duplicate attachments), Accept: application/json, and Content-Type defaulting. BridgeInterceptor overrides Content-Type from the body, so an octet-stream upload body keeps its type. readTimeout is 45 s and writeTimeout 30 s, which is enough for a JPEG of about 2 MB on the LAN. Use Retrofit @Streaming for /download.
- The ACCESS_LOCAL_NETWORK claim is VERIFIED (developer.android.com/privacy-and-security/local-network-permission): targetSdk 37 on Android 17 blocks outgoing TCP to the LAN, including via OkHttp, until the permission is declared and granted at runtime (NEARBY_DEVICES group), and failures show up as timeouts. The repo manifest lacks it. This is a pre-existing issue that affects ALL Firefly calls to 192.168.0.107, not only attachments, so it is out of scope for this feature and should go to the user/orchestrator. The Gemini (internet) calls are unaffected.
- Inconsistent image constants across the specs: Gemini spec about 2048 px at JPEG q85, Android spec MAX_EDGE=1600 at q85, Firefly spec 1600–2000 px at about q80 with a hard cap of about 10 MB. The Android importPickedFile maxBytes is left unspecified. Pick one downscale constant and one client size cap. Decide whether the receipt attachment is the original camera photo or the downscaled JPEG. On Gemini 3/4 an image costs at most 1120 tokens at HIGH regardless of pixel size, so 1600 versus 2048 px does not change cost.
- Attachment picker: OpenDocument with */* lets the user pick types Firefly rejects (e.g. application/zip). The server then answers 422 `[]`, which cannot be told apart from other failures. Restrict EXTRA_MIME_TYPES to Firefly allowedMimes families (image/jpeg, png, webp, gif, application/pdf, text/plain, office types) and pre-check on the client.
- User requirement vs spec: the user wants the key "nebude pak již viditelný, je možné ho pouze změnit". The Gemini spec shows it masked as ••••1234 (last 4 characters). Consider showing no characters ("Klíč uložen" + "Změnit klíč"), or confirm with the user. Reuse the existing Keystore-based encryption already used for the Firefly token instead of a new crypto helper.
- Not verified by me (left as in specs): free-tier availability and prices per model, gemini-4-hydrogen defaulting to high thinking and rejecting minimal, gemini-4-argon routing date, 20 MB vs 100 MB inline limit conflict, Laravel 13.45 version, serversideup 100M defaults on the user's TrueNAS image, the 302-to-/login behaviour for a non-JSON Accept header (the app always sends JSON Accept, so it is moot), ImageDecoder EXIF handling, the activity 1.13.0 TakePicture grant flags, and the FileProvider(int) constructor version. No live server or API calls were made and no credentials were used.
