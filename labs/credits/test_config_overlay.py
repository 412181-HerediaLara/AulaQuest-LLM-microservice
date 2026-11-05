"""Offline and Compose merge regression tests; no running service is required."""
import contextlib
import copy
import io
import json
import os
import pathlib
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import config_overlay


def baseline():
    return {'services': {'llm-service': {'image': 'synthetic:review', 'environment': {
        'SPRING_CONFIG_IMPORT': 'optional:configtree:/run/review/,classpath:approved.yaml',
        'UNRELATED_PRIVATE_VALUE': 'synthetic-not-for-output'}}}}


class ConfigOverlayTest(unittest.TestCase):
    def test_preserves_imports_order_and_does_not_copy_unrelated_configuration(self):
        original = baseline()
        saved = copy.deepcopy(original)
        overlay = config_overlay.compose_overlay(original)
        self.assertEqual(overlay['services']['llm-service']['environment'], {
            'SPRING_CONFIG_IMPORT': original['services']['llm-service']['environment']['SPRING_CONFIG_IMPORT']
            + ',' + config_overlay.PRICE_IMPORT})
        self.assertNotIn('UNRELATED_PRIVATE_VALUE', json.dumps(overlay))
        self.assertEqual(original, saved)

    def test_absent_import_and_already_prepared_import_are_explicit(self):
        config = {'services': {'llm-service': {}}}
        prepared = config_overlay.compose_overlay(config)
        self.assertEqual(prepared['services']['llm-service']['environment']['SPRING_CONFIG_IMPORT'], config_overlay.PRICE_IMPORT)
        self.assertEqual(config_overlay.compose_overlay(prepared), prepared)

    def test_ambiguous_imports_fail_closed(self):
        for value in (None, ['file:previous.yaml'], 'file:a,,file:b', 'file:a\nfile:b',
                      'optional:' + config_overlay.PRICE_IMPORT, 'file:/another/economy-prices.yaml',
                      config_overlay.PRICE_IMPORT + ',' + config_overlay.PRICE_IMPORT,
                      'https://private:synthetic@example.invalid/config', 'https://example.invalid/config?token=synthetic'):
            config = baseline()
            config['services']['llm-service']['environment']['SPRING_CONFIG_IMPORT'] = value
            with self.subTest(value=value), self.assertRaises(ValueError):
                config_overlay.compose_overlay(config)

    def test_higher_priority_overrides_are_not_silently_replaced(self):
        for setting, value in (('SPRING_APPLICATION_JSON', '{}'),
                               ('JAVA_TOOL_OPTIONS', '-Dspring.config.import=file:other.yaml'),
                               ('JDK_JAVA_OPTIONS', '-Dspring.config.location=file:other.yaml')):
            config = baseline()
            config['services']['llm-service']['environment'][setting] = value
            with self.assertRaises(ValueError):
                config_overlay.compose_overlay(config)
        config = baseline()
        config['services']['llm-service']['command'] = ['--spring.config.import=file:other.yaml']
        with self.assertRaises(ValueError):
            config_overlay.compose_overlay(config)

    def test_cli_rejects_invalid_input_without_disclosing_or_overwriting_it(self):
        with tempfile.TemporaryDirectory() as directory:
            target = pathlib.Path(directory) / 'overlay.json'
            for configuration, expected_exit in ((baseline(), None), (baseline(), 2), ({}, 2)):
                with patch('sys.argv', ['config_overlay.py', '--output', str(target)]), patch('sys.stdin', io.StringIO(json.dumps(configuration))):
                    with contextlib.redirect_stdout(io.StringIO()) as output, contextlib.redirect_stderr(io.StringIO()) as error:
                        if expected_exit:
                            with self.assertRaises(SystemExit) as failure:
                                config_overlay.main()
                            self.assertEqual(failure.exception.code, expected_exit)
                        else:
                            config_overlay.main()
                    self.assertNotIn('UNRELATED_PRIVATE_VALUE', output.getvalue() + error.getvalue())
            self.assertIn(config_overlay.PRICE_IMPORT, target.read_text(encoding='utf-8'))

    def test_real_compose_preserves_an_existing_import_and_rejects_missing_mount_source(self):
        mount = pathlib.Path(__file__).with_name('compose.economy.yaml')
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            base = baseline()
            for name, content in (('base.json', base), ('imports.json', config_overlay.compose_overlay(base))):
                (root / name).write_text(json.dumps(content), encoding='utf-8')
            env = {'LLM_ECONOMY_PRICES_FILE': str(root / 'prices.yaml')}
            environment = {**os.environ, **env}
            command = ['docker', 'compose', '-p', 'llm-service', '-f', str(root / 'base.json'),
                       '-f', str(mount), '-f', str(root / 'imports.json'), 'config', '--format', 'json']
            result = subprocess.run(command, env=environment, capture_output=True, text=True, check=True)
            composed = json.loads(result.stdout)
            self.assertEqual(composed['services']['llm-service']['environment']['SPRING_CONFIG_IMPORT'],
                             config_overlay.compose_overlay(base)['services']['llm-service']['environment']['SPRING_CONFIG_IMPORT'])
            self.assertEqual(composed['services']['llm-service']['image'], 'synthetic:review')
            environment['LLM_ECONOMY_PRICES_FILE'] = ''
            self.assertNotEqual(subprocess.run(command, env=environment, capture_output=True).returncode, 0)
