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
package cherry.mastermeister.query;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.query.sql.CheckedQuery;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SQL のパラメータの型と値（QRY-006）。
 *
 * @param multiple {@code IN} に使う並びか。並びなら values、そうでなければ value を使う
 * @param value 文字の形（REC-004）の値。null なら NULL
 */
public record QueryParameter(String name, ValueType type, Boolean multiple, String value, List<String> values) {

    private static final int MAX_VALUES = 500;

    /** すべての値を合わせた長さ。履歴に残せる長さを超えさせない */
    private static final int MAX_LENGTH = 100_000;

    private static final Set<ValueType> TYPES = EnumSet.of(
            ValueType.STRING,
            ValueType.INTEGER,
            ValueType.DECIMAL,
            ValueType.BOOLEAN,
            ValueType.DATE,
            ValueType.TIME,
            ValueType.DATETIME,
            ValueType.DATETIME_TZ);

    /** @param parameters SQL に出てくる順。出てこないものは除いてある */
    record Bound(List<QueryParameter> parameters, Map<String, List<Object>> values) {}

    /** SQL の中のパラメータのすべてに、正しい値があるかを確かめて、Java の値に直す。 */
    static Bound bind(CheckedQuery query, List<QueryParameter> given) {
        List<FieldError> errors = new ArrayList<>();
        List<QueryParameter> used = new ArrayList<>();
        Map<String, List<Object>> values = new HashMap<>();
        int length = 0;
        for (CheckedQuery.Parameter wanted : query.parameters()) {
            String path = "parameters." + wanted.name();
            QueryParameter found = find(given, wanted.name());
            if (found == null) {
                errors.add(new FieldError(path, FieldError.REQUIRED));
                continue;
            }
            length += found.length();
            String reason = length > MAX_LENGTH ? FieldError.TOO_LONG : found.check();
            if (reason != null) {
                errors.add(new FieldError(path, reason));
                continue;
            }
            used.add(found);
            values.put(found.name(), found.parse());
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        return new Bound(used, values);
    }

    static QueryParameter find(List<QueryParameter> given, String name) {
        return given == null
                ? null
                : given.stream()
                        .filter(parameter -> parameter != null && name.equals(parameter.name()))
                        .findFirst()
                        .orElse(null);
    }

    static boolean isType(ValueType type) {
        return type != null && TYPES.contains(type);
    }

    boolean isMultiple() {
        return Boolean.TRUE.equals(multiple);
    }

    /** 値を持たない、名前と型だけのもの。保存クエリに残す */
    QueryParameter withoutValue() {
        return new QueryParameter(name, type, isMultiple(), null, null);
    }

    private int length() {
        if (!isMultiple()) {
            return value == null ? 0 : value.length();
        }
        return values == null
                ? 0
                : values.stream()
                        .mapToInt(text -> text == null ? 0 : text.length())
                        .sum();
    }

    private String check() {
        if (!isType(type)) {
            return FieldError.INVALID_VALUE;
        }
        if (!isMultiple()) {
            return value == null ? null : check(value);
        }
        if (values == null || values.isEmpty()) {
            return FieldError.REQUIRED;
        }
        if (values.size() > MAX_VALUES) {
            return FieldError.OUT_OF_RANGE;
        }
        return values.stream()
                .map(this::check)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private String check(String text) {
        ValueParser.Result parsed = ValueParser.parse(column(), text);
        return parsed.value() == null && parsed.isValid() ? FieldError.REQUIRED : parsed.reason();
    }

    private List<Object> parse() {
        if (!isMultiple()) {
            return Arrays.asList(ValueParser.parse(column(), value).value());
        }
        return values.stream()
                .map(text -> ValueParser.parse(column(), text).value())
                .toList();
    }

    private ColumnMeta column() {
        String typeName = type == ValueType.INTEGER ? "bigint" : type.name();
        return new ColumnMeta(name, typeName, type, null, null, null, true, null, false, false, null, null);
    }
}
