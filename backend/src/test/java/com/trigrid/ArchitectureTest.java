package com.trigrid;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.trigrid");

    @Test
    void workflowModule_mustNotDependOnEngine() {
        noClasses()
                .that().resideInAPackage("..workflow..")
                .should().dependOnClassesThat().resideInAPackage("..engine..")
                .check(classes);
    }

    @Test
    void modules_mustBeFreeOfCycles() {
        slices()
                .matching("com.trigrid.(*)..")
                .should().beFreeOfCycles()
                .check(classes);
    }

    @Test
    void controllers_mustNotDependOnRepositories() {
        noClasses()
                .that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .check(classes);
    }
}

