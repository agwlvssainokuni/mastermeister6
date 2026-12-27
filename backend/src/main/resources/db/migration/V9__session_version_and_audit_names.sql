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

-- ログインの世代（AUT-015）。すべての端末のログインを切るたびに増やし、前の世代のアクセストークンを断る
ALTER TABLE users ADD COLUMN session_version INT DEFAULT 0 NOT NULL;

-- 起きた時点の名前（COM-031）。後で名前を変えても、記録は変わらない
ALTER TABLE audit_events ADD COLUMN actor_name VARCHAR(400);
ALTER TABLE audit_events ADD COLUMN connection_name VARCHAR(100);
