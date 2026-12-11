# 측정 환경 만들기 (D-95)

A′(분리 전)와 B2(분리 뒤)를 같은 날 번갈아 재는 전용 환경을 만들고 한 회차를 도는 명령이다. 규칙과 기준은 [PREREG.md](PREREG.md), 끝난 뒤 남길 것은 [RUNBOOK.md](RUNBOOK.md) 「6. 회차마다 남길 것 · 정리」.

> 주소 · 비밀번호 · 키는 이 파일에 적지 않는다. `<…>`는 실행할 때 채운다.

## 1. 만들 것 — 모두 같은 VPC

| 무엇 | 크기 | 여는 포트 (누구에게) |
|---|---|---|
| 앱 EC2 2대 (`APP1` · `APP2`) | t3.small, Unlimited, S3 test 버킷 역할 | 8080 · 8090 (k6) |
| 메인 RDS · 러닝 RDS | PostgreSQL, `rds.logical_replication=1` 파라미터 그룹 + 재부팅. 러닝 쪽 DB 이름 `runiverse_running_session` | 5432 (앱 · Kafka · 시드를 넣는 서버) |
| Redis EC2 1대 | 메인 6379 · 세션 6380 두 개, AOF `everysec` | 6379 · 6380 (앱) |
| Kafka EC2 1대 (`INFRA`) | t3.medium 이상(Kafka + Connect + 날씨 스텁) | 9092 · 8099 (앱) |
| k6 EC2 | c 계열 | — |

두 RDS에서 한 번: `GRANT rds_replication TO admin_dev;`

## 2. Kafka EC2

```bash
cd ~/load_test/msa/env
cp .env.example .env && chmod 600 .env   # 두 RDS 값을 채운다
INFRA_IP=<INFRA 사설 IP> ./up.sh
```

## 3. 앱 환경 파일

메인은 지금 test의 `.env`에서 아래만 바꾼다. 나머지(JWT · S3 · OAuth …)는 그대로 둔다.

| 값 | A′ (두 대 모두) | B2 메인 (`APP1`) |
|---|---|---|
| `DATABASE_URL` | 메인 RDS | 같음 |
| `REDIS_HOST` · `REDIS_PORT` | Redis EC2 · 6379 | 같음 |
| `KAFKA_ENV` | `test` | `test` |
| `KAFKA_CONSUMER_ENABLED` | `false` | `true` |
| `KAFKA_CONSUMER_RUNNING_RESULT_ENABLED` · `KAFKA_CONSUMER_ACCOUNT_CLEANUP_ENABLED` | — | `true` |
| `KAFKA_BOOTSTRAP_SERVERS` | — | `<INFRA 사설 IP>:9092` |
| `SPRING_KAFKA_SECURITY_PROTOCOL` | — | `PLAINTEXT` |
| `JPA_DDL` | `none` | 처음 한 번 `update`, 그 뒤 `none` |
| `WEATHER_BASE_URI` | `http://<INFRA 사설 IP>:8099` | 같음 |
| `SERVER_TOMCAT_MBEANREGISTRY_ENABLED` | `true` | `true` |

B2 세션(`APP2`)은 새 파일이다.

```properties
APP_TIME_ZONE=<메인과 같은 값>
JWT_ACCESS_SECRET=<메인과 같은 값>
LOG_DIR=/app/logs
DATABASE_URL=jdbc:postgresql://<러닝 RDS>:5432/runiverse_running_session?sslmode=require
DATABASE_USERNAME=
DATABASE_PASSWORD=
JPA_DDL=update
SQL_INIT_MODE=always
REDIS_HOST=<Redis EC2>
REDIS_PORT=6380
REDIS_PASSWORD=
S3_REGION=<메인과 같은 값>
S3_USER_ASSET_BUCKET=<메인과 같은 값>
S3_GPS_TRACK_BUCKET=<메인과 같은 값>
KAFKA_ENV=test
KAFKA_CONSUMER_ENABLED=true
KAFKA_BOOTSTRAP_SERVERS=<INFRA 사설 IP>:9092
SPRING_KAFKA_SECURITY_PROTOCOL=PLAINTEXT
WEATHER_BASE_URI=http://<INFRA 사설 IP>:8099
SERVER_TOMCAT_MBEANREGISTRY_ENABLED=true
```

