#!/usr/bin/env bash
# Ausschließlich eine eigene, kurzlebige Testdatenbank verwenden. Die Tests leeren Tabellen.
set -euo pipefail
export PUNISH_IT_HOST=127.0.0.1 PUNISH_IT_DB=punish_it PUNISH_IT_USER=punish_it PUNISH_IT_NODDL_USER=leser
root_password=$(openssl rand -hex 24)
PUNISH_IT_PASSWORD=$(openssl rand -hex 24)
PUNISH_IT_NODDL_PASSWORD=$(openssl rand -hex 24)
export PUNISH_IT_PASSWORD PUNISH_IT_NODDL_PASSWORD
for value in "$root_password" "$PUNISH_IT_PASSWORD" "$PUNISH_IT_NODDL_PASSWORD"; do
  if [[ ${GITHUB_ACTIONS:-} == true ]]; then echo "::add-mask::$value"; fi
done
# Die Migrationstests erzeugen temporäre Trigger. Die isolierte Instanz braucht
# keine Replikation und der Testbenutzer erhält keine globalen Rechte.
container=$(docker run --detach --rm --publish 127.0.0.1::3306 \
  -e MYSQL_ROOT_PASSWORD="$root_password" -e MYSQL_DATABASE="$PUNISH_IT_DB" \
  -e MYSQL_USER="$PUNISH_IT_USER" -e MYSQL_PASSWORD="$PUNISH_IT_PASSWORD" mysql:8.4 --skip-log-bin)
trap 'docker rm -f "$container" >/dev/null' EXIT
PUNISH_IT_PORT=$(docker port "$container" 3306/tcp | cut -d: -f2)
export PUNISH_IT_PORT
# Die Initialisierung startet zunächst einen temporären Server ohne TCP.
mysql_admin() {
  docker exec -i -e MYSQL_PWD="$root_password" "$container" mysql --protocol=tcp -h127.0.0.1 -uroot "$PUNISH_IT_DB" "$@"
}
for attempt in {1..60}; do
  if mysql_admin -e 'SELECT 1' </dev/null 2>/dev/null; then break; fi
  sleep 2
done
mysql_admin <<SQL
CREATE USER 'leser'@'%' IDENTIFIED BY '$PUNISH_IT_NODDL_PASSWORD';
GRANT SELECT ON punish_it.* TO 'leser'@'%';
SQL
unset root_password value
# Nur das geprüfte Vokabular wird im temporären Verzeichnis des Runners abgelegt.
export PUNISH_CHATFILTER_VOCAB="$RUNNER_TEMP/punish-vocab.txt"
curl --fail --silent --show-error --location --proto '=https' --retry 3 --max-time 60 \
  https://huggingface.co/ankekat1000/toxic-bert-german/resolve/main/vocab.txt -o "$PUNISH_CHATFILTER_VOCAB"
echo "982f8396ec746db0ed414dcc4789398ab6b365663cada50f776afb905dacbb61  $PUNISH_CHATFILTER_VOCAB" | sha256sum --check
bash scripts/mvnw -B -ntp -Pcoverage clean verify
python scripts/check-integration.py
