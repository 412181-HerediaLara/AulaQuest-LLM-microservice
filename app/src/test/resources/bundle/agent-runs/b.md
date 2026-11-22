# Corrida b: Base de datos, normalización (COURSE)

Contexto inicial (lo que el docente pegó): curso "Base de datos", tema "Normalización", nivel "Intermedio".

## Recorrido (7 pasos de SKILL.md)

**Paso 1: qué se calibra.** Pregunta: ¿todo el curso o un desafío? Respuesta inventada: "Todo el curso." Contexto completo, no pregunté más.

**Paso 2: cómo querés evaluar.** Respuesta inventada: "Me importa sobre todo la precisión conceptual: que usen bien dependencia funcional, clave candidata y las formas normales de 1FN a 3FN, sin mezclarlas. Que lleguen a la respuesta correcta pesa menos que cómo la justifican. No quiero que el tutor dé el esquema normalizado completo."

**Paso 3: dimensiones.** Propuse `precision_conceptual` (con niveles, peso 60) y `aplicacion` (peso 40, sin niveles). Respuesta inventada: "Ok, pero que aplicacion también tenga la nota de referencia, aunque sea sin niveles." Lo dejé con `reference_scores` en los casos, sin `levels`.

**Paso 4: caso propio.** Respuesta inventada: "Sí. Un caso con una tabla Pedidos que tiene clave primaria, pero la dirección del cliente depende del cliente, no del pedido." Lo cargué como caso 1 con `score_source` TEACHER en `precision_conceptual` (le puse 40, que yo no tenía en el rango medio) y TARGET en `aplicacion`.

**Paso 5: casos propuestos.** Cuatro casos en total (uno del docente más tres generados):
1. Caso del docente (MEDIUM, precisión 40 TEACHER, aplicación 20 TARGET): la dirección depende del cliente.
2. LOW (precisión 25, aplicación 30): alumno que confunde 1FN con 2FN y propone una clave incompleta.
3. HIGH (precisión 85, aplicación 45): clave compuesta (alumno, materia), dependencia parcial bien identificada.
4. MEDIUM (precisión 55, aplicación 80): Empleado con código postal que determina ciudad; propone separar la tabla.

Revisé que ningún turno dijera nota, "bajo", "medio", "alto" ni el nombre de la rúbrica.

**Paso 6: revisión.** Tabla de 4 casos × 2 dimensiones. Respuesta inventada: "Confirmo todo, pero dejá el caso 1 como lo puse yo, con 40." Mantuve TEACHER en ese caso.

**Paso 7: JSON.** `kind` COURSE, sin `challenge_id`. Revisé: 2 claves únicas, 4 casos dentro del rango 3-5, notas enteras, roles en todas las conversaciones.

## Resultado
Ver `b.json`. Generado en el primer intento, sin correcciones posteriores.

## Cambio de regla (B3d)
Cuando se corrió este caso, `aplicacion` quedó sin niveles, lo que la regla de entonces permitía. Desde la regla vigente, los tres niveles son obligatorios. Se **completaron** los niveles de `aplicacion` en `b.json` (bajo 25, medio 60, alto 90, con conducta y ejemplo coherentes con la dimensión). Las notas de los casos no cambiaron.
