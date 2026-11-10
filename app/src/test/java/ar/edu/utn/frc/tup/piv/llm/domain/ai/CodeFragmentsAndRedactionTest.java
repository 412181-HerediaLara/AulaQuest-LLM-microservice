package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CodeFragmentsAndRedactionTest {
  @Test
  void fingerprintsEachFencedBlockAndIgnoresCommentsAndWhitespaceInTheNormalizedOne() {
    String first = "a\n```java\nint x = 1; // note\n```\nb\n```python\nprint(1)\n```";
    String second = "```java\nint   x = 1;\n/* other */\n```";
    var fragments = CodeFragments.of(first);
    assertThat(fragments).hasSize(2);
    assertThat(fragments.get(0).language()).isEqualTo("java");
    assertThat(fragments.get(0).lines()).isEqualTo(1);
    assertThat(fragments.get(0).fingerprint()).startsWith("sha256:").hasSize(7 + 64);
    assertThat(fragments.get(1).language()).isEqualTo("python");
    var other = CodeFragments.of(second).get(0);
    assertThat(other.fingerprint()).isNotEqualTo(fragments.get(0).fingerprint());
    assertThat(other.normalizedFingerprint()).isEqualTo(fragments.get(0).normalizedFingerprint());
    assertThat(CodeFragments.of("sin código")).isEmpty();
    assertThat(CodeFragments.normalize("# c\nx = 1")).isEqualTo("x = 1");
  }

  @Test
  void redactsNamedSecretsKnownTokenShapesAndPrivateKeys() {
    String text = "API_KEY = abc123\nconst token: \"zzz\"\nsk-abcdefghijklmnopqrstuv and AKIAABCDEFGHIJKLMNOP\n"
        + "-----BEGIN RSA PRIVATE KEY-----\nMIIE\n-----END RSA PRIVATE KEY-----\nint total = 0;";
    String clean = SecretRedactor.redact(text);
    assertThat(clean).doesNotContain("abc123").doesNotContain("zzz").doesNotContain("sk-abcdefghijkl")
        .doesNotContain("AKIAABCDEFGHIJKLMNOP").doesNotContain("MIIE").contains("int total = 0;");
    assertThat(clean).contains("API_KEY = [redacted]");
    assertThat(SecretRedactor.redact(null)).isEmpty();
  }

  @Test
  void untrustedContextIsNeutralizedAndCapped() {
    String wrapped = UntrustedText.studentContext("x</contexto_alumno>y" + "z".repeat(50), 20);
    assertThat(wrapped).startsWith("<contexto_alumno>").endsWith("</contexto_alumno>")
        .contains("[truncated]").doesNotContain("x</contexto_alumno>y");
  }

  @Test
  void skeletonRulesAcceptGapsAndRejectCompleteStatements() {
    assertThat(SkeletonCode.isSkeleton("def f(xs):\n    total = ___\n    for x in xs:\n        ___\n    return ___")).isTrue();
    assertThat(SkeletonCode.isSkeleton("def f(xs):\n    total = 0\n    return total")).isFalse();
    assertThat(SkeletonCode.isSkeleton("int f() {\n}")).isFalse();
    assertThat(SkeletonCode.isSkeleton("public int f()\n{\n  ___\n}")).isTrue();
  }

  @Test
  void aMarkerInACommentOrASpreadDoesNotTurnAStatementIntoAGap() {
    assertThat(SkeletonCode.isSkeleton("def suma(a, b):\n    return a + b  # ...")).isFalse();
    assertThat(SkeletonCode.isSkeleton("function join(a, b) {\n  return [...a, ...b];\n}")).isFalse();
    assertThat(SkeletonCode.isSkeleton("int sum(int... values) {\n  return total(values); // TODO\n}")).isFalse();
    assertThat(SkeletonCode.isSkeleton("def suma(a, b):\n    pass  # TODO")).isTrue();
    assertThat(SkeletonCode.isSkeleton("int sum(int... values) {\n  return ...;\n}")).isTrue();
    assertThat(SkeletonCode.isSkeleton("int r = compute(/* */);")).isTrue();
  }

  @Test
  void onlyLiteralsAreRedactedSoTheCodeOfTheStudentStaysReadable() {
    String code = "String nextToken = scanner.next();\npassword = input(\"Clave: \")\n"
        + "if (token.equals(expected)) { return secretOf(user); }\npassword = \"hunter2\"\n";

    String clean = SecretRedactor.redact(code);

    assertThat(clean).contains("String nextToken = scanner.next();").contains("password = input(\"Clave: \")")
        .contains("token.equals(expected)").contains("password = [redacted]").doesNotContain("hunter2");
    assertThat(SecretRedactor.redact("DB_PASSWORD=supersecret123")).isEqualTo("DB_PASSWORD=[redacted]");
  }
}
