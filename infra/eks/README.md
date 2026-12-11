# EKS 배포 — 실행 순서

운영 VPC에 EKS를 만들고 지금 ALB에 붙여 트래픽을 조금씩 옮긴다. 설계는 [docs/msa/eks.md](../../docs/msa/eks.md), 이 폴더는 그중 12-12에 필요한 것만 담았다(Terraform · Argo CD · KEDA · 카나리 · 세션 두 워크로드는 뺐다).

> 계정 번호 · 주소 · 비밀값은 적지 않는다. `<…>`는 실행할 때 채운다.

## 0. 먼저 끝나 있어야 할 것

- 운영 DB에 [../db/main-msa-prepare.sql](../db/main-msa-prepare.sql)(`env=prod`), 운영 Kafka에 `prod.user.changed` 토픽과 Debezium 쓰기 권한 — **main 머지 전에**. 운영은 `JPA_DDL=validate`라 빠지면 새 인스턴스가 뜨지 않는다
- main 머지 → 지금 ASG에 새 코드 배포 성공. EKS는 같은 이미지를 쓴다
- 엔진 스위치는 `LEGACY`

## 1. 클러스터 (약 15분)

운영 VPC의 DNS 호스트 이름이 켜져 있어야 한다 — 꺼져 있으면 노드가 클러스터에 붙지 못한다(12-10에 켰다).

```bash
export ACCOUNT_ID=<…> VPC_ID=<…> SUBNET_B=<사설 2b> SUBNET_C=<사설 2c>
envsubst < cluster.yaml | eksctl create cluster -f -
CLUSTER_SG=$(aws eks describe-cluster --name runiverse --query cluster.resourcesVpcConfig.clusterSecurityGroupId --output text)
```

메인 RDS(5432) · Redis(6379) · Kafka(9092) 보안 그룹에 `CLUSTER_SG`에서 오는 길을 하나씩 더한다(규칙 추가만, 기존 규칙은 그대로).

```bash
aws ec2 authorize-security-group-ingress --group-id <보안 그룹> --protocol tcp --port <포트> --source-group "$CLUSTER_SG"
```

## 2. 메인

```bash
export MAIN_IMAGE=$(aws ssm get-parameter --name /runiverse/deploy/DEPLOY_IMAGE_URI --query Parameter.Value --output text)
kubectl create namespace runiverse
./secrets.sh main-api
envsubst '$MAIN_IMAGE' < main-api.yaml | kubectl apply -f -
kubectl -n runiverse rollout status deploy/main-api --timeout 10m
```

## 3. 세션

러닝 DB(`runiverse_running_session`)에 [../db/running-db-schema.sql](../db/running-db-schema.sql) → `running-db-extra.sql` → [../db/running-db-accounts.sql](../db/running-db-accounts.sql)을 돌리고 5432를 `CLUSTER_SG`에 연다. `/runiverse/deploy-session/`에 `DATABASE_URL` · `DATABASE_USERNAME` · `DATABASE_PASSWORD` · `REDIS_PASSWORD`(새로 만든 값) · `KAFKA_SASL_USERNAME` · `KAFKA_SASL_PASSWORD` · `JPA_DDL=validate` · `SQL_INIT_MODE=never`를 넣는다(비밀번호는 SecureString). `envsubst`에는 바꿀 이름을 꼭 적는다 — 안 적으면 세션 Redis 비밀번호 자리가 빈 값이 된다. 세션 이미지는 ECR `runiverse/running-session`에 올린다.

```bash
export SESSION_IMAGE=<ECR 주소>/runiverse/running-session:<태그>
./secrets.sh running-session
envsubst '$SESSION_IMAGE' < session.yaml | kubectl apply -f -
kubectl -n runiverse rollout status deploy/running-session --timeout 10m
```

## 4. 지표 수집 — 트래픽을 옮기기 전에

지금 Prometheus(모니터링 EC2)가 파드를 직접 긁는다. 빠뜨리면 트래픽을 옮긴 뒤 Grafana 알람이 울리지 않는다.

`CLUSTER_SG`에 모니터링 보안 그룹에서 오는 443(파드 목록) · 8080(메인) · 8090(세션)을 연다.

```bash
for p in 443 8080 8090; do
  aws ec2 authorize-security-group-ingress --group-id "$CLUSTER_SG" --protocol tcp --port $p --source-group <모니터링 보안 그룹>
done
kubectl apply -f monitoring.yaml
ssh <모니터링> 'sudo mkdir -p /etc/prometheus/eks && sudo chown root:prometheus /etc/prometheus/eks && sudo chmod 750 /etc/prometheus/eks'
export API_SERVER=$(aws eks describe-cluster --name runiverse --query cluster.endpoint --output text)
envsubst '$API_SERVER' < prometheus-eks.yml | ssh <모니터링> 'sudo tee /etc/prometheus/eks/scrape.yml >/dev/null'
for k in token ca.crt; do
  kubectl -n runiverse get secret prometheus-token -o jsonpath="{.data['${k/./\\.}']}" | base64 -d \
    | ssh <모니터링> "sudo tee /etc/prometheus/eks/$k >/dev/null"
done
```

