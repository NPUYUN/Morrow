FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
RUN groupadd -g 10001 morrow && useradd -u 10001 -g morrow -m morrow
USER 10001:10001
WORKDIR /app
ENTRYPOINT ["java", "-Xms32m", "-Xmx256m", "-XX:ReservedCodeCacheSize=64m", "-jar", "/app/service.jar", "--spring.profiles.active=local", "--server.address=127.0.0.1", "--spring.cloud.nacos.discovery.ip=127.0.0.1"]
