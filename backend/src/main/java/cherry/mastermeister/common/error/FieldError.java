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
package cherry.mastermeister.common.error;

/** 項目ごとの誤り（COM-003）。入れた値は持たない。 */
public record FieldError(String field, String reason) {

    public static final String REQUIRED = "REQUIRED";
    public static final String TOO_SHORT = "TOO_SHORT";
    public static final String TOO_LONG = "TOO_LONG";
    public static final String TOO_COMMON = "TOO_COMMON";
    public static final String INVALID_VALUE = "INVALID_VALUE";
    public static final String INVALID_CHARACTER = "INVALID_CHARACTER";
    public static final String MISMATCH = "MISMATCH";
    public static final String DUPLICATE = "DUPLICATE";
    public static final String NOT_ALLOWED = "NOT_ALLOWED";
    public static final String OUT_OF_RANGE = "OUT_OF_RANGE";
}
