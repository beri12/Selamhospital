#!/usr/bin/env bash
# Creates the domain topics with sensible retention for a hospital.
# Clinical events are kept long enough to rebuild a read model, audit longer.
set -e
BROKER=${1:-localhost:9092}

create () {
  kafka-topics.sh --bootstrap-server "$BROKER" --create --if-not-exists \
    --topic "$1" --partitions "${2:-6}" --replication-factor "${3:-1}" \
    --config retention.ms="${4:-2592000000}" --config min.insync.replicas=1
}

# Reference data: compacted, so the latest event for every key is kept for as
# long as the topic exists. A service started years later still learns every
# facility. Each event therefore carries the whole state of its aggregate.
create_compacted () {
  kafka-topics.sh --bootstrap-server "$BROKER" --create --if-not-exists \
    --topic "$1" --partitions "${2:-3}" --replication-factor "${3:-1}" \
    --config cleanup.policy=compact --config min.insync.replicas=1
}

create_compacted selam.facility 3 1
create_compacted selam.department 3 1
create_compacted selam.staff 3 1
create_compacted selam.lab-test 3 1
create_compacted selam.medicine 3 1
create_compacted selam.imaging-procedure 3 1
create selam.tariff 3 1 31536000000
create selam.patient 6 1 7776000000
create selam.clinical 12 1 7776000000
create selam.laboratory 6 1 7776000000
create selam.radiology 6 1 7776000000
create selam.pharmacy 6 1 7776000000
create selam.billing 6 1 15552000000
create selam.insurance 3 1 15552000000
create selam.admission 3 1 7776000000
create selam.appointment 6 1 2592000000
create selam.queue 6 1 2592000000
create selam.triage 6 1 2592000000
create selam.notification 3 1 604800000
create selam.audit 12 1 31536000000
create selam.dlq 3 1 31536000000

echo "Topics created on $BROKER"
