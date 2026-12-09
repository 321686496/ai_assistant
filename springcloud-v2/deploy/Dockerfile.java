# Java 服务通用镜像：构建阶段编译整个 services 工程，运行阶段只保留指定模块的 jar。
# 构建阶段不依赖 SERVICE_DIR，保证多个服务共用同一层缓存。
FROM maven:3.9-eclipse-temurin-21 AS build
# 使用阿里云 Maven 镜像，避免服务器从海外 central 拉依赖过慢
COPY deploy/maven-settings.xml /root/.m2/settings.xml
WORKDIR /build
COPY services/ ./services/
RUN mvn -B -s /root/.m2/settings.xml -f services/pom.xml -DskipTests -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
ARG SERVICE_DIR
WORKDIR /app
COPY --from=build /build/services/${SERVICE_DIR}/target/*.jar /app/app.jar
ENV TZ=Asia/Shanghai
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
