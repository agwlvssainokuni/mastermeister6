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
package cherry.mastermeister.query.sql;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 解析した木の、子の要素を1つも漏らさずに取り出す。
 *
 * <p>解析器の Visitor は、要素の種類によってはたどらない項目がある。項目をすべて見ることで、知らない書き方に気づけるようにする。
 */
final class SqlTree {

    private static final String PARSER = "net.sf.jsqlparser.";
    private static final ClassValue<List<Field>> FIELDS = new ClassValue<>() {
        @Override
        protected List<Field> computeValue(Class<?> type) {
            List<Field> result = new ArrayList<>();
            for (Class<?> c = type; c != null && c.getName().startsWith(PARSER); c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers())
                            && !field.getType().isPrimitive()) {
                        field.setAccessible(true);
                        result.add(field);
                    }
                }
            }
            return List.copyOf(result);
        }
    };

    private SqlTree() {}

    static void children(Object node, Consumer<Object> consumer) {
        if (node instanceof Iterable<?> items) {
            items.forEach(item -> open(item, consumer));
        }
        for (Field field : FIELDS.get(node.getClass())) {
            try {
                open(field.get(node), consumer);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** 木の要素なら渡し、入れ物なら中身を渡す。文字や数は渡さない。 */
    private static void open(Object value, Consumer<Object> consumer) {
        if (value == null || value instanceof Enum<?>) {
            return;
        }
        Class<?> type = value.getClass();
        if (type.getName().startsWith(PARSER)) {
            // 解析器の中の、字句の情報
            if (!type.getPackageName().equals("net.sf.jsqlparser.parser")) {
                consumer.accept(value);
            }
        } else if (value instanceof Collection<?> items) {
            items.forEach(item -> open(item, consumer));
        } else if (value instanceof Map<?, ?> map) {
            map.forEach((key, item) -> {
                open(key, consumer);
                open(item, consumer);
            });
        } else if (value instanceof Map.Entry<?, ?> entry) {
            open(entry.getKey(), consumer);
            open(entry.getValue(), consumer);
        } else if (value instanceof Object[] items) {
            for (Object item : items) {
                open(item, consumer);
            }
        } else if (!(value instanceof CharSequence || value instanceof Number || value instanceof Boolean)) {
            // 知らない入れ物。中身を見落とさないよう、呼び出し元に断らせる
            consumer.accept(value);
        }
    }
}
