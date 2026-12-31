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
| 400 | the request is wrong | `NO_TASKS`, `TASK_DESCRIPTION_EMPTY`, `SERVICE_DESCRIPTION_EMPTY`, `INVALID_BUNDLE_SERIAL`, `INVALID_SERVICE_SERIAL`, `NO_USERS`, `INVALID_ID`, `USER_NAME_HAS_AT`, `REQUIRED_FIELDS`, `ROLE_NOT_FOUND`, `INVALID_EXPECTED_PERIOD`, `INVALID_DOCUMENT`, `ADDRESS_EMPTY`, `NOTE_TOO_LONG`, `WRONG_PASSWORD`, `PHOTO_EMPTY`, `PHOTO_TOO_LARGE`, `PHOTO_TYPE_UNSUPPORTED`, `VALIDATION_FAILED`, `MALFORMED_BODY`, `BAD_PARAMETER` |
| 401 | not logged in | `BAD_CREDENTIALS`, `INVALID_REFRESH_TOKEN`, `UNAUTHORIZED` |
| 403 | logged in, not allowed | `NOT_ASSIGNED`, `TASK_NOT_ASSIGNED`, `SHIFT_NOT_OWNED`, `NO_AUTHORITY`, `ROLE_NOT_ALLOWED`, `FORBIDDEN` |
| 404 | does not exist (or the caller may not see it) | `SERVICE_NOT_FOUND`, `BUNDLE_NOT_FOUND`, `SHIFT_NOT_FOUND`, `TASK_NOT_FOUND`, `USER_NOT_FOUND`, `REQUEST_NOT_FOUND`, `CLIENT_NOT_FOUND`, `ADDRESS_NOT_FOUND`, `PHOTO_NOT_FOUND` |
| 405 | wrong HTTP method | `METHOD_NOT_ALLOWED` |
| 409 | the current state doesn't allow it | `SHIFT_ALREADY_OPEN`, `SERVICE_CLOSED`, `SERVICE_NOT_CLOSED`, `BUNDLE_CLOSED`, `BUNDLE_NOT_CLOSED`, `BUNDLE_HAS_OPEN_SERVICES`, `BUNDLE_IN_USE`, `BUNDLE_SERIAL_TAKEN`, `SERVICE_SERIAL_TAKEN`, `SERIAL_LIMIT_REACHED`, `SHIFT_CLOSED`, `ALREADY_REVIEWED`, `NO_OPEN_SHIFT`, `OPEN_SHIFT_ON_OTHER_SERVICE`, `PHOTO_LIMIT_REACHED`, `USER_INACTIVE`, `USER_HAS_OPEN_SHIFT`, `USER_NAME_TAKEN`, `EMAIL_TAKEN`, `DOCUMENT_TAKEN`, `CLIENT_IN_USE`, `ADDRESS_IN_USE`, `CONFLICT` |
| 502 / 503 | photo storage failed / is not configured | `PHOTO_STORE_FAILED`, `PHOTO_STORAGE_UNAVAILABLE` |

`GET /api/shift/self/open` answers 404 with no body when there is no open shift: that is a normal answer, not an error.

## Clients

Clients are records without a login, managed by SUPERVISOR+. Each has a name, optional phone, e-mail and CPF/CNPJ
(validated, unique, stored without punctuation) and any number of addresses.

| Endpoint | Body |
| --- | --- |
| `POST /api/client/create` | `{ "client": { name, phone, email, document }, "address": { ... } }`, address optional |
| `POST /api/client/update/{id}` | `{ name, phone, email, document }`, replaces all four |
| `DELETE /api/client/{id}` | refused with `CLIENT_IN_USE` while it has service bundles |
| `POST /api/client/{id}/address/create` | `{ street, number, complement, neighborhood, city }` |
| `POST /api/client/{id}/address/update/{addressId}` | same |
| `DELETE /api/client/{id}/address/{addressId}` | refused with `ADDRESS_IN_USE` while a service bundle uses it |

## Service bundles, services and serial numbers

A service bundle groups the services done for one client at one place. It holds the client, the optional address and
a serial number typed by the user. A service's number can be typed too; tasks get theirs automatically:

| | Serial number | Unique in |
| --- | --- | --- |
| Service bundle | typed, 1 to 99999 | the whole database |
| Service | 1 to 999, typed or the next one | its bundle |
| Task | 1 to 999, in order of creation | its service |

The API answers plain numbers; padding (`12345-001-001`) is up to the clients. The number of a deleted task is not given
again; a deleted service's isn't suggested again, but can be typed. `nextServiceSerial` (bundle) and `nextTaskSerial` (service) preview the next one, null after
999: the number in the creation's answer is the one that counts.

