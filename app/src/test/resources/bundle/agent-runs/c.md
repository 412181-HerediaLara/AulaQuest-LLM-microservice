# Corrida c: Programación III, patrones de diseño (COURSE)

Contexto inicial (lo que el docente pegó): curso "Programación III", tema "Patrones de diseño", nivel "Avanzado".

## Recorrido (7 pasos de SKILL.md)

**Paso 1: qué se calibra.** Respuesta inventada: "Todo el curso." Contexto completo.

**Paso 2: cómo querés evaluar.** Respuesta inventada: "Quiero que elijan el patrón según el problema y no por moda, que expliquen qué gana y qué cuesta esa elección, y que nombren bien las clases y sus responsabilidades. Nombrar un patrón sin justificarlo no alcanza para un puntaje alto."

**Paso 3: dimensiones.** Propuse 4 dimensiones. Los pesos que puse suman 90 a propósito, para que el paso de normalización se pruebe. Respuesta inventada del docente: "Dejalo así con los pesos que pusiste." (El docente no pidió cambios; la plataforma debería normalizar y avisar.) Sin niveles en ninguna dimensión.

**Paso 4: caso propio.** Respuesta inventada: "No, gracias."

**Paso 5: casos propuestos.** Tres casos, cada uno con una combinación de desempeño distinta:
1. LOW en todas (25/20/30/25): elige Singleton por costumbre para notificaciones y no sabe qué clase hace.
2. MEDIUM en todas (55/50/45/60): Template Method para reportes; separa la parte que cambia.
3. HIGH en todas (85/80/75/85): Strategy para descuentos, compara con un if y reconoce el costo de las clases.

Nota de mi lado: los tres casos son LOW, MEDIUM y HIGH en todas las dimensiones; no repito combinaciones.

**Paso 6: revisión.** Tabla de 3 casos × 4 dimensiones. Respuesta inventada: "Confirmo."

**Paso 7: JSON.** `kind` COURSE. Revisé: 4 claves únicas (≤10), pesos 35/25/20/10 (suman 90), 3 casos, todas las claves en `reference_scores` y `score_source`.

## Resultado
Ver `c.json`. Generado en el primer intento. Lo que el validador debería avisar: `WEIGHTS_NORMALIZED`.

## Cambio de regla (B3d)
Cuando se corrió este caso, las 4 dimensiones quedaron sin niveles, lo que la regla de entonces permitía. Desde la regla vigente, los tres niveles son obligatorios. Se **completaron** los niveles de `eleccion_patron`, `justificacion`, `costos_alternativas` y `nombres` en `c.json` (bajo 25, medio 60, alto 90, con conducta y ejemplo coherentes con cada dimensión). Los pesos y las notas de los casos no cambiaron.
