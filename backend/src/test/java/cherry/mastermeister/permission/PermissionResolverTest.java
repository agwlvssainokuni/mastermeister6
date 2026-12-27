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
package cherry.mastermeister.permission;

import static cherry.mastermeister.permission.PrimaryLevel.NONE;
import static cherry.mastermeister.permission.PrimaryLevel.READ;
import static cherry.mastermeister.permission.PrimaryLevel.UPDATE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** 実効権限の決め方（PRM-011）。 */
class PermissionResolverTest {

    private static final Scope SCHEMA = Scope.schema("s");
    private static final Scope TABLE = Scope.table("s", "t");
    private static final Scope COLUMN = new Scope("s", "t", "salary");

    private static Setting primary(PrimaryLevel level) {
        return new Setting(level, null, null);
    }

    private static PrimaryLevel resolve(Map<Scope, Setting> own, List<Map<Scope, Setting>> groups) {
        Map<Long, Map<Scope, Setting>> byId = new HashMap<>();
        for (int i = 0; i < groups.size(); i++) {
            byId.put((long) i, groups.get(i));
        }
        return PermissionResolver.primary(COLUMN, own, byId).value();
    }

    @Example
    void 仕様の例のとおりになる() {
        assertThat(resolve(Map.of(SCHEMA, primary(READ)), List.of())).isEqualTo(READ);
        assertThat(resolve(Map.of(SCHEMA, primary(READ), COLUMN, primary(NONE)), List.of()))
                .isEqualTo(NONE);
        assertThat(resolve(Map.of(TABLE, primary(NONE)), List.of(Map.of(COLUMN, primary(UPDATE)))))
                .isEqualTo(NONE);
        assertThat(resolve(Map.of(), List.of(Map.of(SCHEMA, primary(READ)), Map.of(COLUMN, primary(UPDATE)))))
                .isEqualTo(UPDATE);
        assertThat(resolve(Map.of(), List.of(Map.of(COLUMN, primary(NONE)), Map.of(SCHEMA, primary(READ)))))
                .isEqualTo(READ);
        assertThat(resolve(Map.of(), List.of())).isEqualTo(NONE);
    }

    @Example
    void 元になった設定の場所が分かる() {
        var resolved = PermissionResolver.primary(
                COLUMN, Map.of(), Map.of(7L, Map.of(TABLE, primary(READ)), 8L, Map.of(SCHEMA, primary(NONE))));

        assertThat(resolved.scope()).isEqualTo(TABLE);
        assertThat(resolved.groupId()).isEqualTo(7L);
    }

    @Provide
    Arbitrary<Map<Scope, Setting>> settings() {
        Arbitrary<Setting> setting = Combinators.combine(
                        Arbitraries.of(PrimaryLevel.class).injectNull(0.3),
                        Arbitraries.of(true, false).injectNull(0.3),
                        Arbitraries.of(true, false).injectNull(0.3))
                .as(Setting::new);
        return Arbitraries.maps(Arbitraries.of(SCHEMA, TABLE, COLUMN), setting).ofMaxSize(3);
    }

    @Property
    void 本人の設定があれば_グループに左右されない(
            @ForAll("settings") Map<Scope, Setting> own,
            @ForAll("settings") Map<Scope, Setting> a,
            @ForAll("settings") Map<Scope, Setting> b) {
        boolean decided = own.values().stream().anyMatch(setting -> setting.primary() != null);
        if (decided) {
            assertThat(resolve(own, List.of(a, b))).isEqualTo(resolve(own, List.of()));
        }
    }

    @Property
    void グループに入っても_権限は弱くならない(
            @ForAll("settings") Map<Scope, Setting> own,
            @ForAll("settings") Map<Scope, Setting> a,
            @ForAll("settings") Map<Scope, Setting> b) {
        assertThat(resolve(own, List.of(a, b))).isGreaterThanOrEqualTo(resolve(own, List.of(a)));
        Map<Long, Map<Scope, Setting>> one = Map.of(1L, a);
        Map<Long, Map<Scope, Setting>> two = Map.of(1L, a, 2L, b);
        if (PermissionResolver.create(TABLE, own, one).value()) {
            assertThat(PermissionResolver.create(TABLE, own, two).value()).isTrue();
        }
    }

    @Property
    void 未設定だけの設定は_無いのと同じ(@ForAll("settings") Map<Scope, Setting> own) {
        Map<Scope, Setting> withoutUnset = new HashMap<>(own);
        withoutUnset.values().removeIf(Setting::isUnset);
        assertThat(resolve(withoutUnset, List.of())).isEqualTo(resolve(own, List.of()));
    }
}
