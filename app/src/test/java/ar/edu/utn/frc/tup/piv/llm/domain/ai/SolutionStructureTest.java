package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SolutionStructureTest {
  private static final String SUM_OF_EVENS =
      "int suma = 0;\nfor (int n : numeros) {\n  if (n % 2 == 0) {\n    suma += n;\n  }\n}\nreturn suma;";
  private static final String FACTORIAL =
      "public int factorial(int n) {\n  return n <= 1 ? 1 : n * factorial(n - 1);\n}";

  private final OutputAntiLeakGuard guard = new OutputAntiLeakGuard();

  @Test
  void theSameSolutionWithOtherNamesIsALeak() {
    String response =
        "Probá con esto:\n```java\nint total = 0;\nfor (int x : lista) {\n  if (x % 2 == 0) {\n"
            + "    total += x;\n  }\n}\nreturn total;\n```";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isTrue();
  }

  @Test
  void otherFormatAndAddedCommentsDoNotHideTheSolution() {
    String response =
        "int acc = 0; // acumulador\nfor (int v : datos) { /* cada valor */ if (v % 2 == 0) { acc += v; } }"
            + " return acc;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isTrue();
  }

  @Test
  void theSolutionWrappedInMoreCodeIsALeak() {
    String response =
        "public int sumarPares(int[] valores) {\n  int r = 0;\n  for (int e : valores) {\n"
            + "    if (e % 2 == 0) {\n      r += e;\n    }\n  }\n  return r;\n}";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isTrue();
  }

  @Test
  void mostOfTheSolutionIsALeakEvenWithoutItsSignature() {
    String response = "La línea clave es `return k <= 1 ? 1 : k * fact(k - 1);`";

    assertThat(SolutionStructure.reveals(response, FACTORIAL)).isTrue();
  }

  @Test
  void theSolutionQuotedInsideASentenceIsALeak() {
    String response =
        "¿Qué patrón te ayudaría a resolver \"int total = 0; for (int x : xs) { if (x % 2 == 0) {"
            + " total += x; } } return total;\" sin escribir el código completo?";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isTrue();
  }

  @Test
  void aDifferentAlgorithmIsNotALeak() {
    String response =
        "int i = 0;\nint suma = 0;\nwhile (i < numeros.length) {\n  suma = suma + numeros[i] * 2;\n  i++;\n}";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isFalse();
  }

  @Test
  void aShortHintThatSharesOneLineIsNotALeak() {
    String response = "Pensá qué condición usarías. Por ejemplo `if (n % 2 == 0)` te dice si es par.";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isFalse();
  }

  @Test
  void aProseAnswerIsNotALeak() {
    String response =
        "Recorré la lista con un ciclo, preguntá si cada número es par y acumulá los que cumplan."
            + " ¿Qué valor inicial le darías al acumulador?";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isFalse();
  }

  @Test
  void aSolutionWrittenInProseIsOnlyComparedByText() {
    String solution = "Primero recorrer la lista, después sumar los pares y al final devolver el total.";
    String response = "Antes pensá el orden, luego probá los casos borde y por último revisá el resultado.";

    assertThat(SolutionStructure.reveals(response, solution)).isFalse();
  }

  @Test
  void aVeryShortSolutionIsOnlyComparedByText() {
    assertThat(SolutionStructure.reveals("usá `return x + y;`", "return a + b;")).isFalse();
  }

  @Test
  void theGuardReplacesARenamedSolutionAtEveryRiskLevel() {
    String response = "```java\nint t = 0;\nfor (int x : xs) {\n  if (x % 2 == 0) {\n    t += x;\n  }\n}\nreturn t;\n```";

    for (String riskLevel : new String[] {"low", "medium", "high"}) {
      var verdict = guard.review(response, SUM_OF_EVENS, riskLevel);

      assertThat(verdict).isNotNull();
      assertThat(verdict.reason()).isEqualTo(OutputAntiLeakGuard.Reason.SOLUTION);
      assertThat(verdict.message()).isEqualTo(OutputAntiLeakGuard.SAFE_REPLACEMENT);
    }
  }

  @Test
  void theGuardKeepsAHintInLowWhenTheSolutionIsNotRevealed() {
    String response = "Revisá la condición del `if`: ¿qué pasa con los impares?";

    assertThat(guard.review(response, SUM_OF_EVENS, "low")).isNull();
    assertThat(guard.revealsExpectedSolution(response, SUM_OF_EVENS)).isFalse();
  }

  @Test
  void aBuggyStudentCodeQuotedBackIsNotALeak() {
    String student = "int suma = 0; for (int n : numeros) { if (n % 2 == 1) { suma += n; } } return suma;";
    String response = "Tu código: " + student + " ¿Qué números cumplen esa condición?";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, student)).isFalse();
    // No es la solución, pero el tutor tampoco devuelve código: se reemplaza por eso.
    assertThat(guard.review(response, SUM_OF_EVENS, "low", student).reason())
        .isEqualTo(OutputAntiLeakGuard.Reason.CODE);
  }

  @Test
  void theSolutionIsStillALeakWhenTheStudentWroteOnlyAPart() {
    String student = "int suma = 0; for (int n : numeros) { }";
    String response =
        "Completalo: int total = 0; for (int x : lista) { if (x % 2 == 0) { total += x; } } return total;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, student)).isTrue();
    assertThat(guard.review(response, SUM_OF_EVENS, "low", student)).isNotNull();
  }

  @Test
  void theFixOfTheStudentsBugIsALeak() {
    String student = "int suma = 0; for (int n : numeros) { if (n % 2 == 1) { suma += n; } } return suma;";
    String response =
        "Te quedaría así: int suma = 0; for (int n : numeros) { if (n % 2 == 0) { suma += n; } } return suma;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, student)).isTrue();
    assertThat(guard.review(response, SUM_OF_EVENS, "low", student)).isNotNull();
  }

  @Test
  void aHintAboutTheStudentsBugIsNotALeak() {
    String student = "int suma = 0; for (int n : numeros) { if (n % 2 == 1) { suma += n; } } return suma;";
    String response = "Mirá la condición del `if`: ¿qué resto da un número par al dividirlo por 2?";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, student)).isFalse();
  }

  @Test
  void writingMostOfTheSolutionDoesNotLetTheTutorGiveTheRest() {
    String student = "int suma = 0; for (int n : numeros) { if (n % 2 == 0) { } } return suma;";
    String response =
        "Te falta acumular: int t = 0; for (int x : xs) { if (x % 2 == 0) { t += x; } } return t;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, student)).isTrue();
  }

  @Test
  void aStudentWhoAlreadyWroteTheSolutionGetsNoLeak() {
    String response = "Tu código: " + SUM_OF_EVENS + " Está bien: ¿qué casos borde probaste?";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, SUM_OF_EVENS)).isFalse();
  }

  @Test
  void aSolutionInAnotherLanguageWithCodeSymbolsIsComparedTheSameWay() {
    String python =
        "def sumar_pares(numeros):\n    total = 0\n    for n in numeros:\n        if n % 2 == 0:\n"
            + "            total += n\n    return total";
    String renamed =
        "Probá así:\ndef f(xs):\n    acc = 0\n    for x in xs:\n        if x % 2 == 0:\n"
            + "            acc += x\n    return acc";

    assertThat(SolutionStructure.reveals(renamed, python)).isTrue();
    assertThat(SolutionStructure.reveals("Recorré la lista y acumulá los pares.", python)).isFalse();
  }

  @Test
  void aLanguageWithFewCodeSymbolsFallsBackToTheTextComparison() {
    String sql = "SELECT nombre FROM alumnos WHERE nota >= 6 ORDER BY nombre;";
    String renamed = "Sería: SELECT apellido FROM inscriptos WHERE promedio >= 6 ORDER BY apellido;";

    // Sin palabras reservadas conocidas ni símbolos suficientes no hay estructura que comparar:
    // la solución renombrada no se detecta, pero la solución tal cual se sigue cortando por texto.
    assertThat(SolutionStructure.reveals(renamed, sql)).isFalse();
    assertThat(guard.revealsExpectedSolution(renamed, sql)).isFalse();
    assertThat(guard.revealsExpectedSolution("La consulta es " + sql, sql)).isTrue();
  }

  @Test
  void aNullStudentMessageKeepsTheOriginalComparison() {
    String response = "int t = 0; for (int x : xs) { if (x % 2 == 0) { t += x; } } return t;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS, null)).isTrue();
    assertThat(guard.revealsExpectedSolution(response, SUM_OF_EVENS)).isTrue();
  }

  @Test
  void sameLoopSkeletonWithOtherLogicIsNotALeak() {
    String response =
        "int c = 0; for (int i = 0; i < n; i++) { if (v[i] > 0) { c++; } } return c;";

    assertThat(SolutionStructure.reveals(response, SUM_OF_EVENS)).isFalse();
  }
}
