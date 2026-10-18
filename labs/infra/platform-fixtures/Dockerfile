FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/llm-platform-fixtures-*.jar /app/platform-fixtures.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/platform-fixtures.jar"]
