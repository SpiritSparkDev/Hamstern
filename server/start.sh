#!/bin/sh
# Startet den Server im Container. Läuft kurz als root, um den Ordner der Webseite zu füllen, danach ohne besondere Rechte.
set -e
if [ "$(id -u)" = 0 ]; then
    if [ -n "$WEB_DIR" ]; then
        /app/bin/hamstern-server webseite || echo "Der Ordner der Webseite ließ sich nicht füllen, es gelten die mitgelieferten Dateien."
    fi
    exec setpriv --reuid=app --regid=app --init-groups /app/bin/hamstern-server
fi
exec /app/bin/hamstern-server
