FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/lab-fake-gateway-*-exec.jar /app/fake-gateway.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/fake-gateway.jar"]
