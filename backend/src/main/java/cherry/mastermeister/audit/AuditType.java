/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cherry.mastermeister.audit;

/** 監査の種類（COM-032）。 */
public enum AuditType {
    LOGIN,
    LOGOUT,
    ACCOUNT_LOCKED,
    TOKEN_REUSED,
    ACCESS_DENIED,

    INVITATION_ISSUED,
    INVITATION_RESENT,
    INVITATION_CANCELLED,
    REGISTRATION_COMPLETED,
    USER_UPDATED,
    ADMIN_GRANTED,
    ADMIN_REVOKED,
    USER_SUSPENDED,
    USER_RESUMED,
    LOGIN_FAILURES_RESET,
    PASSWORD_CHANGED,
    PASSWORD_RESET,

    CONNECTION_CREATED,
    CONNECTION_UPDATED,
    CONNECTION_ACTIVATED,
    CONNECTION_DEACTIVATED,
    CONNECTION_TESTED,
    CREDENTIALS_REENCRYPTED,
    SCHEMA_IMPORTED,

    GROUP_CREATED,
    GROUP_RENAMED,
    GROUP_DELETED,
    GROUP_MEMBER_ADDED,
    GROUP_MEMBER_REMOVED,
    PERMISSION_CHANGED,
    PERMISSIONS_EXPORTED,
    PERMISSIONS_IMPORTED,

    RECORDS_APPLIED,
    RECORDS_EXPORTED,
    BULK_DATA_READ,
    CUSTOMIZATION_EXPORTED,
    CUSTOMIZATION_IMPORTED,

    QUERY_EXECUTED,
    QUERY_SAVED,
    QUERY_RETIRED,
    QUERY_RESTORED,

    APPEARANCE_CHANGED
}
