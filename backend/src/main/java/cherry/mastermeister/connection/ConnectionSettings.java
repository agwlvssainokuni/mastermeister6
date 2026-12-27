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
package cherry.mastermeister.connection;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 画面から受け取る接続の設定（CON-001）。
 *
 * @param password 保存済みのものを使うときは null か空
 */
public record ConnectionSettings(
        String name,
        DbType type,
        String host,
        Integer port,
        String database,
        List<String> schemas,
        List<String> parameters,
        String username,
        String password) {

    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._-]+|\\[[0-9A-Fa-f:.]+\\]");
    private static final Pattern PARAMETER = Pattern.compile("([A-Za-z][A-Za-z0-9_.-]*)=([^&;?#\\s\\p{Cntrl}]*)");

    public ConnectionSettings {
        name = strip(name);
        host = strip(host);
        database = strip(database);
        username = strip(username);
        schemas = clean(schemas);
        parameters = clean(parameters);
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static List<String> clean(List<String> values) {
        return values == null
                ? List.of()
                : values.stream()
                        .map(ConnectionSettings::strip)
                        .filter(v -> !v.isEmpty())
                        .distinct()
                        .toList();
    }

    ConnectionSettings withPassword(String value) {
        return new ConnectionSettings(name, type, host, port, database, schemas, parameters, username, value);
    }

    /** 誤りがあれば、すべてをまとめて投げる。 */
    void validate(boolean passwordRequired) {
        List<FieldError> errors = new ArrayList<>();
        text(errors, "name", name, 100);
        if (type == null) {
            errors.add(new FieldError("type", FieldError.REQUIRED));
        }
        text(errors, "host", host, 255);
        if (!host.isEmpty()
                && host.chars().noneMatch(Character::isISOControl)
                && !HOST.matcher(host).matches()) {
            errors.add(new FieldError("host", FieldError.INVALID_CHARACTER));
        }
        if (port == null) {
            errors.add(new FieldError("port", FieldError.REQUIRED));
        } else if (port < 1 || port > 65535) {
            errors.add(new FieldError("port", FieldError.OUT_OF_RANGE));
        }
        text(errors, "database", database, 255);
        if (!database.isEmpty()
                && database.chars().noneMatch(Character::isISOControl)
                && type != null
                && !type.dialect().databasePattern().matcher(database).matches()) {
            errors.add(new FieldError("database", FieldError.INVALID_CHARACTER));
        }
        if (String.join("", schemas).chars().anyMatch(Character::isISOControl)) {
            errors.add(new FieldError("schemas", FieldError.INVALID_CHARACTER));
        } else if (String.join("\n", schemas).length() > 2000) {
            errors.add(new FieldError("schemas", FieldError.TOO_LONG));
        }
        if (String.join("\n", parameters).length() > 2000) {
            errors.add(new FieldError("parameters", FieldError.TOO_LONG));
        } else if (type != null && !parameters.stream().allMatch(this::isAllowed)) {
            errors.add(new FieldError("parameters", FieldError.NOT_ALLOWED));
        }
        text(errors, "username", username, 255);
        if (passwordRequired && (password == null || password.isEmpty())) {
            errors.add(new FieldError("password", FieldError.REQUIRED));
        } else if (password != null && password.length() > 1000) {
            errors.add(new FieldError("password", FieldError.TOO_LONG));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
    }

    private static void text(List<FieldError> errors, String field, String value, int max) {
        if (value.isEmpty()) {
            errors.add(new FieldError(field, FieldError.REQUIRED));
        } else if (value.length() > max) {
            errors.add(new FieldError(field, FieldError.TOO_LONG));
        } else if (value.chars().anyMatch(Character::isISOControl)) {
            errors.add(new FieldError(field, FieldError.INVALID_CHARACTER));
        }
    }

    private boolean isAllowed(String parameter) {
        var matcher = PARAMETER.matcher(parameter);
        return matcher.matches()
                && type.dialect().allowedParameters().contains(matcher.group(1).toLowerCase(Locale.ROOT));
    }

    @Override
    public String toString() {
        return "ConnectionSettings[name=" + name + ", type=" + type + "]";
    }
}
