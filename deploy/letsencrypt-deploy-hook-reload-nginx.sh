#!/bin/sh
# Certbot deploy-hook: перечитать nginx после продления сертификата nl.nexgate.ru.
# Устанавливается в /etc/letsencrypt/renewal-hooks/deploy/reload-nginx.sh (chmod 755).
systemctl reload nginx
