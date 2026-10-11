package ar.edu.utn.frc.tup.piv.llm.architecture;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCandidateDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * MOD-H11 / CA2: la severidad se calcula en un solo lugar. Solo {@link SeverityClassifier} crea el veredicto
 * ({@link ProviderVerdict}); los adapters traducen lo que dice su proveedor y nada más; quien consume veredictos
 * (decisión en línea y worker de la cola) ni siquiera conoce la política.
 */
class ModerationSeverityOnePlaceTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ar.edu.utn.frc.tup.piv.llm");
    }

    @Test
    void onlyTheSeverityClassifierCreatesAProviderVerdict() {
        noClasses()
                .that().areNotAssignableTo(SeverityClassifier.class)
                .should().callConstructor(ProviderVerdict.class,
                        ModerationSeverity.class, String.class, double.class, String.class)
                .because("MOD-H11: un veredicto sin pasar por la política vigente sería severidad calculada en otro lugar")
                .check(classes);
    }

    @Test
    void theAdaptersOnlyTranslateAndNeverDecideSeverity() {
        noClasses()
                .that().resideInAPackage("..moderation.infrastructure.classifier..")
                .should().dependOnClassesThat().areAssignableTo(SeverityClassifier.class)
                .orShould().dependOnClassesThat().areAssignableTo(SeverityThresholds.class)
                .orShould().dependOnClassesThat().areAssignableTo(ModerationSeverity.class)
                .orShould().dependOnClassesThat().areAssignableTo(ProviderVerdict.class)
                .because("MOD-H11: el adapter entrega lo que dijo su proveedor; la severidad la pone la política")
                .check(classes);
    }

    @Test
    void theConsumersOfVerdictsDoNotKnowThePolicy() {
        noClasses()
                .that().belongToAnyOf(ModerationCandidateDecisionService.class, ModerationRemoderationWorker.class)
                .should().dependOnClassesThat().areAssignableTo(SeverityClassifier.class)
                .orShould().dependOnClassesThat().areAssignableTo(SeverityThresholds.class)
                .because("MOD-H11: el router ya entrega el veredicto con la severidad aplicada")
                .check(classes);
    }
}
