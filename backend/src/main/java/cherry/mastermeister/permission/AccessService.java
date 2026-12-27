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

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.TargetConnectionRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 利用者が使える接続とテーブル（CON-010・PRM-012）。業務の API は、必ずここを通す。 */
@Service
public class AccessService {

    /** 使える接続と、その中で見えるテーブル */
    public record Access(TargetConnection connection, ConnectionAccess tables) {

        /** 見えるテーブル。無い場合と見えない場合を区別しない。 */
        public TableAccess require(String schema, String table) {
            return tables.table(schema, table).orElseThrow(ApiException::notFound);
        }
    }

    private final TargetConnectionRepository connections;
    private final AccessCalculator calculator;

    AccessService(TargetConnectionRepository connections, AccessCalculator calculator) {
        this.connections = connections;
        this.calculator = calculator;
    }

    @Transactional(readOnly = true)
    public List<TargetConnection> connections(long userId) {
        return connections.findByActiveTrueAndImportedAtIsNotNullOrderByNameAsc().stream()
                .filter(connection -> !calculator
                        .calculate(userId, connection.getId())
                        .tables()
                        .isEmpty())
                .toList();
    }

    /** 無い・無効・取り込んでいない・見えるテーブルが無い接続は、どれも同じ 404 にする（COM-010）。 */
    @Transactional(readOnly = true)
    public Access require(long userId, long connectionId) {
        TargetConnection connection = connections
                .findById(connectionId)
                .filter(c -> c.isActive() && c.getImportedAt() != null)
                .orElseThrow(ApiException::notFound);
        ConnectionAccess tables = calculator.calculate(userId, connectionId);
        if (tables.tables().isEmpty()) {
            throw ApiException.notFound();
        }
        return new Access(connection, tables);
    }
}
