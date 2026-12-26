# hgest API

Spring Boot REST API (Java 21) with PostgreSQL.

## Local development

```bash
cp .env.example .env            # fill in the values
docker compose up -d --build    # API on http://localhost:8080, DB on localhost:3030
```

## Errors

Every error answer has the same JSON body:

```json
{ "code": "SERVICE_NOT_FOUND", "message": "no such service" }
```

Clients should branch on `code`; `message` is English text for logs and may carry
details (for example which ids were not found). The status follows the kind of error:

| Status | Meaning | Codes |
| --- | --- | --- |
| 400 | the request is wrong | `NO_TASKS`, `TASK_DESCRIPTION_EMPTY`, `NO_USERS`, `INVALID_ID`, `USER_NAME_HAS_AT`, `REQUIRED_FIELDS`, `ROLE_NOT_FOUND`, `INVALID_EXPECTED_PERIOD`, `INVALID_DOCUMENT`, `ADDRESS_EMPTY`, `NOTE_TOO_LONG`, `WRONG_PASSWORD`, `PHOTO_EMPTY`, `PHOTO_TOO_LARGE`, `PHOTO_TYPE_UNSUPPORTED`, `VALIDATION_FAILED`, `MALFORMED_BODY`, `BAD_PARAMETER` |
| 401 | not logged in | `BAD_CREDENTIALS`, `INVALID_REFRESH_TOKEN`, `UNAUTHORIZED` |
| 403 | logged in, not allowed | `NOT_ASSIGNED`, `SHIFT_NOT_OWNED`, `NO_AUTHORITY`, `ROLE_NOT_ALLOWED`, `FORBIDDEN` |
| 404 | does not exist (or the caller may not see it) | `SERVICE_NOT_FOUND`, `SHIFT_NOT_FOUND`, `TASK_NOT_FOUND`, `USER_NOT_FOUND`, `REQUEST_NOT_FOUND`, `CLIENT_NOT_FOUND`, `ADDRESS_NOT_FOUND`, `PHOTO_NOT_FOUND` |
| 405 | wrong HTTP method | `METHOD_NOT_ALLOWED` |
| 409 | the current state doesn't allow it | `SHIFT_ALREADY_OPEN`, `SERVICE_CLOSED`, `SERVICE_NOT_CLOSED`, `SHIFT_CLOSED`, `ALREADY_REVIEWED`, `NO_OPEN_SHIFT`, `OPEN_SHIFT_ON_OTHER_SERVICE`, `PHOTO_LIMIT_REACHED`, `USER_INACTIVE`, `USER_HAS_OPEN_SHIFT`, `USER_NAME_TAKEN`, `EMAIL_TAKEN`, `DOCUMENT_TAKEN`, `CLIENT_IN_USE`, `ADDRESS_IN_USE`, `CONFLICT` |
| 502 / 503 | photo storage failed / is not configured | `PHOTO_STORE_FAILED`, `PHOTO_STORAGE_UNAVAILABLE` |

`GET /api/shift/self/open` answers 404 with no body when there is no open shift: that is a normal answer, not an error.

## Clients

Clients are records without a login, managed by SUPERVISOR+. Each has a name, optional phone, e-mail and CPF/CNPJ
(validated, unique, stored without punctuation) and any number of addresses.

| Endpoint | Body |
| --- | --- |
| `POST /api/client/create` | `{ "client": { name, phone, email, document }, "address": { ... } }`, address optional |
| `POST /api/client/update/{id}` | `{ name, phone, email, document }`, replaces all four |
| `DELETE /api/client/{id}` | refused with `CLIENT_IN_USE` while it has services |
| `POST /api/client/{id}/address/create` | `{ street, number, complement, neighborhood, city }` |
| `POST /api/client/{id}/address/update/{addressId}` | same |
| `DELETE /api/client/{id}/address/{addressId}` | refused with `ADDRESS_IN_USE` while a service uses it |

`POST /api/service/open` and `/api/service/update/{id}` take an optional `client` object, saved in the same transaction:

- `id` for a registered client, or `create` to register one;
- `addressId` for one of its addresses, or `createAddress` to register one. With neither, the service has no address.

On update, leaving `client` out keeps the current client and address. Services created before the registry keep
answering their old `clientName` and `address` text, with `clientId` null, until a client is linked.

## Expected period of a service

