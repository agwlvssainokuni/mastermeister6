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
package cherry.mastermeister.connection;

import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.dialect.H2Dialect;
import cherry.mastermeister.connection.dialect.MariaDbDialect;
import cherry.mastermeister.connection.dialect.MySqlDialect;
import cherry.mastermeister.connection.dialect.PostgreSqlDialect;

/** 対象DB の種類。 */
public enum DbType {
    MYSQL(new MySqlDialect()),
    MARIADB(new MariaDbDialect()),
    POSTGRESQL(new PostgreSqlDialect()),
    H2(new H2Dialect());

    private final Dialect dialect;

    DbType(Dialect dialect) {
        this.dialect = dialect;
    }

    public Dialect dialect() {
        return dialect;
    }
}
