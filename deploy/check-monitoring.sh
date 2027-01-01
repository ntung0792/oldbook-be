#!/bin/sh
# Tells Healthchecks.io that the monitoring works and that the certificate of the store is valid for 7 more days.
# When the messages stop, Healthchecks.io sends an email. Run it every 10 minutes, see README.md:
# ./check-monitoring.sh https://hc-ping.com/your-secret-id
set -eu
cd "$(dirname "$0")"

docker compose exec -T grafana curl -fsS -m 10 -o /dev/null http://localhost:3000/api/health
docker compose exec -T prometheus wget -q -T 10 -O /dev/null http://localhost:9090/-/healthy

# Only an encrypted store has a certificate.
address=$(docker compose exec -T web printenv SITE_ADDRESS)
case $address in
http://*) ;;
*)
	name=${address#https://}
	echo | timeout 10 openssl s_client -connect "$(docker compose port web 443)" -servername "$name" 2> /dev/null \
		| openssl x509 -noout -checkend 604800 > /dev/null
	;;
esac

curl -fsS -m 10 --retry 3 -o /dev/null "$1"
