-- V85__moderation_corpus_second_annotation.sql
-- MOD-H09 (EP-08): el corpus de moderación guarda la etiqueta del segundo anotador de los casos
-- dudosos (campo second_annotation de los .jsonl). Alimenta el acuerdo entre anotadores (kappa de
-- Cohen) que el CI recalcula desde los archivos. Es opcional y de solo lectura para el ADMIN: la
-- API la conserva, la muestra y la exporta, pero no la edita.

ALTER TABLE llm.moderation_corpus_cases
  ADD COLUMN second_annotation VARCHAR(5)
    CHECK (second_annotation IN ('BAJA', 'MEDIA', 'ALTA'));
