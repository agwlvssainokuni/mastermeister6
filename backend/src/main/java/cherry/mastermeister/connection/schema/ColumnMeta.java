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

/**
 * 取り込んだ列（CON-021）。
 *
 * @param maxLength 文字の列の最大の文字数。無制限なら null
 * @param scale 小数の桁数。日時の列では秒の小数の桁数
 * @param primaryKeyOrdinal 主キーの中の順番（1 から）。主キーでなければ null
 */
public record ColumnMeta(
        String name,
        String typeName,
        ValueType valueType,
        Integer maxLength,
        Integer precision,
        Integer scale,
        boolean nullable,
        String defaultValue,
        boolean autoNumber,
        boolean computed,
        Integer primaryKeyOrdinal,
        String remarks) {

    public boolean primaryKey() {
        return primaryKeyOrdinal != null;
    }
}
