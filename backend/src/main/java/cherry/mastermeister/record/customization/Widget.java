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
package cherry.mastermeister.record.customization;

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import java.util.List;

/** 入力部品（REC-050）。 */
public enum Widget {
    TEXT,
    TEXTAREA,
    NUMBER,
    SELECT,
    RADIO,
    CHECKBOX,
    DATE,
    TIME,
    DATETIME;

    /** これより長い文字の列は、初めから複数行で入力させる */
    private static final int LONG_TEXT = 500;

    /** その型で使える部品。先頭が、何も決めなかったときのもの */
    public static List<Widget> of(ValueType type) {
        return switch (type) {
            case STRING -> List.of(TEXT, TEXTAREA, SELECT, RADIO);
            case INTEGER, DECIMAL -> List.of(NUMBER, TEXT, SELECT, RADIO);
            case BOOLEAN -> List.of(CHECKBOX, SELECT, RADIO);
            case DATE -> List.of(DATE, TEXT);
            case TIME -> List.of(TIME, TEXT);
            case DATETIME, DATETIME_TZ -> List.of(DATETIME, TEXT);
            case UUID -> List.of(TEXT, SELECT, RADIO);
            case BINARY, OTHER -> List.of(TEXT);
        };
    }

    public static Widget defaultOf(ColumnMeta column) {
        boolean longText = column.valueType() == ValueType.STRING
                && (column.maxLength() == null || column.maxLength() > LONG_TEXT);
        return longText ? TEXTAREA : of(column.valueType()).getFirst();
    }

    boolean needsOptions() {
        return this == SELECT || this == RADIO;
    }
}
