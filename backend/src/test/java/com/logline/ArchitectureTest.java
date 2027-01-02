package com.logline;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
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
        assertThat(CODE.contain("com.logline.global.site.SiteFilter")).isTrue();
        assertThat(CODE.contain("com.logline.ArchitectureTest")).isFalse();

        ArchitectureRules.under("com.logline").values().forEach(rule -> rule.check(CODE));
    }

    /** 빈 규칙은 무엇이든 통과한다. 아직 비어 있는 timeline, report 말고는 실제 클래스를 골라야 한다. */
    @Test
    void everyRuleSelectsSomethingInTheRealCode() {
        ArchitectureRules.under("com.logline").forEach((name, rule) -> {
            if (!name.matches("(layout|controller-api|context) (timeline|report)\\b.*")) {
                assertThat(rule.allowEmptyShould(false).evaluate(CODE).getFailureReport().toString())
                        .as(name)
                        .doesNotContain("failed to check any classes");
            }
        });
    }

    @Test
    void everyKindOfViolationIsCaught() {
        Map<String, ArchRule> rules = ArchitectureRules.under("archfixture");
        List<Map.Entry<String, String>> violations = List.of(
                Map.entry("model-only-jdk", "SpringInDomain"),
                Map.entry("model-no-jdbc", "SqlInDomain"),
                Map.entry("ports-only-jdk", "SpringInPort"),
                Map.entry("ports-no-jdbc", "SqlInPort"),
                Map.entry("layer service", "ApplicationUsesInfrastructure"),
                Map.entry("layer service", "ServiceUsesQueries"),
                Map.entry("layer service", "ServiceUsesDto"),
                Map.entry("layer impl", "InfrastructureUsesPresentation"),
                Map.entry("layer impl", "InfrastructureUsesApi"),
                Map.entry("layer impl", "StorageUsesQueries"),
                Map.entry("layer controller", "PresentationUsesDomain"),
                Map.entry("layer controller", "ControllerUsesRepository"),
                Map.entry("layer controller", "DtoUsesEntity"),
                Map.entry("layer query", "QueryUsesApplication"),
                Map.entry("layer query", "QueryUsesApi"),
                Map.entry("layer api", "ApiExposesDomain"),
                Map.entry("dto-only-values", "DtoUsesEntity"),
                Map.entry("repository-names", "PostReader"),
                Map.entry("repository-names", "JdbcWithoutPort"),
                Map.entry("queries-only-in-repository", "StrayQueries"),
                Map.entry("context blog -> post", "BlogCallsPost"),
                Map.entry("context account -> blog", "AccountSkipsApi"),
                Map.entry("global-calls-no-context", "CommonCallsBlog"),
                Map.entry("known-packages", "Stray"),
                Map.entry("global-no-cycles", "CycleOne"),
                Map.entry("context-no-cycles", "BlogCallsPost"),
                Map.entry("no-cycles", "RootCycle"),
                Map.entry("layout post", "StrayInContext"),
                Map.entry("layout post", "LayerNameNotInDesign"),
                Map.entry("layout post", "DeepDomain"),
                Map.entry("controller-api post", "PresentationUsesOwnApi"),
                Map.entry("controller-api post", "PresentationUsesOtherApi"),
                Map.entry("controller-api reader", "ReaderUsesOwnApi"),
                Map.entry("sanitized-body-only-from-sanitizer", "BodyWithoutSanitizer"),
                Map.entry("sanitized-body-only-from-sanitizer", "BodyByReference"),
                Map.entry("restore-only-from-shown-bodies", "RestoresStoredBody"),
                Map.entry("shown-bodies-only-in-post", "ShowsStoredBody"),
                Map.entry("stored-body-only-from-db", "MakesStoredBody"));

        // 규칙마다 위반 시험이 하나 이상 있다.
        assertThat(violations.stream().map(Map.Entry::getKey).distinct())
                .containsAll(rules.keySet().stream()
                        .filter(name -> !name.startsWith("layout ") && !name.startsWith("context ")
                                && !name.startsWith("controller-api "))
                        .toList());
        violations.forEach(violation -> assertThat(
                rules.get(violation.getKey()).evaluate(FIXTURES).getFailureReport().toString())
                .as(violation.getKey())
                .contains(violation.getValue()));
        // reader의 presentation이 다른 컨텍스트의 api를 쓰는 것은 허용이다.
        rules.forEach((name, rule) -> assertThat(rule.evaluate(FIXTURES).getFailureReport().toString())
                .as(name)
                .doesNotContain("ReaderUsesPostApi"));
    }
}
