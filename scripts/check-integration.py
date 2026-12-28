"""Ein grüner CI-Build muss die Datenbank- und Vokabulartests tatsächlich ausführen."""
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]


def pruefe(modul, klasse):
    berichte = ROOT / "modules" / modul / "target/surefire-reports"
    (datei,) = berichte.glob(f"TEST-*.{klasse}.xml")
    suite = ElementTree.parse(datei).getroot()
    faelle = suite.findall("testcase")
    if not faelle or any(fall.find(tag) is not None for fall in faelle for tag in ("skipped", "failure", "error")):
        raise SystemExit(f"{klasse} wurde nicht vollständig und erfolgreich ausgeführt.")
    print(f"{klasse} mit {len(faelle)} erfolgreichen Testfällen.")


if __name__ == "__main__":
    pruefe("common", "BertWordPieceTokenizerTest")
    pruefe("common", "MysqlEchtIntegrationTest")
    pruefe("velocity", "MysqlMigrationEchtTest")
    pruefe("velocity", "ModerationsSpeicherMysqlTest")
