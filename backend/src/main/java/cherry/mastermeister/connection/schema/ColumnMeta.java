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
package cherry.mastermeister.connection.schema;

import cherry.mastermeister.connection.ValueType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

/**
 * 取り込んだ列（CON-021）。
 *
 * @param maxLength 文字の列の最大の文字数。無制限なら null
 * @param scale 小数の桁数。日時の列では秒の小数の桁数
 * @param primaryKeyOrdinal 主キーの中の順番（1 から）。主キーでなければ null
 */
@Embeddable
public record ColumnMeta(
        @Column(name = "column_name", nullable = false) String name,
        @Column(name = "type_name", nullable = false) String typeName,

        @Enumerated(EnumType.STRING) @Column(name = "value_type", nullable = false, length = 20)
        ValueType valueType,

        @Column(name = "max_length") Integer maxLength,
        @Column(name = "numeric_precision") Integer precision,
        @Column(name = "numeric_scale") Integer scale,
        @Column(name = "nullable", nullable = false) boolean nullable,
        @Column(name = "default_value", length = 4_000) String defaultValue,
        @Column(name = "auto_number", nullable = false) boolean autoNumber,
        @Column(name = "computed", nullable = false) boolean computed,
        @Column(name = "primary_key_ordinal") Integer primaryKeyOrdinal,
        @Column(name = "remarks", length = 4_000) String remarks) {

    public boolean primaryKey() {
        return primaryKeyOrdinal != null;
    }
}
