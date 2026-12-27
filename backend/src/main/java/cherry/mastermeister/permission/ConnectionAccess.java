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

import cherry.mastermeister.connection.schema.ConstraintMeta;
import java.util.List;
import java.util.Optional;

/** 1つの接続について、利用者に見えるテーブルのすべて。 */
public record ConnectionAccess(long connectionId, List<TableAccess> tables) {

    public Optional<TableAccess> table(String schema, String name) {
        return tables.stream()
                .filter(access -> access.table().schema().equals(schema)
                        && access.table().name().equals(name))
                .findFirst();
    }

    /** 見せてよい外部キー。自分の列か、参照先のテーブルか列を見られないものは除く（CON-024）。 */
    public List<ConstraintMeta> visibleForeignKeys(TableAccess access) {
        return access.table().constraints().stream()
                .filter(constraint -> constraint.kind() == ConstraintMeta.Kind.FOREIGN_KEY)
                .filter(constraint -> readable(access, constraint.columns()))
                .filter(constraint -> table(constraint.refSchema(), constraint.refTable())
                        .filter(target -> readable(target, constraint.refColumns()))
                        .isPresent())
                .toList();
    }

    private static boolean readable(TableAccess access, List<String> columns) {
        return columns.stream()
                .allMatch(name ->
                        access.table().column(name).filter(access::canRead).isPresent());
    }

    public List<String> schemas() {
        return tables.stream().map(access -> access.table().schema()).distinct().toList();
    }
}
