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
package cherry.mastermeister.customization;

import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.customization.TableCustomization.ColumnCustomization;
import cherry.mastermeister.customization.TableCustomization.Validation;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.regex.Pattern;

/** カスタマイズ定義に照らした、値の検証（REC-022）。 */
public final class Values {

    private static final long PATTERN_LIMIT_NANOS = 100_000_000;

    private Values() {}

    /**
     * @param value 型としては読めた値。NULL なら null
     * @return 合わない理由
     */
    public static Optional<String> check(ColumnMeta column, ColumnCustomization custom, Object value) {
        if (value == null || value.equals("")) {
            boolean required =
                    custom.validations().stream().anyMatch(validation -> validation.type() == Validation.Type.REQUIRED);
            if (required) {
                return Optional.of(FieldError.REQUIRED);
            }
            if (value == null) {
                return Optional.empty();
            }
        }
        if (!custom.options().isEmpty()
                && custom.options().stream().noneMatch(option -> {
                    Object choice = ValueParser.parse(column, option.value()).value();
                    return choice != null && ValueParser.same(choice, value);
                })) {
            return Optional.of(FieldError.NOT_A_CHOICE);
        }
        return custom.validations().stream()
                .flatMap(validation -> check(column, validation, value).stream())
                .findFirst();
    }

    private static Optional<String> check(ColumnMeta column, Validation validation, Object value) {
        return switch (validation.type()) {
            case REQUIRED -> Optional.empty();
            case LENGTH -> {
                String text = (String) value;
                int length = text.codePointCount(0, text.length());
                if (validation.min() != null && length < Integer.parseInt(validation.min())) {
                    yield Optional.of(FieldError.TOO_SHORT);
                }
                yield validation.max() != null && length > Integer.parseInt(validation.max())
                        ? Optional.of(FieldError.TOO_LONG)
                        : Optional.empty();
            }
            case RANGE -> {
                Object min = ValueParser.parse(column, validation.min()).value();
                Object max = ValueParser.parse(column, validation.max()).value();
                yield (min != null && compare(value, min) < 0) || (max != null && compare(value, max) > 0)
                        ? Optional.of(FieldError.OUT_OF_RANGE)
                        : Optional.empty();
            }
            case PATTERN ->
                matches(validation.pattern(), (String) value)
                        ? Optional.empty()
                        : Optional.of(FieldError.PATTERN_MISMATCH);
        };
    }

    @SuppressWarnings("unchecked")
    static int compare(Object a, Object b) {
        if (a instanceof OffsetDateTime left && b instanceof OffsetDateTime right) {
            // compareTo は、同じ時点でも、時差が違えば違うとする
            return left.toInstant().compareTo(right.toInstant());
        }
        return ((Comparable<Object>) a).compareTo(b);
    }

    private static final class TimeUp extends RuntimeException {
        private TimeUp() {
            super(null, null, false, false);
        }
    }

    /** 終わらない正規表現で止まらないよう、時間を区切る。時間切れは、合わないものとする。 */
    private static boolean matches(String pattern, String value) {
        try {
            return Pattern.compile(pattern)
                    .matcher(new Limited(value, System.nanoTime() + PATTERN_LIMIT_NANOS))
                    .matches();
        } catch (TimeUp | StackOverflowError e) {
            return false;
        }
    }

    /** 文字を読むたびに、時間切れかを見る文字列 */
    private record Limited(CharSequence text, long deadline) implements CharSequence {

        @Override
        public char charAt(int index) {
            if (System.nanoTime() - deadline > 0) {
                throw new TimeUp();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Limited(text.subSequence(start, end), deadline);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
