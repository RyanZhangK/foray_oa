# 注意：没有 '# syntax=' 指令 —— fnOS 的 registry 镜像 docker.fnnas.com 不代理 docker/dockerfile 前端镜像，
#       加上它会让 build 在解析阶段就 401。本项目只用基础 COPY/RUN，不需要额外语法特性。
# ---------------------------------------------------------------------------
# Foray OA 后端：多阶段构建，产出可执行单体 fat jar
#   docker build -t foray-oa-server:local .
# 说明：本工程直接复用 yudao-cloud 源码模块（yudao-framework / module-system /
#      module-infra / module-bpm），因此构建阶段必须带上这些目录，不能只 COPY
#      foray-*。.dockerignore 已排除 target/、node_modules/ 等无关文件。
# ---------------------------------------------------------------------------

# ---------- 构建阶段 ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 1. 先只拷 POM，把依赖层单独缓存：改代码不会让 mvn 重下依赖
COPY pom.xml ./
# 根 lombok.config 决定 lombok.accessors.chain=true；缺失时 setter 返回 void，链式调用编译失败
COPY lombok.config ./
COPY yudao-dependencies/pom.xml yudao-dependencies/
COPY yudao-framework/pom.xml yudao-framework/
COPY yudao-module-system/pom.xml yudao-module-system/
COPY yudao-module-infra/pom.xml yudao-module-infra/
COPY yudao-module-bpm/pom.xml yudao-module-bpm/
COPY yudao-module-foray-schedule/pom.xml yudao-module-foray-schedule/
COPY yudao-module-foray-attendance/pom.xml yudao-module-foray-attendance/
COPY yudao-module-foray-procurement/pom.xml yudao-module-foray-procurement/
COPY foray-server/pom.xml foray-server/

# 2. 拷源码并打包（-DskipTests：测试在 CI 里跑，镜像构建不跑）
COPY yudao-framework/ yudao-framework/
COPY yudao-module-system/ yudao-module-system/
COPY yudao-module-infra/ yudao-module-infra/
COPY yudao-module-bpm/ yudao-module-bpm/
COPY yudao-module-foray-schedule/ yudao-module-foray-schedule/
COPY yudao-module-foray-attendance/ yudao-module-foray-attendance/
COPY yudao-module-foray-procurement/ yudao-module-foray-procurement/
COPY foray-server/ foray-server/
RUN mvn -B -pl foray-server -am -DskipTests package

# ---------- 公共运行基础阶段 ----------
FROM eclipse-temurin:17-jre AS runtime-base
WORKDIR /app

# 构建版本信息：不带参数时也有明确占位；CI 构建时传入 commit SHA 与构建时间
ARG BUILD_REVISION=unknown
ARG BUILD_TIME=unknown
LABEL org.opencontainers.image.title="foray-oa-server" \
      org.opencontainers.image.revision="${BUILD_REVISION}" \
      org.opencontainers.image.created="${BUILD_TIME}"

# 时区与中文环境（考勤/日程大量依赖本地日期与中文字体无关，但时区必须正确）
ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    JAVA_OPTS="-Xms256m -Xmx768m -Dfile.encoding=UTF-8"

# tzdata 保证本地时区；curl 供 compose healthcheck 探测 /actuator/health
RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata curl \
 && rm -rf /var/lib/apt/lists/*

# 挂载点：日志目录（application-nas.yaml 的 logging.file.name 指向 /logs/）
RUN mkdir -p /logs
VOLUME ["/logs"]
EXPOSE 48080

# ---------- CI 已校验 artifact 运行阶段 ----------
FROM runtime-base AS ci-artifact
COPY --from=ci_payload foray-server.jar /app/foray-server.jar
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/foray-server.jar --spring.profiles.active=${SPRING_PROFILES_ACTIVE:-nas}"]


# ---------- 本地源码构建运行阶段（默认构建目标） ----------
FROM runtime-base AS runtime
COPY --from=build /build/foray-server/target/foray-server.jar /app/foray-server.jar
# 用 exec 形态，保证 JVM 直接收到 SIGTERM（优雅停机）
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/foray-server.jar --spring.profiles.active=${SPRING_PROFILES_ACTIVE:-nas}"]
