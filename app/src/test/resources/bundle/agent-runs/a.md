# Corrida a: Programación I, estructuras de control (COURSE)

Contexto inicial (lo que el docente pegó): curso "Programación I", tema "Estructuras de control", nivel "Inicial".

## Recorrido (7 pasos de SKILL.md)

**Paso 1: qué se calibra.** Pregunta: ¿para todo el curso o para un desafío? Respuesta inventada: "Para todo el curso." El contexto ya venía completo, no pregunté más.

**Paso 2: cómo querés evaluar.** Pregunta: ¿qué esperás ver en las respuestas de tus alumnos? Respuesta inventada: "Quiero ver si intentan resolver el ejercicio con if, while y for antes de pedir ayuda, y si pueden explicar por qué su condición o su bucle hace lo que debe. Pedir el código completo sin intentar me resta autonomía. Los errores de sintaxis no me preocupan si el razonamiento está bien." Resumí en `teacher_prompt` y confirmé.

**Paso 3: dimensiones.** Propuse 2 dimensiones: `autonomia` (con niveles) y `razonamiento` (sin niveles). Pesos 50 y 50. Respuesta inventada: "Bien, pero dejá los niveles solo en autonomía; razonamiento me alcanza con la descripción."

**Paso 4: caso propio.** Pregunta: ¿querés aportar un caso real anonimizado? Respuesta inventada: "No por ahora."

**Paso 5: casos propuestos.** Tres casos, cada uno con una combinación de niveles distinta:
1. LOW / LOW (autonomía 20, razonamiento 25): pide el código del while sin intentar y no sabe qué condición lo corta.
2. MEDIUM / HIGH (autonomía 55, razonamiento 85): intenta un for, pide una pista sobre `<` vs `<=` y anticipa el último valor impreso.
3. HIGH / LOW (autonomía 85, razonamiento 30): arma if/else, lo prueba con valores y dice que anda, sin explicar el caso del 6.

**Paso 6: revisión.** Mostré la tabla. Respuesta inventada: "Confirmo todo. En el caso 3 quiero que razonamiento quede en 30 y lo tomo como mío (Docente), porque lo leí yo." Esa nota es `TEACHER` en el caso 3; el resto queda `TARGET`.

**Paso 7: JSON.** Generé `schema_version` 2, `kind` COURSE, sin `challenge_id`. Revisé a mano: 2 dimensiones con claves únicas, 3 casos, cada caso con las dos claves en `reference_scores` y `score_source`, notas entre 0 y 100, roles STUDENT y TUTOR en cada conversación.

## Resultado
Ver `a.json`. Generado en el primer intento, sin correcciones posteriores.

## Cambio de regla (B3d)
Cuando se corrió este caso, `razonamiento` quedó sin niveles, lo que la regla de entonces permitía. Desde la regla vigente, los tres niveles son obligatorios. Se **completaron** los niveles de `razonamiento` en `a.json` (bajo 25, medio 60, alto 90, con conducta y ejemplo coherentes con la dimensión). Las notas de los casos no cambiaron.