모니터링 서버에서 설정 맨 아래에 한 줄을 더하고 다시 읽힌다(재시작하지 않는다). 검사가 실패하면 백업을 되돌린다.

```bash
sudo chown root:prometheus /etc/prometheus/eks/* && sudo chmod 640 /etc/prometheus/eks/*
sudo cp /etc/prometheus/prometheus.yml /etc/prometheus/prometheus.yml.bak
printf '\nscrape_config_files:\n  - /etc/prometheus/eks/scrape.yml\n' | sudo tee -a /etc/prometheus/prometheus.yml >/dev/null
P=$(command -v promtool) && sudo "$P" check config /etc/prometheus/prometheus.yml && sudo pkill -HUP -x prometheus
sleep 60; curl -s 'localhost:9090/api/v1/query?query=up' | grep -o '"pod":"[^}]*}[^]]*'
```

메인 파드 2개와 세션 파드 1개가 끝 값 `"1"`로 나와야 다음으로 간다. 메인 파드는 지금 EC2와 같은 `job="runiverse-app"`, 세션은 `job="runiverse-eks"`로 들어온다.

## 5. ALB에 붙이기 — 아직 트래픽 0

```bash
export ALB_SG=<운영 ALB 보안 그룹>
export TARGET_GROUP_ARN=$(aws elbv2 create-target-group --name tg-runiverse-main-eks --protocol HTTP --port 8080 \
  --vpc-id "$VPC_ID" --target-type ip --health-check-path /api/v1/actuator/health/readiness \
  --health-check-interval-seconds 10 --healthy-threshold-count 2 --tags Key=eks:eks-cluster-name,Value=runiverse \
  --query 'TargetGroups[0].TargetGroupArn' --output text)
aws elbv2 modify-target-group-attributes --target-group-arn "$TARGET_GROUP_ARN" \
  --attributes Key=deregistration_delay.timeout_seconds,Value=45
envsubst < ingress.yaml | kubectl apply -f -
./weight.sh 0        # 규칙에 걸려야 ALB가 상태 검사를 시작한다
aws elbv2 describe-target-health --target-group-arn "$TARGET_GROUP_ARN" --query 'TargetHealthDescriptions[].TargetHealth.State'
```

파드 두 개가 `healthy`여야 다음으로 간다.

## 6. 옮기기 · 되돌리기

[weight.sh](weight.sh)가 HTTPS 기본 규칙의 비율만 바꾼다. 10 → 50 → 100 순서로, 단계마다 5xx와 앱 로그를 10분 본다.

```bash
./weight.sh 10
./weight.sh 0    # 되돌리기 — 바로 지금 ASG로 돌아간다
```

- 러닝 시간(18–22시)과 달리는 사람이 있을 때는 바꾸지 않는다. 이미 열린 WebSocket · SSE는 끊기지 않고 새 연결부터 옮겨 간다.
- 옮긴 뒤에도 ASG는 켜 둔다 — 되돌릴 자리다.

## 7. 동작 확인

로그인 → 닉네임 변경 → 매칭 신청 · 취소 → 혼자 달리기 시작 · 끝내기 → 기록 보기. 커넥터가 `RUNNING`인지도 본다.

로그는 `kubectl -n runiverse logs deploy/main-api`로 본다 — Kibana에는 아직 붙이지 않았다.

## 8. 자동 배포

main에 머지하면 [backend-cd-prod.yml](../../.github/workflows/backend-cd-prod.yml)이 ASG를 바꾼 뒤 EKS의 `main-api` 이미지를 바꾼다. 새 파드가 준비되지 못하면 직전 버전으로 되돌리고 실패로 끝난다(옛 파드가 계속 요청을 받는다).

처음 한 번만 — GitHub 배포 역할에 EKS 조회 권한(`eks:DescribeCluster`)을 주고 `github-deployer` 그룹을 붙인다. 이 그룹은 `main-api` 배포만 고칠 수 있다.

```bash
kubectl apply -f deploy-rbac.yaml
aws eks create-access-entry --cluster-name runiverse --principal-arn <GitHub 배포 역할> --kubernetes-groups github-deployer
```

- **이미지만 바꾼다.** `main-api.yaml`을 고쳤으면 2번의 `kubectl apply`를, Parameter Store 값을 바꿨으면 `./secrets.sh main-api` 뒤 `kubectl -n runiverse rollout restart deploy/main-api`를 손으로 한다.
- 파드가 바뀔 때 열린 WebSocket이 끊긴다 — 러닝 시간(18–22시)에는 머지하지 않는다.
- 손으로 되돌리기: `kubectl -n runiverse rollout undo deploy/main-api`
