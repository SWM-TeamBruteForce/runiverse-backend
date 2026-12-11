#!/usr/bin/env bash
# 운영 ALB의 기본 규칙에서 EKS로 보내는 비율을 바꾼다. 사용: ./weight.sh <0–100>   (0이면 모두 지금 ASG)
set -Eeuo pipefail
export AWS_REGION="${AWS_REGION:-ap-northeast-2}" AWS_PAGER=""
EKS="${1:-}"
[[ "$EKS" =~ ^[0-9]+$ ]] && [ "$EKS" -le 100 ] || { echo "사용: $0 <0–100>" >&2; exit 1; }

tg() { aws elbv2 describe-target-groups --names "$1" --query 'TargetGroups[0].TargetGroupArn' --output text; }
ALB="$(aws elbv2 describe-load-balancers --names alb-runiverse-deploy --query 'LoadBalancers[0].LoadBalancerArn' --output text)"
LISTENER="$(aws elbv2 describe-listeners --load-balancer-arn "$ALB" --query 'Listeners[?Port==`443`].ListenerArn' --output text)"
ASG_TG="$(tg tg-runiverse-backend-deploy)"
EKS_TG="$(tg tg-runiverse-main-eks)"

if [ "$EKS" -gt 0 ]; then
  healthy="$(aws elbv2 describe-target-health --target-group-arn "$EKS_TG" \
    --query 'length(TargetHealthDescriptions[?TargetHealth.State==`healthy`])' --output text)"
  [ "$healthy" -ge 1 ] || { echo "EKS에 정상 파드가 없어 옮기지 않습니다" >&2; exit 1; }
fi
aws elbv2 modify-listener --listener-arn "$LISTENER" --default-actions "Type=forward,ForwardConfig={TargetGroups=[{TargetGroupArn=${ASG_TG},Weight=$((100 - EKS))},{TargetGroupArn=${EKS_TG},Weight=${EKS}}],TargetGroupStickinessConfig={Enabled=false}}" >/dev/null
echo "EKS ${EKS}% · ASG $((100 - EKS))%"
