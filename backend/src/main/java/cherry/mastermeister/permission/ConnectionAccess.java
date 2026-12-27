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

    public List<String> schemas() {
        return tables.stream().map(access -> access.table().schema()).distinct().toList();
    }
}
