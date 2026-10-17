#!/usr/bin/env bash
# Prueba cruzada del diccionario de chat contra el corpus de llm-service (contrato D-9), con el codigo REAL de
# chat: compila sus clases de la Capa 1 desde un checkout de tpi-notifications y las corre sobre el corpus.
#
# Uso:
#   scripts/moderacion/prueba-cruzada-java/correr.sh <ruta-a-tpi-notifications> [dir-salida]
#
# Requiere JDK 21 y las dependencias de tpi-notifications en ~/.m2 (alcanza con haber compilado ese repo una
# vez con ./mvnw). Toma las migraciones del diccionario del checkout que se le pasa, en el orden de version.
# Sale con codigo 1 si hay escapes o bloqueos indebidos (las dos metas de D-9 son 0).
set -euo pipefail

AQUI="$(cd "$(dirname "$0")" && pwd)"
RAIZ="$(cd "$AQUI/../../.." && pwd)"
NOTIF="${1:?Uso: correr.sh <ruta-a-tpi-notifications> [dir-salida]}"
SALIDA="${2:-$AQUI/salida}"
M2="${M2_REPO:-$HOME/.m2/repository}"

# En Windows (Git Bash) el classpath va con ';' y con rutas de Windows, que javac sí entiende.
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";"; ruta() { cygpath -w "$1"; } ;; *) SEP=":"; ruta() { echo "$1"; } ;; esac

jar_mas_nuevo() {  # $1 = carpeta del artefacto en ~/.m2
  local version
  version="$(ls "$M2/$1" | grep -v '\.xml$' | sort -V | tail -1)"
  ruta "$(ls "$M2/$1/$version"/*.jar | grep -v -- '-sources\|-javadoc' | head -1)"
}

CP=""
for artefacto in org/springframework/spring-context org/springframework/spring-beans org/springframework/spring-core \
                 org/springframework/data/spring-data-jpa org/springframework/data/spring-data-commons \
                 jakarta/annotation/jakarta.annotation-api jakarta/persistence/jakarta.persistence-api; do
  CP="$CP${CP:+$SEP}$(jar_mas_nuevo "$artefacto")"
done
LOMBOK="$(jar_mas_nuevo org/projectlombok/lombok)"

FUENTES="$NOTIF/notificaciones/src/main/java/com/utn/socialnotifications/chat/moderation"
MIGRACIONES="$NOTIF/notificaciones/src/main/resources/db/migration"
CLASES=(service/TextNormalizationService.java service/TextNormalizationServiceImpl.java
        service/AhoCorasickAutomaton.java service/LexicalFilterService.java service/LexicalFilterServiceImpl.java
        dto/LexicalFilterResult.java model/LocalFilterStatus.java model/TermCategory.java
        model/ModerationDictionaryTerm.java repository/ModerationDictionaryRepository.java)

COMPILADO="$(mktemp -d)"
trap 'rm -rf "$COMPILADO"' EXIT
ARCHIVOS=()
for c in "${CLASES[@]}"; do ARCHIVOS+=("$(ruta "$FUENTES/$c")"); done
javac -nowarn -proc:full -encoding UTF-8 -cp "$CP$SEP$LOMBOK" -processorpath "$LOMBOK" -d "$(ruta "$COMPILADO")" \
  "${ARCHIVOS[@]}" "$(ruta "$AQUI/PruebaCruzadaDiccionario.java")"

# Migraciones que tocan el diccionario, ordenadas por numero de version (V23 < V37 < V39 ...).
mapfile -t SQL < <(grep -l "chat_moderation_dictionary" "$MIGRACIONES"/V*.sql \
  | awk -F'/' '{n=$NF; sub(/^V/,"",n); sub(/__.*/,"",n); print n"\t"$0}' | sort -n | cut -f2)
echo "Migraciones del diccionario: $(for f in "${SQL[@]}"; do basename "$f" | cut -d_ -f1; done | tr '\n' ' ')"

mkdir -p "$SALIDA"
CORPUS="$RAIZ/app/src/main/resources/moderation/seed"
SQL_ARGS=()
for f in "${SQL[@]}"; do SQL_ARGS+=("$(ruta "$f")"); done
java -Dfile.encoding=UTF-8 -cp "$(ruta "$COMPILADO")$SEP$CP" PruebaCruzadaDiccionario "$(ruta "$SALIDA")" \
  "$(ruta "$CORPUS/calibration-set.jsonl")" "$(ruta "$CORPUS/golden-set.jsonl")" "$(ruta "$AQUI/probes.txt")" \
  "${SQL_ARGS[@]}"

awk -F'\t' '
  NR > 1 && $1 != "probe" {
    total++
    if ($6 == "SUSPECT") llegan++
    if ($3 == "true"  && $6 == "ALLOWED")       escapes++
    if ($3 == "false" && $6 == "BLOCKED_LOCAL") indebidos++
    if ($3 == "true"  && $4 == "ALTA" && $6 == "BLOCKED_LOCAL") altaLocal++
  }
  END {
    printf "Corpus: %d casos | llegan a llm-service: %d | escapes: %d | bloqueos indebidos: %d | HIGH bloqueados localmente: %d\n",
           total, llegan, escapes, indebidos, altaLocal
    if (escapes + indebidos > 0) { print "D-9 NO se cumple (las dos metas son 0). Detalle en result.tsv"; exit 1 }
    print "D-9 se cumple."
  }' "$SALIDA/result.tsv"
