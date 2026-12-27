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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.AppProperties;
import org.springframework.stereotype.Component;

/** 1回の応答で多くの行を返したことを、監査に残す（COM-032）。 */
@Component
class BulkReads {

    private final AuditService audit;
    private final int threshold;

    BulkReads(AuditService audit, AppProperties properties) {
        this.audit = audit;
        this.threshold = properties.audit().bulkAccessThreshold();
    }

    void check(long userId, long connectionId, String target, int rows) {
        if (rows >= threshold) {
            audit.success(AuditEntry.of(AuditType.BULK_DATA_READ, userId)
                    .connection(connectionId)
                    .target(target)
                    .with("rows", rows));
        }
    }
}
