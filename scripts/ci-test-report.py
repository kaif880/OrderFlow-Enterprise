import sys
from pathlib import Path
from xml.etree import ElementTree as ET


def write_safe_reports(destination: Path) -> None:
    reports = sorted(Path.cwd().glob('**/target/surefire-reports/TEST-*.xml'))
    if not reports:
        raise SystemExit('Surefire wrote no test result files.')

    destination.mkdir(parents=True, exist_ok=True)
    for index, source in enumerate(reports):
        suite = ET.parse(source).getroot()
        counters = {key: suite.attrib[key] for key in ('name', 'tests', 'failures', 'errors', 'skipped', 'time')}
        result = ET.Element('testsuite', counters)
        for test in suite.findall('testcase'):
            entry = ET.SubElement(result, 'testcase', {
                key: test.attrib[key] for key in ('name', 'classname', 'time') if key in test.attrib
            })
            for outcome in ('failure', 'error', 'skipped'):
                if test.find(outcome) is not None:
                    ET.SubElement(entry, outcome)
        ET.ElementTree(result).write(destination / f'TEST-{index}.xml', encoding='utf-8', xml_declaration=True)


if __name__ == '__main__':
    write_safe_reports(Path(sys.argv[1]))
