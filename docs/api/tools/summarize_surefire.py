"""Summarize all nested Maven Surefire XML reports without assuming a fixed test count."""
import os
import sys
from collections import defaultdict
from pathlib import Path
from xml.etree import ElementTree


def summarize(root: Path):
    modules = defaultdict(lambda: {'suites': 0, 'tests': 0, 'failures': 0, 'errors': 0, 'skipped': 0})
    malformed = []
    for report in sorted((root / 'backend').rglob('TEST-*.xml'), key=lambda path: path.relative_to(root).as_posix()):
        try:
            document = ElementTree.parse(report).getroot()
        except (ElementTree.ParseError, OSError):
            malformed.append(report.relative_to(root).as_posix())
            continue
        module_parts = report.relative_to(root / 'backend').parts
        target_index = module_parts.index('target')
        module = '/'.join(module_parts[:target_index])
        suites = [document] if document.tag == 'testsuite' else list(document.iter('testsuite'))
        for suite in suites:
            aggregate = modules[module]
            aggregate['suites'] += 1
            for field in ('tests', 'failures', 'errors', 'skipped'):
                aggregate[field] += int(suite.attrib.get(field, '0'))
    totals = {field: sum(values[field] for values in modules.values()) for field in ('suites', 'tests', 'failures', 'errors', 'skipped')}
    return {'modules': dict(sorted(modules.items())), 'totals': totals, 'malformedReports': malformed}


def render(report):
    totals = report['totals']
    lines = [
        '### Maven Surefire test summary',
        '',
        '| Module | Suites | Tests | Failures | Errors | Skipped |',
        '| --- | ---: | ---: | ---: | ---: | ---: |',
    ]
    for name, values in report['modules'].items():
        lines.append(f"| {name} | {values['suites']} | {values['tests']} | {values['failures']} | {values['errors']} | {values['skipped']} |")
    if not report['modules']:
        lines.append('| No Surefire reports found | 0 | 0 | 0 | 0 | 0 |')
    lines.extend([
        '',
        f"Total: **{totals['tests']} tests**, {totals['failures']} failures, {totals['errors']} errors, {totals['skipped']} skipped across {totals['suites']} suites.",
    ])
    if report['malformedReports']:
        lines.extend(['', 'Malformed Surefire XML:', *[f'- `{path}`' for path in report['malformedReports']]])
    if not report['modules']:
        lines.extend(['', 'No XML report was produced. Check the Maven step output; this summary does not imply success.'])
    return '\n'.join(lines) + '\n'


def exit_code(report):
    return 1 if report['malformedReports'] or not report['modules'] else 0


def main():
    root = Path(__file__).resolve().parents[3]
    report = summarize(root)
    summary = render(report)
    print(summary, end='')
    summary_path = os.environ.get('GITHUB_STEP_SUMMARY')
    if summary_path:
        with open(summary_path, 'a', encoding='utf-8') as stream:
            stream.write(summary)
    return exit_code(report)


if __name__ == '__main__':
    sys.exit(main())
