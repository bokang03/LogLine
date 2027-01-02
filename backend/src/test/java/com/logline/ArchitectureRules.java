package com.logline;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** 설계 1.5(컨텍스트)와 1.6(계층)의 규칙. 시험용 위반 클래스에도 적용하도록 맨 위 패키지를 받는다. */
final class ArchitectureRules {

    /** 컨텍스트와 그것이 부를 수 있는 컨텍스트(설계 1.5의 표). 새 의존은 설계의 표를 먼저 고친다. */
    private static final Map<String, List<String>> CONTEXTS = new LinkedHashMap<>();

    static {
        CONTEXTS.put("blog", List.of());
        CONTEXTS.put("account", List.of("blog"));
        CONTEXTS.put("image", List.of("blog"));
        CONTEXTS.put("post", List.of("blog", "image"));
        CONTEXTS.put("timeline", List.of("blog"));
        CONTEXTS.put("reader", List.of("post", "image", "timeline"));
        CONTEXTS.put("report", List.of("blog", "post", "timeline", "reader"));
    }

    private static final List<String> LAYERS =
            List.of("domain", "application", "infrastructure", "presentation", "query", "api");

    private ArchitectureRules() {
    }

    static Map<String, ArchRule> under(String root) {
        Map<String, ArchRule> rules = new LinkedHashMap<>();

        // 1. 도메인은 JDK와 common.rule만 쓴다. JDBC도 모른다.
        rules.put("domain-only-jdk", classes().that().resideInAPackage(root + ".*.domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage(
                        "java..", root + ".*.domain..", root + ".common.rule.."));
        rules.put("domain-no-jdbc", noClasses().that().resideInAPackage(root + ".*.domain..")
                .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql.."));

        // 2. 계층의 방향. presentation은 상태를 바꾸지 않는 기능에서 query를 쓴다(설계 1.6).
        forbid(rules, root, "application", "infrastructure", "presentation", "query");
        forbid(rules, root, "infrastructure", "presentation", "query", "api");
        forbid(rules, root, "presentation", "domain", "infrastructure");
        forbid(rules, root, "query", "domain", "application", "infrastructure", "presentation", "api");
        forbid(rules, root, "api", "domain", "application", "infrastructure", "presentation", "query");

        // presentation은 api를 쓰지 않는다. reader만 다른 컨텍스트의 api로 바로 조회한다(리뷰 2 2.2).
        CONTEXTS.keySet().forEach(context -> rules.put("presentation-api " + context,
                noClasses().that().resideInAPackage(root + "." + context + ".presentation..")
                        .should().dependOnClassesThat().resideInAPackage(
                                context.equals("reader") ? root + ".reader.api.." : root + ".*.api..")));

        // 컨텍스트 아래의 클래스는 아는 계층 안에만 둔다. 밖에 두면 계층 규칙을 피해 간다.
        CONTEXTS.keySet().forEach(context -> rules.put("layout " + context,
                classes().that().resideInAPackage(root + "." + context + "..")
                        .and().doNotHaveSimpleName("package-info")
                        .should().resideInAnyPackage(LAYERS.stream()
                                .map(layer -> root + "." + context + "." + layer + "..")
                                .toArray(String[]::new))));

        // 3, 4. 컨텍스트 사이는 표에 있는 방향으로, 상대의 api만 쓴다.
        CONTEXTS.forEach((context, allowed) -> CONTEXTS.keySet().stream()
                .filter(other -> !other.equals(context))
                .forEach(other -> {
                    var forbidden = resideInAPackage(root + "." + other + "..");
                    var outsideApi = forbidden.and(not(resideInAPackage(root + "." + other + ".api..")));
                    rules.put("context " + context + " -> " + other,
                            noClasses().that().resideInAPackage(root + "." + context + "..")
                                    .should().dependOnClassesThat(allowed.contains(other) ? outsideApi : forbidden));
                }));
        rules.put("common-calls-no-context", noClasses().that().resideInAPackage(root + ".common..")
                .should().dependOnClassesThat().resideInAnyPackage(CONTEXTS.keySet().stream()
                        .map(context -> root + "." + context + "..")
                        .toArray(String[]::new)));
        // 표에 없는 패키지를 만들면 위 규칙을 피해 가므로 막는다. dev는 local 소스 세트다.
        List<String> known = new ArrayList<>(List.of(root, root + ".common..", root + ".dev.."));
        CONTEXTS.keySet().forEach(context -> known.add(root + "." + context + ".."));
        rules.put("known-packages", classes().that().resideInAPackage(root + "..")
                .should().resideInAnyPackage(known.toArray(String[]::new)));

        // 5. common의 하위 패키지와 컨텍스트 사이에 순환이 없다.
        rules.put("common-no-cycles", slices().matching(root + ".common.(*)..").should().beFreeOfCycles());
        rules.put("no-cycles", slices().matching(root + ".(*)..").should().beFreeOfCycles());

        // 6. 정화한 본문은 정화기만 만든다(설계 1.7). 생성자 호출과 생성자 참조를 모두 본다.
        String body = root + ".post.domain.SanitizedBody";
        rules.put("sanitized-body-only-from-sanitizer", classes()
                .that().doNotHaveFullyQualifiedName(root + ".post.infrastructure.OwaspBodySanitizer")
                .should(notCreate(body)));

        // 7. 저장한 HTML을 읽는 길은 하나다(설계 4.2). restore는 ShownBodies만, ShownBodies는 post의
        // application만 부른다. 방문자 화면(7번 작업)을 더할 때 여기에 적는다.
        String sanitizer = root + ".post.domain.BodySanitizer";
        String shown = root + ".post.application.ShownBodies";
        rules.put("restore-only-from-shown-bodies", classes()
                .that().doNotHaveFullyQualifiedName(shown)
                .and().doNotHaveFullyQualifiedName(root + ".post.infrastructure.OwaspBodySanitizer")
                .should(notCall(sanitizer, "restore")));
        rules.put("shown-bodies-only-in-post", noClasses()
                .that().resideOutsideOfPackage(root + ".post.application..")
                .should().dependOnClassesThat().haveFullyQualifiedName(shown));
        // 8. DB에서 읽은 본문이라는 값은 DB를 읽는 곳만 만든다.
        rules.put("stored-body-only-from-db", classes()
                .that().resideOutsideOfPackage(root + ".post.infrastructure..")
                .should(notCreate(root + ".post.domain.StoredBody")));

        rules.replaceAll((name, rule) -> rule.allowEmptyShould(true));
        return rules;
    }

    private static ArchCondition<JavaClass> notCreate(String target) {
        return new ArchCondition<>("not create " + target) {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                Stream.concat(type.getConstructorCallsFromSelf().stream(),
                                type.getConstructorReferencesFromSelf().stream())
                        .filter(access -> access.getTargetOwner().getName().equals(target))
                        .filter(access -> !type.getName().equals(target))
                        .forEach(access -> events.add(SimpleConditionEvent.violated(type, access.getDescription())));
            }
        };
    }

    private static ArchCondition<JavaClass> notCall(String owner, String method) {
        return new ArchCondition<>("not call " + owner + "." + method) {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                Stream.concat(type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                        .filter(access -> access.getTarget().getName().equals(method))
                        .filter(access -> access.getTargetOwner().isAssignableTo(owner))
                        .forEach(access -> events.add(SimpleConditionEvent.violated(type, access.getDescription())));
            }
        };
    }

    private static void forbid(Map<String, ArchRule> rules, String root, String layer, String... targets) {
        rules.put("layer " + layer, noClasses().that().resideInAPackage(root + ".*." + layer + "..")
                .should().dependOnClassesThat().resideInAnyPackage(Stream.of(targets)
                        .map(target -> root + ".*." + target + "..")
                        .toArray(String[]::new)));
    }
}
