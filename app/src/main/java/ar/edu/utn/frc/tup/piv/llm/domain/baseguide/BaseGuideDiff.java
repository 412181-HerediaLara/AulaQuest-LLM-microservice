package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

import java.util.ArrayList;
import java.util.List;

/** Diferencias línea por línea entre dos versiones de la guía. */
public final class BaseGuideDiff {
  private BaseGuideDiff() { }

  /** Tipo de una línea del resultado. */
  public enum Kind {
    /** Está en las dos versiones. */
    SAME,
    /** Solo está en la versión nueva. */
    ADDED,
    /** Solo estaba en la versión vieja. */
    REMOVED
  }

  /** @param kind si la línea se mantiene, se agregó o se quitó
   * @param text texto de la línea */
  public record Line(Kind kind, String text) { }

  /**
   * @param from texto de la versión base
   * @param to texto de la versión nueva
   * @return las líneas del recorrido, con la subsecuencia común más larga como
   *     "iguales"
   */
  public static List<Line> between(String from, String to) {
    String[] a = BaseGuideHash.normalize(from).split("\n", -1);
    String[] b = BaseGuideHash.normalize(to).split("\n", -1);
    int[][] common = new int[a.length + 1][b.length + 1];
    for (int i = a.length - 1; i >= 0; i--) {
      for (int j = b.length - 1; j >= 0; j--) {
        common[i][j] = a[i].equals(b[j]) ? common[i + 1][j + 1] + 1 : Math.max(common[i + 1][j], common[i][j + 1]);
      }
    }
    List<Line> lines = new ArrayList<>();
    int i = 0;
    int j = 0;
    while (i < a.length && j < b.length) {
      if (a[i].equals(b[j])) {
        lines.add(new Line(Kind.SAME, a[i++]));
        j++;
      } else if (common[i + 1][j] >= common[i][j + 1]) {
        lines.add(new Line(Kind.REMOVED, a[i++]));
      } else {
        lines.add(new Line(Kind.ADDED, b[j++]));
      }
    }
    while (i < a.length) {
      lines.add(new Line(Kind.REMOVED, a[i++]));
    }
    while (j < b.length) {
      lines.add(new Line(Kind.ADDED, b[j++]));
    }
    return List.copyOf(lines);
  }
}
