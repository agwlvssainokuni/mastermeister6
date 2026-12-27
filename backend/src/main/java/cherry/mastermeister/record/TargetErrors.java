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

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 対象DB の読み取りの失敗を、エラー応答に直す。 */
final class TargetErrors {

    private static final Logger log = LoggerFactory.getLogger(TargetErrors.class);

    private TargetErrors() {}

    static ApiException reading(long connectionId, SQLException e) {
        String state = e.getSQLState() == null ? "" : e.getSQLState();
        ErrorCode code;
        if (e instanceof SQLTimeoutException
                || state.equals("57014")
                || e.getErrorCode() == 3024
                || e.getErrorCode() == 1969) {
            code = ErrorCode.TARGET_DB_TIMEOUT;
        } else if (state.startsWith("42")) {
            // 表や列が無い。取り込んだ後に、構造が変わっている
            code = ErrorCode.TARGET_DB_MISMATCH;
        } else {
            code = ErrorCode.TARGET_DB_UNAVAILABLE;
        }
        // 例外の文言には値が入ることがあるため、出さない
        log.warn("対象DB の読み取りに失敗しました: 接続 {} SQLState {} 番号 {}", connectionId, state, e.getErrorCode());
        return new ApiException(code);
    }
}
