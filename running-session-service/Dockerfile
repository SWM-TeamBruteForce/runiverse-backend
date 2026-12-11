# 기반 이미지를 digest로 고정한다 — A′(b4e3c37f) 이미지가 쓴 JRE와 같은 층이다(12-02 확인).
# 태그(21-jre)만 쓰면 빌드한 날에 따라 JRE 패치가 달라져 'B2 = A′ + 분리만'이 깨진다(D-95)
FROM eclipse-temurin:21-jre@sha256:1b1f65b66cf774a04826fcb658b572c8b5c5dbdc7063c52f5874c309619a6ae6 AS builder

WORKDIR /builder

COPY build/libs/*.jar application.jar

RUN java -Djarmode=tools -jar application.jar \
    extract --layers --destination extracted

FROM eclipse-temurin:21-jre@sha256:1b1f65b66cf774a04826fcb658b572c8b5c5dbdc7063c52f5874c309619a6ae6

WORKDIR /app

RUN groupadd --system spring \
    && useradd --system --gid spring spring \
    && mkdir -p /app/logs \
    && chown spring:spring /app/logs

COPY --from=builder --chown=spring:spring /builder/extracted/dependencies/ ./
COPY --from=builder --chown=spring:spring /builder/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=spring:spring /builder/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=spring:spring /builder/extracted/application/ ./

USER spring:spring

EXPOSE 8090

# 힙 상한을 서버 메모리의 비율로 정한다 — 메인(F8, D-66)과 같다
ENV JVM_MAX_RAM_PERCENTAGE=50.0

# exec로 셸을 java로 바꾼다 — 셸이 PID 1로 남으면 SIGTERM이 java에 가지 않아 정상 종료가 돌지 않는다
ENTRYPOINT ["sh", "-c", "exec java -XX:MaxRAMPercentage=${JVM_MAX_RAM_PERCENTAGE} -jar application.jar"]
