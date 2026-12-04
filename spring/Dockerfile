FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY . .
RUN ./gradlew --no-daemon -q :app-service:bootJar

FROM eclipse-temurin:21-jre-alpine
# No es /app: en desarrollo, Compose monta ahí el código de Python.
WORKDIR /opt/payment
COPY --from=build /workspace/applications/app-service/build/libs/payment-service.jar app.jar
RUN adduser -D appuser
USER appuser
EXPOSE 8003
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD wget -qO- http://localhost:8003/health > /dev/null
ENTRYPOINT ["java", "-jar", "app.jar"]
