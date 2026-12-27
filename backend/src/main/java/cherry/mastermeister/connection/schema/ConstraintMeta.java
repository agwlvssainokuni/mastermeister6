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

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.util.List;

/** 一意制約か外部キー。refSchema から後ろは外部キーだけが持つ。 */
@Embeddable
public record ConstraintMeta(
        @Enumerated(EnumType.STRING) @Column(name = "kind", nullable = false, length = 20)
        Kind kind,

        @Column(name = "constraint_name") String name,

        @Convert(converter = NamesConverter.class) @Column(name = "column_names", nullable = false, length = 8_000)
        List<String> columns,

        @Column(name = "ref_schema_name") String refSchema,
        @Column(name = "ref_table_name") String refTable,

        @Convert(converter = NamesConverter.class) @Column(name = "ref_column_names", length = 8_000)
        List<String> refColumns) {

    public enum Kind {
        UNIQUE,
        FOREIGN_KEY
    }
}
