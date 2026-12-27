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

/** 取込が終わったことを知る（CON-020）。上の層が、無くなったテーブルと列に付いた定義を片付けるために使う。 */
public interface SchemaImportListener {

    /** @return 片付けた件数 */
    int imported(Long connectionId, SchemaCatalog catalog);
}
