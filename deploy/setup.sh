#!/usr/bin/env bash
# Richtet Hamstern ein: fragt nach der Domain, erzeugt die Passwörter und startet alles.
# Kann gefahrlos noch einmal laufen, eine vorhandene .env bleibt, wie sie ist.
#
#   sudo ./setup.sh                                    fragt nach allem
#   sudo DOMAIN=einkauf.example.de ./setup.sh          fragt nicht nach der Domain
set -euo pipefail
cd "$(dirname "$0")"

fail() { echo; echo "FEHLER: $*" >&2; exit 1; }

command -v docker > /dev/null || fail "Docker fehlt. Installieren: https://docs.docker.com/engine/install/"
docker compose version > /dev/null 2>&1 || fail "Das Compose-Plugin fehlt. Installieren: apt install docker-compose-plugin"
docker info > /dev/null 2>&1 || fail "Kein Zugriff auf Docker. Läuft es, und hast du sudo benutzt?"

port_used() {
    if command -v ss > /dev/null; then ss -Hltn "sport = :$1" | grep -q .
    else (exec 3<> "/dev/tcp/127.0.0.1/$1") 2> /dev/null
    fi
}
has_plesk() { [ -d /usr/local/psa ]; }

if [ -f .env ]; then
    echo "Benutze die vorhandene Datei deploy/.env"
else
    if [ -z "${DOMAIN:-}" ]; then
        read -rp "Domain für Hamstern (zum Beispiel einkauf.example.de): " DOMAIN
    fi
    DOMAIN=${DOMAIN#https://}
    DOMAIN=${DOMAIN%%/*}
    [[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+$ ]] || fail "„$DOMAIN“ ist keine Domain"

    proxy=no
    # Der Webserver von Plesk gehört auf 80 und 443, auch wenn er gerade nicht läuft.
    if has_plesk; then proxy=yes; fi
    for port in 80 443; do
        if port_used "$port"; then
            echo "Port $port ist schon belegt."
            proxy=yes
        fi
    done

    umask 077
    {
        echo "DOMAIN=$DOMAIN"
        echo "DB_PASSWORD=$(openssl rand -hex 24)"
        echo "JWT_SECRET=$(openssl rand -hex 32)"
        echo "# Diesen Code braucht jeder, der in der App ein Konto anlegt."
        echo "REGISTRATION_CODE=$(openssl rand -hex 4)"
        if [ "$proxy" = yes ]; then
            port=8090
            while port_used "$port"; do port=$((port + 1)); done
            echo "# Port 80 und 443 gehören einem anderen Webserver: Caddy bleibt aus, er leitet weiter."
            echo "COMPOSE_FILE=docker-compose.yml:docker-compose.proxy.yml"
            echo "LOCAL_PORT=$port"
        fi
    } > .env.neu
    mv .env.neu .env
    echo "Passwörter erzeugt und in deploy/.env gespeichert."
fi

value() { sed -n "s/^$1=//p" .env; }
domain=$(value DOMAIN)

echo "Baue und starte Hamstern. Beim ersten Mal dauert das einige Minuten."
docker compose up -d --build

echo "Warte auf den Server ..."
ok=no
for _ in $(seq 60); do
    if docker compose logs server 2> /dev/null | grep -q "Responding at"; then ok=yes; break; fi
    sleep 2
done
[ "$ok" = yes ] || fail "Der Server startet nicht. Ansehen mit: docker compose logs server"

echo
echo "Hamstern läuft."
if [ -n "$(value COMPOSE_FILE)" ]; then
    port=$(value LOCAL_PORT)
    if has_plesk; then
        echo "  Jetzt in Plesk: $domain > Docker-Proxy-Regeln > Regel hinzufügen"
        echo "    URL leer lassen, Container hamstern-server-1, Port 8080 -> $port"
    else
        echo "  Port 80 und 443 gehören schon einem anderen Programm. Leite dort https://$domain weiter an http://127.0.0.1:$port"
        echo "  Vorlage für nginx: deploy/nginx-beispiel.conf"
    fi
    echo "  Hier auf dem Server prüfen:  curl http://127.0.0.1:$port/health"
fi
echo "  Prüfen:              https://$domain/health"
echo "  Webseite:            https://$domain  (Dateien zum Ändern: deploy/web)"
echo "  Adresse in der App:  $domain"
echo "  Registrierungscode:  $(value REGISTRATION_CODE)"
echo "  Adresse für Claude:  https://$domain/mcp"
