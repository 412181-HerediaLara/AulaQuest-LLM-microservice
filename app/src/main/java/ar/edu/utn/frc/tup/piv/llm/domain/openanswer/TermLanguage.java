package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.Set;

// Idiomas que distingue el corrector sin IA (registro 2026-11-07), cada uno con
// sus palabras vacías ya normalizadas (minúsculas, sin tildes). El español usa
// la lista de AnswerTerms, la misma del tutor, así un texto en español se
// corrige exactamente igual que antes.
/** Idioma de un texto para el corrector sin IA, con sus palabras vacías. */
public enum TermLanguage {

  /** Español: la lista de {@link AnswerTerms}. */
  ES(Set.of()),

  /** Inglés. */
  EN(Set.of(
      "a", "about", "after", "all", "also", "an", "and", "any", "are", "as", "at", "be", "because",
      "been", "before", "being", "between", "both", "but", "by", "can", "could", "did", "do", "does",
      "each", "for", "from", "had", "has", "have", "he", "her", "his", "how", "if", "in", "into", "is",
      "it", "its", "more", "most", "no", "not", "of", "on", "only", "or", "other", "our", "out", "over",
      "same", "she", "should", "so", "some", "such", "than", "that", "the", "their", "them", "then",
      "there", "these", "they", "this", "those", "through", "to", "too", "under", "up", "very", "was",
      "we", "were", "what", "when", "where", "which", "while", "who", "why", "will", "with", "would",
      "you", "your")),

  /** Portugués. */
  PT(Set.of(
      "a", "ao", "aos", "as", "ate", "cada", "com", "como", "da", "das", "de", "dela", "dele", "depois",
      "do", "dos", "e", "ela", "elas", "ele", "eles", "em", "entre", "era", "essa", "essas", "esse",
      "esses", "esta", "estao", "estas", "este", "estes", "eu", "foi", "ha", "isso", "isto", "ja", "la",
      "las", "lhe", "lhes", "lo", "los", "mais", "mas", "me", "mesmo", "muito", "na", "nao", "nas", "nem",
      "no", "nos", "num", "numa", "o", "onde", "os", "ou", "para", "pela", "pelas", "pelo", "pelos",
      "pode", "por", "porque", "qual", "quais", "quando", "que", "sao", "se", "seja", "sejam", "sem",
      "ser", "seu", "seus", "so", "sobre", "sua", "suas", "tambem", "tem", "ter", "toda", "todo", "todos",
      "um", "uma", "umas", "uns"));

  /** Palabras vacías propias; vacío en el español, que usa las de AnswerTerms. */
  private final Set<String> stopwords;

  TermLanguage(Set<String> stopwordsParam) {
    this.stopwords = stopwordsParam;
  }

  /** @param word palabra ya normalizada
   * @return si es una palabra vacía de este idioma */
  public boolean isStopword(String word) {
    return this == ES ? AnswerTerms.isStopword(word) : stopwords.contains(word);
  }
}
