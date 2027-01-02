package com.logline;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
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

    /** 도메인 안에 만들 수 있는 폴더(설계 1.6, 패키지 구조 설계 1장) */
    private static final List<String> FOLDERS = List.of("controller", "service", "scheduler", "repository", "entity",
            "enums", "dto.request", "dto.response", "api", "storage", "converter", "sanitizer");

    private ArchitectureRules() {
    }

    static Map<String, ArchRule> under(String root) {
        Map<String, ArchRule> rules = new LinkedHashMap<>();
        String domains = root + ".domain";
        String rule = root + ".global.exception.rule..";

        // 폴더 묶음. repository, storage, converter, sanitizer는 인터페이스(port)와 구현(impl)으로 나뉘고,
        // 읽기 전용 조회(query)는 repository에서 이름으로 나눈다.
        DescribedPredicate<JavaClass> model = in(domains, "entity", "enums");
        DescribedPredicate<JavaClass> adapters = in(domains, "repository", "storage", "converter", "sanitizer");
        DescribedPredicate<JavaClass> query = in(domains, "repository").and(topLevel("…Queries",
                type -> type.getSimpleName().endsWith("Queries")));
        DescribedPredicate<JavaClass> port = adapters.and(not(query)).and(topLevel("interface or exception",
                type -> type.isInterface() || type.isAssignableTo(RuntimeException.class)));
        DescribedPredicate<JavaClass> impl = adapters.and(not(query)).and(not(port));
        DescribedPredicate<JavaClass> service = in(domains, "service", "scheduler");
        DescribedPredicate<JavaClass> dto = in(domains, "dto");
        DescribedPredicate<JavaClass> web = in(domains, "controller", "dto");
        DescribedPredicate<JavaClass> api = in(domains, "api");

        // 1. entity와 enums는 JDK와 global.exception.rule만 쓴다. JDBC도 모른다. 인터페이스도 Spring과 JDBC를
        // 모른다.
        rules.put("model-only-jdk", classes().that(model)
                .should().onlyDependOnClassesThat(resideInAnyPackage("java..", rule).or(model)));
        rules.put("model-no-jdbc", noClasses().that(model)
                .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql.."));
        rules.put("ports-only-jdk", classes().that(port)
                .should().onlyDependOnClassesThat(resideInAnyPackage("java..", rule).or(model).or(port)));
        rules.put("ports-no-jdbc", noClasses().that(port)
                .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql.."));

        // 2. 계층의 방향(설계 1.6)
        forbid(rules, "layer service", service, impl.or(web).or(query));
        forbid(rules, "layer impl", impl, web.or(query).or(api));
        forbid(rules, "layer controller", web, model.or(port).or(impl));
        forbid(rules, "layer query", query, model.or(port).or(impl).or(service).or(web).or(api));
        forbid(rules, "layer api", api, model.or(port).or(impl).or(service).or(web).or(query));
        // dto는 화면과 주고받는 값이다. JDK와 조회·서비스의 결과 값만 담는다.
        rules.put("dto-only-values", classes().that(dto)
                .should().onlyDependOnClassesThat(resideInAnyPackage("java..").or(dto).or(service).or(query)));
        // repository의 클래스는 저장소 인터페이스, 그것을 구현한 Jdbc…, 조회 전용 …Queries 셋뿐이다. 이름을
        // 안 붙여 조회 규칙을 피할 수 없다.
        rules.put("repository-names", classes().that(in(domains, "repository").and(topLevel("class",
                        type -> !type.isInterface() && !type.getSimpleName().equals("package-info")))
                .and(DescribedPredicate.describe("top level", (JavaClass type) -> type.getEnclosingClass().isEmpty())))
                .should(beQueriesOrJdbcRepository()));
        rules.put("queries-only-in-repository", noClasses().that(not(in(domains, "repository")))
                .should().haveSimpleNameEndingWith("Queries"));

        // controller는 api를 쓰지 않는다. reader만 다른 컨텍스트의 api로 바로 조회한다(리뷰 2 2.2).
        CONTEXTS.keySet().forEach(context -> rules.put("controller-api " + context,
                noClasses().that().resideInAnyPackage(domains + "." + context + ".controller..",
                                domains + "." + context + ".dto..")
                        .should().dependOnClassesThat().resideInAPackage(
                                context.equals("reader") ? domains + ".reader.api.." : domains + ".*.api..")));

        // 컨텍스트 아래의 클래스는 아는 폴더 안에만 둔다. 밖에 두면 계층 규칙을 피해 간다.
        CONTEXTS.keySet().forEach(context -> rules.put("layout " + context,
                classes().that().resideInAPackage(domains + "." + context + "..")
                        .and().doNotHaveSimpleName("package-info")
                        .should().resideInAnyPackage(FOLDERS.stream()
                                .map(folder -> domains + "." + context + "." + folder + "..")
                                .toArray(String[]::new))));

        // 3, 4. 컨텍스트 사이는 표에 있는 방향으로, 상대의 api만 쓴다.
        CONTEXTS.forEach((context, allowed) -> CONTEXTS.keySet().stream()
                .filter(other -> !other.equals(context))
                .forEach(other -> {
                    var forbidden = resideInAPackage(domains + "." + other + "..");
                    var outsideApi = forbidden.and(not(resideInAPackage(domains + "." + other + ".api..")));
                    rules.put("context " + context + " -> " + other,
                            noClasses().that().resideInAPackage(domains + "." + context + "..")
                                    .should().dependOnClassesThat(allowed.contains(other) ? outsideApi : forbidden));
                }));
        rules.put("global-calls-no-context", noClasses().that().resideInAPackage(root + ".global..")
                .should().dependOnClassesThat().resideInAPackage(domains + ".."));
        // 표에 없는 패키지를 만들면 위 규칙을 피해 가므로 막는다. dev는 local 소스 세트다.
        List<String> known = new ArrayList<>(List.of(root, root + ".global..", root + ".dev.."));
        CONTEXTS.keySet().forEach(context -> known.add(domains + "." + context + ".."));
        rules.put("known-packages", classes().that().resideInAPackage(root + "..")
                .should().resideInAnyPackage(known.toArray(String[]::new)));

        // 5. global의 하위 패키지, 컨텍스트, 맨 위 패키지 사이에 순환이 없다.
        rules.put("global-no-cycles", slices().matching(root + ".global.(*)..").should().beFreeOfCycles());
        rules.put("context-no-cycles", slices().matching(domains + ".(*)..").should().beFreeOfCycles());
        rules.put("no-cycles", slices().matching(root + ".(*)..").should().beFreeOfCycles());

        // 6. 정화한 본문은 정화기만 만든다(설계 1.7). 생성자 호출과 생성자 참조를 모두 본다.
        String body = domains + ".post.entity.SanitizedBody";
        rules.put("sanitized-body-only-from-sanitizer", classes()
                .that().doNotHaveFullyQualifiedName(domains + ".post.sanitizer.OwaspBodySanitizer")
                .should(notCreate(body)));

        // 7. 저장한 HTML을 읽는 길은 하나다(설계 4.2). restore는 ShownBodies만, ShownBodies는 post의
        // service만 부른다.
        String sanitizer = domains + ".post.sanitizer.BodySanitizer";
        String shown = domains + ".post.service.ShownBodies";
        rules.put("restore-only-from-shown-bodies", classes()
                .that().doNotHaveFullyQualifiedName(shown)
                .and().doNotHaveFullyQualifiedName(domains + ".post.sanitizer.OwaspBodySanitizer")
                .should(notCall(sanitizer, "restore")));
        rules.put("shown-bodies-only-in-post", noClasses()
                .that().resideOutsideOfPackage(domains + ".post.service..")
                .should().dependOnClassesThat().haveFullyQualifiedName(shown));
        // 8. DB에서 읽은 본문이라는 값은 DB를 읽는 저장소 구현(post의 Jdbc…)만 만든다.
        rules.put("stored-body-only-from-db", classes()
                .that(not(resideInAPackage(domains + ".post.repository..").and(topLevel("Jdbc…",
                        type -> type.getSimpleName().startsWith("Jdbc")))))
                .should(notCreate(domains + ".post.entity.StoredBody")));

        rules.replaceAll((name, each) -> each.allowEmptyShould(true));
        return rules;
    }

    private static DescribedPredicate<JavaClass> in(String domains, String... folders) {
        return resideInAnyPackage(Stream.of(folders)
                .map(folder -> domains + ".*." + folder + "..")
                .toArray(String[]::new));
    }

    /** 안쪽 클래스는 바깥 클래스를 따른다. */
    private static DescribedPredicate<JavaClass> topLevel(String description, Predicate<JavaClass> test) {
        return DescribedPredicate.describe(description, type -> {
            JavaClass outer = type.isArray() ? type.getBaseComponentType() : type;
            while (outer.getEnclosingClass().isPresent()) {
                outer = outer.getEnclosingClass().get();
            }
            return test.test(outer);
        });
    }

    private static ArchCondition<JavaClass> beQueriesOrJdbcRepository() {
        return new ArchCondition<>("be …Queries or a Jdbc… that implements a repository interface") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                boolean jdbc = type.getSimpleName().startsWith("Jdbc") && type.getRawInterfaces().stream()
                        .anyMatch(port -> port.getPackageName().equals(type.getPackageName()));
                if (!jdbc && !type.getSimpleName().endsWith("Queries")) {
                    events.add(SimpleConditionEvent.violated(type, type.getName() + " is neither"));
                }
            }
        };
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

    private static void forbid(Map<String, ArchRule> rules, String name, DescribedPredicate<JavaClass> from,
            DescribedPredicate<JavaClass> targets) {
        rules.put(name, noClasses().that(from).should().dependOnClassesThat(targets));
    }
}
