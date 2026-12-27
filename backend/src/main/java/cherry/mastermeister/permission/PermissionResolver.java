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

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 実効権限の決め方（PRM-011）。DB に依らない関数だけを置く。
 *
 * <ol>
 *   <li>利用者本人の設定を、自分の階層から上へ見て、最初に見つかった値
 *   <li>無ければ、グループごとに同じ順で求めた値のうち、最も強いもの
 *   <li>それも無ければ、NONE（補助権限は不許可）
 * </ol>
 */
public final class PermissionResolver {

    /**
     * 決まった値と、その元になった設定の場所。
     *
     * @param scope 設定があった範囲。どこにも無ければ null
     * @param groupId グループの設定ならその ID。本人の設定か、どこにも無ければ null
     */
    public record Resolved<T>(T value, Scope scope, Long groupId) {}

    private PermissionResolver() {}

    public static Resolved<PrimaryLevel> primary(
            Scope scope, Map<Scope, Setting> own, Map<Long, Map<Scope, Setting>> groups) {
        return resolve(scope, own, groups, Setting::primary, Comparator.naturalOrder(), PrimaryLevel.NONE);
    }

    public static Resolved<Boolean> create(
            Scope scope, Map<Scope, Setting> own, Map<Long, Map<Scope, Setting>> groups) {
        return resolve(scope, own, groups, Setting::create, Comparator.naturalOrder(), false);
    }

    public static Resolved<Boolean> delete(
            Scope scope, Map<Scope, Setting> own, Map<Long, Map<Scope, Setting>> groups) {
        return resolve(scope, own, groups, Setting::delete, Comparator.naturalOrder(), false);
    }

    private static <T> Resolved<T> resolve(
            Scope scope,
            Map<Scope, Setting> own,
            Map<Long, Map<Scope, Setting>> groups,
            Function<Setting, T> value,
            Comparator<T> strength,
            T none) {
        List<Scope> chain = scope.chain();
        Optional<Resolved<T>> mine = find(chain, own, value, null);
        return mine.orElseGet(() -> groups.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(group -> find(chain, group.getValue(), value, group.getKey()).stream())
                .max(Comparator.comparing(Resolved::value, strength))
                .orElse(new Resolved<>(none, null, null)));
    }

    private static <T> Optional<Resolved<T>> find(
            List<Scope> chain, Map<Scope, Setting> settings, Function<Setting, T> value, Long groupId) {
        for (Scope scope : chain) {
            Setting setting = settings.get(scope);
            if (setting != null && value.apply(setting) != null) {
                return Optional.of(new Resolved<>(value.apply(setting), scope, groupId));
            }
        }
        return Optional.empty();
    }
}
