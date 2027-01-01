package com.logline;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A1. 실제 코드는 위반이 없어야 하고, 규칙을 어긴 시험용 클래스(archfixture)는 잡아야 한다. */
class ArchitectureTest {

    private static final JavaClasses CODE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.logline");

    private static final JavaClasses FIXTURES = new ClassFileImporter().importPackages("archfixture");

    @Test
    void productionAndLocalCodeFollowTheRules() {
        assertThat(CODE.contain("com.logline.common.site.SiteFilter")).isTrue();
        assertThat(CODE.contain("com.logline.ArchitectureTest")).isFalse();

        ArchitectureRules.under("com.logline").values().forEach(rule -> rule.check(CODE));
    }

    @Test
    void everyKindOfViolationIsCaught() {
        Map<String, ArchRule> rules = ArchitectureRules.under("archfixture");
        Map<String, String> violations = Map.ofEntries(
                Map.entry("domain-only-jdk", "SpringInDomain"),
                Map.entry("domain-no-jdbc", "SqlInDomain"),
                Map.entry("layer application", "ApplicationUsesInfrastructure"),
                Map.entry("layer infrastructure", "InfrastructureUsesPresentation"),
                Map.entry("layer presentation", "PresentationUsesDomain"),
                Map.entry("layer query", "QueryUsesApplication"),
                Map.entry("layer api", "ApiExposesDomain"),
                Map.entry("context blog -> post", "BlogCallsPost"),
                Map.entry("context account -> blog", "AccountSkipsApi"),
                Map.entry("common-calls-no-context", "CommonCallsBlog"),
                Map.entry("known-packages", "Stray"),
                Map.entry("common-no-cycles", "CycleOne"),
                Map.entry("no-cycles", "BlogCallsPost"));

        violations.forEach((name, type) -> assertThat(rules.get(name).evaluate(FIXTURES).getFailureReport().toString())
                .as(name)
                .contains(type));
    }
}
