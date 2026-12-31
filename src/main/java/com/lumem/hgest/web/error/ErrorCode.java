package com.lumem.hgest.web.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    SERVICE_NOT_FOUND(HttpStatus.NOT_FOUND, "no such service"),
    BUNDLE_NOT_FOUND(HttpStatus.NOT_FOUND, "no such service bundle"),
    SHIFT_NOT_FOUND(HttpStatus.NOT_FOUND, "no such shift"),
    TASK_NOT_FOUND(HttpStatus.NOT_FOUND, "no such task"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "no such user"),
    REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "no such completion request"),
    PHOTO_NOT_FOUND(HttpStatus.NOT_FOUND, "this shift has no such photo"),
    CLIENT_NOT_FOUND(HttpStatus.NOT_FOUND, "no such client"),
    ADDRESS_NOT_FOUND(HttpStatus.NOT_FOUND, "this client has no such address"),

    NOT_ASSIGNED(HttpStatus.FORBIDDEN, "this user is not assigned to this service"),
    TASK_NOT_ASSIGNED(HttpStatus.FORBIDDEN, "this user is not assigned to this task"),
    SHIFT_NOT_OWNED(HttpStatus.FORBIDDEN, "this shift belongs to another user"),
    NO_AUTHORITY(HttpStatus.FORBIDDEN, "the current user doesn't have authority over the target user"),
    ROLE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "the current user can't give this role to other users"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "not allowed"),

    SHIFT_ALREADY_OPEN(HttpStatus.CONFLICT, "this user already has an open shift"),
    SERVICE_CLOSED(HttpStatus.CONFLICT, "the service is closed"),
    SERVICE_NOT_CLOSED(HttpStatus.CONFLICT, "the service is not closed"),
    BUNDLE_CLOSED(HttpStatus.CONFLICT, "the service bundle is closed"),
    BUNDLE_NOT_CLOSED(HttpStatus.CONFLICT, "the service bundle is not closed"),
    BUNDLE_HAS_OPEN_SERVICES(HttpStatus.CONFLICT, "the service bundle has open services"),
    BUNDLE_IN_USE(HttpStatus.CONFLICT, "this service bundle has services"),
    BUNDLE_SERIAL_TAKEN(HttpStatus.CONFLICT, "a service bundle with this serial number is already in the database"),
    SERVICE_SERIAL_TAKEN(HttpStatus.CONFLICT, "this service bundle already has a service with this serial number"),
    SERIAL_LIMIT_REACHED(HttpStatus.CONFLICT, "all 999 serial numbers were used"),
    SHIFT_CLOSED(HttpStatus.CONFLICT, "the shift is already closed"),
    ALREADY_REVIEWED(HttpStatus.CONFLICT, "this request was already reviewed"),
    NO_OPEN_SHIFT(HttpStatus.CONFLICT, "no open shift"),
    OPEN_SHIFT_ON_OTHER_SERVICE(HttpStatus.CONFLICT, "the open shift of this user is on another service"),
    PHOTO_LIMIT_REACHED(HttpStatus.CONFLICT, "this shift already has 16 photos"),
    USER_INACTIVE(HttpStatus.CONFLICT, "inactive user"),
    USER_HAS_OPEN_SHIFT(HttpStatus.CONFLICT, "the user has an open shift on this service"),
    USER_NAME_TAKEN(HttpStatus.CONFLICT, "a user with this name is already in the database"),
    EMAIL_TAKEN(HttpStatus.CONFLICT, "a user with this email is already in the database"),
    DOCUMENT_TAKEN(HttpStatus.CONFLICT, "a client with this document is already in the database"),
    CLIENT_IN_USE(HttpStatus.CONFLICT, "this client has service bundles"),
    ADDRESS_IN_USE(HttpStatus.CONFLICT, "this address is used by service bundles"),
    CONFLICT(HttpStatus.CONFLICT, "the change conflicts with existing data"),

    NO_TASKS(HttpStatus.BAD_REQUEST, "no tasks provided"),
    SERVICE_DESCRIPTION_EMPTY(HttpStatus.BAD_REQUEST, "the service description cannot be empty"),
    INVALID_BUNDLE_SERIAL(HttpStatus.BAD_REQUEST, "the serial number must be between 1 and 99999"),
    INVALID_SERVICE_SERIAL(HttpStatus.BAD_REQUEST, "the serial number must be between 1 and 999"),
    TASK_DESCRIPTION_EMPTY(HttpStatus.BAD_REQUEST, "task descriptions cannot be empty"),
    NO_USERS(HttpStatus.BAD_REQUEST, "no users provided"),
    INVALID_ID(HttpStatus.BAD_REQUEST, "ids cannot be null"),
    USER_NAME_HAS_AT(HttpStatus.BAD_REQUEST, "a user name can't contain @"),
    REQUIRED_FIELDS(HttpStatus.BAD_REQUEST, "required fields are missing or are empty"),
    ROLE_NOT_FOUND(HttpStatus.BAD_REQUEST, "no such role found"),
    NOTE_TOO_LONG(HttpStatus.BAD_REQUEST, "note longer than 255 characters"),
    INVALID_EXPECTED_PERIOD(HttpStatus.BAD_REQUEST, "a task needs an expected start and an expected end after it"),
    INVALID_DOCUMENT(HttpStatus.BAD_REQUEST, "invalid CPF or CNPJ"),
    ADDRESS_EMPTY(HttpStatus.BAD_REQUEST, "the address is empty"),
    WRONG_PASSWORD(HttpStatus.BAD_REQUEST, "the current password is wrong"),
    PHOTO_EMPTY(HttpStatus.BAD_REQUEST, "empty photo"),
    PHOTO_TOO_LARGE(HttpStatus.BAD_REQUEST, "photo larger than 10 MB"),
    PHOTO_TYPE_UNSUPPORTED(HttpStatus.BAD_REQUEST, "unsupported image type (jpeg, png, webp or heic)"),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "invalid request"),
    MALFORMED_BODY(HttpStatus.BAD_REQUEST, "the request body could not be read"),
    BAD_PARAMETER(HttpStatus.BAD_REQUEST, "invalid or missing parameter"),

    BAD_CREDENTIALS(HttpStatus.UNAUTHORIZED, "wrong user or password"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "invalid refresh token"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "authentication required"),

    PHOTO_STORE_FAILED(HttpStatus.BAD_GATEWAY, "could not store the photo, try again"),
    PHOTO_STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "photo storage is not configured");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
