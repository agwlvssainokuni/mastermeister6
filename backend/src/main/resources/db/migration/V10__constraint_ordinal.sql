-- Copyright 2026 agwlvssainokuni
--
-- Licensed under the Apache License, Version 2.0 (the "License");
-- you may not use this file except in compliance with the License.
-- You may obtain a copy of the License at
--
--     http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing, software
-- distributed under the License is distributed on an "AS IS" BASIS,
-- WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
-- See the License for the specific language governing permissions and
-- limitations under the License.

-- 制約の、テーブルの中での順番（1 から）。それまでは、番号（id）の順だった
ALTER TABLE meta_constraints ADD COLUMN ordinal INT DEFAULT 1 NOT NULL;
UPDATE meta_constraints SET ordinal = (
    SELECT COUNT(*) FROM meta_constraints other
    WHERE other.table_id = meta_constraints.table_id AND other.id <= meta_constraints.id
);
