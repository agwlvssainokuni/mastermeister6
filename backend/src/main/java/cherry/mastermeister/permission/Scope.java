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
package cherry.mastermeister.permission;

import cherry.mastermeister.connection.schema.SchemaCatalog;
import java.util.List;

/**
 * 権限を付ける範囲。スキーマ・テーブル・列のどれか。
 *
 * @param table スキーマなら空の文字
 * @param column スキーマかテーブルなら空の文字
 */
public record Scope(String schema, String table, String column) {

    public enum Level {
        SCHEMA,
        TABLE,
        COLUMN
    }

    public Scope {
        table = table == null ? "" : table;
        column = column == null ? "" : column;
        if (schema == null || schema.isEmpty() || (table.isEmpty() && !column.isEmpty())) {
            throw new IllegalArgumentException("範囲の形が正しくありません");
        }
    }

    public static Scope schema(String schema) {
        return new Scope(schema, "", "");
    }

    public static Scope table(String schema, String table) {
        return new Scope(schema, table, "");
    }

    public Level level() {
        return table.isEmpty() ? Level.SCHEMA : column.isEmpty() ? Level.TABLE : Level.COLUMN;
    }

    /** 自分から上の階層へ、設定を探す順 */
    List<Scope> chain() {
        return switch (level()) {
            case SCHEMA -> List.of(this);
            case TABLE -> List.of(this, schema(schema));
            case COLUMN -> List.of(this, table(schema, table), schema(schema));
        };
    }

    /** 取り込んだ構造に、この範囲があるか */
    boolean existsIn(SchemaCatalog catalog) {
        if (level() == Level.SCHEMA) {
            return catalog.schemas().contains(schema);
        }
        return catalog.table(schema, table)
                .filter(found -> column.isEmpty() || found.column(column).isPresent())
                .isPresent();
    }

    /** 例: {@code sales.orders.amount} */
    @Override
    public String toString() {
        return schema + (table.isEmpty() ? "" : "." + table) + (column.isEmpty() ? "" : "." + column);
    }
}
