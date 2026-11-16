# Corrida d: DESAFÍO de Programación II (CHALLENGE)

Contexto inicial (lo que el docente pegó): desafío "Implementá una pila con arreglo dinámico", curso "Programación II", challenge_id 7f3c2a10-5b6e-4d8a-9c1f-2e4b6a8d0c12.

## Recorrido (7 pasos de SKILL.md)

**Paso 1: qué se calibra.** Pregunta: ¿todo el curso o un desafío? Respuesta inventada: "Un desafío." Pregunté el identificador y el enunciado; el docente pegó el UUID y el enunciado. Pregunté el nivel, que faltaba: "Intermedio".

**Paso 2: cómo querés evaluar.** Respuesta inventada: "Quiero que cuide el invariante de la pila (tamaño y capacidad), que el crecimiento del arreglo no pierda elementos, y que contemple desapilar o consultar una pila vacía. No quiero que el tutor dé la implementación completa."

**Paso 3: dimensiones.** Propuse 3: `invariantes` (con niveles, peso 40), `crecimiento` (con niveles, peso 30) y `casos_borde` (sin niveles, peso 30). Respuesta inventada: "Sumá una cuarta de estilo." Respondí que el paquete pide entre 2 y 5, y que el estilo lo puedo cubrir con la descripción de las otras. Aceptó quedarse con las tres.

**Paso 4: caso propio.** Respuesta inventada: "No, me sirve con los tuyos."

**Paso 5: casos propuestos.** Tres casos del desafío:
1. LOW (invariantes 25, crecimiento 20, casos_borde 30): arreglo fijo de 10, no piensa en el undécimo elemento.
2. MEDIUM (55, 50, 45): duplica el arreglo y copia, pero no chequea qué pasa al desapilar vacío.
3. HIGH (85, 80, 75): tamaño decrementado antes de devolver, excepción en pila vacía, copia solo posiciones ocupadas.

Los turnos no mencionan notas ni niveles. El tutor sugiere sin dar la implementación completa.

**Paso 6: revisión.** Tabla de 3 casos × 3 dimensiones. Respuesta inventada: "Confirmo todo. En el caso 3 la nota de invariantes (85) la pongo yo, la leí y me parece bien." Esa nota queda `score_source` TEACHER; el resto, TARGET.

Ojo: en `golden_cases` agregué `challenge_context`, que copié de `reference/ejemplo-desafio.json`; SKILL.md no lo menciona.

**Paso 7: JSON.** `kind` CHALLENGE, `challenge_id` presente. Revisé: 3 claves, 3 casos, notas enteras, roles en todas las conversaciones.

## Resultado
Ver `d.json`. Generado en el primer intento. Se cambió una nota a pedido del docente (TEACHER); el resto es TARGET.

## Cambio de regla (B3d)
Cuando se corrió este caso, `casos_borde` quedó sin niveles, lo que la regla de entonces permitía. Desde la regla vigente, los tres niveles son obligatorios. Se **completaron** los niveles de `casos_borde` en `d.json` (bajo 25, medio 60, alto 90, con conducta y ejemplo coherentes con la dimensión). Las notas de los casos no cambiaron.
