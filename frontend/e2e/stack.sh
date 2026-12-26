#!/usr/bin/env bash
# Starts or stops the stack the browser tests run against:
# PostgreSQL, Kafka and Redis in Docker, the eight data services and the gateway from their built jars.
#
#   e2e/stack.sh up     fresh databases, every service started, waits until all report started
#   e2e/stack.sh down   stops what "up" started
#
# Build the jars first: (cd backend && mvn -B -q install -DskipTests).
# Ports: gateway 8080, identity 8081, patient 8082, PostgreSQL 55432, Kafka 59092, Redis 56379.
# Logs and the world the tests set up go in frontend/e2e/.stack/, which git ignores.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
JARS="$ROOT/backend"
STATE="$HERE/.stack"
SERVICES="identity-service organization-service patient-service appointment-service clinical-service laboratory-service radiology-service pharmacy-service billing-service admission-service gateway"

# The bootstrap administrator's first password. The tests replace it on their first run.
export E2E_BOOTSTRAP_PASSWORD="${E2E_BOOTSTRAP_PASSWORD:-temporary pass phrase 4821}"

stop() {
  if [ -d "$STATE/pids" ]; then
    for f in "$STATE"/pids/*; do [ -e "$f" ] && kill "$(cat "$f")" 2>/dev/null || true; done
    rm -rf "$STATE/pids"
  fi
  docker rm -f e2e-pg e2e-kafka e2e-redis >/dev/null 2>&1 || true
}

start() {
  local name=$1; shift
  (
    cd "$STATE"
    nohup env "$@" java -jar "$JARS/$name/target/$name-1.0.0-SNAPSHOT.jar" > "logs/$name.log" 2>&1 &
    echo $! > "pids/$name"
  )
}

up() {
  for s in $SERVICES; do
    [ -f "$JARS/$s/target/$s-1.0.0-SNAPSHOT.jar" ] || { echo "missing jar for $s: build the backend first" >&2; exit 1; }
  done
  stop
  rm -rf "$STATE"; mkdir -p "$STATE/logs" "$STATE/pids"

  docker run -d --name e2e-pg -e POSTGRES_USER=selam -e POSTGRES_PASSWORD=change_me_locally -p 55432:5432 postgres:16-alpine >/dev/null
  docker run -d --name e2e-kafka -p 59092:9092 \
    -e KAFKA_NODE_ID=1 -e KAFKA_PROCESS_ROLES=broker,controller \
    -e KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://:9093 -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://localhost:59092 \
    -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 \
    -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT \
    -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 -e KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1 \
    -e KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1 apache/kafka-native:3.8.0 >/dev/null
  docker run -d --name e2e-redis -p 56379:6379 redis:7-alpine >/dev/null

  for _ in $(seq 1 60); do docker exec e2e-pg pg_isready -U selam >/dev/null 2>&1 && break; sleep 1; done
  sleep 2
  for db in identity_db organization_db patient_db appointment_db clinical_db laboratory_db radiology_db pharmacy_db billing_db admission_db; do
    docker exec e2e-pg psql -q -U selam -d postgres -c "CREATE DATABASE $db"
  done

  local pg=jdbc:postgresql://localhost:55432 db="DB_USER=selam DB_PASSWORD=change_me_locally"
  local kafka=KAFKA_BOOTSTRAP=localhost:59092 patients=PATIENT_SERVICE_URL=http://localhost:8082
  local jwt="JWT_JWK_SET_URI=http://localhost:8081/.well-known/jwks.json JWT_ISSUER=http://localhost:8081"
  # shellcheck disable=SC2086
  start identity-service DB_URL=$pg/identity_db $db IDENTITY_ALLOW_EPHEMERAL_KEYS=true $kafka JWT_ISSUER=http://localhost:8081 \
    BOOTSTRAP_ORG_CODE=SELAM "BOOTSTRAP_ORG_NAME=Selam test" BOOTSTRAP_ADMIN_USERNAME=e2eadmin \
    "BOOTSTRAP_ADMIN_PASSWORD=$E2E_BOOTSTRAP_PASSWORD"
  # shellcheck disable=SC2086
  start organization-service ORGANIZATION_DB_URL=$pg/organization_db ORGANIZATION_DB_USER=selam \
    ORGANIZATION_DB_PASSWORD=change_me_locally $kafka $jwt
  # shellcheck disable=SC2086
  start patient-service PATIENT_DB_URL=$pg/patient_db PATIENT_DB_USER=selam PATIENT_DB_PASSWORD=change_me_locally $kafka $jwt
  # shellcheck disable=SC2086
  start appointment-service DB_URL=$pg/appointment_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start clinical-service DB_URL=$pg/clinical_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start laboratory-service DB_URL=$pg/laboratory_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start radiology-service DB_URL=$pg/radiology_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start pharmacy-service DB_URL=$pg/pharmacy_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start billing-service DB_URL=$pg/billing_db $db $kafka $jwt $patients SERVER_PORT=8087
  # shellcheck disable=SC2086
  start admission-service DB_URL=$pg/admission_db $db $kafka $jwt $patients
  # shellcheck disable=SC2086
  start gateway REDIS_HOST=localhost REDIS_PORT=56379 $jwt

  local want started
  want=$(echo $SERVICES | wc -w)
  for _ in $(seq 1 180); do
    started=$( (grep -l "Started .*Application" "$STATE"/logs/*.log 2>/dev/null || true) | wc -l)
    [ "$started" -eq "$want" ] && { echo "all $want services started; logs in $STATE/logs"; return 0; }
    sleep 1
  done
  echo "only $started of $want services started; see $STATE/logs" >&2
  exit 1
}

case "${1:-}" in
  up) up ;;
  down) stop; echo "stopped" ;;
  *) echo "usage: $0 up|down" >&2; exit 2 ;;
esac
