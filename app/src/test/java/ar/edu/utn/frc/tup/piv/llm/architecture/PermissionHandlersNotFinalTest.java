package ar.edu.utn.frc.tup.piv.llm.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * El starter de permisos decide {@code @RequirePermission} con un proxy CGLIB. Un handler
 * {@code final}, o su controller {@code final}, no se intercepta: el contexto no arranca
 * ("Cannot subclass final class", como pasó con los controllers de créditos) o el método corre
 * sobre el proxy con campos sin inicializar y sin el chequeo de permiso.
 */
class PermissionHandlersNotFinalTest {

  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("ar.edu.utn.frc.tup.piv.llm");
  }

  private static ArchRule handlersNotFinal() {
    return methods()
        .that()
        .areAnnotatedWith(RequirePermission.class)
        .should()
        .notHaveModifier(JavaModifier.FINAL);
  }

  private static ArchRule controllersNotFinal() {
    return classes()
        .that()
        .containAnyMethodsThat(
            DescribedPredicate.describe(
                "are annotated with @RequirePermission",
                method -> method.isAnnotatedWith(RequirePermission.class)))
        .should()
        .notHaveModifier(JavaModifier.FINAL);
  }

  @Test
  void noPermissionCheckedHandlerIsFinal() {
    handlersNotFinal().check(classes);
  }

  @Test
  void noControllerWithPermissionCheckedHandlersIsFinal() {
    controllersNotFinal().check(classes);
  }

  @Test
  void theRulesCatchAFinalHandlerAndAFinalController() {
    JavaClasses offending = new ClassFileImporter().importClasses(FinalController.class);

    assertThatThrownBy(() -> handlersNotFinal().check(offending))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("read()");
    assertThatThrownBy(() -> controllersNotFinal().check(offending))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(FinalController.class.getSimpleName());
  }

  /** Lo que la regla tiene que rechazar. */
  @SuppressWarnings("unused")
  static final class FinalController {
    @RequirePermission(value = "llm.conversation.read", legacyRoles = {"STUDENT"})
    public final String read() {
      return "";
    }
  }
}