| Endpoint (SUPERVISOR+) | Body |
| --- | --- |
| `POST /api/service-bundle/create` | `{ serialNumber, client }` |
| `POST /api/service-bundle/update/{id}` | same; a missing field keeps its value |
| `POST /api/service-bundle/close/{id}` | refused with `BUNDLE_HAS_OPEN_SERVICES` while a service is open |
| `POST /api/service-bundle/reopen/{id}` | |
| `DELETE /api/service-bundle/{id}` | refused with `BUNDLE_IN_USE` while it has services |
| `POST /api/service/open` | `{ bundleId, serialNumber, description }`; without `serialNumber` it gets the next one; a service never changes bundle |
| `POST /api/service/update/{id}` | `{ serialNumber, description }`; without `serialNumber` it keeps its own |

`client` is saved in the same transaction:

- `id` for a registered client, or `create` to register one;
- `addressId` for one of its addresses, or `createAddress` to register one. With neither, the bundle has no address.

A repeated service number is refused with `SERVICE_SERIAL_TAKEN`. To check one beforehand:
`GET /api/service?all=true&bundleId=1&serialNumber=7`.

A closed bundle takes no new service and doesn't let one be reopened (`BUNDLE_CLOSED`).

### Upgrading a database from before the bundles

Existing services, tasks, shifts and photo records are **deleted**; clients and users stay. With the API stopped:

```bash
scripts/backup.sh
docker compose -f docker-compose.prod.yaml exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < scripts/reset-services.sql
```

Then start the new API, which creates the new columns. The photo files stay in the bucket, under `shifts/`; to delete
them, with rclone configured for it: `rclone delete r2:<bucket>/shifts`.

## Tasks

Each task has a description, an expected start and end (both required, the end after the start) and any number of
assigned users. Assigning someone to a task also assigns them to its service.

| Endpoint | Who | Body |
| --- | --- | --- |
| `POST /api/task/create` | SUPERVISOR+ | `{ serviceId, description, expectedStart, expectedEnd, userIds }`, one task per request, at least one user |
| `POST /api/task/update/{id}` | SUPERVISOR+ | same without `serviceId`; a missing field keeps its value, `userIds: []` clears the users |
| `DELETE /api/task/{id}` | SUPERVISOR+ | |
| `POST /api/task/self/{id}/done`, `/undone` | users assigned to the task | |
| `POST /api/task/self/done` | users assigned to all of the tasks | `{ taskIds }` |

`expectedStart` and `expectedEnd` are local date-times (`2030-01-15T08:00`). Tasks created before these fields have
neither, nor users, until they are edited.

Marking a task done needs an open shift on its service and the service not closed; a completion request under analysis
doesn't get in the way. Marking a done task again keeps the first completion. Unassigning a user from a service also
takes them off its pending tasks.

## User names

Login accepts the user name or the e-mail, both in any case. Two users can't have names that differ only by case.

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
| `GET /api/service-bundle` | SUPERVISOR+ | `q` (client or serial number), `serialNumber`, `closed` |
| `GET /api/service` | SUPERVISOR+ | `q` (client, description, or a code like `12345` or `12345-001`), `bundleId`, `bundleSerial`, `serialNumber`, `closed`, `startDate`, `endDate`, `all` |
| `GET /api/service/self` | any user, only services assigned to them | the same, without `all` |
| `GET /api/shift` | SUPERVISOR+ | `userId`, `userName` and `clientName` (part of the name), `serviceId`, `bundleId`, `bundleSerial`, `closed`, `start`, `startTime`, `end`, `endTime`, `all` |
| `GET /api/shift/self` | any user, only their own shifts | the same, without `all` |
| `GET /api/task` | SUPERVISOR+ | `serviceId`, `userId` (assigned to the task), at least one of them; `done`, `serviceClosed` |
| `GET /api/task/self` | any user | the same; with `serviceId`, every task of that service (must be assigned to it), without it only the caller's tasks |
| `GET /api/user` | SUPERVISOR+ | `name`, `serviceId` (users assigned to it) |
| `GET /api/client` | SUPERVISOR+ | `q` (name, or start of the CPF/CNPJ) |
| `GET /api/service/completion` | SUPERVISOR+ | `status`, `serviceId` |

`GET /api/service` and `GET /api/shift` cover only the last month (by opening date) when no dates are sent;
`all=true` lifts that. For shifts, a missing `end` means today and a missing `start` means one month before `end`.
The `/self` lists have no default window.

`start` and `end` compare the date the shift opened. `startTime` and `endTime` (`HH:mm`, seconds optional) narrow the
first and the last day, both ends included; without the matching date they are ignored.

`GET /api/shift/total` takes the same filters as `GET /api/shift` and answers the sum of the minutes of those shifts.

Services are listed newest first. `GET /api/task/self` is ordered by expected start: first from 24 hours ago onwards,
nearest first; then the older ones, most recent first; then those without a date. "Now" is read in `hgest.timezone`
(`HGEST_TIMEZONE`, default `America/Sao_Paulo`).

To add a filter, add a field to the `*Filter` record and a condition to the matching class in `repository/spec`.
