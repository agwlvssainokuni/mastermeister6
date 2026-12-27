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
package cherry.mastermeister.record;

import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.AccessService.Access;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.record.customization.Customizations;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/** 利用者が使えるテーブルを、カスタマイズ定義を重ねて返す。行の API は、必ずここを通す。 */
@Component
class RecordTables {

    /** @param references 列の名前ごとの参照先（REC-030） */
    record Target(TargetConnection connection, RecordTable table, Map<String, Reference> references) {

        Dialect dialect() {
            return connection.getDbType().dialect();
        }

        String name() {
            return table.table().schema() + "." + table.table().name();
        }

        /** 引用符で囲んだ、SQL に書くテーブルの名前 */
        String sqlName() {
            return dialect().qualified(table.table().schema(), table.table().name());
        }
    }

    private final AccessService accessService;
    private final Customizations customizations;

    RecordTables(AccessService accessService, Customizations customizations) {
        this.accessService = accessService;
        this.customizations = customizations;
    }

    /** 無い場合と見えない場合を区別せず、404 にする。 */
    Target require(long userId, long connectionId, String schema, String table) {
        Access access = accessService.require(userId, connectionId);
        Customizations.Loaded custom = customizations.get(connectionId);
        Function<TableAccess, RecordTable> open = found -> new RecordTable(
                found, custom.table(found.table().schema(), found.table().name()));
        TableAccess found = access.require(schema, table);
        RecordTable opened = open.apply(found);
        return new Target(access.connection(), opened, Reference.of(found, opened, access.tables(), open));
    }
}
