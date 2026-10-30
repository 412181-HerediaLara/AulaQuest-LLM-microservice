package ar.edu.utn.frc.tup.piv.llm.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Keeps Spring calibration workers connected to a production entry point. */
class CalibrationWorkerEntryPointsTest {

  @Test
  void calibrationComponentsHaveAScheduleListenerOrProductionCaller() {
    JavaClasses production = new ClassFileImporter()
        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .importPackages("ar.edu.utn.frc.tup.piv.llm");

    classes().that().resideInAPackage("ar.edu.utn.frc.tup.piv.llm.application..")
        .and().haveSimpleNameStartingWith("Calibration")
        .and().haveSimpleNameEndingWith("Worker")
        .and().areAnnotatedWith(Component.class)
        .should(haveAnEntryPoint(production))
        .because("D1-009: registering a calibration worker is insufficient without a trigger")
        .allowEmptyShould(false)
        .check(production);
  }

  @Test
  void theRuleRejectsAnOrphanEvenWhenItsProcessingMethodExists() {
    JavaClasses fixture = new ClassFileImporter().importClasses(OrphanWorker.class);

    assertThatThrownBy(() -> classes().should(haveAnEntryPoint(fixture)).check(fixture))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(OrphanWorker.class.getName())
        .hasMessageContaining("no production schedule, listener or caller");
  }

  @Test
  void theRuleAcceptsScheduledWorkersAndWorkersCalledByAnotherClass() {
    JavaClasses fixture = new ClassFileImporter()
        .importClasses(ScheduledWorker.class, CalledWorker.class, Dispatcher.class);

    classes().that().haveSimpleNameEndingWith("Worker")
        .should(haveAnEntryPoint(fixture)).check(fixture);
  }

  private static ArchCondition<JavaClass> haveAnEntryPoint(JavaClasses production) {
    return new ArchCondition<>("have a production schedule, listener or caller") {
      @Override
      public void check(JavaClass worker, ConditionEvents events) {
        boolean triggered = worker.getAllMethods().stream().anyMatch(method ->
            method.isAnnotatedWith(Scheduled.class)
                || method.isAnnotatedWith(EventListener.class)
                || method.isAnnotatedWith(KafkaListener.class));
        boolean called = production.stream()
            .filter(caller -> !caller.getName().equals(worker.getName()))
            .filter(caller -> !caller.getName().startsWith(worker.getName() + "$"))
            .flatMap(caller -> caller.getMethodCallsFromSelf().stream())
            .anyMatch(call -> call.getTargetOwner().getName().equals(worker.getName()));
        if (!triggered && !called) {
          events.add(SimpleConditionEvent.violated(worker,
              worker.getName() + " has no production schedule, listener or caller"));
        }
      }
    };
  }

  // These fixtures are not Spring components, so application scans cannot start them.
  static class OrphanWorker {
    void processNext() { }
  }

  static class ScheduledWorker {
    @Scheduled(fixedDelay = 1000)
    void processNext() { }
  }

  static class CalledWorker {
    void processNext() { }
  }

  static class Dispatcher {
    void dispatch(CalledWorker worker) {
      worker.processNext();
    }
  }
}
