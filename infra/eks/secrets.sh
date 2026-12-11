#!/usr/bin/env bash
# Parameter Store 값을 쿠버네티스 Secret으로 넣는다 — 값은 화면에 찍지 않는다. 값을 바꾸면 다시 돌리고 파드를 재시작한다.
# 사용: ./secrets.sh main-api | running-session
#   main-api         /runiverse/deploy 전부 + Kafka CA
#   running-session  메인과 같은 값 일부 + /runiverse/deploy-session 전부(러닝 DB 접속 · 세션 Redis 비밀번호 · Kafka 계정). main-api를 먼저 돌린다 — Kafka CA가 거기서 생긴다
set -Eeuo pipefail
export AWS_REGION="${AWS_REGION:-ap-northeast-2}" AWS_PAGER=""
NS=runiverse

# stdin은 {이름: 값} JSON — Secret 매니페스트로 바꿔 넣는다
apply_secret() {
  python3 -c '
import json, sys
print(json.dumps({"apiVersion": "v1", "kind": "Secret", "metadata": {"name": sys.argv[1], "namespace": sys.argv[2]},
                  "stringData": json.load(sys.stdin)}))' "$1" "$NS" | kubectl apply --server-side --force-conflicts -f -
}

# 경로 아래 값을 {이름: 값} JSON으로. 둘째 인자부터는 남길 이름(없으면 전부)
params() {
  local path="$1"
  shift
  aws ssm get-parameters-by-path --path "$path" --with-decryption --output json | python3 -c '
import json, sys
keep = set(sys.argv[1:])
values = {p["Name"].rsplit("/", 1)[1]: p["Value"] for p in json.load(sys.stdin)["Parameters"]}
values.pop("DEPLOY_IMAGE_URI", None)
missing = keep - values.keys()
if missing or not values:
    sys.exit("Parameter Store에 값이 없습니다: " + ", ".join(sorted(missing)))
print(json.dumps({k: v for k, v in values.items() if not keep or k in keep}))' "$@"
}

case "${1:-}" in
  main-api)
    values="$(params /runiverse/deploy)"
    apply_secret main-api <<<"$values"
    ca="$(aws ssm get-parameter --name /runiverse/files/deploy/kafka-ca.crt --with-decryption --query Parameter.Value --output text)"
    python3 -c 'import json, sys; print(json.dumps({"kafka-ca.crt": sys.stdin.read()}))' <<<"$ca" | apply_secret kafka-ca
    ;;
  running-session)
    shared="$(params /runiverse/deploy APP_TIME_ZONE JWT_ACCESS_SECRET LOG_DIR S3_REGION S3_USER_ASSET_BUCKET S3_GPS_TRACK_BUCKET \
      KAFKA_ENV KAFKA_BOOTSTRAP_SERVERS KAFKA_SSL_CA_LOCATION)"
    own="$(params /runiverse/deploy-session DATABASE_URL DATABASE_USERNAME DATABASE_PASSWORD JPA_DDL SQL_INIT_MODE \
      REDIS_PASSWORD KAFKA_SASL_USERNAME KAFKA_SASL_PASSWORD)"
    printf '%s\n%s\n' "$shared" "$own" | python3 -c '
import json, sys
merged = {}
for line in sys.stdin:
    merged.update(json.loads(line))
print(json.dumps(merged))' | apply_secret running-session
    ;;
  *)
    echo "사용: $0 main-api | running-session" >&2
    exit 1
    ;;
esac