`POST /api/service/open` and `/api/service/update/{id}` take `expectedStartDate`, `expectedStartTime`,
`expectedEndDate` and `expectedEndTime`, all optional and returned with every service. A time needs its date, an end
needs a start date, and the end must come after the start; otherwise the answer is `INVALID_EXPECTED_PERIOD`.
On update, a missing or null field keeps its current value, unless `replaceExpectedPeriod: true` is sent: then the four
fields are saved exactly as sent, and a missing one is cleared. The `expectedStart` and `expectedEnd` list filters are a
range over the expected start date only.

## Scheduled shifts

A schedule books one user on one service from a start to an end, each with date and time. It is only a plan: real shifts
are still opened and closed as before. Rules, all checked by the API:

- The end comes after the start (`INVALID_SCHEDULE_PERIOD`).
- Two schedules of the same user never overlap, whatever their services (`SCHEDULE_OVERLAP`). One may start at the
  minute another ends.
- The user is active and assigned to the service (`USER_INACTIVE`, `NOT_ASSIGNED`), and the service is open
  (`SERVICE_CLOSED`).

| Endpoint | Who | |
| --- | --- | --- |
| `GET /api/schedule` | SUPERVISOR+ | see the filters below; earliest start first |
| `GET /api/schedule/{id}` | SUPERVISOR+ | |
| `POST /api/schedule/create` | SUPERVISOR+ | `serviceId`, `userId`, `startDate`, `startTime`, `endDate`, `endTime` |
| `POST /api/schedule/update/{id}` | SUPERVISOR+ | the four date and time fields, all required |
| `DELETE /api/schedule/{id}` | SUPERVISOR+ | |
| `GET /api/schedule/self` | any user | their own schedules, earliest start first |

`/self` answers schedules that are in progress, still to come, or ended at most 24 hours ago, and only on open services
the user is still assigned to. "Now" is read in `hgest.timezone` (`HGEST_TIMEZONE`, default `America/Sao_Paulo`).

Unassigning a user from a service deletes their schedules there that haven't ended yet. Deleting a service deletes all
of its schedules.

## Shift photos

A shift holds up to 16 photos (JPEG, PNG, WebP or HEIC, 10 MB each). Shifts are answered with `photoCount`.

| Endpoint | Who | |
| --- | --- | --- |
| `POST /api/shift/self/{id}/photo` | the shift's owner | multipart `file`, one photo per request; `PHOTO_LIMIT_REACHED` past 16 |
| `GET /api/shift/{id}/photo` | SUPERVISOR+ | array of `{ id, url, expiresAt }`, oldest first, empty when there are none |
| `DELETE /api/shift/{id}/photo/{photoId}` | SUPERVISOR+ | |

On startup, photos saved in the old `shift.image_source` column are moved to `shift_photo`.

## Closing shifts and completion requests

A worker can always close their own open shift, whatever the state of the service. `requestServiceDone: true` on
`POST /api/shift/self/close/{id}` creates a completion request only when the service is open and no request is
`UNDER_ANALYSIS`; otherwise the shift just closes. Accepted requests of a reopened service and denied requests
don't prevent a new one.

## Listing and filters

Each resource has one list endpoint. Filters are optional query parameters and are combined with AND;
`page`, `size` and `sort` work on every list except tasks, which answers a plain array.

| Endpoint | Who | Filters |
| --- | --- | --- |
| `GET /api/service` | SUPERVISOR+ | `q` (client or OS), `os`, `closed`, `startDate`, `endDate`, `expectedStart`, `expectedEnd`, `all` |
| `GET /api/service/self` | any user, only services assigned to them | the same, without `all` |
| `GET /api/shift` | SUPERVISOR+ | `userId`, `serviceId`, `closed`, `start`, `end`, `all` |
| `GET /api/shift/self` | any user, only their own shifts | `serviceId`, `closed`, `start`, `end` |
| `GET /api/schedule` | SUPERVISOR+ | `userId`, `serviceId`, `start`, `end` (schedules that touch those days) |
| `GET /api/task` | SUPERVISOR+ | `serviceId` (required), `done` |
| `GET /api/task/self` | any user assigned to the service | `serviceId` (required), `done` |
| `GET /api/user` | SUPERVISOR+ | `name`, `serviceId` (users assigned to it) |
| `GET /api/client` | SUPERVISOR+ | `q` (name, or start of the CPF/CNPJ) |
| `GET /api/service/completion` | SUPERVISOR+ | `status`, `serviceId` |

`GET /api/service` and `GET /api/shift` cover only the last month (by opening date) when no dates are sent;
`all=true` lifts that. For shifts, a missing `end` means today and a missing `start` means one month before `end`.
The `/self` lists have no default window.

To add a filter, add a field to the `*Filter` record and a condition to the matching class in `repository/spec`.
