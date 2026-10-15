# Alcance de la rama: ciclo de calibración

> **Rama:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`
> **Estado:** vigente desde 2026-10-11, definido por el dueño de la rama.

## 1. Alcance

Esta rama cubre **el ciclo de calibración y sus agregados**. Todo lo demás de `develop` (seguridad, evaluador, tutor, moderador, RAG, etc.) queda **fuera de alcance y no se toca**.

## 2. Ciclo de calibración (dentro de alcance)

1. Cargar una API key eligiendo proveedor y pegándola. Queda cifrada en PostgreSQL y solo se descifra dentro del AI Gateway interno.
2. Elegir el modelo y habilitarlo como candidato.
3. Agregar Golden Set, rúbrica y skill.
4. Elegir curso o desafío.
5. Probar la calibración. Si pasa PAR-14 se aprueba:
   - MAE final ≤ 5.
   - Error individual máximo por caso y dimensión ≤ 10.

Referencia de criterios: `docs/03-capacidades-de-ia/golden-set-y-calibracion/02-especificacion-funcional.md` §10.

## 3. Fuera de alcance

Lo que ocurre con una calibración aprobada lo consumen otros componentes, y **no forma parte de esta rama**:

- **Evaluador:** corrige el uso de IA de los intentos.
- **Moderador:** modera.
- **Tutor:** ayuda al alumno.

No se modifica su código ni su lógica, aunque la calibración aprobada sea su entrada.

## 4. Regla de trabajo

Antes de proponer o implementar un cambio, ubicarlo dentro del ciclo de calibración del punto 2. Si una tarea toca evaluador, tutor, moderador, RAG o seguridad, se consulta antes de hacer nada.
