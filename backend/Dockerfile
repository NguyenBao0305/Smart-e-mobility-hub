# ==============================================================================
# SEMHub Backend - Production Multi-stage Dockerfile
# Java 25 / Spring Boot 4.1.2
# ==============================================================================

# Stage 1: Build JAR package
FROM eclipse-temurin:25-jdk-noble AS builder
WORKDIR /workspace

# Cache dependencies
COPY pom.xml mvnw ./
COPY .mvn .mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

# Copy source code and build
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw clean package -DskipTests -Dhttp.keepAlive=false -Dmaven.wagon.http.pool=false -Dmaven.wagon.http.retryHandler.count=5

# Stage 2: Minimal Runtime Image
FROM eclipse-temurin:25-jre-noble AS runner
WORKDIR /app

# Non-root user for security
RUN groupadd -r semh && useradd -r -g semh -u 1001 semh

# Copy compiled jar from builder
COPY --from=builder /workspace/target/smart-e-mobility-hub-*.jar /app/app.jar
RUN chown -R semh:semh /app

USER semh
EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8 -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
