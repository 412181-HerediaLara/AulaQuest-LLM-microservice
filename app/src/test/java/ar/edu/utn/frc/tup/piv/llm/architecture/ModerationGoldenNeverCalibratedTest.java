package ar.edu.utn.frc.tup.piv.llm.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationSeverityCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCoherenceCheck;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholdCalibrator;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * MOD-H12 / CA4: calibrar nunca recibe el golden. El calibrador solo conoce {@link SeverityCalibrationCase}
 * (id y severidad esperada): no puede ver el corpus, sus sets ni el chequeo de coherencia que sí compara el
 * examen con la política.
 */
class ModerationGoldenNeverCalibratedTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ar.edu.utn.frc.tup.piv.llm");
    }

    @Test
    void theCalibratorDoesNotReachTheCorpusOrItsGoldenSet() {
        noClasses()
                .that().belongToAnyOf(SeverityThresholdCalibrator.class, ModerationSeverityCalibrationService.class,
                        SeverityCalibrationCase.class)
                .should().dependOnClassesThat().areAssignableTo(ModerationCorpusPort.class)
                .orShould().dependOnClassesThat().areAssignableTo(CorpusCase.class)
                .orShould().dependOnClassesThat().areAssignableTo(CorpusDataset.class)
                .orShould().dependOnClassesThat().areAssignableTo(CorpusCoherenceCheck.class)
                .because("MOD-H12: si la calibración viera el golden, el examen dejaría de ser independiente")
                .check(classes);
    }
}
