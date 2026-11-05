"""Offline preflight: preserve Compose's effective Spring imports in a reviewed overlay.

Read resolved Compose JSON from stdin, never log it. Write only the combined import
to a NEW external file; no Docker, database or container operation is available.
"""
import argparse
import json
import pathlib
import re
import sys

PRICE_IMPORT = 'file:/etc/llm/economy-prices.yaml'


def compose_overlay(configuration):
    """Reject ambiguous higher-priority settings instead of guessing their precedence."""
    service = configuration['services']['llm-service']
    environment = service.get('environment', {})
    if not isinstance(environment, dict):
        raise ValueError('resolved Compose environment must be a mapping')
    if environment.get('SPRING_APPLICATION_JSON'):
        raise ValueError('SPRING_APPLICATION_JSON requires a separate configuration review')
    for setting in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JAVA_OPTS', 'command', 'entrypoint'):
        value = service.get(setting) if setting in ('command', 'entrypoint') else environment.get(setting)
        text = json.dumps(value).lower()
        if 'spring.config' in text or 'spring_config' in text or 'spring.application.json' in text:
            raise ValueError('higher-priority Spring configuration requires a separate review')
    current = environment.get('SPRING_CONFIG_IMPORT', '')
    if not isinstance(current, str) or any(ord(c) < 32 for c in current):
        raise ValueError('imports must be explicit single-line strings, never inherited values')
    if re.search(r'://[^/,\s]*@', current) or '?' in current:
        raise ValueError('credential-bearing or parameterized imports cannot be copied')
    locations = [part.strip() for part in current.split(',')] if current else []
    if any(not part for part in locations):
        raise ValueError('empty import location requires a separate review')
    matches = [part for part in locations if 'economy-prices.yaml' in part]
    if matches and matches != [PRICE_IMPORT]:
        raise ValueError('incompatible or duplicate economic import')
    combined = current if matches else current + (',' if current else '') + PRICE_IMPORT
    return {'services': {'llm-service': {'environment': {'SPRING_CONFIG_IMPORT': combined}}}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=pathlib.Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    repository = pathlib.Path(__file__).resolve().parents[2]
    if output.is_relative_to(repository):
        parser.error('the generated operational overlay must remain outside the repository')
    try:
        overlay = compose_overlay(json.load(sys.stdin))
        # Never overwrite a previously reviewed file, even on a repeated preflight.
        with output.open('x', encoding='utf-8') as destination:
            destination.write(json.dumps(overlay, indent=2) + '\n')
    except (ValueError, TypeError, KeyError, OSError):
        parser.error('preflight rejected: incompatible configuration, invalid input or output file')
    print(json.dumps({'generated': True, 'shared_writes': False}))


if __name__ == '__main__':
    main()
