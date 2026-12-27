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

import cherry.mastermeister.connection.dialect.Dialect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** 組み立てている SQL と、バインドする値。 */
final class Sql {

    private final StringBuilder text = new StringBuilder();
    private final List<Object> values = new ArrayList<>();

    Sql append(String part) {
        text.append(part);
        return this;
    }

    /** 値を1つバインドする。NULL は {@code NULL} と書く。 */
    Sql value(Object value) {
        if (value == null) {
            return append("NULL");
        }
        values.add(value);
        return append("?");
    }

    Sql append(Sql other) {
        text.append(other.text);
        values.addAll(other.values);
        return this;
    }

    boolean isEmpty() {
        return text.isEmpty();
    }

    String text() {
        return text.toString();
    }

    /** 文を用意し、値をバインドする。 */
    PreparedStatement prepare(Connection connection, Dialect dialect, Duration timeout) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(text());
        try {
            statement.setQueryTimeout((int) timeout.toSeconds());
            bind(dialect, statement);
            return statement;
        } catch (SQLException | RuntimeException e) {
            statement.close();
            throw e;
        }
    }

    /** @return 次にバインドする番号 */
    int bind(Dialect dialect, PreparedStatement statement) throws SQLException {
        for (int i = 0; i < values.size(); i++) {
            dialect.bind(statement, i + 1, values.get(i));
        }
        return values.size() + 1;
    }
}
