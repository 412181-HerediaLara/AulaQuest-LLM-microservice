package ar.edu.utn.frc.tup.piv.llm.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** El {@code enabled} de la configuración de una función (fila global, override del curso y cadena del tutor) lo
 * decide solo {@code application.service.policy.FunctionAvailabilityResolver}. Cualquier otra lectura, en Java o en
 * SQL, tiene que estar registrada acá con su motivo: no decide disponibilidad, solo muestra o transporta el dato. */
class FunctionEnabledReadsTest {
  /** Clases que leen {@code enabled()} sin decidir disponibilidad, con el motivo. */
  private static final Map<String, String> JAVA_EXCEPTIONS = Map.of(
      "ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository",
      "persistencia: arma FunctionModelConfiguration desde la fila y expone enabled(function) a la API de administración",
      "ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ModelAssignmentController",
      "solo muestra la cadena en la respuesta de administración",
      "ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService",
      "solo muestra el estado de la función en la configuración de candidatos de administración");

  /** SQL de {@code main} que lee {@code enabled} de las tablas de configuración, por archivo y cantidad de
   * sentencias, con el motivo. Una sentencia nueva, o un archivo nuevo, hace fallar el test. */
  private static final Map<String, Integer> SQL_READS = Map.of(
      "FunctionModelConfigRepository.java", 2,
      "FunctionModelCandidateRepository.java", 2,
      "PgVectorStoreAdapter.java", 1,
      // Aviso de cambio de evaluador: elige los cursos con un evaluador propio activo (una sentencia) y el
      // evaluador global vigente para ofrecérselo a los cursos fijados al candidato archivado (otra). Ninguna
      // decide si el evaluador está disponible para una llamada.
      "CourseEvaluatorNoticeRepository.java", 2);

  // Loop desenrollado: la alternancia (?:a|b)* recursa una vez por carácter y desborda la pila con un
  // tramo largo entre comillas; así solo recursa en cada escape.
  private static final Pattern STRING_LITERAL = Pattern.compile("\"([^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+)\"");
  private static final Pattern CONFIG_TABLE = Pattern.compile("(?i)function_model_config");
  private static final Pattern SELECT = Pattern.compile("(?i)\\bselect\\b");
  private static final Pattern ENABLED = Pattern.compile("\\benabled\\b");

  @Test
  void onlyThePolicyPackageReadsTheEnabledFlagOfAFunction() {
    var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .importPackages("ar.edu.utn.frc.tup.piv.llm");
    DescribedPredicate<JavaMethodCall> enabledOfAFunction = new DescribedPredicate<>("enabled() of a function config") {
      @Override
      public boolean test(JavaMethodCall call) {
        var owner = call.getTargetOwner();
        return "enabled".equals(call.getName())
            && (owner.isAssignableTo(FunctionModelConfiguration.class)
                || owner.isAssignableTo(FunctionModelConfigRepository.Config.class)
                || owner.isAssignableTo(ModelCandidateChainPort.RuntimeChain.class)
                || owner.isAssignableTo(FunctionModelAssignmentPort.class));
      }
    };

    noClasses().that().resideOutsideOfPackage("..application.service.policy..")
        .and().haveNameNotMatching(String.join("|", JAVA_EXCEPTIONS.keySet().stream()
            .map(Pattern::quote).toList()) + "(\\$.*)?")
        .should().callMethodWhere(enabledOfAFunction)
        .because("el enabled de una función lo decide FunctionAvailabilityResolver")
        .check(classes);
  }

  @Test
  void everySqlThatReadsTheEnabledColumnOfAFunctionTableIsRegistered() throws IOException {
    Map<String, Integer> found = new TreeMap<>();
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
        int reads = 0;
        for (String statement : Files.readString(file).split(";")) {
          var literals = new StringBuilder();
          var matcher = STRING_LITERAL.matcher(statement);
          while (matcher.find()) {
            literals.append(matcher.group(1));
          }
          String sql = literals.toString();
          if (CONFIG_TABLE.matcher(sql).find() && SELECT.matcher(sql).find() && ENABLED.matcher(sql).find()) {
            reads++;
          }
        }
        if (reads > 0) {
          found.put(file.getFileName().toString(), reads);
        }
      }
    }

    assertThat(found).as("SQL de main que lee enabled de function_model_config / course_function_model_config; si"
        + " es nuevo, pasalo por FunctionAvailabilityResolver o registralo acá con su motivo")
        .isEqualTo(new TreeMap<>(SQL_READS));
  }
}
