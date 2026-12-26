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
| 400 | the request is wrong | `NO_TASKS`, `TASK_DESCRIPTION_EMPTY`, `NO_USERS`, `INVALID_ID`, `USER_NAME_HAS_AT`, `REQUIRED_FIELDS`, `ROLE_NOT_FOUND`, `NOTE_TOO_LONG`, `WRONG_PASSWORD`, `PHOTO_EMPTY`, `PHOTO_TOO_LARGE`, `PHOTO_TYPE_UNSUPPORTED`, `VALIDATION_FAILED`, `MALFORMED_BODY`, `BAD_PARAMETER` |
| 401 | not logged in | `BAD_CREDENTIALS`, `INVALID_REFRESH_TOKEN`, `UNAUTHORIZED` |
| 403 | logged in, not allowed | `NOT_ASSIGNED`, `SHIFT_NOT_OWNED`, `NO_AUTHORITY`, `ROLE_NOT_ALLOWED`, `FORBIDDEN` |
| 404 | does not exist (or the caller may not see it) | `SERVICE_NOT_FOUND`, `SHIFT_NOT_FOUND`, `TASK_NOT_FOUND`, `USER_NOT_FOUND`, `REQUEST_NOT_FOUND`, `PHOTO_NOT_FOUND` |
| 405 | wrong HTTP method | `METHOD_NOT_ALLOWED` |
| 409 | the current state doesn't allow it | `SHIFT_ALREADY_OPEN`, `SERVICE_CLOSED`, `SERVICE_NOT_CLOSED`, `SHIFT_CLOSED`, `ALREADY_REVIEWED`, `NO_OPEN_SHIFT`, `OPEN_SHIFT_ON_OTHER_SERVICE`, `PHOTO_ALREADY_EXISTS`, `USER_INACTIVE`, `USER_HAS_OPEN_SHIFT`, `USER_NAME_TAKEN`, `EMAIL_TAKEN`, `CONFLICT` |
| 502 / 503 | photo storage failed / is not configured | `PHOTO_STORE_FAILED`, `PHOTO_STORAGE_UNAVAILABLE` |

`GET /api/shift/self/open` answers 404 with no body when there is no open shift: that is a normal answer, not an error.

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
| `GET /api/service` | SUPERVISOR+ | `q` (title, client or OS), `os`, `closed`, `startDate`, `endDate`, `expectedStart`, `expectedEnd`, `all` |
| `GET /api/service/self` | any user, only services assigned to them | the same, without `all` |
| `GET /api/shift` | SUPERVISOR+ | `userId`, `serviceId`, `closed`, `start`, `end`, `all` |
| `GET /api/shift/self` | any user, only their own shifts | `serviceId`, `closed`, `start`, `end` |
| `GET /api/task` | SUPERVISOR+ | `serviceId` (required), `done` |
| `GET /api/task/self` | any user assigned to the service | `serviceId` (required), `done` |
| `GET /api/user` | SUPERVISOR+ | `name`, `serviceId` (users assigned to it) |
| `GET /api/service/completion` | SUPERVISOR+ | `status`, `serviceId` |

`GET /api/service` and `GET /api/shift` cover only the last month (by opening date) when no dates are sent;
`all=true` lifts that. For shifts, a missing `end` means today and a missing `start` means one month before `end`.
The `/self` lists have no default window.

To add a filter, add a field to the `*Filter` record and a condition to the matching class in `repository/spec`.
