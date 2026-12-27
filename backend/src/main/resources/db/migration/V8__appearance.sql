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

-- アプリ全体で1行だけ持つ
CREATE TABLE appearance (
    id INT PRIMARY KEY,
    brand VARCHAR(20) NOT NULL,
    font_family VARCHAR(20) NOT NULL,
    CONSTRAINT ck_appearance_one CHECK (id = 1)
);
INSERT INTO appearance (id, brand, font_family) VALUES (1, 'BLUE', 'SANS');
