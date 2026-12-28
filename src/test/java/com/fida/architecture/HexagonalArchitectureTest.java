package com.fida.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

@DisplayName("Hexagonal Architecture 규칙")
class HexagonalArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void setUp() {
        // 운영 코드만 검사한다 — 테스트 클래스는 규칙 대상이 아니다
        classes = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.fida");
    }

    @Test
    @DisplayName("도메인은 JDK와 도메인 자신에만 의존한다")
    void domain_must_depend_only_on_jdk_and_itself() {
        classes()
                .that().resideInAPackage("com.fida.domain..")
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("com.fida.domain..", "java..")
                .check(classes);
    }

    @Test
    @DisplayName("포트는 JDK·도메인·다른 포트에만 의존한다")
    void ports_must_depend_only_on_jdk_and_domain() {
        classes()
                .that().resideInAPackage("com.fida.application.port..")
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("com.fida.application.port..", "com.fida.domain..", "java..")
                .check(classes);
    }

    @Test
    @DisplayName("인바운드 어댑터는 application에서 UseCase만 쓴다 — 서비스 구현체와 아웃바운드 포트를 직접 쓰지 않는다")
    void inbound_adapters_must_depend_only_on_use_cases_in_application() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.fida.adapter.in..")
                .should().dependOnClassesThat(resideInAPackage("com.fida.application..")
                        .and(resideOutsideOfPackage("com.fida.application.port.input..")));
        rule.check(classes);
    }

    @Test
    @DisplayName("인바운드 어댑터는 아웃바운드 어댑터에 직접 의존하지 않는다")
    void inbound_adapters_must_not_depend_on_outbound_adapters() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.fida.adapter.in..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.fida.adapter.out..");
        rule.check(classes);
    }

    @Test
    @DisplayName("application 레이어는 adapter 레이어를 의존하지 않는다")
    void application_must_not_depend_on_adapter() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.fida.application..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.fida.adapter..");
        rule.check(classes);
    }

    @Test
    @DisplayName("아웃바운드 어댑터끼리는 직접 의존하지 않는다 — 다른 외부 연동이 필요하면 포트를 쓴다")
    void outbound_adapters_must_not_depend_on_each_other() {
        slices().matching("com.fida.adapter.out.(*)..")
                .should().notDependOnEachOther()
                .check(classes);
    }

    @Test
    @DisplayName("알림 포트는 application만 쓴다 — 다른 아웃바운드 어댑터는 알릴 내용을 결과로 돌려준다")
    void only_application_uses_notification_ports() {
        noClasses()
                .that().resideInAPackage("com.fida.adapter..")
                .and().resideOutsideOfPackage("com.fida.adapter.out.notify..")
                .should().dependOnClassesThat()
                .haveFullyQualifiedName("com.fida.application.port.output.TradeReportPort")
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName("com.fida.application.port.output.OperationsAlertPort")
                .check(classes);
    }

    @Test
    @DisplayName("아웃바운드 어댑터는 application 서비스에 의존하지 않는다")
    void outbound_adapters_must_not_depend_on_application_services() {
        noClasses()
                .that().resideInAPackage("com.fida.adapter.out..")
                .should().dependOnClassesThat()
                .resideInAPackage("com.fida.application.service..")
                .check(classes);
    }

    @Test
    @DisplayName("Service 클래스는 @Service 어노테이션을 가져야 한다")
    void service_classes_must_be_annotated_with_service() {
        ArchRule rule = classes()
                .that().resideInAPackage("com.fida.application.service..")
                .and().haveSimpleNameEndingWith("Service")
                .should().beAnnotatedWith(org.springframework.stereotype.Service.class);
        rule.check(classes);
    }

    @Test
    @DisplayName("UseCase는 application.port.input, Port는 application.port.output에 둔다")
    void ports_must_reside_in_application_port_packages() {
        classes().that().haveSimpleNameEndingWith("UseCase")
                .should().resideInAPackage("com.fida.application.port.input")
                .check(classes);
        classes().that().haveSimpleNameEndingWith("Port")
                .should().resideInAPackage("com.fida.application.port.output")
                .check(classes);
    }

    @Test
    @DisplayName("설정값은 @Value 필드가 아니라 @ConfigurationProperties record로 받는다")
    void settings_must_not_use_value_fields() {
        noFields().should().beAnnotatedWith(org.springframework.beans.factory.annotation.Value.class).check(classes);
    }

    @Test
    @DisplayName("아웃바운드 어댑터 클래스는 패키지 밖에 공개하지 않는다")
    void outbound_adapter_classes_must_be_package_private() {
        classes()
                .that().resideInAPackage("com.fida.adapter.out..").and().areTopLevelClasses()
                .should().notBePublic()
                .check(classes);
    }
}
