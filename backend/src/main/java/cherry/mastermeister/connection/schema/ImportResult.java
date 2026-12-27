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

import java.util.List;

/**
 * 取込の結果（CON-020）。名前は {@code スキーマ.テーブル} か {@code スキーマ.テーブル.列}。
 *
 * @param removedCustomizations 対象が無くなって消した、カスタマイズ定義の件数
 */
public record ImportResult(
        List<SchemaResult> schemas,
        int tables,
        int columns,
        List<String> added,
        List<String> changed,
        List<String> removed,
        int removedCustomizations) {

    /** @param error 失敗の区分。成功なら null */
    public record SchemaResult(String schema, String error) {}

    public boolean hasFailure() {
        return schemas.stream().anyMatch(schema -> schema.error() != null);
    }
}