## 4. 처음 한 번 — B2를 먼저 띄운다

표는 앱이 만들고, 커넥터는 표가 생긴 뒤에 붙는다. 순서를 지킨다.

```bash
# APP1 (메인, JPA_DDL=update)
sudo docker run -d --name app --network host --stop-timeout 30 --env-file /opt/runiverse/b2-main.env \
  -v /var/log/runiverse:/app/logs ghcr.io/<소유자>/running-service@<B2 메인 digest>
# APP2 (세션)
sudo docker run -d --name app --network host --stop-timeout 30 --env-file /opt/runiverse/b2-session.env \
  -v /var/log/runiverse:/app/logs ghcr.io/<소유자>/running-session-service@<B2 세션 digest>
curl -s http://<APP1>:8080/api/v1/actuator/health/readiness; curl -s http://<APP2>:8090/api/v1/actuator/health/readiness

# 시드를 넣는 서버 — 메인 DB 준비(하트비트 표 · publication · 스위치 SESSION)
sudo docker run --rm -v ~/load_test/msa/sql:/sql:ro -v ~/.pgpass:/root/.pgpass:ro postgres:16-alpine \
  psql "host=<메인 RDS> user=admin_dev dbname=runiverse sslmode=require" -f /sql/main-cdc.sql

# INFRA — 커넥터 둘이 RUNNING으로 나와야 한다
INFRA_IP=<INFRA 사설 IP> ./up.sh connectors
```

커넥터는 A′를 잴 때도 그대로 둔다 — 두 비교군의 DB 부담을 같게 한다(README L-04). 스위치는 A′ 코드가 읽지 않는다.

## 5. SC0 — L60 찾기 (A′로 바꾼 뒤 한 번)

```bash
RDS_HOST=<메인 RDS> ~/load_test/msa/scripts/seed-v2.sh 100 250 10 200
# k6 EC2
JWT_SECRET="$(cat ~/k6/.jwt)" sudo --preserve-env=JWT_SECRET docker run --rm --network host -v ~/load_test:/scripts:ro \
  -e JWT_SECRET -e REST_HOSTS=<APP1>:8080 -e RUN_ID=100 grafana/k6:0.54.0 run /scripts/msa/k6/scenarios/sc0-ramp.js
```

끝에 나오는 `L60`을 모든 회차에 똑같이 쓴다.

## 6. 한 회차

앱을 바꿔 띄운 뒤 첫 회차는 워밍업이라 버린다. run_id는 매번 새 값(101부터)이다. 순서 예: A′ → B2 → B2 → A′ → A′ → B2.

| | A′ | B2 |
|---|---|---|
| 정리 | `RDS_HOST=… reset-v2.sh` + Redis 두 개 `FLUSHALL` · `BGREWRITEAOF` | `RDS_HOST=… RUNNING_DB_HOST=… reset-v2.sh` + Redis 같음 |
| 시드 | `RDS_HOST=… seed-v2.sh <id> 250 10 200` | `RDS_HOST=… RUNNING_DB_HOST=… seed-v2.sh <id> 250 10 200` |
| k6 | `RUN_ID=<id> L60=<값> APP_HOSTS=<APP1>:8080,<APP2>:8080 run-combined.sh` | `RUN_ID=<id> L60=<값> APP_HOSTS=<APP2>:8090 REST_HOSTS=<APP1>:8080 run-combined.sh` |

시드를 넣은 뒤 바로 k6를 돌린다. 끝나면 B2는 1분 기다린 뒤(결과가 메인에 반영될 시간) 무결성을 본다.

```bash
sudo docker run --rm -v ~/load_test/msa/sql:/sql:ro -v ~/.pgpass:/root/.pgpass:ro postgres:16-alpine \
  psql "host=<메인 RDS> user=admin_dev dbname=runiverse sslmode=require" \
  -v run_id=<id> -v finish_rooms=100 -v rooms=250 -v probe_rooms=10 -f /sql/integrity-v2.sql > integrity-<id>.txt
python3 ~/load_test/msa/analyze/combined.py --csv <결과 폴더>/raw.csv.gz --meta <결과 폴더>/meta.env --integrity integrity-<id>.txt
```
