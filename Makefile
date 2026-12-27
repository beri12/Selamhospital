SHELL := /bin/bash

.PHONY: infra-up infra-down backend-build backend-up backend-down frontend-dev \
        mobile-bootstrap mobile-patient mobile-nurse mobile-doctor mobile-staff mobile-test test lint

infra-up:
	docker compose -f infra/docker-compose.yml up -d postgres kafka redis minio mailhog

infra-down:
	docker compose -f infra/docker-compose.yml down

backend-build:
	cd backend && mvn -T 1C -q clean package -DskipTests

backend-test:
	cd backend && mvn -q verify

backend-up:
	docker compose -f infra/docker-compose.yml up -d gateway identity-service organization-service audit-service patient-service appointment-service clinical-service laboratory-service radiology-service pharmacy-service billing-service admission-service

backend-down:
	docker compose -f infra/docker-compose.yml stop gateway identity-service organization-service audit-service patient-service appointment-service clinical-service laboratory-service radiology-service pharmacy-service billing-service admission-service

frontend-dev:
	cd frontend && npm install && npm run start

# The gateway the ward applications call when run from here.
SELAM_GATEWAY ?= http://localhost:8080

mobile-bootstrap:
	cd mobile && dart pub global activate melos 6.3.3 && melos bootstrap

mobile-patient:
	cd mobile/apps/selam_patient && flutter run

mobile-nurse:
	cd mobile/apps/selam_nurse && flutter run --dart-define=SELAM_GATEWAY=$(SELAM_GATEWAY)

mobile-doctor:
	cd mobile/apps/selam_doctor && flutter run --dart-define=SELAM_GATEWAY=$(SELAM_GATEWAY)

mobile-staff:
	cd mobile/apps/selam_staff && flutter run $(if $(SELAM_GATEWAY),--dart-define=SELAM_GATEWAY=$(SELAM_GATEWAY))

mobile-test:
	cd mobile && melos run test

mobile-analyze:
	cd mobile && melos run analyze

ai-dev:
	cd ai-service && python -m venv .venv && . .venv/bin/activate && pip install -r requirements.txt && uvicorn app.main:app --reload --port 8000

test: backend-test mobile-test
	cd frontend && npm run test -- --watch=false

lint:
	cd backend && mvn -q spotless:check || true
	cd frontend && npm run lint
