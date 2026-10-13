package ar.edu.utn.frc.tup.piv.llm.architecture;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.ModerationDecisionController;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCandidateDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationDegradationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.DeterministicModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDetectorPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.TextNormalizerPort;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H03-08 — the deterministic engine (detectors, normalizer and degradation fallback) is out of every
 * {@code POST /decisions} path and of the re-moderation queue. Until H03-09 deletes it, these rules keep anybody
 * from wiring it back in by accident.
 */
@SuppressWarnings("deprecation")
class ModerationDeterministicEngineRetiredTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ar.edu.utn.frc.tup.piv.llm");
    }

    @Test
    void theCandidateDecisionPathAndTheQueueNeverReachTheDeterministicEngine() {
        noClasses()
                .that().belongToAnyOf(ModerationCandidateDecisionService.class, ModerationRemoderationWorker.class,
                        RoundRobinModerationRouter.class, SeverityClassifier.class)
                .or().resideInAnyPackage("..moderation.infrastructure.classifier..", "..moderation.infrastructure.resilience..")
                .should().dependOnClassesThat(deterministicEngine())
                .because("H03-08: the candidate path decides with the LLM classifiers, never with a word list")
                .check(classes);
    }

    @Test
    void postDecisionsOnlyCallsTheCandidateUseCase() {
        JavaMethod decide = classes.get(ModerationDecisionController.class).getMethods().stream()
                .filter(method -> method.getName().equals("decide"))
                .findFirst()
                .orElseThrow();

        List<String> legacyCalls = decide.getMethodCallsFromSelf().stream()
                .filter(call -> call.getTargetOwner().isAssignableTo(ModerationDecisionUseCase.class))
                .map(JavaMethodCall::getDescription)
                .toList();

        assertThat(legacyCalls).as("POST /decisions must not reach the legacy (detector) use case").isEmpty();
    }

    /** Freezes today's callers of the legacy decide(); a new one would bring the detectors back into a flow. */
    @Test
    void onlyTheAgentMentionStillUsesTheLegacyDecide() {
        List<String> callers = classes.stream()
                .flatMap(javaClass -> javaClass.getMethodCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().isAssignableTo(ModerationDecisionUseCase.class))
                .filter(call -> call.getName().equals("decide"))
                .map(call -> call.getOriginOwner().getName())
                .distinct()
                .toList();

        assertThat(callers).containsExactly(AgentMentionService.class.getName());
    }

    private static com.tngtech.archunit.base.DescribedPredicate<com.tngtech.archunit.core.domain.JavaClass> deterministicEngine() {
        return resideInAPackage("..moderation.infrastructure.detector..")
                .or(assignableTo(DeterministicModerationPort.class))
                .or(assignableTo(ModerationDetectorPort.class))
                .or(assignableTo(TextNormalizerPort.class))
                .or(assignableTo(ModerationDegradationService.class))
                .or(assignableTo(ModerationDecisionService.class))
                .as("are part of the deterministic engine");
    }
}
