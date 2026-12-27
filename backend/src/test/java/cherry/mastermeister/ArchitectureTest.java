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
package cherry.mastermeister;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** 機能ごとのパッケージの依存（PLT-002）。 */
@AnalyzeClasses(packages = "cherry.mastermeister", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule 循環が無い =
            slices().matching("cherry.mastermeister.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule 共通は機能を使わない = noClasses()
            .that()
            .resideInAPackage("..mastermeister.common..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "..audit..", "..user..", "..auth..", "..connection..", "..permission..", "..record..", "..query..");

    @ArchTest
    static final ArchRule 行とクエリは互いに使わない =
            slices().matching("cherry.mastermeister.(record|query)..").should().notDependOnEachOther();

    /** 内部DB は JPA で読み書きする（PLT-001）。対象DB は、方言（{@code connection.dialect}）を通して java.sql を直接使う */
    @ArchTest
    static final ArchRule 内部DB_に_Spring_の_JDBC_を使わない =
            noClasses().should().dependOnClassesThat().resideInAPackage("org.springframework.jdbc..");

    @ArchTest
    static final ArchRule 監査は共通だけを使う = noClasses()
            .that()
            .resideInAPackage("..mastermeister.audit..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..user..", "..auth..", "..connection..", "..permission..", "..record..", "..query..");
}
