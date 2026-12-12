FROM eclipse-temurin:17-jre-jammy@sha256:fd8fcfc0a08450cb9989b780d5c2d4e62d10d94bb7a0624e41d5431dc09fbaf9
RUN test -x /usr/bin/curl
RUN groupadd -g 10001 morrow && useradd -u 10001 -g morrow -m morrow
USER 10001:10001
WORKDIR /app
ENTRYPOINT ["java", "-Xms32m", "-Xmx256m", "-XX:ReservedCodeCacheSize=64m", "-Duser.timezone=UTC", "-jar", "/app/service.jar", "--spring.profiles.active=local", "--server.address=127.0.0.1", "--spring.cloud.nacos.discovery.ip=127.0.0.1"]
